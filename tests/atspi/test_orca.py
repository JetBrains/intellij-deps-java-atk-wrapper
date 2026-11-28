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

"""What Orca says for a real Swing application with the wrapper. A trial, run by `make check-orca`.

The tests of test_atspi.py check what reaches the AT-SPI bus; these check what a screen reader makes of it.
They assert on parts of a phrase, not on whole phrases: the wording differs between the versions of Orca.
"""

import os

import pytest

from conftest import (
    DIALOG_CANCEL_NAME, DIALOG_CHECK_BOX_NAME, DIALOG_ENABLE_NAME, DIALOG_MESSAGE, DIALOG_NAME, FRAME_NAME,
    KEY_DOWN, KEY_ESCAPE, KEY_F10, KEY_LEFT, KEY_RIGHT, KEY_SPACE, KEY_TAB, close_dialog, find_descendant,
    focus_show_dialog_button, has_focus, late_wrapper_application, press, press_for_focus, wait_for,
    window_is_active,
)
from orca_speech import start_orca

FOCUSED = "object:state-changed:focused"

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
