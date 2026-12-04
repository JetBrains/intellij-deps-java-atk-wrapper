/*
 * Java ATK Wrapper for GNOME
 * Copyright (C) 2026 JetBrains s.r.o.
 *
 * This library is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 2.1 of the License, or (at your option) any later version.
 *
 * This library is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this library; if not, see <https://www.gnu.org/licenses/>.
 */

package org.GNOME.Accessibility;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.lang.reflect.Field;
import javax.swing.JLabel;
import org.junit.jupiter.api.Test;

/**
 * The key events that reach the native layer: the presses and the releases of the AWT listener, and the key
 * presses that an application reports with {@link AtkWrapper#reportKeyEvent} before it handles them.
 * <p>
 * The tests call {@code sendKeyEvent} where the AWT listener of the wrapper calls it. The constructor of
 * {@code AtkWrapper} registers that listener only while accessibility is active, and there is no display to
 * dispatch a key event to a component.
 */
class KeyEventTest extends AtkTestBase {

    // IJPL-261906

    /**
     * Checks: a key press that the application reports reaches the native layer at the report, and the AWT
     * listener does not send the same event again. A second report of the same event sends nothing.
     * <p>
     * Why (Swing, Orca): {@code DefaultKeyboardFocusManager.dispatchKeyEvent} passes a key event to its component
     * only while the event is not consumed, and {@code Component.dispatchEventImpl} is the place that calls the
     * AWT listeners. A key press that an application consumes in its event queue, such as the Backspace of an
     * editor action, therefore never reaches the listener of the wrapper. Orca 46 presents a deletion only when
     * the last key it knows is BackSpace or Delete, so it does not speak the first removed character. The report
     * sends the press before the application changes the text. An event that the application does not consume
     * reaches the listener after the report. The comment at the listener records that a duplicate press
     * triggers spurious flat-review commands of Orca.
     */
    @Test
    void reportedKeyPressIsSentOnce() throws Exception {
        KeyEvent press = keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_BACK_SPACE, KeyEvent.CHAR_UNDEFINED);

        report(press);
        assertEquals(1, bridge.calls("dispatchKeyEvent").size());

        report(press);
        listenerGets(press);
        assertEquals(1, bridge.calls("dispatchKeyEvent").size());
    }

    /**
     * Checks: the AWT listener sends a key press and a key release that no report preceded.
     * <p>
     * Why (wrapper): an application that does not report its key events keeps the path of the listener, and the
     * release, which a report does not cover, has no other path.
     */
    @Test
    void listenerSendsTheEventsThatWereNotReported() throws Exception {
        listenerGets(keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_A, 'a'));
        listenerGets(keyEvent(KeyEvent.KEY_RELEASED, KeyEvent.VK_A, 'a'));

        assertEquals(2, bridge.calls("dispatchKeyEvent").size());
    }

    /**
     * Checks: the AWT listener does not send the typed character of a key press that it sent, neither the one of
     * BackSpace nor the one of a letter, and still sends the press and the release of the key.
     * <p>
     * Why (ATK, Orca, wrapper): ATK has a key press and a key release only, and {@code AtkKeyEvent} makes a press
     * of a typed character. The typed character of BackSpace is {@code '\b'}, so that press had the key value 8
     * and not the one of the key BackSpace. Orca 46 handles a key at once and a text change from a queue, so it
     * knew that press before the deletion, did not take BackSpace for its cause and did not speak the removed
     * character of a {@code JTextField} (IJPL-261906). The typed character of a letter was a second press of the
     * same key, and Orca spoke the letter twice.
     */
    @Test
    void listenerDoesNotSendTheTypedCharacterOfASentPress() throws Exception {
        listenerGets(keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_BACK_SPACE, '\b'));
        listenerGets(keyEvent(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, '\b'));
        listenerGets(keyEvent(KeyEvent.KEY_RELEASED, KeyEvent.VK_BACK_SPACE, '\b'));
        assertEquals(2, bridge.calls("dispatchKeyEvent").size());

        listenerGets(keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_A, 'a'));
        listenerGets(keyEvent(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, 'a'));
        assertEquals(3, bridge.calls("dispatchKeyEvent").size());
    }

    /**
     * Checks: the AWT listener does not send the typed character of a reported key press either.
     * <p>
     * Why (Swing, wrapper): an application that handles a key in its event queue reports the press, and the typed
     * character of the key can still reach the component, for example when the application did not consume the
     * press. The press reached the assistive technology through the report, so the typed character is a second
     * press of the same key, as on the path of the listener.
     */
    @Test
    void listenerDoesNotSendTheTypedCharacterOfAReportedPress() throws Exception {
        report(keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_BACK_SPACE, '\b'));
        listenerGets(keyEvent(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, '\b'));

        assertEquals(1, bridge.calls("dispatchKeyEvent").size());
    }

    /**
     * Checks: the AWT listener sends a typed character whose press did not reach the native layer: one with no
     * press before it, and one that comes after the release of the press of the same character.
     * <p>
     * Why (Swing, wrapper): an application can consume a key press without a report, and an input method can make
     * a character without a press of its own. The typed character is then the only key event of the character for
     * the assistive technology, and the wrapper keeps sending it as a press, as it did before it dropped the typed
     * character of a sent press.
     */
    @Test
    void listenerSendsATypedCharacterWhosePressWasNotSent() throws Exception {
        listenerGets(keyEvent(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, 'b'));
        assertEquals(1, bridge.calls("dispatchKeyEvent").size());

        listenerGets(keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_A, 'a'));
        listenerGets(keyEvent(KeyEvent.KEY_RELEASED, KeyEvent.VK_A, 'a'));
        listenerGets(keyEvent(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, 'a'));
        assertEquals(4, bridge.calls("dispatchKeyEvent").size());
    }

    /**
     * Checks: two key presses that the application reported before the AWT listener got either of them reach the
     * native layer once each, also when the listener gets them later.
     * <p>
     * Why (Swing, wrapper): during a focus transfer {@code DefaultKeyboardFocusManager} holds the key events in its
     * type-ahead queue and passes them to the component later, while the event queue of the application already
     * reported the next keys. The wrapper remembers every sent press, not only the last one, so the listener does
     * not send an earlier press again, out of order.
     */
    @Test
    void listenerSkipsEveryReportedPress() throws Exception {
        KeyEvent first = keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_A, 'a');
        KeyEvent second = keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_B, 'b');

        report(first);
        report(second);
        listenerGets(first);
        listenerGets(second);

        assertEquals(2, bridge.calls("dispatchKeyEvent").size());
    }

    /**
     * Checks: when the application reported two key presses before the AWT listener got the first one, the
     * listener does not send the typed character of either press, and sends both releases.
     * <p>
     * Why (Swing, Orca, wrapper): during a focus transfer {@code DefaultKeyboardFocusManager} holds the key events
     * in its type-ahead queue, see {@link #listenerSkipsEveryReportedPress}, and passes each press to the
     * component with its typed character and its release after it. The last sent press is then the second one,
     * so the wrapper took the typed character of the first press for a character of its own and sent it as a
     * press, and Orca spoke the letter twice.
     */
    @Test
    void listenerDoesNotSendTheTypedCharactersOfPressesReportedAhead() throws Exception {
        KeyEvent first = keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_A, 'a');
        KeyEvent second = keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_B, 'b');

        report(first);
        report(second);
        listenerGets(first);
        listenerGets(keyEvent(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, 'a'));
        listenerGets(keyEvent(KeyEvent.KEY_RELEASED, KeyEvent.VK_A, 'a'));
        listenerGets(second);
        listenerGets(keyEvent(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, 'b'));
        listenerGets(keyEvent(KeyEvent.KEY_RELEASED, KeyEvent.VK_B, 'b'));

        assertEquals(4, bridge.calls("dispatchKeyEvent").size(), () -> "calls: " + bridge.calls());
    }

    /**
     * Checks: the AWT listener sends a typed character that differs from the character of the key press before
     * it, while that press has no release yet.
     * <p>
     * Why (Swing, wrapper): an input method or a compose sequence makes a character that the press of the key
     * does not carry. The typed character is then the only key event of that character for the assistive
     * technology, so the wrapper drops a typed character only when it is the one of the press.
     */
    @Test
    void listenerSendsATypedCharacterThatDiffersFromItsPress() throws Exception {
        listenerGets(keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_E, 'e'));
        listenerGets(keyEvent(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, '\u00e9'));

        assertEquals(2, bridge.calls("dispatchKeyEvent").size(), () -> "calls: " + bridge.calls());
    }

    /**
     * Checks: for a key that the user holds, the AWT listener sends each repeated press and no typed character.
     * <p>
     * Why (Swing, wrapper): a held key makes a new press and a new typed character for each repeat, with one
     * release at the end. Each press becomes the press whose typed character the wrapper drops, so a repeat is
     * not spoken twice either.
     */
    @Test
    void listenerDoesNotSendTheTypedCharactersOfARepeatedKey() throws Exception {
        for (int repeat = 0; repeat < 3; repeat++) {
            listenerGets(keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_A, 'a'));
            listenerGets(keyEvent(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, 'a'));
        }
        listenerGets(keyEvent(KeyEvent.KEY_RELEASED, KeyEvent.VK_A, 'a'));

        assertEquals(4, bridge.calls("dispatchKeyEvent").size(), () -> "calls: " + bridge.calls());
    }

    /**
     * Checks: a report of a key press that the AWT listener already sent sends nothing.
     * <p>
     * Why (wrapper): an application can report a key from a {@code KeyListener} or a key binding, after the event
     * reached the component and the listener of the wrapper. A second press of the same key would reach the
     * assistive technology, and Orca takes it for a double press.
     */
    @Test
    void reportOfAPressThatTheListenerSentSendsNothing() throws Exception {
        KeyEvent press = keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_BACK_SPACE, '\b');

        listenerGets(press);
        report(press);

        assertEquals(1, bridge.calls("dispatchKeyEvent").size());
    }

    /**
     * Checks: after a reported key press, the AWT listener sends a different event of the same key.
     * <p>
     * Why (Swing, wrapper): a key that the user holds makes a new {@code KeyEvent} for each repeat, with the same
     * key code. The wrapper recognizes a reported event by its identity, so a repeat or the next press of the key
     * is not taken for the reported one.
     */
    @Test
    void listenerSendsTheNextPressOfTheReportedKey() throws Exception {
        report(keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_BACK_SPACE, KeyEvent.CHAR_UNDEFINED));
        listenerGets(keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_BACK_SPACE, KeyEvent.CHAR_UNDEFINED));

        assertEquals(2, bridge.calls("dispatchKeyEvent").size());
    }

    /**
     * Checks: a report of a typed character, of a key release or of no event sends nothing, and the AWT listener
     * still sends the release.
     * <p>
     * Why (wrapper): an application reports every key event before it handles it, and only the press is new for
     * the assistive technology at that moment. The typed character of a sent press is not sent at all, see
     * {@code listenerDoesNotSendTheTypedCharacterOfASentPress}. The release keeps the path of the listener, where
     * it arrives also after a consumed press, and a report must not send it a second time.
     */
    @Test
    void reportSendsOnlyAKeyPress() throws Exception {
        KeyEvent typed = keyEvent(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, '\b');
        KeyEvent released = keyEvent(KeyEvent.KEY_RELEASED, KeyEvent.VK_BACK_SPACE, KeyEvent.CHAR_UNDEFINED);

        report(typed);
        report(released);
        report(null);
        assertTrue(bridge.calls().isEmpty());

        listenerGets(released);
        assertEquals(1, bridge.calls("dispatchKeyEvent").size());
    }

    /**
     * Checks: {@code reportKeyEvent} makes no native call while accessibility is not active, and the AWT listener
     * then sends the event.
     * <p>
     * Why (test setup, wrapper): the tests run without the native library, so accessibility is not active here.
     * An application can report a key after the wrapper failed to start, and a native call without the library
     * throws {@code UnsatisfiedLinkError}. The event is not remembered as reported, because nothing was sent. The
     * same check stops a report while no {@code AtkWrapper} registered the AWT listener, which sends the release
     * of a reported press; the tests run without that listener, so they cannot show that case.
     */
    @Test
    void reportKeyEventDoesNothingWithoutAccessibility() throws Exception {
        KeyEvent press = keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_BACK_SPACE, KeyEvent.CHAR_UNDEFINED);

        onEdt(() -> {
            AtkWrapper.reportKeyEvent(press);
            return null;
        });
        assertTrue(bridge.calls().isEmpty());

        listenerGets(press);
        assertEquals(1, bridge.calls("dispatchKeyEvent").size());
    }

    // IJPL-264051

    /**
     * Checks: the key press of a typed character that has a keysym from the time before Unicode reaches the native
     * layer with that keysym: "ж" with {@code Cyrillic_zhe}, "α" with {@code Greek_alpha}, "ą" with {@code aogonek},
     * "€" with {@code EuroSign} and "—" with {@code emdash}. The string of the event is the character.
     * <p>
     * Why (wrapper, ATK, Orca): the {@code keyval} of an ATK key event is a keysym of X11. Only a Latin-1 character
     * is its own keysym; the wrapper used the code point of every character, which names another symbol or none
     * from 0x100 on. A keyboard layout of X11 names the old keysyms, so an application of GTK reports them, and
     * {@code gdk_unicode_to_keyval} gives them for a character; the wrapper gives the same ones, see
     * {@code UnicodeKeysyms}. An assistive technology compares with them: {@code src/orca/input_event.py} of Orca
     * (main, December 2026) tells a punctuation key by its keysym, with {@code Gdk.KEY_EuroSign} among them. The
     * keysym 0x01000000 plus the code point means the same character to {@code gdk_keyval_to_unicode}, but it is
     * another number and has another name.
     */
    @Test
    void typedCharacterWithAnOldKeysymHasThatKeysym() throws Exception {
        assertKeysymOfTypedCharacter(0x6d6, '\u0436', KeyEvent.getExtendedKeyCodeForChar('\u0436'));
        assertKeysymOfTypedCharacter(0x7e1, '\u03B1', KeyEvent.getExtendedKeyCodeForChar('\u03B1'));
        assertKeysymOfTypedCharacter(0x1b1, '\u0105', KeyEvent.VK_A);
        // The key codes of "E" and of "-", not VK_EURO_SIGN, which GNOMEKeyMapping maps by itself.
        assertKeysymOfTypedCharacter(0x20ac, '\u20AC', KeyEvent.VK_E);
        assertKeysymOfTypedCharacter(0xaa9, '\u2014', KeyEvent.VK_MINUS);
    }

    /**
     * Checks: the key press of a typed character without a keysym from the time before Unicode, such as a Chinese
     * character, reaches the native layer with the keysym 0x01000000 plus its code point.
     * <p>
     * Why (wrapper, ATK): X11 gives every character from U+0100 on this keysym, and
     * {@code gdk_unicode_to_keyval} returns it for a character that its table does not have. The code point alone,
     * which the wrapper used, is no keysym of the character.
     */
    @Test
    void typedCharacterWithoutAnOldKeysymHasItsUnicodeKeysym() throws Exception {
        assertKeysymOfTypedCharacter(0x01004E2D, '\u4E2D', KeyEvent.VK_UNDEFINED);
        assertKeysymOfTypedCharacter(0x010004C2, '\u04C2', KeyEvent.VK_UNDEFINED);
    }

    /**
     * Checks: the key press of a typed Latin-1 letter, ASCII or not, reaches the native layer with the code point
     * of the letter as its keysym.
     * <p>
     * Why (wrapper, ATK): a Latin-1 character is its own keysym, so no other keysym must replace it: GDK knows "a"
     * as 0x61 and "é" as 0xE9.
     */
    @Test
    void typedLatin1LetterIsItsOwnKeysym() throws Exception {
        assertKeysymOfTypedCharacter('a', 'a', KeyEvent.VK_A);
        assertKeysymOfTypedCharacter(0xE9, '\u00E9', KeyEvent.getExtendedKeyCodeForChar('\u00E9'));
    }

    /** Sends the press of a key that types {@code character} and checks its keysym and its string. */
    private void assertKeysymOfTypedCharacter(int keysym, char character, int keyCode) throws Exception {
        bridge.clear();
        listenerGets(keyEvent(KeyEvent.KEY_PRESSED, keyCode, character));

        AtkKeyEvent sent = sentKeyEvent();
        assertEquals(keysym, field(sent, "keyval"), "keyval of " + character);
        assertEquals(String.valueOf(character), field(sent, "string"), "string of " + character);
    }

    /**
     * Checks: the press of a key with Control reaches the native layer with the keysym of the key: "a" for Control
     * and A, "A" when Shift is down too, and "[" for Control and "[". The string stays the control character.
     * <p>
     * Why (Swing, ATK, wrapper): AWT turns the character of such a key into a control character while Control is
     * down ({@code XKeysym.convertKeysym}: the character and 0x1f), so Control and A come with U+0001. The wrapper
     * used that code as the keysym, and 1 is no keysym: the keysyms of Latin-1 are 0x20 to 0x7e and 0xa0 to 0xff,
     * and {@code gdk_keyval_name} can only name it "0x1". GDK reports the keysym of the key for a shortcut with
     * Control.
     */
    @Test
    void keyWithControlHasTheKeysymOfTheKey() throws Exception {
        int control = InputEvent.CTRL_DOWN_MASK;

        assertKeysym('a', "\u0001", keyEvent(KeyEvent.KEY_PRESSED, control, KeyEvent.VK_A, '\u0001'));
        assertKeysym('a', "\u0001", keyEvent(KeyEvent.KEY_RELEASED, control, KeyEvent.VK_A, '\u0001'));
        assertKeysym('A', "\u0001",
                keyEvent(KeyEvent.KEY_PRESSED, control | InputEvent.SHIFT_DOWN_MASK, KeyEvent.VK_A, '\u0001'));
        assertKeysym('z', "\u001A", keyEvent(KeyEvent.KEY_PRESSED, control, KeyEvent.VK_Z, '\u001A'));
        assertKeysym('[', "\u001B", keyEvent(KeyEvent.KEY_PRESSED, control, KeyEvent.VK_OPEN_BRACKET, '\u001B'));
    }

    /**
     * Checks: the press of Enter, Tab, BackSpace, Escape and Delete reaches the native layer with the keysym and
     * the name of the key, also Enter with Control, although these keys type control characters.
     * <p>
     * Why (wrapper): {@code GNOMEKeyMapping} gives these keys their keysym by the key code, before the character
     * of the event is looked at. The rule for a key with Control must not take Control and Enter, which comes
     * with the character of Control and J, for the letter.
     */
    @Test
    void specialKeyHasItsOwnKeysym() throws Exception {
        assertKeysym(0xFF0D, "Return", keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_ENTER, '\n'));
        assertKeysym(0xFF09, "Tab", keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_TAB, '\t'));
        assertKeysym(0xFF08, "BackSpace", keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_BACK_SPACE, '\b'));
        assertKeysym(0xFF1B, "Escape", keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_ESCAPE, '\u001B'));
        assertKeysym(0xFFFF, "Delete", keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_DELETE, '\u007F'));
        assertKeysym(0xFF0D, "Return",
                keyEvent(KeyEvent.KEY_PRESSED, InputEvent.CTRL_DOWN_MASK, KeyEvent.VK_ENTER, '\n'));
    }

    /**
     * Checks: the typed character of Enter or of BackSpace whose press did not reach the native layer is sent as a
     * press of that key, with its keysym and its name.
     * <p>
     * Why (Swing, ATK, wrapper): a typed character has no key code, so {@code GNOMEKeyMapping} does not know the
     * key, and the wrapper used the control character as the keysym: 0x0A and 0x08, which are no keysyms. The
     * codes of these keys are their characters, and the event of the character is the only one that the assistive
     * technology gets for the key, see {@code listenerSendsATypedCharacterWhosePressWasNotSent}.
     */
    @Test
    void typedControlCharacterOfASpecialKeyIsThatKey() throws Exception {
        assertKeysym(0xFF0D, "Return", keyEvent(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, '\n'));
        assertKeysym(0xFF08, "BackSpace", keyEvent(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, '\b'));
    }

    /**
     * Checks: a typed control character that no key and no shortcut with Control explains reaches the native layer
     * with the key value {@code VoidSymbol}, 0xffffff.
     * <p>
     * Why (ATK, wrapper): the code of a control character is not a keysym, in the C0 range and in the C1 range of
     * Latin-1, so the wrapper must not send it as one. {@code VoidSymbol} is the keysym that GDK reports for a key
     * without one, see {@code keyWithoutCharacterOrMappingHasTheVoidSymbol}.
     */
    @Test
    void controlCharacterOfNoKeyHasTheVoidSymbol() throws Exception {
        assertKeysym(0xffffff, "\u0001", keyEvent(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, '\u0001'));
        assertKeysym(0xffffff, "\u0085", keyEvent(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, '\u0085'));
    }

    /**
     * Checks: the press of a key that has neither a character nor a mapping in {@code GNOMEKeyMapping}, such as the
     * context menu key, reaches the native layer with the key value {@code VoidSymbol}, 0xffffff, and the name of
     * the key as its string.
     * <p>
     * Why (ATK, Orca): the key value 0 that the wrapper sent is no keysym. {@code gdk_keyval_name} returns NULL for
     * it, and {@code KeyboardEvent.__init__} of Orca 46 ({@code src/orca/input_event.py} of {@code ORCA_46_2})
     * calls {@code startswith} on that name. GDK reports {@code VoidSymbol} for a key without a keysym
     * ({@code gdk/x11/gdkdevicemanager-xi2.c} of GTK 3.24.49), which {@code gdk_keyval_name} names.
     */
    @Test
    void keyWithoutCharacterOrMappingHasTheVoidSymbol() throws Exception {
        assertKeysym(0xffffff, KeyEvent.getKeyText(KeyEvent.VK_CONTEXT_MENU),
                keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_CONTEXT_MENU, KeyEvent.CHAR_UNDEFINED));
    }

    /**
     * Checks: the press of the key {@code VK_COLON} reaches the native layer with the keysym {@code colon}, 0x3a,
     * its name as the string, and the hardware keycode 0.
     * <p>
     * Why (Swing, wrapper): AWT gives the key of the keysym {@code colon} the code {@code VK_COLON}
     * ({@code sun/awt/X11/XKeysym.java}). {@code GNOMEKeyMapping} gave it {@code ColonSign}, 0x20a1, which is the
     * currency sign "₡". {@code GNOMEKeyMapping} also sends the keysym of a key as its keycode, and 0x3a is in the
     * range of the hardware keycodes of X11, where it is another key, so the keycode of this key must stay 0.
     */
    @Test
    void colonKeyHasTheKeysymOfTheColon() throws Exception {
        bridge.clear();
        listenerGets(keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_COLON, ':'));

        AtkKeyEvent sent = sentKeyEvent();
        assertEquals(0x3a, field(sent, "keyval"));
        assertEquals("colon", field(sent, "string"));
        assertEquals(0, field(sent, "keycode"));
    }

    /**
     * Checks: a character outside the BMP that comes as two typed events, one for each surrogate, reaches the
     * native layer as one key press, sent with the second event: its key value is 0x01000000 plus its code point,
     * and its string is the character.
     * <p>
     * Why (Swing, ATK, wrapper): {@code KeyEvent} has a {@code char}, and
     * {@code InputMethodContext.dispatchCommittedText} sends the text that an input method commits to a component
     * without input method support as one {@code KEY_TYPED} event for each {@code char}. The wrapper sent each
     * surrogate as a key press of its own. A surrogate is not a character: its code is no keysym, and it has no
     * UTF-8 form, so the native layer has no string for the event.
     */
    @Test
    void characterOutsideTheBmpTypedAsTwoSurrogatesIsOneKeyPress() throws Exception {
        listenerGets(keyEvent(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, '\uD83D'));
        assertEquals(0, bridge.calls("dispatchKeyEvent").size());

        listenerGets(keyEvent(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, '\uDE00'));

        AtkKeyEvent sent = sentKeyEvent();
        assertEquals(0x0101F600, field(sent, "keyval"));
        assertEquals("\uD83D\uDE00", field(sent, "string"));
    }

    /**
     * Checks: a surrogate without its other half is not sent: a low surrogate alone, a high surrogate before a
     * typed letter, and a low surrogate that follows its high one only after another key. The letter and the other
     * key are sent as they are.
     * <p>
     * Why (wrapper): half a character is no key press for an assistive technology, and the wrapper pairs a low
     * surrogate only with the high surrogate of the event right before it. A high surrogate that it kept longer
     * would join the low surrogate of another character.
     */
    @Test
    void surrogateWithoutItsOtherHalfIsNotSent() throws Exception {
        listenerGets(keyEvent(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, '\uDE00'));
        assertEquals(0, bridge.calls("dispatchKeyEvent").size());

        listenerGets(keyEvent(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, '\uD83D'));
        assertKeysym('a', "a", keyEvent(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, 'a'));

        listenerGets(keyEvent(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, '\uD83D'));
        assertKeysym(0xFF51, "Left", keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_LEFT, KeyEvent.CHAR_UNDEFINED));
        bridge.clear();
        listenerGets(keyEvent(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, '\uDE00'));
        assertEquals(0, bridge.calls("dispatchKeyEvent").size());
    }

    /** Passes {@code event} to the wrapper and checks the keysym and the string of the event that it sends. */
    private void assertKeysym(int keysym, String string, KeyEvent event) throws Exception {
        bridge.clear();
        listenerGets(event);

        AtkKeyEvent sent = sentKeyEvent();
        assertEquals(keysym, field(sent, "keyval"), "keyval");
        assertEquals(string, field(sent, "string"), "string");
    }

    /** The only key event that reached the native layer. */
    private AtkKeyEvent sentKeyEvent() {
        assertEquals(1, bridge.calls("dispatchKeyEvent").size());
        return (AtkKeyEvent) bridge.calls("dispatchKeyEvent").get(0).args().get(0);
    }

    /** A field of {@code AtkKeyEvent} that the native layer reads through JNI. */
    private static Object field(AtkKeyEvent event, String name) throws Exception {
        Field field = AtkKeyEvent.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(event);
    }

    private static KeyEvent keyEvent(int id, int keyCode, char keyChar) throws Exception {
        return keyEvent(id, 0, keyCode, keyChar);
    }

    private static KeyEvent keyEvent(int id, int modifiers, int keyCode, char keyChar) throws Exception {
        return onEdt(() -> new KeyEvent(new JLabel(), id, System.currentTimeMillis(), modifiers, keyCode, keyChar));
    }

    /** Reports the event the way {@code reportKeyEvent} does while accessibility is active. */
    private static void report(KeyEvent event) throws Exception {
        onEdt(() -> {
            AtkWrapper.sendReportedKeyEvent(event);
            return null;
        });
    }

    /** Passes the event to the wrapper the way its AWT listener does. */
    private static void listenerGets(KeyEvent event) throws Exception {
        onEdt(() -> {
            AtkWrapper.sendKeyEvent(event);
            return null;
        });
    }
}
