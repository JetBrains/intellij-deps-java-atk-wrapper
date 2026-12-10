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

"""What Orca says for a real Swing application with the wrapper. `make check-orca` runs these tests.

The tests of test_atspi.py check what reaches the AT-SPI bus; these check what a screen reader makes of it.
They assert on parts of a phrase, not on whole phrases: the wording differs between the versions of Orca.
"""

import os
import shutil
import subprocess
import sys

import gi
import pytest

gi.require_version("Atspi", "2.0")
from gi.repository import Atspi  # noqa: E402

from conftest import (
    DIALOG_CANCEL_NAME, DIALOG_CHECK_BOX_NAME, DIALOG_ENABLE_NAME, DIALOG_MESSAGE, DIALOG_NAME, DIALOG_ONLY,
    FIRST_DIALOG_BUTTON_NAME, FIRST_DIALOG_NAME, FRAME_NAME, KEY_BACKSPACE, KEY_DOWN, KEY_END, KEY_ESCAPE, KEY_F10,
    KEY_LEFT, KEY_Q, KEY_RIGHT, KEY_SPACE, KEY_TAB, KEY_X, KEY_Z, STARTUP_TIMEOUT_S, TWO_DIALOGS_ONLY, close_dialog,
    find_descendant, focus_show_dialog_button, give_focus, has_focus, late_wrapper_application, press,
    press_for_focus,
    start_application, wait_for, window_is_active,
)
from orca_speech import installed_orca_version, start_orca

FOCUSED = "object:state-changed:focused"
ACTIVE_DESCENDANT_CHANGED = "object:active-descendant-changed"
ANNOUNCEMENT = "object:announcement"
CARET_MOVED = "object:text-caret-moved"
TEXT_INSERTED = "object:text-changed:insert"
TEXT_DELETED = "object:text-changed:delete"

# The key to press, its name, the accessible name of the menu entry that gets the focus, and the part of that
# name that Orca must say. The names are those of the menus of AtspiTestApp.
MENU_STEPS = (
    (KEY_F10, "F10", "File", "file"),
    (KEY_DOWN, "Down", "Open", "open"),
    (KEY_DOWN, "Down", "Recent", "recent"),
    (KEY_RIGHT, "Right", "Project", "project"),
    # The submenu closes. Swing fires no focus event here; the menu selection listener of AtkWrapper does.
    (KEY_LEFT, "Left", "Recent", "recent"),
)

# The components of AtspiTestApp in the order of the Tab key. The button has the focus when the window opens. The
# combo box takes its name from its label, see COMBO_BOX_LABEL and COMBO_BOX_SELECTED_ITEM there: the selected item
# is the second of three.
BUTTON_NAME = "First"
TEXT_FIELD_NAME = "Unicode text"
COMBO_BOX_NAME = "Size:"
COMBO_BOX_SELECTED_ITEM = "Medium"

# What Orca must say when the focus moves into the confirmation dialog of AtspiTestApp: what it is, and the
# part of the phrase. The message of the dialog has no word of its title or of a button, see DIALOG_MESSAGE in
# AtspiTestApp, so each part is in one phrase only.
DIALOG_PHRASES = (
    ("the title", DIALOG_NAME),
    ("the message", "assistive tools detected"),
    ("the focused button", DIALOG_ENABLE_NAME),
)

# The Tab key in the confirmation dialog: the accessible name of the component that gets the focus, and the
# parts that Orca must say. The focus starts on the button `Enable`. The check box is selected.
DIALOG_TAB_STEPS = (
    (DIALOG_CANCEL_NAME, ("cancel",)),
    (DIALOG_MESSAGE, ("assistive tools detected",)),
    (DIALOG_CHECK_BOX_NAME, ("optimize behavior", "checked")),
)

# The two dialogs of AtspiTestApp that follow each other, see ASK_TWO_QUESTIONS_BUTTON and the constants below it
# there: the button of the window that opens the first dialog, and the title and the button of each dialog.
ASK_TWO_QUESTIONS_NAME = "Ask two questions"
QUESTION_ONE_BUTTON_NAME = "Answer one"
QUESTION_TWO_NAME = "Question two"
QUESTION_TWO_BUTTON_NAME = "Answer two"

# The dialog of a group of AtspiTestApp, see SHOW_GROUP_BUTTON and the constants below it there: the button of
# the window that opens the dialog, the title of the dialog, and the name of its panel, which has the focus.
SHOW_GROUP_NAME = "Show group"
GROUP_DIALOG_NAME = "Product"
GROUP_PANEL_NAME = "Import choices"

# The button of AtspiTestApp that gives the focus to the root pane of the window, and the label of the window
# that names no component, see FOCUS_ROOT_PANE_BUTTON and WINDOW_NOTE there.
FOCUS_ROOT_PANE_NAME = "Focus root pane"
WINDOW_NOTE = "Drafts are kept overnight"

# The two text fields of AtspiTestApp, see PLAIN_TEXT_FIELD_NAME and EDITOR_TEXT_FIELD_NAME there: Swing erases a
# character of the first one itself, the application erases a character of the second one in a
# KeyEventDispatcher, as an application that handles its own shortcuts does. Each test puts the text FIELD_TEXT
# into the field first, so that the tests do not depend on each other. The tests erase and type lowercase letters
# only: Orca says "cap" before a capital.
PLAIN_TEXT_FIELD_NAME = "Plain text"
EDITOR_TEXT_FIELD_NAME = "Editor text"
FIELD_TEXT = "Hey"
ERASED_LETTERS = ("y", "e")
TYPED_LETTER = "x"
# Orca says the name of the key BackSpace as its key echo.
BACKSPACE_PHRASE = "backspace"

# The list of AtspiTestApp that narrows, see NARROWING_LIST_NAME and NARROWING_LIST_ROWS there: the key X puts the
# next element into the selected row.
NARROWING_LIST_NAME = "Narrowing list"
NARROWING_LIST_FIRST_ROW = "apple"
NARROWING_LIST_SECOND_ROW = "banana"
# The list has four rows. The key X leaves three, and then the key Z, which removes the last row, leaves two.
NARROWING_LIST_COUNT_AFTER_X = "list with 3 items"
NARROWING_LIST_COUNT_AFTER_Z = "list with 2 items"

# The read-only HTML pane of AtspiTestApp and the text of its body, see HTML_PANE_NAME and HTML_PANE_TEXT there.
HTML_PANE_NAME = "Read-only HTML"
HTML_PANE_TEXT = "Copy finished without errors"

# A window of GTK 3 with one button, as the window of a terminal that an application was started from. GTK
# reports `window:activate` and `window:deactivate` for it, which the wrapper does not do for a Swing window.
# The names have no word of a dialog of AtspiTestApp.
NEIGHBOR_WINDOW_NAME = "Neighbor window"
NEIGHBOR_WINDOW_SCRIPT = '''\
import sys

import gi

gi.require_version("Gtk", "3.0")
from gi.repository import Gtk

window = Gtk.Window(title=sys.argv[1])
window.add(Gtk.Button(label="Neighbor"))
window.connect("destroy", Gtk.main_quit)
window.show_all()
Gtk.main()
'''
WINDOW_ACTIVATED = "window:activate"
WINDOW_DEACTIVATED = "window:deactivate"


@pytest.fixture(scope="module")
def orca(app, journal):
    """Starts Orca when the window of the application is active, so that the keys of a test go to it."""
    wait_for(
        lambda: window_is_active(app.frame),
        "the state `active` of the window '%s'" % FRAME_NAME,
        journal=journal,
    )
    running = start_orca(os.environ["ATSPI_LOG_DIR"])
    yield running
    running.stop()


def _focused_since(journal, start, name):
    for event in journal.events[start:]:
        if event.type.startswith(FOCUSED) and event.name == name and event.detail1 == 1:
            return event
    return None


def _start_window_without_accessibility():
    """Starts `xev` and waits until its window has the X focus. `xev` is a plain X client: it is not on the
    AT-SPI bus, so a screen reader has no focus in it."""
    executable = shutil.which("xev")
    if executable is None:
        pytest.fail("xev not found: this test needs the package `x11-utils`")
    process = subprocess.Popen([executable], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    def a_window_is_active():
        if process.poll() is not None:
            pytest.fail("xev exited with code %d" % process.returncode)
        active = subprocess.run(
            ["xprop", "-root", "_NET_ACTIVE_WINDOW"], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL
        ).stdout.decode("ascii", errors="replace")
        # "_NET_ACTIVE_WINDOW(WINDOW): window id # 0x600001", and 0x0 while no window is active.
        return "window id # 0x" in active and not active.rstrip().endswith("# 0x0")

    try:
        wait_for(a_window_is_active, "the window of xev to become the active window of the X session")
    except BaseException:
        process.kill()
        process.wait()
        raise
    return process


# The two tests below must stay the first ones of this file, before a test starts the fixture `app`: pytest runs
# the tests of a file in their order.


def test_orca_announces_the_first_dialog_of_an_application(journal):
    """Checks: when an application starts with a dialog while Orca has no focus in another window, Orca says
    the title of the dialog and the button with the focus.

    Why (Swing, Orca, wrapper): Swing gives the focus to a component of the dialog, so the first focus event
    comes from inside it. For a focus event, Orca 50 names the windows above the component only relative to its
    previous focus; without one, it takes the window of the new focus in its place (`locus_of_focus_changed` in
    `scripts/default.py`) and names only the component. Orca presents a window itself for
    `object:state-changed:active`, which the wrapper sends for the active window, see
    `test_active_window_is_reported_after_the_focus` in test_atspi.py. An application that starts with a dialog
    is this case (IJPL-261986).

    May change when: the test runs with Orca 49 or later. The wrapper sends the state change after the focus
    event (IJPL-262205), and Orca 49 then has the dialog as its focus already when the state change comes, so
    by its sources it would name only the button. The test passes with Orca 46.1.

    Why (test setup): the test has an Orca and an application of its own. The window of the fixture `app` would
    give Orca a previous focus, so a window of `xev`, which is not on the AT-SPI bus, has the X focus when Orca
    starts: Orca 50 ended with the X error `BadWindow` when no window had it. Orca also stops before the
    application, because it ended with the same error when the application with its focus ended first.
    """
    orca_log_dir = os.path.join(os.environ["ATSPI_LOG_DIR"], "first-dialog-orca")
    os.makedirs(orca_log_dir)
    focus_holder = _start_window_without_accessibility()
    orca = None
    process = None
    try:
        orca = start_orca(orca_log_dir)
        events_before = len(journal.events)
        speech_before = orca.mark()
        process, output_path = start_application([DIALOG_ONLY], stdin=subprocess.PIPE, subdirectory=DIALOG_ONLY)

        def button_focused_or_exit():
            if process.poll() is not None:
                pytest.fail("the application exited with code %d, see %s" % (process.returncode, output_path))
            return _focused_since(journal, events_before, FIRST_DIALOG_BUTTON_NAME)

        wait_for(
            button_focused_or_exit,
            "%s from the button '%s' of the dialog; if the wrapper did not start, %s says why"
            % (FOCUSED, FIRST_DIALOG_BUTTON_NAME, output_path),
            timeout=STARTUP_TIMEOUT_S,
            journal=journal,
        )
        orca.wait_for_phrase(
            FIRST_DIALOG_NAME,
            mark=speech_before,
            what="Orca to say '%s' after the dialog opened" % FIRST_DIALOG_NAME,
            journal=journal,
        )
        # The title of the dialog does not replace the component with the focus.
        orca.wait_for_phrase(
            FIRST_DIALOG_BUTTON_NAME,
            mark=speech_before,
            what="Orca to say '%s', the button with the focus" % FIRST_DIALOG_BUTTON_NAME,
            journal=journal,
        )
    finally:
        if orca is not None:
            orca.stop()
        if process is not None:
            process.stdin.close()
            try:
                process.wait(timeout=10)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()
        focus_holder.kill()
        focus_holder.wait()


def _start_neighbor_window(journal):
    """Starts a GTK window of another application and waits until GTK reports that it is the active window."""
    events_before = len(journal.events)
    # Without GDK_BACKEND, GTK opens the window in the Wayland session of the user when there is one.
    process = subprocess.Popen(
        [sys.executable, "-c", NEIGHBOR_WINDOW_SCRIPT, NEIGHBOR_WINDOW_NAME],
        stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, env=dict(os.environ, GDK_BACKEND="x11"),
    )

    def activated_or_exit():
        if process.poll() is not None:
            pytest.fail(
                "setup: the GTK window exited with code %d; this test needs the package `gir1.2-gtk-3.0`:\n%s"
                % (process.returncode, process.stderr.read().decode("utf-8", errors="replace"))
            )
        return journal.find(WINDOW_ACTIVATED, name=NEIGHBOR_WINDOW_NAME, start=events_before)

    try:
        wait_for(
            activated_or_exit,
            "setup: %s from the GTK window '%s'" % (WINDOW_ACTIVATED, NEIGHBOR_WINDOW_NAME),
            timeout=STARTUP_TIMEOUT_S,
            journal=journal,
        )
    except BaseException:
        process.kill()
        process.wait()
        raise
    return process


def test_orca_announces_dialog_that_follows_dialog_of_application_without_window(journal):
    """Checks: when an application that has no other window closes a dialog with a key and opens a second
    dialog at once, and a window of another application is active between them, Orca says the title of the
    second dialog and the name of its button.

    Why (Orca, wrapper): this is an application started from a terminal that asks two questions in dialogs
    before it has a window. When the first dialog closes, the window manager makes the terminal active, and the
    second dialog takes that away at once. For `window:deactivate` of its active window less than a second
    after a key, Orca 46.1 forgets its focus and has no active script (`onWindowDeactivated` in
    `scripts/default.py`). It makes a script active for
    `object:state-changed:active` only when the source is a frame (`_isActivatableEvent` in
    `event_manager.py`), so for the dialog it took the dialog as its focus and said nothing. The focus event of
    the button then made the script active, and Orca said the button only, because the dialog already was its
    focus. Orca 46.1 names the dialog of a component that gets the focus when it has no focus before
    (`_generateNewAncestors` in `speech_generator.py`), so the wrapper reports the focus of the component
    before the state `active` of its window. The focus of a Swing component reaches the bus twice, and Orca
    drops the first of two equal events in its queue (`_isObsoletedBy` in `event_manager.py`), so the state of
    the window comes behind both.

    Why (test setup): only a window that reports `window:deactivate` makes Orca forget its focus, and a Swing
    window with the wrapper does not report it, so the window between the dialogs is one of GTK. The test
    waits for that event after the key: without it the dialogs followed each other as in
    `test_orca_announces_dialog_that_follows_another_dialog`.

    The test has an Orca and an application of its own: the window of the fixture `app` would be a second
    window that can get the focus between the dialogs. Orca stops before the application, as in
    `test_orca_announces_the_first_dialog_of_an_application`.

    May change when: the wrapper reports this case so that Orca 47 and later say the title. The test is skipped
    with those versions, because no order of the events of the wrapper makes them say it. By the sources of Orca
    49, `on_window_deactivated` clears the focus and the active script at every `window:deactivate`, with no
    check of the last key; the focus event of the button makes the script active, and `locus_of_focus_changed`
    takes the window of the new focus, the dialog, as the earlier focus and does not name it. The state `active`
    of a dialog makes no script active there either. Only `window:activate` would, which the wrapper does not
    send (`reportActiveWindow` in `AtkWrapper.java.in`). On the runner of the CI, with an Orca newer than 46,
    the test failed that way: Orca said only the button. The sources of Orca 47 and 48 were not read.
    """
    version = installed_orca_version()
    if version is not None and version >= (47, 0):
        pytest.skip(
            "Orca %d.%d says only the button in this case, whatever the order of the events of the wrapper"
            % version
        )
    orca_log_dir = os.path.join(os.environ["ATSPI_LOG_DIR"], "two-dialogs-orca")
    os.makedirs(orca_log_dir)
    neighbor = _start_neighbor_window(journal)
    orca = None
    process = None
    try:
        orca = start_orca(orca_log_dir)
        events_before = len(journal.events)
        process, output_path = start_application([TWO_DIALOGS_ONLY], subdirectory=TWO_DIALOGS_ONLY)

        def first_button_focused_or_exit():
            if process.poll() is not None:
                pytest.fail("setup: the application exited with code %d, see %s" % (process.returncode, output_path))
            return _focused_since(journal, events_before, QUESTION_ONE_BUTTON_NAME)

        wait_for(
            first_button_focused_or_exit,
            "setup: %s from the button '%s' of the first dialog; if the wrapper did not start, %s says why"
            % (FOCUSED, QUESTION_ONE_BUTTON_NAME, output_path),
            timeout=STARTUP_TIMEOUT_S,
            journal=journal,
        )
        # Orca says the first dialog late. The key comes when Orca is done with it, and more than a second
        # after any key before it.
        orca.wait_until_quiet()
        speech_before = orca.mark()
        events_before = len(journal.events)
        press_for_focus(KEY_SPACE, "Space", QUESTION_TWO_BUTTON_NAME, journal)
        wait_for(
            lambda: journal.find(WINDOW_DEACTIVATED, name=NEIGHBOR_WINDOW_NAME, start=events_before),
            "setup: %s from the GTK window '%s', which must be active between the two dialogs"
            % (WINDOW_DEACTIVATED, NEIGHBOR_WINDOW_NAME),
            journal=journal,
        )
        for what, phrase in (("the title", QUESTION_TWO_NAME), ("the focused button", QUESTION_TWO_BUTTON_NAME)):
            orca.wait_for_phrase(
                phrase,
                mark=speech_before,
                what="Orca to say %s, '%s', after the dialog '%s' opened behind a window of another application"
                % (what, phrase, QUESTION_TWO_NAME),
                journal=journal,
            )
    finally:
        if orca is not None:
            orca.stop()
        if process is not None:
            if process.poll() is None:
                process.kill()
            process.wait()
        neighbor.kill()
        neighbor.wait()


def test_orca_announces_menu_navigation(app, journal, orca):
    """Checks: while the user walks through a menu with the keyboard, Orca says the name of every menu entry
    that gets the focus, also of the menu that gets the focus back when its submenu closes.

    Why (Swing, Orca, wrapper): Orca speaks an entry when the bus delivers `object:state-changed:focused` for
    it. Swing fires the accessible focus event when an entry becomes selected, and the wrapper passes it on.
    When a submenu closes, its menu stays selected and Swing fires nothing; the wrapper then reports the focus
    itself, and without that Orca stays silent (IJPL-253929). Each step waits for the event on the bus first:
    a missing event is a failure of the wrapper or of the key, a missing phrase after the event is one of Orca.
    """
    try:
        for number, (key, key_name, focus_name, phrase) in enumerate(MENU_STEPS, start=1):
            step = "step %d, the key %s" % (number, key_name)
            events_before = len(journal.events)
            speech_before = orca.mark()

            press(key)

            wait_for(
                lambda: _focused_since(journal, events_before, focus_name),
                "%s: %s from '%s'" % (step, FOCUSED, focus_name),
                journal=journal,
            )
            orca.wait_for_phrase(
                phrase,
                mark=speech_before,
                what="%s: Orca to say '%s' after the focus moved to '%s'" % (step, phrase, focus_name),
                journal=journal,
            )
    finally:
        # Close the menu, also after a failed step, so that the application is left without an open popup.
        press(KEY_ESCAPE)
        press(KEY_ESCAPE)


def test_orca_says_selected_item_of_combo_box(app, journal, orca):
    """Checks: when the Tab key moves the focus to a labeled combo box, Orca says the label and the selected
    item, also when the selected item is not the first one of the list.

    Why (Swing, Orca, wrapper): the name of a combo box is its label (IJPL-262106), so Orca gets the selected
    item only from the selected children of the combo box. Swing answers `isAccessibleChildSelected` of a combo
    box for the index of the item, and the wrapper counted the selected children with it: the count was 0 for
    every item but the first one. Orca 50 then said "Size: combo box" and not the item. No lower-level test
    sees what Orca makes of the count.
    """
    button = wait_for(
        lambda: find_descendant(app.frame, BUTTON_NAME),
        "the button '%s' below the frame" % BUTTON_NAME,
        journal=journal,
    )
    # The menu of the test before gives the focus back to the button when it closes.
    wait_for(
        lambda: has_focus(button),
        "the focus on the button '%s'" % BUTTON_NAME,
        journal=journal,
    )

    events_before = len(journal.events)
    press(KEY_TAB)
    wait_for(
        lambda: _focused_since(journal, events_before, TEXT_FIELD_NAME),
        "the first key Tab: %s from '%s'" % (FOCUSED, TEXT_FIELD_NAME),
        journal=journal,
    )
    # Orca says the keys and the focus changes of the steps before late. They must not mix with the combo box.
    orca.wait_until_quiet()

    events_before = len(journal.events)
    speech_before = orca.mark()
    press(KEY_TAB)
    wait_for(
        lambda: _focused_since(journal, events_before, COMBO_BOX_NAME),
        "the second key Tab: %s from '%s'" % (FOCUSED, COMBO_BOX_NAME),
        journal=journal,
    )
    for phrase in ("size", COMBO_BOX_SELECTED_ITEM):
        orca.wait_for_phrase(
            phrase,
            mark=speech_before,
            what="Orca to say '%s' after the focus moved to the combo box '%s'" % (phrase, COMBO_BOX_NAME),
            journal=journal,
        )


def _wait_for_dialog_phrases(orca, speech_before, journal):
    for what, phrase in DIALOG_PHRASES:
        orca.wait_for_phrase(
            phrase,
            mark=speech_before,
            what="Orca to say %s, '%s', after the focus moved into the dialog '%s'" % (what, phrase, DIALOG_NAME),
            journal=journal,
        )


def test_orca_announces_dialog_that_opens(app, journal, orca):
    """Checks: when a dialog opens from a window and its default button gets the focus, Orca says the title
    of the dialog, its message and the name of the button.

    Why (Swing, Orca, wrapper): Orca 50 reads the labels of a dialog as its text only when they are not
    focusable (`Utilities.unrelated_labels`). Swing reports `focusable` for every `JLabel`, so Orca said the
    title and the button of a Swing dialog but not its message; the wrapper now leaves the state out for a
    label without the focus (IJPL-262205). The unit tests check the state; only here Orca itself reads the
    dialog.
    """
    focus_show_dialog_button(app, journal)
    # Orca says the focus change of the setup late. The dialog opens when Orca is done with it.
    orca.wait_until_quiet()
    speech_before = orca.mark()
    try:
        press_for_focus(KEY_SPACE, "Space", DIALOG_ENABLE_NAME, journal)
        _wait_for_dialog_phrases(orca, speech_before, journal)
    finally:
        close_dialog(app, journal)


def test_orca_announces_tab_navigation_in_dialog(app, journal, orca):
    """Checks: while the user walks through a dialog with the Tab key, Orca says every component that gets
    the focus: a button, the message, which is a label in the Tab order, and a check box with its state.

    Why (Orca, wrapper): Orca speaks a component when the bus delivers `object:state-changed:focused` for it.
    The wrapper reports a label as focusable only while it has the focus (IJPL-262205). This test shows that
    Orca still says a label that the Tab key reaches, as the ticket expects for the text of a dialog, and that
    the button and the check box next to it keep their announcements. Each step waits for the event on the
    bus first: a missing event is a failure of the wrapper or of the key, a missing phrase after the event is
    one of Orca.
    """
    focus_show_dialog_button(app, journal)
    try:
        press_for_focus(KEY_SPACE, "Space", DIALOG_ENABLE_NAME, journal)
        # Orca says the dialog late, with its message. The message of a step must come from the label.
        orca.wait_until_quiet()
        for number, (focus_name, phrases) in enumerate(DIALOG_TAB_STEPS, start=1):
            speech_before = orca.mark()
            press_for_focus(KEY_TAB, "Tab", focus_name, journal)
            for phrase in phrases:
                orca.wait_for_phrase(
                    phrase,
                    mark=speech_before,
                    what="step %d: Orca to say '%s' after the Tab key moved the focus to '%s'"
                    % (number, phrase, focus_name),
                    journal=journal,
                )
            if focus_name == DIALOG_CHECK_BOX_NAME:
                # "checked" is also a part of "not checked", which Orca says for a check box that is not selected.
                wrong_state = [said for said in orca.since(speech_before) if "not checked" in said.lower()]
                assert not wrong_state, "step %d: Orca said %r for the selected check box" % (number, wrong_state)
    finally:
        close_dialog(app, journal)


def _close_question_dialogs(app, journal):
    """Closes the question dialogs that are open with the key Escape, and puts the focus on the first button of
    the window, where it was when the window opened. Also works when no dialog opened."""
    for _ in range(2):
        if window_is_active(app.frame):
            break
        events_before = len(journal.events)
        press(KEY_ESCAPE)
        wait_for(
            lambda: journal.find(FOCUSED, detail1=1, start=events_before),
            "cleanup: %s from the next window after the key Escape closed a dialog" % FOCUSED,
            journal=journal,
        )
    close_dialog(app, journal)


def test_orca_announces_dialog_that_follows_another_dialog(app, journal, orca):
    """Checks: when a dialog closes and a second dialog of the application opens at once, Orca says the title
    of the second dialog and the name of its button.

    Why (Swing, Orca, wrapper): the wrapper reports the activation of a window with the state `active`
    (IJPL-261986). AWT tells the first dialog that it is no longer active when the second one becomes active,
    so the two changes of the state follow each other at once. Orca 50 drops an event that comes less than
    0.1 s after an event of the same type from the same application (`EventManager._ignore_by_spam_filter`),
    and it says the title of a window only for this event. While the wrapper sent the change of the first
    dialog first, Orca dropped the one of the second dialog: it said the button of the second dialog, and not
    its title. Only here Orca itself decides which event it keeps.
    """
    button = wait_for(
        lambda: find_descendant(app.frame, ASK_TWO_QUESTIONS_NAME),
        "setup: the button '%s' below the frame" % ASK_TWO_QUESTIONS_NAME,
        journal=journal,
    )
    give_focus(button, ASK_TWO_QUESTIONS_NAME, journal)
    try:
        press_for_focus(KEY_SPACE, "Space", QUESTION_ONE_BUTTON_NAME, journal)
        # Orca says the first dialog late. The second dialog opens when Orca is done with it.
        orca.wait_until_quiet()
        speech_before = orca.mark()
        press_for_focus(KEY_SPACE, "Space", QUESTION_TWO_BUTTON_NAME, journal)
        for what, phrase in (("the title", QUESTION_TWO_NAME), ("the focused button", QUESTION_TWO_BUTTON_NAME)):
            orca.wait_for_phrase(
                phrase,
                mark=speech_before,
                what="Orca to say %s, '%s', after the dialog '%s' opened behind another dialog"
                % (what, phrase, QUESTION_TWO_NAME),
                journal=journal,
            )
    finally:
        _close_question_dialogs(app, journal)


def test_orca_says_name_of_panel_that_has_focus_when_dialog_opens(app, journal, orca):
    """Checks: when a dialog opens with the focus on a named panel, Orca says the title of the dialog and the
    name of the panel.

    Why (Swing, Orca, wrapper): each Swing window has a root pane between the window and its content. Orca 50
    says the containers between the old focus and the new one, and it leaves out the ones it takes for layout
    containers. A root pane was not one of them. For a root pane it made an empty phrase, and `_generate_panel`
    leaves out the name of the panel when a phrase of a container is there, also an empty one. So Orca said
    the title of the dialog and nothing for the panel (IJPL-264112). The wrapper now reports a root pane with
    the unknown role, which Orca takes for a layout container. The native tests check the role; only here Orca
    itself decides what it says. Orca 46.1 says the name of the panel also for a root pane with its own role,
    so there this test passes without the change.
    """
    button = wait_for(
        lambda: find_descendant(app.frame, SHOW_GROUP_NAME),
        "setup: the button '%s' below the frame" % SHOW_GROUP_NAME,
        journal=journal,
    )
    give_focus(button, SHOW_GROUP_NAME, journal)
    # Orca says the focus change of the setup late. The dialog opens when Orca is done with it.
    orca.wait_until_quiet()
    speech_before = orca.mark()
    try:
        press_for_focus(KEY_SPACE, "Space", GROUP_PANEL_NAME, journal)
        for what, phrase in (("the title", GROUP_DIALOG_NAME), ("the name of the focused panel", GROUP_PANEL_NAME)):
            orca.wait_for_phrase(
                phrase,
                mark=speech_before,
                what="Orca to say %s, '%s', after the dialog '%s' opened" % (what, phrase, GROUP_DIALOG_NAME),
                journal=journal,
            )
    finally:
        close_dialog(app, journal)


def test_orca_does_not_read_labels_of_window_when_root_pane_gets_focus(app, journal, orca):
    """Checks: when the root pane of the window gets the focus while no menu is open, Orca does not say a label
    of the window that names no component.

    Why (Swing, Orca, wrapper): an application can give the focus to the root pane of a window, and the root
    pane holds the whole content of the window. Orca 50 presents a panel that gets the focus by its name and by
    the labels below it that name no component, so for a root pane with the role of a panel Orca 50.3 read
    such a label of the window. The wrapper reports a root pane with the unknown role (IJPL-264112), which Orca
    presents by its name only: it says nothing for a root pane, which has no name. With the role of a root pane
    Orca said `root pane` here, so this test passes also without the change of the role. The test listens
    until Orca says the next component that gets the focus: what Orca makes of the root pane comes before that.
    """
    button = wait_for(
        lambda: find_descendant(app.frame, FOCUS_ROOT_PANE_NAME),
        "setup: the button '%s' below the frame" % FOCUS_ROOT_PANE_NAME,
        journal=journal,
    )
    first_button = wait_for(
        lambda: find_descendant(app.frame, BUTTON_NAME),
        "setup: the button '%s' below the frame" % BUTTON_NAME,
        journal=journal,
    )
    # The root pane is the only child of a Swing window. It has no name, so the test knows it by its place.
    root_pane = app.frame.get_child_at_index(0)
    give_focus(button, FOCUS_ROOT_PANE_NAME, journal)
    # Orca says the focus change of the setup late. The root pane gets the focus when Orca is done with it.
    orca.wait_until_quiet()
    speech_before = orca.mark()
    events_before = len(journal.events)
    try:
        press(KEY_SPACE)
        wait_for(
            lambda: [
                event for event in journal.events[events_before:]
                if event.type.startswith(FOCUSED) and event.source == root_pane and event.detail1 == 1
            ],
            "%s from the root pane of the window after the key Space on the button '%s'"
            % (FOCUSED, FOCUS_ROOT_PANE_NAME),
            journal=journal,
        )
        # Orca takes an event from its queue after the event is on the bus, and it drops the focus of a
        # component that has lost the focus by then. So the root pane keeps the focus until Orca is quiet.
        orca.wait_until_quiet()
        assert has_focus(root_pane), "the root pane of the window lost the focus before Orca was done with it"
        give_focus(first_button, BUTTON_NAME, journal)
        orca.wait_for_phrase(
            BUTTON_NAME,
            mark=speech_before,
            what="Orca to say the button '%s', which got the focus after the root pane" % BUTTON_NAME,
            journal=journal,
        )
        read_labels = [said for said in orca.since(speech_before) if WINDOW_NOTE.lower() in said.lower()]
        assert not read_labels, "Orca read the label '%s' of the window for the root pane that got the focus: %r" % (
            WINDOW_NOTE, orca.since(speech_before))
    finally:
        give_focus(first_button, BUTTON_NAME, journal)


def _event_since(journal, start, event_type, name):
    for event in journal.events[start:]:
        if event.type.startswith(event_type) and event.name == name:
            return event
    return None


def _focus_text_field_at_its_end(app, journal, orca, field_name):
    """Puts FIELD_TEXT into the text field `field_name`, gives it the focus, puts the caret behind the text and
    waits until Orca is done with the setup. Returns the text field."""
    field = wait_for(
        lambda: find_descendant(app.frame, field_name),
        "setup: the text field '%s' below the frame" % field_name,
        journal=journal,
    )
    if Atspi.Text.get_text(field, 0, -1) != FIELD_TEXT:
        if not Atspi.EditableText.set_text_contents(field, FIELD_TEXT):
            pytest.fail("setup: '%s' refused the text '%s'" % (field_name, FIELD_TEXT))
        wait_for(
            lambda: Atspi.Text.get_text(field, 0, -1) == FIELD_TEXT,
            "setup: the text '%s' in '%s'" % (FIELD_TEXT, field_name),
            journal=journal,
        )
    give_focus(field, field_name, journal)
    if Atspi.Text.get_caret_offset(field) != Atspi.Text.get_character_count(field):
        events_before = len(journal.events)
        press(KEY_END)
        wait_for(
            lambda: _event_since(journal, events_before, CARET_MOVED, field_name),
            "setup: %s from '%s' after the key End" % (CARET_MOVED, field_name),
            journal=journal,
        )
    # Orca says the focus change of the setup late. It must not mix with the speech of the keys.
    orca.wait_until_quiet()
    return field


def _erase_letters_and_listen(app, journal, orca, field_name):
    """Erases ERASED_LETTERS, the last letters of FIELD_TEXT, in the text field `field_name` with BackSpace.
    After each key it waits for the deletion on the bus, then for Orca to say "backspace" and the erased
    letter."""
    _focus_text_field_at_its_end(app, journal, orca, field_name)

    for number, letter in enumerate(ERASED_LETTERS, start=1):
        step = "BackSpace %d in '%s'" % (number, field_name)
        events_before = len(journal.events)
        speech_before = orca.mark()

        press(KEY_BACKSPACE)

        wait_for(
            lambda: _event_since(journal, events_before, TEXT_DELETED, field_name),
            "%s: %s from the text field" % (step, TEXT_DELETED),
            journal=journal,
        )
        orca.wait_for_phrase(
            BACKSPACE_PHRASE,
            mark=speech_before,
            what="%s: Orca to say '%s', the key echo" % (step, BACKSPACE_PHRASE),
            journal=journal,
        )
        # "e" is also a part of "backspace", so the letter must be a phrase of its own.
        orca.wait_for_phrase(
            letter,
            mark=speech_before,
            what="%s: Orca to say '%s', the erased letter" % (step, letter),
            journal=journal,
            exact=True,
        )
        # The phrases of this key must not mix with those of the next one.
        orca.wait_until_quiet()


def test_orca_says_typed_letter_once(app, journal, orca):
    """Checks: when the user types a letter into a text field, Orca says the letter, and says it once.

    Why (ATK, Orca, wrapper): Swing makes three events of a letter key: the press, the typed character and the
    release. ATK has a press and a release only, and the wrapper sent the typed character as a second press of
    the same key: Orca 46 said the letter twice. The wrapper now sends no typed character (IJPL-261906). This
    test also shows that Orca still gets the letter from the press alone. The unit tests check the calls of the
    native layer; only here Orca itself hears the key.
    """
    _focus_text_field_at_its_end(app, journal, orca, PLAIN_TEXT_FIELD_NAME)
    events_before = len(journal.events)
    speech_before = orca.mark()

    press(KEY_X)

    wait_for(
        lambda: _event_since(journal, events_before, TEXT_INSERTED, PLAIN_TEXT_FIELD_NAME),
        "%s from the text field after the key %s" % (TEXT_INSERTED, TYPED_LETTER),
        journal=journal,
    )
    orca.wait_for_phrase(
        TYPED_LETTER,
        mark=speech_before,
        what="Orca to say '%s', the typed letter" % TYPED_LETTER,
        journal=journal,
        exact=True,
    )
    orca.wait_until_quiet()
    said = [phrase for phrase in orca.since(speech_before) if phrase.strip().lower() == TYPED_LETTER]
    assert len(said) == 1, "Orca said the typed letter %d times: %r" % (len(said), orca.since(speech_before))


def test_orca_says_backspace_and_erased_letter_in_text_field(app, journal, orca):
    """Checks: when the user erases letters of a plain `JTextField` with BackSpace, Orca says "backspace" and
    the letter that went away, for each key, also for the first one.

    Why (ATK, Orca, wrapper): Orca 46 presents a deletion only when the last key it knows is BackSpace or
    Delete, and says the deleted character from the text of `object:text-changed:delete`. Swing makes a typed
    character `'\b'` of BackSpace, and the wrapper sent it as a second press with the key value 8. Orca handles
    a key at once and a text change from a queue, so that press was its last key when it came to the deletion:
    Orca said "backspace" and not the letter. The wrapper now sends no typed character (IJPL-261906). The unit
    tests check the calls of the native layer; only here the keys and the deletion meet in Orca.
    """
    _erase_letters_and_listen(app, journal, orca, PLAIN_TEXT_FIELD_NAME)


def test_orca_says_backspace_and_erased_letter_when_application_handles_key(app, journal, orca):
    """Checks: when an application handles BackSpace before Swing does, consumes the key and erases the letter
    itself, Orca still says "backspace" and the letter that went away, also for the first key.

    Why (AWT, Orca, wrapper): an application that handles the shortcuts of its editor in its event queue
    consumes the press. AWT then does not call the AWT listener of the wrapper, so Orca got only the release of
    BackSpace, after the deletion: it gave no key echo and did not say the first erased letter (IJPL-261906).
    Such an application now reports the press with `AtkWrapper.reportKeyEvent` before it changes the text, and
    AtspiTestApp does the same in a KeyEventDispatcher. The unit tests check the calls of the native layer; only
    here Orca itself hears the keys and the deletions in their order on the bus.
    """
    _erase_letters_and_listen(app, journal, orca, EDITOR_TEXT_FIELD_NAME)


def _focus_narrowing_list_on_its_first_row(app, journal, orca):
    """Gives the focus to the list that narrows and selects its first row with the key Right, unless a row is
    selected already. Returns when Orca is done with it."""
    narrowing_list = wait_for(
        lambda: find_descendant(app.frame, NARROWING_LIST_NAME),
        "setup: the list '%s' below the frame" % NARROWING_LIST_NAME,
        journal=journal,
    )
    if has_focus(narrowing_list):
        return
    give_focus(narrowing_list, NARROWING_LIST_NAME, journal)
    events_before = len(journal.events)
    speech_before = orca.mark()
    press(KEY_RIGHT)
    wait_for(
        lambda: _event_since(journal, events_before, ACTIVE_DESCENDANT_CHANGED, NARROWING_LIST_NAME),
        "setup: %s from the list after the key Right" % ACTIVE_DESCENDANT_CHANGED,
        journal=journal,
    )
    # The list has no selection at first, so the key selects the first row. Orca has this row in focus only
    # after it presented it.
    orca.wait_for_phrase(
        NARROWING_LIST_FIRST_ROW,
        mark=speech_before,
        what="setup: Orca to say '%s', the row that the key Right selects" % NARROWING_LIST_FIRST_ROW,
        journal=journal,
    )
    orca.wait_until_quiet()


def _press_and_listen_to_list(journal, orca, key, key_name, item, count_phrase):
    """Presses a key that changes the list that narrows. Waits for the event that presents the list, then for
    Orca to say the selected item and the number of items."""
    events_before = len(journal.events)
    speech_before = orca.mark()

    press(key)

    wait_for(
        lambda: _event_since(journal, events_before, ACTIVE_DESCENDANT_CHANGED, NARROWING_LIST_NAME),
        "%s from the list after the key %s" % (ACTIVE_DESCENDANT_CHANGED, key_name),
        journal=journal,
    )
    orca.wait_for_phrase(
        item,
        mark=speech_before,
        what="key %s: Orca to say '%s', the selected item" % (key_name, item),
        journal=journal,
    )
    orca.wait_for_phrase(
        count_phrase,
        mark=speech_before,
        what="key %s: Orca to say '%s', the number of items that are left" % (key_name, count_phrase),
        journal=journal,
    )
    orca.wait_until_quiet()
    assert not _event_since(journal, events_before, ANNOUNCEMENT, NARROWING_LIST_NAME), (
        "the list sent an announcement after the key %s: Orca must say the list in its own words" % key_name
    )


def _press_and_count_item(journal, orca, key, key_name, item):
    """Presses an arrow key in the list that narrows and returns the phrases of Orca with the new selected item."""
    events_before = len(journal.events)
    speech_before = orca.mark()

    press(key)

    wait_for(
        lambda: _event_since(journal, events_before, ACTIVE_DESCENDANT_CHANGED, NARROWING_LIST_NAME),
        "%s from the list after the key %s" % (ACTIVE_DESCENDANT_CHANGED, key_name),
        journal=journal,
    )
    orca.wait_for_phrase(
        item,
        mark=speech_before,
        what="key %s: Orca to say '%s', the selected item" % (key_name, item),
        journal=journal,
    )
    # Orca handles the change of the selection after the active descendant, so wait for it too.
    orca.wait_until_quiet()
    return [phrase for phrase in orca.since(speech_before) if item in phrase.lower()]


def test_orca_says_item_once_when_arrow_key_moves_selection_of_list(app, journal, orca):
    """Checks: when an arrow key moves the selection of a list in focus, Orca says the new selected item once.

    Why (Swing, Orca, wrapper): a `JList` makes a new object for a row each time it is asked. It reports the
    new row as the active descendant and then a change of the selection. Orca asks for the selected child at
    the second event. Orca 46 took two objects with the same role, name and position for one object. Orca 47
    removed that check (https://gitlab.gnome.org/GNOME/orca/-/issues/521) and compares by identity: Orca 50
    took the new object of the same row for a new focus, stopped its speech and said the item again
    (IJPL-264110). The wrapper now answers with the object that it reported as the active descendant. The
    unit tests check the answer of the wrapper; only here Orca itself decides what it says.

    The test leaves the list as the tests below need it: the list has the focus and its first row is selected.
    """
    _focus_narrowing_list_on_its_first_row(app, journal, orca)

    second = _press_and_count_item(journal, orca, KEY_RIGHT, "Right", NARROWING_LIST_SECOND_ROW)
    first = _press_and_count_item(journal, orca, KEY_LEFT, "Left", NARROWING_LIST_FIRST_ROW)

    assert len(second) == 1, "Orca said the item of the key Right more than once: %r" % second
    assert len(first) == 1, "Orca said the item of the key Left more than once: %r" % first


def test_orca_says_item_and_item_count_when_new_element_comes_into_selected_row(app, journal, orca):
    """Checks: when a list puts another element into its selected row, loses an item and reports the row as the
    active descendant again, Orca says the new element and the number of items that are left, and the wrapper
    sends no announcement.

    Why (Swing, Orca, wrapper): a completion list narrows while the user types, and its selected row
    keeps its index. A child of a `JList` is bound to its index, so the object that Orca has in focus gets the
    name of the new element, and a new object of the row has the same name and the same parent. The Java script
    of Orca 46 takes two such objects for one object and says nothing. The wrapper now sends the focus of the
    list and then reports the list itself as its active descendant: Orca puts its focus on the list and says
    the selected item and the number of items in its own words, as it does when the list gets the focus. The
    unit tests check the events of the wrapper; only here Orca itself decides what it says.
    """
    _focus_narrowing_list_on_its_first_row(app, journal, orca)

    _press_and_listen_to_list(journal, orca, KEY_X, "X", NARROWING_LIST_SECOND_ROW, NARROWING_LIST_COUNT_AFTER_X)


def test_orca_says_item_and_item_count_again_when_list_gets_shorter(app, journal, orca):
    """Checks: when a list in focus loses an item after a key and its selected item stays, Orca says the
    selected item and the number of items that are left, also directly after an earlier presentation of the
    list.

    Why (Swing, Orca, wrapper): a completion list gets shorter with each typed letter. Swing reports
    the change of the model only as `object:visible-data-changed`, which Orca 46 does not present. After the
    presentation of the test above, the focus of Orca is on the list, and a report of the list as its active
    descendant leaves it there and says nothing. The focus event that the wrapper sends first puts the focus of
    Orca on the selected item, so the report presents the list again. The unit tests check the events of the
    wrapper; only here Orca itself decides what it says.

    The test needs the state that the test above leaves: the list has the focus, its first row is selected, and
    Orca presented the list once.
    """
    _focus_narrowing_list_on_its_first_row(app, journal, orca)

    _press_and_listen_to_list(journal, orca, KEY_Z, "Z", NARROWING_LIST_SECOND_ROW, NARROWING_LIST_COUNT_AFTER_Z)


def test_orca_says_item_and_item_count_when_key_leaves_list_as_it_is(app, journal, orca):
    """Checks: when the model of a list in focus reports a change after a key, and the list has the same items
    and the same selected item as before, Orca says the selected item and the number of items again.

    Why (Swing, Orca, wrapper): a completion list makes its content again for each typed letter, also
    when the letter leaves the same items. The user then heard only the echo of the key and did not know that
    the list is still open. The wrapper presents the list after each key that the model answers with a change.
    The unit tests check the events of the wrapper; only here Orca itself decides what it says.

    The test needs the state that the tests above leave: the list has the focus, its first row is selected, and
    two rows are left.
    """
    _focus_narrowing_list_on_its_first_row(app, journal, orca)

    _press_and_listen_to_list(journal, orca, KEY_Q, "Q", NARROWING_LIST_SECOND_ROW, NARROWING_LIST_COUNT_AFTER_Z)


def test_orca_says_text_of_read_only_html_pane_that_gets_focus(app, journal, orca):
    """Checks: when a read-only HTML pane gets the focus with its caret at offset 0, Orca says the text of the
    pane.

    Why (Swing, Orca, wrapper): the text of a Swing HTML pane starts with the line break of its `head` element,
    which is not on the screen, and the caret of a pane that was not edited is before it. Orca speaks the line
    at the caret of a text that gets the focus. The wrapper ended a line at that line break, so the line was
    empty: Orca 50 said the name and the role of the pane, and not its text. The unit tests check the line of
    the wrapper; only here Orca itself decides what it says.
    """
    pane = wait_for(
        lambda: find_descendant(app.frame, HTML_PANE_NAME),
        "setup: the HTML pane '%s' below the frame" % HTML_PANE_NAME,
        journal=journal,
    )
    caret_offset = Atspi.Text.get_caret_offset(pane)
    if caret_offset != 0:
        pytest.fail("setup: the caret of '%s' is at offset %d, not at the start" % (HTML_PANE_NAME, caret_offset))
    # Orca says the keys and the focus changes of the tests before late. They must not mix with the pane.
    orca.wait_until_quiet()

    speech_before = orca.mark()
    give_focus(pane, HTML_PANE_NAME, journal)
    orca.wait_for_phrase(
        HTML_PANE_TEXT,
        mark=speech_before,
        what="Orca to say the text '%s' after the focus moved to the HTML pane '%s'"
        % (HTML_PANE_TEXT, HTML_PANE_NAME),
        journal=journal,
    )


def test_orca_announces_first_dialog_of_new_application(journal, orca):
    """Checks: Orca, which already runs, says the title, the message and the focused button of a dialog that
    is the first window of a new application, when that application created the wrapper itself after AWT
    started.

    Why (Orca, wrapper): this is the first start of an IDE with a screen reader: the IDE has no wrapper in its
    VM options, creates it by its class name and asks the user in a dialog, see `late_wrapper_application`.
    The ticket reports that Orca did not read that dialog (IJPL-262205). The focus comes from another
    application, and the dialog has no window of its own application behind it, so Orca presents the dialog
    without an earlier focus in this application. While the wrapper reported the label of the message as
    focusable, Orca said the title and the button here, but not the message.

    The application takes the focus from the one of the fixture `app`, so this test must stay behind the tests
    that send keys.
    """
    orca.wait_until_quiet()
    speech_before = orca.mark()
    with late_wrapper_application(journal):
        _wait_for_dialog_phrases(orca, speech_before, journal)

