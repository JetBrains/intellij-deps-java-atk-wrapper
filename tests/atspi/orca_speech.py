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

"""Starts Orca for a test and reads what it says. `make check-orca` runs its tests, `make check-atspi` does not.

Orca writes every phrase that it sends to the speech synthesizer into its debug log, as a line with
`SPEECH OUTPUT: '<text>'`, also when no synthesizer works. So the tests need no audio: they read the log.
A phrase with a line break takes more than one line of the log, and the tests get it with that line break.

Orca opens the debug file of `--debug-file` with a block buffer and never flushes it, so a reader sees a phrase
late. Orca also runs `orca-customizations.py` from its data directory once at startup; the file written here
opens the debug file with a line buffer instead.

Written against the sources of Orca 3.36, 49 and 50.
"""

import os
import re
import shutil
import subprocess
import time

import pytest

from conftest import wait_for

ORCA_STARTUP_TIMEOUT_S = 30.0
SPEECH_TIMEOUT_S = 10.0

# What Orca says first, see START_ORCA in messages.py of Orca. It is translated, so Orca runs in the C locale.
ORCA_READY_PHRASE = "Screen reader on."

SPEECH_MARKER = "SPEECH OUTPUT: '"
# The text ends at a quote that is the last character of the line or is followed by the voice: Orca 3.36
# appends the voice directly, Orca 49 after a space. A text with a quote before a space is cut there.
# A text with a line break goes on in the next lines of the log, so the pattern also matches over lines.
_SPEECH_TEXT = re.compile(r"(.*?)'(?:$|[ {<\[])", re.DOTALL)

# Orca 3.36 does not catch an exception of this file, and its startup would fail, so the file catches it.
ORCA_CUSTOMIZATIONS = '''\
# Written by tests/atspi/orca_speech.py: makes Orca log what it says to a line-buffered file.
import os
import traceback

try:
    from orca import debug

    debug.debugLevel = debug.LEVEL_INFO
    debug.debugFile = open(os.environ["JAW_ORCA_DEBUG_FILE"], "a", buffering=1, encoding="utf-8")
except Exception:
    traceback.print_exc()
'''


class Orca:
    """A running Orca and the phrases it has said, in their order."""

    def __init__(self, process, debug_path, log_dir):
        self.process = process
        self.debug_path = debug_path
        self.log_dir = log_dir
        self._offset = 0
        self._phrases = []
        # The start of a phrase with a line break, until the line with its end is read.
        self._unfinished = None

    def _read(self):
        """Reads the complete lines that Orca added to its debug log since the last call."""
        try:
            with open(self.debug_path, "rb") as log:
                log.seek(self._offset)
                data = log.read()
        except FileNotFoundError:
            # Orca has not run orca-customizations.py yet.
            return
        end = data.rfind(b"\n")
        if end < 0:
            return
        self._offset += end + 1
        for line in data[:end].decode("utf-8", errors="replace").split("\n"):
            start = line.find(SPEECH_MARKER)
            if start >= 0:
                if self._unfinished is not None:
                    # The end of the phrase before was not found: keep what there is of it.
                    self._phrases.append(self._unfinished)
                rest = line[start + len(SPEECH_MARKER):]
            elif self._unfinished is not None:
                # Orca indents the lines of a phrase after its first one.
                rest = self._unfinished + "\n" + line.lstrip()
            else:
                continue
            match = _SPEECH_TEXT.match(rest)
            if match:
                self._phrases.append(match.group(1))
                self._unfinished = None
            else:
                self._unfinished = rest

    def phrases(self):
        self._read()
        return list(self._phrases)

    def mark(self):
        """Returns a position in the speech; `since` and `wait_for_phrase` then see only what comes after it."""
        return len(self.phrases())

    def since(self, mark):
        return self.phrases()[mark:]

    def _alive(self):
        if self.process.poll() is not None:
            pytest.fail("Orca exited with code %d, see orca-output.log" % self.process.returncode)

    def wait_for_phrase(self, text, mark=0, what=None, timeout=SPEECH_TIMEOUT_S, journal=None, exact=False):
        """Waits until Orca says a phrase that contains `text`, in any letter case, after `mark`. With `exact`, the
        phrase must be `text` and nothing else, apart from spaces around it: a single letter is a part of many
        phrases."""
        wanted = text.lower()

        def matches(phrase):
            phrase = phrase.lower()
            return phrase.strip() == wanted if exact else wanted in phrase

        def said():
            self._alive()
            return [phrase for phrase in self.since(mark) if matches(phrase)]

        def description():
            return "%s; Orca said since then: %r" % (what or "Orca to say '%s'" % text, self.since(mark))

        return wait_for(said, _Lazy(description), timeout=timeout, journal=journal)

    def wait_until_quiet(self, quiet=1.0, timeout=10.0):
        """Waits until Orca has said nothing for `quiet` seconds, at most `timeout` seconds.

        After its first phrase Orca still starts its event listeners and announces the active window. A key
        pressed before that is missed or is announced together with the startup phrases.
        """
        state = {"count": len(self.phrases()), "since": time.monotonic()}
        deadline = time.monotonic() + timeout

        def quiet_or_late():
            self._alive()
            now = time.monotonic()
            count = len(self.phrases())
            if count != state["count"]:
                state["count"] = count
                state["since"] = now
            return now - state["since"] >= quiet or now >= deadline

        wait_for(quiet_or_late, "Orca to become quiet", timeout=timeout + 5.0)

    def stop(self):
        self.process.terminate()
        try:
            self.process.wait(timeout=10)
        except subprocess.TimeoutExpired:
            self.process.kill()
            self.process.wait()
        with open(os.path.join(self.log_dir, "orca-speech.log"), "w") as log:
            log.write("\n".join(self.phrases()) + "\n")


class _Lazy:
    """Builds the text of a failure message only when the message is printed."""

    def __init__(self, text):
        self._text = text

    def __str__(self):
        return self._text()


def _write_version(executable, log_dir):
    """Records the version of Orca: what it says, and what this module can rely on, depends on it."""
    try:
        version = subprocess.run(
            [executable, "--version"], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=20
        ).stdout.decode("utf-8", errors="replace")
    except (OSError, subprocess.TimeoutExpired) as error:
        version = "orca --version failed: %s\n" % error
    with open(os.path.join(log_dir, "orca-version.log"), "w") as log:
        log.write(version)


def installed_orca_version():
    """Returns the major and the minor version of the installed Orca as a tuple of ints, or None when `orca
    --version` does not give one. For a test that is right only for some versions of Orca.

    Orca 46 prints only the version, `46.1`. Orca 49 prints `Orca version 49.x, AT-SPI2 version: 2.y.z`
    (`print_session_details` in `debugging_tools_manager.py`). Only stdout is read: run.sh sets
    `G_MESSAGES_DEBUG=all`, and the debug messages of GLib on stderr have times such as `19:57:30.325`.
    """
    executable = shutil.which("orca")
    if executable is None:
        return None
    try:
        output = subprocess.run(
            [executable, "--version"], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=20
        ).stdout.decode("utf-8", errors="replace")
    except (OSError, subprocess.TimeoutExpired):
        return None
    match = re.search(r"^(?:Orca version )?(\d+)\.(\d+)", output, re.MULTILINE)
    if match is None:
        return None
    return int(match.group(1)), int(match.group(2))


def start_orca(log_dir):
    """Starts Orca with settings of its own in `log_dir` and waits until it says its first phrase."""
    executable = shutil.which("orca")
    if executable is None:
        pytest.fail("orca not found: these tests need the package `orca`")
    _write_version(executable, log_dir)

    # Orca keeps its settings in $XDG_DATA_HOME/orca. A new directory gives the default settings, with speech
    # on, and keeps the settings of the user out of the test.
    data_home = os.path.join(log_dir, "orca-data")
    settings_dir = os.path.join(data_home, "orca")
    os.makedirs(settings_dir)
    with open(os.path.join(settings_dir, "orca-customizations.py"), "w") as customizations:
        customizations.write(ORCA_CUSTOMIZATIONS)

    debug_path = os.path.join(log_dir, "orca-debug.log")
    environment = dict(os.environ)
    environment.update(
        XDG_DATA_HOME=data_home,
        JAW_ORCA_DEBUG_FILE=debug_path,
        # Orca 46 gets the keys from `Atspi.Device`. In an X11 session libatspi (at-spi2-core 2.52) makes a device
        # that reads them from the X server, and the key events of the wrapper do not matter. With
        # ATSPI_USE_LEGACY_DEVICE it makes the legacy device, which gets the keys from the toolkit, as in a Wayland
        # session without a keyboard monitor of the compositor. The key events of the wrapper are then the only
        # keys that Orca knows, so the tests see a key that the wrapper did not send or sent twice. Orca 3.36 has
        # no `Atspi.Device` and always gets the keys from the toolkit.
        ATSPI_USE_LEGACY_DEVICE="1",
        # The phrases must be the English ones.
        LANG="C.UTF-8",
        LC_ALL="C.UTF-8",
    )
    environment.pop("LANGUAGE", None)

    with open(os.path.join(log_dir, "orca-output.log"), "wb") as output:
        process = subprocess.Popen(
            [executable], stdout=output, stderr=subprocess.STDOUT, cwd=log_dir, env=environment
        )
    orca = Orca(process, debug_path, log_dir)
    try:
        orca.wait_for_phrase(
            ORCA_READY_PHRASE,
            what="Orca to start and say '%s'; orca-output.log and orca-debug.log say why it did not"
            % ORCA_READY_PHRASE,
            timeout=ORCA_STARTUP_TIMEOUT_S,
        )
        orca.wait_until_quiet()
    except BaseException:
        orca.stop()
        raise
    return orca
