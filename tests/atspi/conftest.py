# Java ATK Wrapper for GNOME
# Copyright (C) 2026 JetBrains s.r.o.
#
# This library is free software; you can redistribute it and/or
# modify it under the terms of the GNU Lesser General Public
# License as published by the Free Software Foundation; either
# version 2.1 of the License, or (at your option) any later version.
#
# This library is distributed in the hope that it will be useful,
# but WITHOUT ANY WARRANTY; without even the implied warranty of
# MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
# See the GNU Lesser General Public License for more details.
#
# You should have received a copy of the GNU Lesser General Public License
# along with this library; if not, see <https://www.gnu.org/licenses/>.

"""The harness of the AT-SPI integration tests.

The tests start AtspiTestApp with the wrapper as its assistive technology and look at it through the AT-SPI
bus with libatspi, the way a screen reader does. run.sh provides the X server, the session bus and the
environment variables read below; start the tests with `make check-atspi`, not with pytest directly.

The code runs on Ubuntu 20.04: Python 3.8, pytest 4.6, at-spi2-core 2.36.

Writing a test:
- Take `app` for the running application and `journal` for the events. The journal starts before the
  application, so it holds the startup events as well; `journal.find` returns the first match of the whole run.
- Wait with `wait_for`, which runs the GLib main context: libatspi delivers events and updates its cache only
  while it runs. Never use `time.sleep`.
- Match the source of an event, not only its type: role and name, or the object itself when identity matters.
- A test that checks that an event did not come must first show that its action happened.
- Send keys with `press`. Wait for the event of every key before the next one: the events of two keys can
  otherwise arrive in one batch, and `journal.find(..., start=...)` then takes the event of the earlier key.
- A menu that closes gives the focus back to the component that had it before the menu opened. After the key
  that closes a menu, wait with `has_focus` for that component: a test that moves the focus earlier loses it.
- The tests of a file share one application, and the last tests of test_atspi.py read its output: keep them
  last.
- A test that needs an application of its own, for example to see how it exits, starts it with
  `start_application` and a subdirectory for its log.
- The confirmation dialog of AtspiTestApp opens from its window with `focus_show_dialog_button` and the key
  Space. A test closes it with `close_dialog` in a `finally`, which also puts the focus back on the first button
  of the window. `late_wrapper_application` runs an application that shows only this dialog.
"""

import contextlib
import os
import subprocess
import time

import gi

gi.require_version("Atspi", "2.0")
from gi.repository import Atspi, GLib  # noqa: E402

import pytest  # noqa: E402

# The title of the window of AtspiTestApp, see AtspiTestApp.FRAME_TITLE.
FRAME_NAME = "ATK wrapper test"

# The first button of the window of AtspiTestApp. It has the focus when the window opens.
FIRST_BUTTON_NAME = "First"

# The confirmation dialog of AtspiTestApp, see AtspiTestApp.DIALOG_TITLE and the constants below it: the button
# of the window that opens it, its title, its message, its check box and its buttons. `Enable` has the focus when
# the dialog opens; the Tab key then goes to `Cancel`, to the message and to the check box.
SHOW_DIALOG_BUTTON_NAME = "Show dialog"
DIALOG_NAME = "Accessibility Support"
DIALOG_MESSAGE = "Assistive tools detected. Do you want support for them?"
DIALOG_CHECK_BOX_NAME = "Optimize behavior for screen readers"
DIALOG_ENABLE_NAME = "Enable"
DIALOG_CANCEL_NAME = "Cancel"

# AtspiTestApp with this argument creates the wrapper itself and shows only the confirmation dialog, see
# AtspiTestApp.LATE_WRAPPER.
LATE_WRAPPER = "late-wrapper"

# AtspiTestApp with this argument shows only a dialog with one button, see DIALOG_ONLY, FIRST_DIALOG_TITLE and
# FIRST_DIALOG_BUTTON there.
DIALOG_ONLY = "dialog-only"
FIRST_DIALOG_NAME = "First dialog"
FIRST_DIALOG_BUTTON_NAME = "Continue"

# AtspiTestApp with this argument shows only two dialogs, the second one when the first one closes, see
# AtspiTestApp.TWO_DIALOGS_ONLY.
TWO_DIALOGS_ONLY = "two-dialogs-only"

# The assistive technology class that the JDK loads, as in accessibility.properties.
WRAPPER_CLASS = "org.GNOME.Accessibility.AtkWrapper"

# How long a synchronous D-Bus call may take, and how long the first call to a new application may take, in
# milliseconds. A hung application then fails a test instead of hanging the build.
CALL_TIMEOUT_MS = 5000
STARTUP_CALL_TIMEOUT_MS = 15000

STARTUP_TIMEOUT_S = 30.0
EVENT_TIMEOUT_S = 10.0

# What the sanitizers print for an error in a library built with configure --enable-sanitizers.
SANITIZER_MESSAGES = (
    "ERROR: AddressSanitizer",
    "runtime error:",
)

EVENT_TYPES = (
    "window:create",
    "window:activate",
    "window:deactivate",
    "object:state-changed:active",
    "object:state-changed:focused",
    "object:active-descendant-changed",
    "object:property-change:accessible-name",
    "object:text-caret-moved",
    "object:text-changed:insert",
    "object:text-changed:delete",
    "object:announcement",
)

# X11 keysyms for `press`, see keysymdef.h.
KEY_BACKSPACE = 0xFF08
KEY_TAB = 0xFF09
KEY_ESCAPE = 0xFF1B
KEY_HOME = 0xFF50
KEY_LEFT = 0xFF51
KEY_RIGHT = 0xFF53
KEY_DOWN = 0xFF54
KEY_END = 0xFF57
KEY_F10 = 0xFFC7
KEY_SPACE = 0x0020
KEY_Q = 0x0071
KEY_X = 0x0078
KEY_Z = 0x007A

_FOCUSED = "object:state-changed:focused"


def _environment(name):
    value = os.environ.get(name)
    if not value:
        raise RuntimeError(name + " is not set; run the tests with `make check-atspi`")
    return value


class RecordedEvent:
    """An AT-SPI event with the role and the name of its source, read when the event arrived."""

    def __init__(self, event):
        self.type = event.type
        self.source = event.source
        self.detail1 = event.detail1
        self.detail2 = event.detail2
        self.event = event
        try:
            self.role = event.source.get_role()
            self.name = event.source.get_name()
        except GLib.Error as error:
            # The source can be gone already, for example a window that was closed.
            self.role = None
            self.name = "<%s>" % error.message

    def __str__(self):
        role = self.role.value_nick if self.role is not None else "?"
        return "%s  source=%s '%s'  detail1=%d detail2=%d" % (self.type, role, self.name, self.detail1, self.detail2)


class EventJournal:
    """Records every event of EVENT_TYPES from the moment it is created, in the order of arrival."""

    def __init__(self):
        self.events = []
        self._listener = Atspi.EventListener.new(self._on_event)
        for event_type in EVENT_TYPES:
            self._listener.register(event_type)

    def _on_event(self, event, *_user_data):
        self.events.append(RecordedEvent(event))

    def close(self):
        for event_type in EVENT_TYPES:
            self._listener.deregister(event_type)

    def find(self, event_type, role=None, name=None, detail1=None, start=0):
        """Returns the first recorded event that matches, or None. `start` skips the events before an action:
        pass the value that `len(journal.events)` had before it."""
        for event in self.events[start:]:
            if event.type != event_type:
                continue
            if role is not None and event.role != role:
                continue
            if name is not None and event.name != name:
                continue
            if detail1 is not None and event.detail1 != detail1:
                continue
            return event
        return None

    def dump(self):
        return "\n".join(str(event) for event in self.events) or "(no events)"


def wait_for(predicate, what, timeout=EVENT_TIMEOUT_S, journal=None):
    """Runs the GLib main context until `predicate()` returns a true value, and returns that value.

    libatspi delivers events and updates its cache only while the main context runs, so a test must wait here
    and never with time.sleep. Fails the test after `timeout` seconds, with the recorded events in the message.
    """
    context = GLib.MainContext.default()
    # Wakes the context up, so that a blocking iteration returns when nothing arrives.
    tick = GLib.timeout_add(50, lambda: True)
    deadline = time.monotonic() + timeout
    try:
        while True:
            result = predicate()
            if result:
                return result
            if time.monotonic() >= deadline:
                message = "timed out after %.0f s waiting for %s" % (timeout, what)
                if journal is not None:
                    message += "\nrecorded events:\n" + journal.dump()
                pytest.fail(message)
            context.iteration(True)
    finally:
        GLib.source_remove(tick)


def find_window(name, process_id=None):
    """Returns (application, window) for the window with the name `name` on the AT-SPI desktop, or None while
    it is not there. With `process_id`, only the application of that process is searched."""
    desktop = Atspi.get_desktop(0)
    try:
        for i in range(desktop.get_child_count()):
            application = desktop.get_child_at_index(i)
            if application is None:
                continue
            if process_id is not None and application.get_process_id() != process_id:
                continue
            for j in range(application.get_child_count()):
                window = application.get_child_at_index(j)
                if window is not None and window.get_name() == name:
                    return application, window
    except GLib.Error:
        # Another application on the bus went away during the walk; the next attempt sees the new state.
        return None
    return None


def find_frame():
    """Returns (application, frame) of AtspiTestApp from the AT-SPI desktop, or None while it is not there."""
    return find_window(FRAME_NAME)


def window_is_active(frame):
    """Returns whether `frame` has the state `active`: it is the focused window, where the keys of a test go.

    A Swing window has the state while it is focused and one of its components has the focus
    (`Frame.AccessibleAWTFrame.getAccessibleStateSet`). AWT fires no event when the state changes, and the
    wrapper sends one only at the first focus event of an activation, and for a deactivation only when no other
    window of the application becomes active. So the state is asked from the application each time, not taken
    from the cache of libatspi.
    """
    frame.clear_cache()
    return frame.get_state_set().contains(Atspi.StateType.ACTIVE)


def has_focus(accessible):
    """Returns whether `accessible` has the state `focused`: it is the component where the keys of a test go.

    The state is asked from the application each time, as in `window_is_active`.
    """
    accessible.clear_cache()
    return accessible.get_state_set().contains(Atspi.StateType.FOCUSED)


def find_descendant(root, name, depth=10):
    """Returns the first accessible with the name `name` below `root`, in depth-first order, or None."""
    if depth == 0:
        return None
    try:
        for i in range(root.get_child_count()):
            child = root.get_child_at_index(i)
            if child is None:
                continue
            if child.get_name() == name:
                return child
            found = find_descendant(child, name, depth - 1)
            if found is not None:
                return found
    except GLib.Error:
        # A component went away during the walk; the next attempt sees the new state.
        return None
    return None


def press(keysym):
    """Presses and releases a key through the X server, as a user does, so the focused window gets it."""
    if not Atspi.generate_keyboard_event(keysym, None, Atspi.KeySynthType.SYM):
        pytest.fail("the AT-SPI registry did not generate the key 0x%x" % keysym)


def press_for_focus(key, key_name, name, journal):
    """Presses a key and waits until the component with the name `name` reports that it got the focus.
    Returns that event."""
    events_before = len(journal.events)
    press(key)
    return wait_for(
        lambda: journal.find(_FOCUSED, name=name, detail1=1, start=events_before),
        "%s from '%s' after the key %s" % (_FOCUSED, name, key_name),
        journal=journal,
    )


def give_focus(accessible, name, journal):
    """Gives the keyboard focus to a component, as a client does with `Component.grab_focus`, and waits until
    the component reports it. Does nothing for a component that has the focus."""
    if has_focus(accessible):
        return
    events_before = len(journal.events)
    if not Atspi.Component.grab_focus(accessible):
        pytest.fail("setup: '%s' refused the focus" % name)
    wait_for(
        lambda: journal.find(_FOCUSED, name=name, detail1=1, start=events_before),
        "setup: %s from '%s' after it took the focus" % (_FOCUSED, name),
        journal=journal,
    )


def focus_show_dialog_button(app, journal):
    """Puts the focus on the button of the window that opens the confirmation dialog. The key Space then
    opens the dialog, and its button `Enable` gets the focus."""
    wait_for(
        lambda: window_is_active(app.frame),
        "setup: the state `active` of the window '%s'" % FRAME_NAME,
        journal=journal,
    )
    button = wait_for(
        lambda: find_descendant(app.frame, SHOW_DIALOG_BUTTON_NAME),
        "setup: the button '%s' below the frame" % SHOW_DIALOG_BUTTON_NAME,
        journal=journal,
    )
    give_focus(button, SHOW_DIALOG_BUTTON_NAME, journal)


def close_dialog(app, journal):
    """Closes the confirmation dialog with the key Escape and puts the focus on the first button of the
    window, where it was when the window opened. Also works when the dialog did not open."""
    press(KEY_ESCAPE)
    wait_for(
        lambda: window_is_active(app.frame),
        "cleanup: the state `active` of the window '%s' after the dialog closed" % FRAME_NAME,
        journal=journal,
    )
    first_button = wait_for(
        lambda: find_descendant(app.frame, FIRST_BUTTON_NAME),
        "cleanup: the button '%s' below the frame" % FIRST_BUTTON_NAME,
        journal=journal,
    )
    give_focus(first_button, FIRST_BUTTON_NAME, journal)


class RunningApp:
    def __init__(self, process, application, frame, output_path):
        self.process = process
        self.application = application
        self.frame = frame
        # Everything the JVM and the native layer printed: -Xcheck:jni, the sanitizers, g_debug, Java logging.
        self.output_path = output_path

    def output_lines_with(self, messages):
        """Returns the lines of the output of the application that contain one of `messages`."""
        with open(self.output_path, errors="replace") as output:
            return [line.rstrip("\n") for line in output if any(message in line for message in messages)]


def application_environment():
    """The environment of the application: with the sanitizer runtime when the library was built with it."""
    environment = dict(os.environ)
    preload = os.environ.get("ATSPI_SANITIZER_PRELOAD")
    if preload:
        # The JVM is not built with AddressSanitizer, so its runtime must be the first library of the process.
        environment["LD_PRELOAD"] = preload
        # handle_segv=0: the JVM uses SIGSEGV itself. detect_leaks=0: the JVM never frees much of its memory.
        environment["ASAN_OPTIONS"] = "handle_segv=0:detect_leaks=0"
        environment["UBSAN_OPTIONS"] = "print_stacktrace=1"
        # Without it GLib hands out memory from its own pools, where AddressSanitizer sees no errors.
        environment["G_SLICE"] = "always-malloc"
    return environment


@pytest.fixture(scope="session")
def journal():
    """The events of the whole run. Created before the application starts, so that it sees its first events."""
    Atspi.init()
    Atspi.set_timeout(CALL_TIMEOUT_MS, STARTUP_CALL_TIMEOUT_MS)
    events = EventJournal()
    yield events
    events.close()
    with open(os.path.join(_environment("ATSPI_LOG_DIR"), "events.log"), "w") as log:
        log.write(events.dump() + "\n")


def start_application(arguments=(), stdin=None, subdirectory=None, assistive_technology=True):
    """Starts AtspiTestApp with the wrapper as its assistive technology, and returns the process and the path
    of `app-output.log`, which gets everything the JVM and the native layer print.

    The working directory and the place of the log is the log directory of the run, or its `subdirectory` for
    an application that a test starts next to the one of the fixture `app`. Without `assistive_technology` the
    JVM starts without the wrapper, for an application that creates the wrapper itself.
    """
    log_dir = _environment("ATSPI_LOG_DIR")
    if subdirectory is not None:
        log_dir = os.path.join(log_dir, subdirectory)
        os.makedirs(log_dir)
    command = [
        _environment("ATSPI_JAVA"),
        "-cp", _environment("ATSPI_CLASSPATH"),
        # Always on: the tests also check how the native layer uses JNI with the real threads of an application.
        "-Xcheck:jni",
    ]
    if assistive_technology:
        command.append("-Djavax.accessibility.assistive_technologies=" + WRAPPER_CLASS)
    command += ["AtspiTestApp"] + list(arguments)
    # The wrapper writes jaw_log.txt to the working directory when JAW_DEBUG is set.
    output_path = os.path.join(log_dir, "app-output.log")
    with open(output_path, "wb") as output:
        process = subprocess.Popen(
            command, stdin=stdin, stdout=output, stderr=subprocess.STDOUT, cwd=log_dir, env=application_environment()
        )
    return process, output_path


@contextlib.contextmanager
def late_wrapper_application(journal):
    """Runs AtspiTestApp so that it creates the wrapper itself after AWT started and shows only the
    confirmation dialog, see AtspiTestApp.LATE_WRAPPER. Waits until the button `Enable` of the dialog reports
    the focus, and gives the process, the application, the dialog and that event.

    The dialog takes the focus from the window of the fixture `app`, so a test with it stays behind the tests
    that send keys to that window.
    """
    events_before = len(journal.events)
    process, output_path = start_application(
        arguments=[LATE_WRAPPER], subdirectory=LATE_WRAPPER, assistive_technology=False
    )
    try:
        def focused_or_exit():
            if process.poll() is not None:
                pytest.fail(
                    "the application exited with code %d before its dialog got the focus, see %s"
                    % (process.returncode, output_path)
                )
            return journal.find(_FOCUSED, name=DIALOG_ENABLE_NAME, detail1=1, start=events_before)

        focused = wait_for(
            focused_or_exit,
            "%s from the button '%s' of the dialog; if the wrapper did not start, %s says why"
            % (_FOCUSED, DIALOG_ENABLE_NAME, output_path),
            timeout=STARTUP_TIMEOUT_S,
            journal=journal,
        )
        application, dialog = wait_for(
            lambda: find_window(DIALOG_NAME, process.pid),
            "the dialog '%s' of the process %d on the AT-SPI desktop" % (DIALOG_NAME, process.pid),
            journal=journal,
        )
        yield process, application, dialog, focused
    finally:
        if process.poll() is None:
            process.kill()
        process.wait()


@pytest.fixture(scope="module")
def app(journal):
    """Starts AtspiTestApp with the wrapper and waits until its window is on the AT-SPI desktop."""
    process, output_path = start_application()
    try:
        def frame_or_exit():
            if process.poll() is not None:
                pytest.fail("the application exited with code %d, see app-output.log" % process.returncode)
            return find_frame()

        application, frame = wait_for(
            frame_or_exit,
            "the window '%s' on the AT-SPI desktop; if the wrapper did not start, app-output.log says why"
            % FRAME_NAME,
            timeout=STARTUP_TIMEOUT_S,
            journal=journal,
        )
        yield RunningApp(process, application, frame, output_path)
    finally:
        process.terminate()
        try:
            process.wait(timeout=10)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait()
