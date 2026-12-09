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

"""What a real Swing application with the wrapper sends to the AT-SPI bus.

These tests cover only what the unit tests cannot reach: the start of the wrapper in an application, the AWT
window and focus events, the calls between the GLib thread and the EDT, and the delivery over D-Bus. A behavior
that a unit test in wrapper/test/ or jni/tests/ can check belongs there.

The text tests are here because a text offset crosses every layer: Swing counts in the `char`s of a Java
`String`, ATK in characters, and the AT-SPI bridge reads the text of an event back from the object. Only on the
bus are the answer to a request and the event of the same change seen together, as a screen reader sees them.
"""

import subprocess

import gi

gi.require_version("Atspi", "2.0")
from gi.repository import Atspi, GLib  # noqa: E402

import pytest  # noqa: E402

from conftest import (  # noqa: E402
    DIALOG_CANCEL_NAME, DIALOG_ENABLE_NAME, DIALOG_MESSAGE, DIALOG_NAME, DIALOG_ONLY, FRAME_NAME, KEY_BACKSPACE,
    KEY_END, KEY_ESCAPE, KEY_F10, KEY_HOME, KEY_LEFT, KEY_SPACE, KEY_TAB, KEY_X, SANITIZER_MESSAGES,
    STARTUP_TIMEOUT_S, close_dialog, find_descendant, find_window, focus_show_dialog_button, give_focus, has_focus,
    late_wrapper_application, press, press_for_focus, start_application, wait_for, window_is_active,
)

# The button of AtspiTestApp. It is the first component of the window, so it has the focus when the window opens.
BUTTON_NAME = "First"

# The text field of AtspiTestApp, see UNICODE_TEXT_FIELD_NAME and UNICODE_TEXT there: "A", an emoji outside the
# BMP and "B". The emoji is one character for ATK and two `char`s for Swing, so behind it the two count
# differently: the caret between the emoji and "B" is at the Swing index 3 and at the ATK offset 2.
TEXT_FIELD_NAME = "Unicode text"
EMOJI = "\U0001F600"
TEXT = "A" + EMOJI + "B"

# The text fields of AtspiTestApp with a text of their own, see EMOJI_WORDS_TEXT and EMOJI_EDIT_TEXT there. In
# WORDS_TEXT the emoji is the character 3 and "there" starts at the character 5; for Swing it starts at the index 6.
WORDS_FIELD_NAME = "Emoji words"
WORDS_TEXT = "Hi " + EMOJI + " there"
EDIT_FIELD_NAME = "Emoji edit"
EDIT_TEXT = "AB"

# The button of AtspiTestApp with an emoji in its name and its description, see EMOJI_BUTTON there.
FOLDER_EMOJI = "\U0001F4C2"
EMOJI_BUTTON_NAME = "Open " + FOLDER_EMOJI
EMOJI_BUTTON_DESCRIPTION = "Opens a folder " + FOLDER_EMOJI

ACTIVE = "object:state-changed:active"
FOCUSED = "object:state-changed:focused"
CARET_MOVED = "object:text-caret-moved"
TEXT_INSERTED = "object:text-changed:insert"
TEXT_DELETED = "object:text-changed:delete"
CHILD_ADDED = "object:children-changed:add"
ANNOUNCEMENT = "object:announcement"

# The button of AtspiTestApp that makes the application call `AtkWrapper.announce` twice, see ANNOUNCE_BUTTON and
# the constants below it there: first with the assertive message, which has the emoji, then with the polite one.
# The application then prints ANNOUNCE_RESULT_MESSAGE with the results of the two calls behind it.
ANNOUNCE_BUTTON_NAME = "Announce"
ASSERTIVE_ANNOUNCEMENT = "Branch restored " + EMOJI
POLITE_ANNOUNCEMENT = "Indexing finished"
ANNOUNCE_RESULT_MESSAGE = "AtspiTestApp: announce returned "

# The politeness of an announcement, which is the first detail of its event: the values of `AtkLive`.
LIVE_POLITE = 1
LIVE_ASSERTIVE = 2

# AtspiTestApp with this argument opens a dialog, closes it and exits, see EXIT_AFTER_DIALOG,
# EXIT_TEST_DIALOG_TITLE and DIALOG_RELEASED_MESSAGE there.
EXIT_AFTER_DIALOG = "exit-after-dialog"
EXIT_TEST_DIALOG_NAME = "Exit test dialog"
DIALOG_RELEASED_MESSAGE = "AtspiTestApp: the garbage collector released the dialog"


def test_application_is_on_the_bus(app):
    """Checks: the application is on the AT-SPI desktop with the toolkit name of the wrapper, and its window is
    a child of the application with the role `frame` and the window title as its name.

    Why (wrapper): no lower-level test starts the wrapper the way an application does: the unit tests run
    without the native library, and the native tests never load the ATK bridge. The window reaches the
    application only through the AWT event WINDOW_OPENED, which no headless test produces.
    """
    assert app.application.get_toolkit_name() == "J2SE-access-bridge"
    assert app.frame.get_role() == Atspi.Role.FRAME
    assert app.frame.get_name() == FRAME_NAME


def test_active_window_is_reported_after_the_focus(app, journal):
    """Checks: when a new window becomes active, the bus delivers `object:state-changed:active` with the value 1
    and the frame as its source, after the focus events of the component of the window that has the focus.

    Why (Swing, wrapper, Orca): AWT fires no accessible event when a window becomes active, and a Swing window
    has the state `active` only while one of its components has the focus
    (`Window.AccessibleAWTWindow.getAccessibleStateSet`). The wrapper therefore sends the state change at the
    first focus event in the active window. It sends it behind that focus event (IJPL-262205): Orca 46.1 makes
    a script active for the state change only when the source is a frame (`_isActivatableEvent` in
    `event_manager.py`), so after another application took its active script away, the focus of the component
    must make the script active, see
    `test_orca_announces_dialog_that_follows_dialog_of_application_without_window` in test_orca.py. The focus
    reaches the bus twice, from the wrapper and from the state `focused` of Swing, and Orca drops the first of
    two equal events in its queue, so the state change comes behind both. Only a real window manager activates
    a window.
    """
    activation = wait_for(
        lambda: journal.find(ACTIVE, role=Atspi.Role.FRAME, name=FRAME_NAME, detail1=1),
        "%s with the value 1 from the frame" % ACTIVE,
        journal=journal,
    )
    focus_events = [
        index for index, event in enumerate(journal.events)
        if event.type == FOCUSED and event.name == BUTTON_NAME and event.detail1 == 1
    ]
    assert focus_events, "no %s from the button '%s':\n%s" % (FOCUSED, BUTTON_NAME, journal.dump())
    assert journal.events.index(activation) > focus_events[0], (
        "%s came before the focus event of the button '%s':\n%s" % (ACTIVE, BUTTON_NAME, journal.dump())
    )
    later_focus = [index for index in focus_events if index > journal.events.index(activation)]
    assert not later_focus, (
        "a focus event of the button '%s' came after %s, and Orca drops the earlier one:\n%s"
        % (BUTTON_NAME, ACTIVE, journal.dump())
    )


def test_window_activation_event_is_not_sent(app, journal):
    """Checks: the application sends no `window:activate` for its window that became active and has the focus.

    Why (ATK, Orca): the X11 device of libatspi (`atspi/atspi-device-x11.c`, at-spi2-core 2.60.4) moves its key
    grabs at each `window:activate` and `window:deactivate`, and it has no X error handler for the window that
    it leaves. AWT destroys the X window of a closed dialog before it dispatches the deactivation, and Orca
    50.3 then ended with the X error `BadWindow` (IJPL-261986). The state change of
    `test_active_window_is_reported_after_the_focus` takes the place of the event.

    May change when: libatspi handles that X error. The windows of the wrapper can then implement `AtkWindow`
    and send the `window:` events, and this test goes away.
    """
    # The activation is complete: the window has the state `active`, and its button sent the focus event.
    wait_for(
        lambda: window_is_active(app.frame),
        "the state `active` of the window '%s'" % FRAME_NAME,
        journal=journal,
    )
    wait_for(
        lambda: journal.find(FOCUSED, name=BUTTON_NAME, detail1=1),
        "%s from the button '%s'" % (FOCUSED, BUTTON_NAME),
        journal=journal,
    )
    activation = journal.find("window:activate", role=Atspi.Role.FRAME, name=FRAME_NAME)
    assert activation is None, "the frame sent window:activate:\n%s" % journal.dump()


def test_key_reaches_the_application(app, journal):
    """Checks: F10, pressed through the X server as a user presses it, moves the focus to the menu `File`.

    Why (wrapper, test setup): the AWT key listener of AtkWrapper passes every key to the native layer, which
    reads the fields of AtkKeyEvent on the GLib thread for the key snoopers of ATK; a read of the long field
    `timestamp` with GetIntField was a fatal error of -Xcheck:jni, and the application ended at its first key.
    The keys reach the application only in the X11 session that run.sh sets up, also from a Wayland desktop.
    """
    # The keys go to the active window.
    wait_for(
        lambda: window_is_active(app.frame),
        "the state `active` of the window '%s'" % FRAME_NAME,
        journal=journal,
    )
    button = wait_for(
        lambda: find_descendant(app.frame, BUTTON_NAME),
        "the button '%s' below the frame" % BUTTON_NAME,
        journal=journal,
    )
    events_before = len(journal.events)
    press(KEY_F10)
    try:
        wait_for(
            lambda: any(
                event.type.startswith("object:state-changed:focused") and event.name == "File" and event.detail1 == 1
                for event in journal.events[events_before:]
            ),
            "object:state-changed:focused from 'File' after F10",
            journal=journal,
        )
    finally:
        # Close the menu, so that the application is left without an open popup.
        press(KEY_ESCAPE)
        press(KEY_ESCAPE)
    # Swing gives the focus back to the button when the menu closes (`BasicPopupMenuUI.MenuKeyboardHelper`).
    # The next test moves the focus, and it must not do so before that.
    wait_for(
        lambda: has_focus(button),
        "the focus back on the button '%s' after the menu closed" % BUTTON_NAME,
        journal=journal,
    )


def test_name_and_description_with_emoji_reach_the_client(app, journal):
    """Checks: a button whose name and description end with an emoji outside the BMP is on the bus with that
    name and that description, and the application still runs after the client read them.

    Why (wrapper, ATK): the AT-SPI bridge sends the name and the description of an object over D-Bus, and
    libdbus aborts the process on a string that is not valid UTF-8 (IJPL-262655). The native layer converted
    them with `GetStringUTFChars`, which returns modified UTF-8, where the emoji is two surrogates of three bytes
    each, and the application aborted as soon as a client read the name. The native tests see the strings that ATK gets, but not D-Bus.
    """
    button = wait_for(
        lambda: find_descendant(app.frame, EMOJI_BUTTON_NAME),
        "the button '%s' below the frame" % EMOJI_BUTTON_NAME,
        journal=journal,
    )
    assert button.get_role() == Atspi.Role.PUSH_BUTTON
    assert button.get_description() == EMOJI_BUTTON_DESCRIPTION
    assert app.process.poll() is None, "the application exited after the client read the name and the description"


@pytest.fixture(scope="module")
def text_field(app, journal):
    """The text field of AtspiTestApp with the keyboard focus, so that the keys of a test go to it."""
    wait_for(
        lambda: window_is_active(app.frame),
        "the state `active` of the window '%s'" % FRAME_NAME,
        journal=journal,
    )
    field = wait_for(
        lambda: find_descendant(app.frame, TEXT_FIELD_NAME),
        "the text field '%s' below the frame" % TEXT_FIELD_NAME,
        journal=journal,
    )
    _give_focus_to_text_field(field, journal)
    return field


def _give_focus_to_text_field(field, journal):
    """Moves the keyboard focus to the text field and waits for its focus event."""
    events_before = len(journal.events)
    if not Atspi.Component.grab_focus(field):
        pytest.fail("the text field '%s' refused the focus" % TEXT_FIELD_NAME)
    wait_for(
        lambda: journal.find(FOCUSED, name=TEXT_FIELD_NAME, detail1=1, start=events_before),
        "%s from the text field '%s'" % (FOCUSED, TEXT_FIELD_NAME),
        journal=journal,
    )


def _text(field):
    return Atspi.Text.get_text(field, 0, Atspi.Text.get_character_count(field))


def _press(journal, key, key_name, *event_types):
    """Presses a key and waits for the events of the text field that the key must cause, in their order.

    Returns the events. The last one must be the last event that the key causes: the next key then finds no
    late event of this one, which it would take for its own.
    """
    position = len(journal.events)
    press(key)
    found = []
    for event_type in event_types:
        def next_event():
            for index in range(position, len(journal.events)):
                event = journal.events[index]
                if event.type == event_type and event.name == TEXT_FIELD_NAME:
                    return index, event
            return None

        index, event = wait_for(
            next_event,
            "%s from the text field after the key %s" % (event_type, key_name),
            journal=journal,
        )
        position = index + 1
        found.append(event)
    return found


def _move_caret_to_start(field, journal):
    """Puts the caret before the first character, which also removes a selection."""
    if Atspi.Text.get_caret_offset(field) != 0:
        _press(journal, KEY_HOME, "Home", CARET_MOVED)


def _move_caret_behind_emoji(field, journal):
    """Puts the caret between the emoji and "B": End, then Left over "B", a character of one `char`.

    The caret never steps over the emoji here: how many `char`s an arrow key moves it over a surrogate pair is
    up to the view that Swing chooses for the text.
    """
    _move_caret_to_start(field, journal)
    _press(journal, KEY_END, "End", CARET_MOVED)
    _press(journal, KEY_LEFT, "Left", CARET_MOVED)
    assert Atspi.Text.get_caret_offset(field) == 2, "the setup did not put the caret behind the emoji"


def _type_and_erase(journal):
    """Types "x" and erases it, so that the next change of the text is not the first one of the text field.

    The native layer takes the length of a change from the character count that it stored at the previous
    change (`Previous_Count` in AtkWrapper.c), and before the first change it has stored none. The length of
    the first change is therefore not what these tests are about.
    """
    _press(journal, KEY_X, "x", TEXT_INSERTED, CARET_MOVED)
    _press(journal, KEY_BACKSPACE, "BackSpace", TEXT_DELETED, CARET_MOVED)


def test_text_with_emoji_is_read_in_characters(text_field):
    """Checks: a text with a character outside the BMP has one character per code point: the text "A", emoji,
    "B" has three characters, the emoji is the character 1 and "B" is the character 2.

    Why (Swing, ATK, wrapper): Swing counts a text in the `char`s of a Java `String`, where the emoji takes two,
    and ATK counts in characters of the UTF-8 text it returns. `AtkText` converts between the two. No unit test
    checks the offsets, and a screen reader that gets "B" at the offset 3 reads past the end of the text.
    """
    assert Atspi.Text.get_character_count(text_field) == 3
    assert _text(text_field) == TEXT
    assert Atspi.Text.get_text(text_field, 1, 2) == EMOJI
    assert Atspi.Text.get_text(text_field, 2, 3) == "B"
    assert Atspi.Text.get_character_at_offset(text_field, 1) == ord(EMOJI)


@pytest.fixture(scope="module")
def words_field(app, journal):
    """The text field of AtspiTestApp with WORDS_TEXT, which no test changes."""
    return wait_for(
        lambda: find_descendant(app.frame, WORDS_FIELD_NAME),
        "the text field '%s' below the frame" % WORDS_FIELD_NAME,
        journal=journal,
    )


def test_string_at_offset_counts_the_emoji_as_one_character(words_field):
    """Checks: `get_string_at_offset` with the granularity `char` gives the emoji as the character 3, from 3 to
    4, and the space behind it as the character 4; with the granularity `word` the word "there" behind the emoji
    goes from 5 to 10, the end of the text.

    Why (Swing, wrapper): a client that reads by characters or words moves by the offsets of the answer.
    `AtkText` finds the boundaries in the `char`s of the Java text, with
    `BreakIterator` for words, and converts the offset of the request and both offsets of the answer. A wrong
    conversion gives half a surrogate pair, or a word one character too far, behind every emoji.
    """
    emoji = Atspi.Text.get_string_at_offset(words_field, 3, Atspi.TextGranularity.CHAR)
    assert (emoji.content, emoji.start_offset, emoji.end_offset) == (EMOJI, 3, 4)
    space = Atspi.Text.get_string_at_offset(words_field, 4, Atspi.TextGranularity.CHAR)
    assert (space.content, space.start_offset, space.end_offset) == (" ", 4, 5)
    word = Atspi.Text.get_string_at_offset(words_field, 6, Atspi.TextGranularity.WORD)
    assert (word.content, word.start_offset, word.end_offset) == ("there", 5, 10)


def test_text_up_to_the_end_starts_at_the_emoji(words_field):
    """Checks: `get_text` from the character 3 with the end offset -1 gives the text from the emoji to the end.

    Why (ATK, wrapper): -1 as the end offset means the end of the text, which `AtkText` takes from the Java text
    in `char`s, while the start offset counts characters. Both must meet at the same place of the text.
    """
    assert Atspi.Text.get_text(words_field, 3, -1) == EMOJI + " there"


def test_selection_around_the_emoji_is_reported_in_characters(words_field):
    """Checks: a selection that a client adds over the emoji, from 3 to 4, is reported with the same offsets and
    the emoji as its text; a selection set from 3 to 6 is reported from 3 to 6; after the client removes it, the
    field has no selection.

    Why (Swing, wrapper): Swing selects in `char`s, so `AtkText` converts the offsets of `add_selection` and
    `set_selection` and the offsets that `get_selection` reads back. A selection that ends inside the surrogate
    pair, or a reported end one character too far, would make a client read the wrong selected text.
    """
    try:
        assert Atspi.Text.add_selection(words_field, 3, 4)
        wait_for(lambda: Atspi.Text.get_n_selections(words_field) == 1, "the selection of the emoji")
        selection = Atspi.Text.get_selection(words_field, 0)
        assert (selection.start_offset, selection.end_offset) == (3, 4)
        assert Atspi.Text.get_text(words_field, selection.start_offset, selection.end_offset) == EMOJI

        assert Atspi.Text.set_selection(words_field, 0, 3, 6)
        wait_for(
            lambda: Atspi.Text.get_selection(words_field, 0).end_offset == 6,
            "the selection from 3 to 6",
        )
        assert Atspi.Text.get_selection(words_field, 0).start_offset == 3
    finally:
        Atspi.Text.remove_selection(words_field, 0)
    wait_for(lambda: Atspi.Text.get_n_selections(words_field) == 0, "no selection after remove_selection")


def test_caret_set_behind_the_emoji_stays_there(words_field):
    """Checks: after a client sets the caret to the character 4, behind the emoji, `get_caret_offset` gives 4.

    Why (Swing, wrapper): the caret of Swing is at the index 5 there. `AtkText` converts the offset in both
    directions; a caret inside the surrogate pair, or reported one character too far, sends a screen reader to
    the wrong character.
    """
    assert Atspi.Text.set_caret_offset(words_field, 4)
    wait_for(lambda: Atspi.Text.get_caret_offset(words_field) == 4, "the caret at the offset 4")


def test_emoji_has_extents_and_is_found_at_its_point(words_field):
    """Checks: the emoji, the character 3, has extents with a width and a height between the extents of the
    spaces around it, and a point in its left quarter gives the offset 3.

    Why (Swing, wrapper): a screen reader shows the character under the caret and finds the character under
    the mouse with these calls. `AtkText` asks Swing for the bounds at the first `char` of the surrogate pair and
    converts the index of a point back to a character offset. Swing gives the index of the nearest boundary, so
    the test takes a point closer to the start of the emoji than to its end.
    """
    emoji = Atspi.Text.get_character_extents(words_field, 3, Atspi.CoordType.SCREEN)
    before = Atspi.Text.get_character_extents(words_field, 2, Atspi.CoordType.SCREEN)
    after = Atspi.Text.get_character_extents(words_field, 4, Atspi.CoordType.SCREEN)
    assert emoji.width > 0 and emoji.height > 0, "the extents of the emoji: %r" % ((emoji.x, emoji.width),)
    assert before.x < emoji.x < after.x, "the x of the characters 2, 3 and 4: %r" % ((before.x, emoji.x, after.x),)

    offset = Atspi.Text.get_offset_at_point(
        words_field, emoji.x + emoji.width // 4, emoji.y + emoji.height // 2, Atspi.CoordType.SCREEN
    )
    assert offset == 3


def test_erasing_emoji_removes_one_character(text_field, journal):
    """Checks: BackSpace behind the emoji removes the whole emoji and delivers `object:text-changed:delete`
    with the offset 1, the length 1 and the emoji as its text; the text is then "AB" with two characters and the
    caret at the offset 1.

    Why (Swing, wrapper, ATK, Orca): Swing removes both `char`s of a surrogate pair at once
    (`DefaultEditorKit.DeletePrevCharAction`), so the document shrinks by two. For ATK one character went away.
    The wrapper sends the removed text with the event, because Orca speaks a deleted character only from that
    text (IJPL-261906), and the native layer must give it to ATK as UTF-8. JNI returns a string as modified
    UTF-8, where the emoji is two surrogates of three bytes each. With such a string the event of the emoji
    came with an empty text, and the AT-SPI bridge of at-spi2-core 2.60.4 logged `Received bad UTF-8 string
    when emitting event`. The unit tests see the removed text only as a Java string, before this conversion.

    This test changes the text of the field for good, so it must stay the last of the text tests.
    """
    _move_caret_behind_emoji(text_field, journal)
    _type_and_erase(journal)

    deleted, _ = _press(journal, KEY_BACKSPACE, "BackSpace", TEXT_DELETED, CARET_MOVED)

    assert _text(text_field) == "AB"
    assert Atspi.Text.get_character_count(text_field) == 2
    assert (deleted.detail1, deleted.detail2) == (1, 1), TEXT_DELETED
    assert deleted.event.any_data == EMOJI, "the text of %s" % TEXT_DELETED
    assert Atspi.Text.get_caret_offset(text_field) == 1


def test_emoji_inserted_and_deleted_by_a_client(app, journal):
    """Checks: an emoji that a client inserts with `EditableText.insert_text` at the character 1 of "AB" makes
    the text "A", emoji, "B", and delivers `object:text-changed:insert` with the offset 1, the length 1 and the
    emoji as its text; `delete_text` from 1 to 2 then restores "AB" and delivers `object:text-changed:delete`
    with the same offset, length and text.

    Why (wrapper, ATK): the text comes over D-Bus as UTF-8, and the native layer gives it to Java as a string
    of two `char`s; `AtkEditableText` converts the character offsets to the Swing indices. The events of the
    change go through the snapshot of the focused field, which counts the change in characters again.

    Why (test setup): the field has the focus first, because the wrapper sends a change with its text only for
    the field it keeps a snapshot of, the one that got the focus last.
    """
    field = wait_for(
        lambda: find_descendant(app.frame, EDIT_FIELD_NAME),
        "the text field '%s' below the frame" % EDIT_FIELD_NAME,
        journal=journal,
    )
    events_before = len(journal.events)
    if not Atspi.Component.grab_focus(field):
        pytest.fail("the text field '%s' refused the focus" % EDIT_FIELD_NAME)
    wait_for(
        lambda: journal.find(FOCUSED, name=EDIT_FIELD_NAME, detail1=1, start=events_before),
        "%s from the text field '%s'" % (FOCUSED, EDIT_FIELD_NAME),
        journal=journal,
    )
    assert _text(field) == EDIT_TEXT, "setup: the text of the field '%s'" % EDIT_FIELD_NAME

    events_before = len(journal.events)
    assert Atspi.EditableText.insert_text(field, 1, EMOJI, len(EMOJI.encode("utf-8")))
    inserted = wait_for(
        lambda: journal.find(TEXT_INSERTED, name=EDIT_FIELD_NAME, start=events_before),
        "%s from the text field '%s'" % (TEXT_INSERTED, EDIT_FIELD_NAME),
        journal=journal,
    )
    assert _text(field) == "A" + EMOJI + "B"
    assert (inserted.detail1, inserted.detail2) == (1, 1), TEXT_INSERTED
    assert inserted.event.any_data == EMOJI, "the text of %s" % TEXT_INSERTED

    events_before = len(journal.events)
    assert Atspi.EditableText.delete_text(field, 1, 2)
    deleted = wait_for(
        lambda: journal.find(TEXT_DELETED, name=EDIT_FIELD_NAME, start=events_before),
        "%s from the text field '%s'" % (TEXT_DELETED, EDIT_FIELD_NAME),
        journal=journal,
    )
    assert _text(field) == EDIT_TEXT
    assert (deleted.detail1, deleted.detail2) == (1, 1), TEXT_DELETED
    assert deleted.event.any_data == EMOJI, "the text of %s" % TEXT_DELETED


def _ancestors(accessible):
    """Returns the ancestors of an accessible, from its parent up to the desktop."""
    ancestors = []
    parent = accessible.get_parent()
    while parent is not None:
        ancestors.append(parent)
        parent = parent.get_parent()
    return ancestors


def _assert_dialog_is_presentable(application, dialog, focused_button):
    """Fails unless a client that walks up from the focused button of the dialog passes the dialog and reaches
    the application, and the message of the dialog is a showing label below it."""
    assert dialog.get_role() == Atspi.Role.DIALOG
    assert dialog.get_parent() == application, "the dialog is not a child of its application"
    ancestors = _ancestors(focused_button)
    assert dialog in ancestors, "the dialog is not an ancestor of its focused button"
    assert application in ancestors, "the application is not an ancestor of the focused button"

    message = find_descendant(dialog, DIALOG_MESSAGE)
    assert message is not None, "the message '%s' is not below the dialog" % DIALOG_MESSAGE
    assert message.get_role() == Atspi.Role.LABEL
    assert message.get_state_set().contains(Atspi.StateType.SHOWING)


def test_dialog_and_its_focused_button_are_on_the_bus(app, journal):
    """Checks: when a dialog opens from a window, its default button reports the focus, the dialog is a child
    of the application with the role `dialog` and an ancestor of that button, and the message of the dialog is
    a showing label below it.

    Why (Orca, wrapper): when the focus moves into a dialog, Orca 50 walks from the focused object up to the
    application, says the dialog that it passes and adds the showing labels below it as the text of the dialog
    (`SpeechGenerator._generate_ancestors`, `Utilities.unrelated_labels`). So what Orca says about a new dialog
    (IJPL-262205) depends on this part of the tree. The dialog reaches the application only through the AWT
    event WINDOW_OPENED and the button through a real focus event, which no headless test produces. The unit
    tests check that the label is not focusable; what Orca says is in test_orca.py.
    """
    focus_show_dialog_button(app, journal)
    try:
        focused = press_for_focus(KEY_SPACE, "Space", DIALOG_ENABLE_NAME, journal)
        application, dialog = wait_for(
            lambda: find_window(DIALOG_NAME, app.process.pid),
            "the dialog '%s' below the application" % DIALOG_NAME,
            journal=journal,
        )

        assert application == app.application
        _assert_dialog_is_presentable(application, dialog, focused.source)
    finally:
        close_dialog(app, journal)


def test_label_with_the_focus_is_focusable(app, journal):
    """Checks: a label in the Tab order has neither the state `focused` nor `focusable` before it gets the
    focus; when the Tab key gives it the focus, it reports the focus and has both states.

    Why (Swing, wrapper): the wrapper leaves out `focusable` for a label without the focus, so that Orca reads
    the message of a dialog (IJPL-262205), and keeps it for a label with the focus: focused but not focusable
    is not a consistent state for an assistive technology. An application can put a text into the Tab order
    for the user of a screen reader. The unit test of this rule adds the state `focused` to a copy of the state
    set, because a headless test has no focus; only here a label really gets it.
    """
    focus_show_dialog_button(app, journal)
    try:
        press_for_focus(KEY_SPACE, "Space", DIALOG_ENABLE_NAME, journal)
        _, dialog = wait_for(
            lambda: find_window(DIALOG_NAME, app.process.pid),
            "the dialog '%s' below the application" % DIALOG_NAME,
            journal=journal,
        )
        message = find_descendant(dialog, DIALOG_MESSAGE)
        assert message is not None, "setup: the message '%s' is not below the dialog" % DIALOG_MESSAGE
        message.clear_cache()
        states_before = message.get_state_set()
        assert not states_before.contains(Atspi.StateType.FOCUSED)
        assert not states_before.contains(Atspi.StateType.FOCUSABLE)

        press_for_focus(KEY_TAB, "Tab", DIALOG_CANCEL_NAME, journal)
        focused = press_for_focus(KEY_TAB, "Tab", DIALOG_MESSAGE, journal)

        assert focused.source == message, "the focus event came from another object with the name of the message"
        message.clear_cache()
        states = message.get_state_set()
        assert states.contains(Atspi.StateType.FOCUSED)
        assert states.contains(Atspi.StateType.FOCUSABLE)
    finally:
        close_dialog(app, journal)


def _announce_results(app, lines_before):
    """Returns the results of the two calls of `AtkWrapper.announce` as two booleans, from the last result line
    that the application printed behind its first `lines_before` result lines, or None while it printed none."""
    lines = app.output_lines_with((ANNOUNCE_RESULT_MESSAGE,))[lines_before:]
    if not lines:
        return None
    return [result == "true" for result in lines[-1].split(ANNOUNCE_RESULT_MESSAGE, 1)[1].split()]


def _announcements(journal, source, start):
    """Returns the `object:announcement` events that `source` sent after `start`, in the order of arrival."""
    return [
        event for event in journal.events[start:] if event.type.startswith(ANNOUNCEMENT) and event.source == source
    ]


def test_announcements_of_the_application_are_on_the_bus(app, journal):
    """Checks: when the application calls `AtkWrapper.announce` for a component, the calls return true and the
    bus delivers one `object:announcement` from that component for each call, in the order of the calls, with
    the message as its text, also for a message with a character outside the BMP. With at-spi2-core 2.50 or
    later the first detail of the event is the politeness: assertive for the first message, polite for the
    second.

    Why (wrapper, ATK, Orca): with this call an application makes a screen reader say a text that is not the
    text of the focused component, such as the result of an action (IJPL-261918). The native layer looks up
    the ATK signal at run time, `notification` since ATK 2.50 and `announcement` since 2.46, converts the
    message to UTF-8 and emits the signal on the GLib thread; the AT-SPI bridge sends it as this event. Orca
    50.3 presents the text of the event (`_on_announcement` in `scripts/default.py`) and takes its priority
    from the first detail (`_get_priority` in `event_manager.py`). The unit tests replace the native layer, and
    the native tests have no GLib main loop and no bridge, so the native part of the call runs only here.

    Why (test setup): ATK before 2.46 has neither signal. `AtkWrapper.announce` then returns false, the wrapper
    sent nothing, and the test is skipped. Only the signal `notification` carries a politeness, so the test
    checks it where ATK is 2.50 or later. ATK comes with at-spi2-core, as libatspi does, and
    `Atspi.get_version` exists since that version.
    """
    wait_for(
        lambda: window_is_active(app.frame),
        "setup: the state `active` of the window '%s'" % FRAME_NAME,
        journal=journal,
    )
    button = wait_for(
        lambda: find_descendant(app.frame, ANNOUNCE_BUTTON_NAME),
        "setup: the button '%s' below the frame" % ANNOUNCE_BUTTON_NAME,
        journal=journal,
    )
    first_button = wait_for(
        lambda: find_descendant(app.frame, BUTTON_NAME),
        "setup: the button '%s' below the frame" % BUTTON_NAME,
        journal=journal,
    )
    give_focus(button, ANNOUNCE_BUTTON_NAME, journal)
    lines_before = len(app.output_lines_with((ANNOUNCE_RESULT_MESSAGE,)))
    events_before = len(journal.events)
    try:
        press(KEY_SPACE)
        results = wait_for(
            lambda: _announce_results(app, lines_before),
            "the line '%s...' of the application after the key Space on the button '%s'; if the application "
            "could not call `AtkWrapper.announce`, app-output.log says why"
            % (ANNOUNCE_RESULT_MESSAGE, ANNOUNCE_BUTTON_NAME),
            journal=journal,
        )
        if results == [False, False]:
            pytest.skip(
                "`AtkWrapper.announce` returned false: the ATK of this system has no signal for an announcement, "
                "it is older than 2.46"
            )
        assert results == [True, True], "the results of the two calls of `AtkWrapper.announce`"

        def both_announcements():
            found = _announcements(journal, button, events_before)
            return found if len(found) >= 2 else None

        announcements = wait_for(
            both_announcements,
            "two %s events from the button '%s'" % (ANNOUNCEMENT, ANNOUNCE_BUTTON_NAME),
            journal=journal,
        )
        assert [event.event.any_data for event in announcements] == [ASSERTIVE_ANNOUNCEMENT, POLITE_ANNOUNCEMENT]
        if hasattr(Atspi, "get_version"):
            assert [event.detail1 for event in announcements] == [LIVE_ASSERTIVE, LIVE_POLITE]
    finally:
        # The focus goes back to where it was when the window opened, as after the tests of the dialog.
        give_focus(first_button, BUTTON_NAME, journal)


def test_window_reports_each_loss_and_return_of_the_activation(app, journal, text_field):
    """Checks: when a window of another application takes the activation, the frame delivers
    `object:state-changed:active` with the value 0. When the frame is active again, it delivers the value 1
    again, after the focus event of the text field, its component with the focus.

    Why (wrapper, Orca): the wrapper sends the value 1 once for each activation, so it forgets the window at
    WINDOW_DEACTIVATED; otherwise the second activation sends nothing. Orca 50 drops its active window for the
    value 0 and presents a window for the value 1 only when the window is not its active window
    (`_on_active_changed` in `scripts/default.py`).

    Why (test setup): only a real window manager moves the activation. A second application with a dialog takes
    it, and at the exit of that application the window manager of the session gives it back to the frame. The
    text field gets the focus first, so that the focus event after the return has a known source. This test
    takes the focus from the application of the fixture `app` for a moment, so it must stay behind the tests
    that send keys.
    """
    wait_for(
        lambda: window_is_active(app.frame),
        "the state `active` of the window '%s'" % FRAME_NAME,
        journal=journal,
    )
    if not has_focus(text_field):
        _give_focus_to_text_field(text_field, journal)
    events_before = len(journal.events)
    process, output_path = start_application(
        arguments=[DIALOG_ONLY], stdin=subprocess.PIPE, subdirectory="second-window"
    )
    try:
        def frame_inactive_or_exit():
            if process.poll() is not None:
                pytest.fail(
                    "setup: the second application exited with code %d before its dialog took the activation, "
                    "see %s" % (process.returncode, output_path)
                )
            return journal.find(ACTIVE, role=Atspi.Role.FRAME, name=FRAME_NAME, detail1=0, start=events_before)

        wait_for(
            frame_inactive_or_exit,
            "%s with the value 0 from the frame after the dialog of the second application opened; if the "
            "wrapper did not start, %s says why" % (ACTIVE, output_path),
            timeout=STARTUP_TIMEOUT_S,
            journal=journal,
        )
        events_before_return = len(journal.events)
        # The second application now exits, and the frame is the only window of the session.
        process.stdin.close()
        wait_for(
            lambda: process.poll() is not None, "the exit of the second application", timeout=STARTUP_TIMEOUT_S
        )
    finally:
        if process.poll() is None:
            process.kill()
            process.wait()

    activation = wait_for(
        lambda: journal.find(ACTIVE, role=Atspi.Role.FRAME, name=FRAME_NAME, detail1=1, start=events_before_return),
        "%s with the value 1 from the frame after the second application exited" % ACTIVE,
        journal=journal,
    )
    focus = wait_for(
        lambda: journal.find(FOCUSED, name=TEXT_FIELD_NAME, detail1=1, start=events_before_return),
        "%s from the text field '%s' after the second application exited" % (FOCUSED, TEXT_FIELD_NAME),
        journal=journal,
    )
    assert journal.events.index(activation) > journal.events.index(focus), (
        "%s came before the focus event of the text field '%s':\n%s" % (ACTIVE, TEXT_FIELD_NAME, journal.dump())
    )


def test_exit_soon_after_a_dialog_is_clean(journal):
    """Checks: an application exits with the code 0 when it closed a dialog a moment ago, a client got the
    dialog in `object:children-changed:add`, and the garbage collector already released the dialog.

    Why (ATK, wrapper): for that event the AT-SPI bridge keeps a reference of its own to the dialog for 15
    seconds (`spi_leasing_take`). At the exit of the JVM the wrapper calls `atk_bridge_adaptor_cleanup`, which
    destroys the object cache of the bridge and then releases that reference, here the last one. at-spi2-core
    2.55.90 to 2.60.4 leaves a weak reference of the destroyed cache on the dialog, and the release ended the
    JVM with a fatal error (IJPL-252515). The wrapper now keeps its ATK objects alive from the start of that
    cleanup. Only this layer loads the bridge and has a client that listens, as Orca does. With another
    at-spi2-core this test passes without the workaround as well.

    May change when: every supported system has at-spi2-core 2.60.5 or later. The workaround is then not
    necessary, and this test still passes.

    The second application takes the focus from the one of the fixture `app`, so this test must stay behind the
    tests that send keys.
    """
    added = []

    def on_child_added(event, *_user_data):
        try:
            added.append(event.any_data.get_name())
        except (AttributeError, GLib.Error):
            # The event has no child, or the child is gone already: it is not the open dialog of this test.
            pass

    # Registered before the application starts, so that its bridge sends the event of its first windows too.
    listener = Atspi.EventListener.new(on_child_added)
    listener.register(CHILD_ADDED)
    process, output_path = start_application(
        arguments=[EXIT_AFTER_DIALOG], stdin=subprocess.PIPE, subdirectory=EXIT_AFTER_DIALOG
    )
    try:
        def dialog_added_or_exit():
            if process.poll() is not None:
                pytest.fail(
                    "setup: the application exited with code %d before the dialog opened, see %s"
                    % (process.returncode, output_path)
                )
            return EXIT_TEST_DIALOG_NAME in added

        wait_for(
            dialog_added_or_exit,
            "%s with the dialog '%s'; if the wrapper did not start, %s says why"
            % (CHILD_ADDED, EXIT_TEST_DIALOG_NAME, output_path),
            timeout=STARTUP_TIMEOUT_S,
            journal=journal,
        )
        # The application now closes the dialog, waits for the garbage collector and exits.
        process.stdin.close()
        wait_for(lambda: process.poll() is not None, "the exit of the application", timeout=STARTUP_TIMEOUT_S)
    finally:
        listener.deregister(CHILD_ADDED)
        if process.poll() is None:
            process.kill()
            process.wait()

    with open(output_path, errors="replace") as output:
        dialog_released = DIALOG_RELEASED_MESSAGE in output.read()
    assert dialog_released, (
        "setup: the garbage collector did not release the dialog before the exit, so the bridge did not hold "
        "the last reference to it, see %s" % output_path
    )
    assert process.returncode == 0, (
        "the application ended with the code %d at its exit; %s and the hs_err file next to it have the fatal "
        "error" % (process.returncode, output_path)
    )


def test_wrapper_created_by_the_application_puts_its_dialog_on_the_bus(journal):
    """Checks: an application that creates the wrapper itself, after AWT started, is on the AT-SPI desktop
    with the toolkit name of the wrapper. Its first window, a dialog, is a child of the application with the
    role `dialog` and an ancestor of its default button, which reports the focus, and the message of the dialog
    is a showing label below it.

    Why (wrapper): at its first start with a screen reader, an IDE on the IntelliJ Platform has no wrapper in
    its VM options. It sets `javax.accessibility.assistive_technologies` and creates the wrapper by its class
    name when AWT already runs, and then asks the user in a dialog, which Orca must read (IJPL-262205). Every
    other test starts the JVM with the property, so that AWT loads the wrapper before its first event; nothing
    else shows that the wrapper also starts late.

    The application takes the focus from the one of the fixture `app`, so this test must stay behind the tests
    that send keys.
    """
    with late_wrapper_application(journal) as (_process, application, dialog, focused):
        assert application.get_toolkit_name() == "J2SE-access-bridge"
        _assert_dialog_is_presentable(application, dialog, focused.source)


# The test below looks at what the application did during the tests above, so it must stay the last one of this
# file: pytest runs the tests of a file in their order.


def test_application_is_still_running(app):
    """Checks: after the tests above the application is alive, and no sanitizer reported an error.

    Why (test setup): a crash, a fatal error of -Xcheck:jni or a sanitizer error ends the application, and the
    tests above then fail with a D-Bus error that does not say why. The sanitizers report only for a library
    built with `configure --enable-sanitizers`.
    """
    errors = app.output_lines_with(SANITIZER_MESSAGES)
    assert not errors, "a sanitizer reported an error, see app-output.log: " + "; ".join(errors)
    assert app.process.poll() is None, (
        "the application exited with code %s during the tests, see app-output.log" % app.process.returncode
    )
