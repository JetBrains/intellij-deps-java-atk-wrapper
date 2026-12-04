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
import java.util.ArrayList;
import java.util.List;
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

        assertEquals(List.of(new Sent(PRESS, 'a', "a"), new Sent(RELEASE, 'a', "a")), sentKeyEvents());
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
     * UTF-8 form, so the native layer has no string for the event. The halves come from one component with one
     * time, as {@code dispatchCommittedText} sends them; whether halves from two components may be joined is not
     * decided, so no test checks it.
     */
    @Test
    void characterOutsideTheBmpTypedAsTwoSurrogatesIsOneKeyPress() throws Exception {
        JLabel source = onEdt(JLabel::new);

        listenerGets(keyEvent(source, 2_000L, KeyEvent.KEY_TYPED, 0, KeyEvent.VK_UNDEFINED, '\uD83D'));
        assertTrue(bridge.calls("dispatchKeyEvent").isEmpty());

        listenerGets(keyEvent(source, 2_000L, KeyEvent.KEY_TYPED, 0, KeyEvent.VK_UNDEFINED, '\uDE00'));

        assertEquals(List.of(new Sent(PRESS, 0x0101F600, "\uD83D\uDE00")), sentKeyEvents());
        assertEquals(2_000L, field(sentKeyEvent(), "timestamp"));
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
        JLabel source = onEdt(JLabel::new);

        listenerGets(keyEvent(source, 1_000L, KeyEvent.KEY_TYPED, 0, KeyEvent.VK_UNDEFINED, '\uDE00'));
        assertEquals(0, bridge.calls("dispatchKeyEvent").size());

        listenerGets(keyEvent(source, 1_010L, KeyEvent.KEY_TYPED, 0, KeyEvent.VK_UNDEFINED, '\uD83D'));
        assertKeysym('a', "a", keyEvent(source, 1_020L, KeyEvent.KEY_TYPED, 0, KeyEvent.VK_UNDEFINED, 'a'));

        listenerGets(keyEvent(source, 1_030L, KeyEvent.KEY_TYPED, 0, KeyEvent.VK_UNDEFINED, '\uD83D'));
        assertKeysym(0xFF51, "Left",
                keyEvent(source, 1_040L, KeyEvent.KEY_PRESSED, 0, KeyEvent.VK_LEFT, KeyEvent.CHAR_UNDEFINED));
        bridge.clear();
        listenerGets(keyEvent(source, 1_050L, KeyEvent.KEY_TYPED, 0, KeyEvent.VK_UNDEFINED, '\uDE00'));
        assertEquals(0, bridge.calls("dispatchKeyEvent").size());
    }

    // IJPL-264051: the mechanisms of the key events together

    /**
     * Checks: a character with a keysym from the table has that keysym and its string in the press, the release
     * and the typed event that follows the release: "€" with {@code EuroSign}, "ж" with {@code Cyrillic_zhe}, and
     * "中" with 0x01000000 plus its code point.
     * <p>
     * Why (wrapper): the press, the release and a typed character take their keysym through different branches of
     * {@code AtkKeyEvent} and {@code AtkWrapper.sendKeyEvent}; a fix of one branch must reach the others. The
     * release ends the wait for the typed character of the press, so the typed event after it is sent as a press
     * of its own and not dropped as the character of the press.
     */
    @Test
    void characterHasItsKeysymInEveryKindOfEvent() throws Exception {
        assertKeysymInEveryKindOfEvent(0x20ac, '\u20AC', KeyEvent.VK_E);
        assertKeysymInEveryKindOfEvent(0x6d6, '\u0436', KeyEvent.getExtendedKeyCodeForChar('\u0436'));
        assertKeysymInEveryKindOfEvent(0x01004E2D, '\u4E2D', KeyEvent.VK_UNDEFINED);
    }

    private void assertKeysymInEveryKindOfEvent(int keysym, char character, int keyCode) throws Exception {
        bridge.clear();
        JLabel source = onEdt(JLabel::new);

        listenerGets(keyEvent(source, 1_000L, KeyEvent.KEY_PRESSED, 0, keyCode, character));
        listenerGets(keyEvent(source, 1_010L, KeyEvent.KEY_RELEASED, 0, keyCode, character));
        listenerGets(keyEvent(source, 1_020L, KeyEvent.KEY_TYPED, 0, KeyEvent.VK_UNDEFINED, character));

        String string = String.valueOf(character);
        assertEquals(List.of(new Sent(PRESS, keysym, string), new Sent(RELEASE, keysym, string),
                new Sent(PRESS, keysym, string)), sentKeyEvents(), "events of " + character);
    }

    /**
     * Checks: the reports of the two typed events of a character outside the BMP send nothing and leave the pair
     * to the AWT listener, which sends one key press of the character.
     * <p>
     * Why (wrapper): an application reports every key event before it handles it, see
     * {@code reportSendsOnlyAKeyPress}, and a report of a typed event sends nothing. The report must not change the
     * high surrogate that the listener keeps: then the listener could not join the two halves and would send
     * nothing at all for the character.
     */
    @Test
    void reportsOfTypedEventsDoNotBreakASurrogatePair() throws Exception {
        JLabel source = onEdt(JLabel::new);
        KeyEvent high = keyEvent(source, 1_000L, KeyEvent.KEY_TYPED, 0, KeyEvent.VK_UNDEFINED, '\uD83D');
        KeyEvent low = keyEvent(source, 1_000L, KeyEvent.KEY_TYPED, 0, KeyEvent.VK_UNDEFINED, '\uDE00');

        report(high);
        listenerGets(high);
        assertEquals(0, bridge.calls("dispatchKeyEvent").size());

        report(low);
        listenerGets(low);

        assertEquals(List.of(new Sent(PRESS, 0x0101F600, "\uD83D\uDE00")), sentKeyEvents());
    }

    /**
     * Checks: a key press that the application reports between the two halves of a character outside the BMP
     * breaks the pair: the press is sent, and the low surrogate after it is not.
     * <p>
     * Why (wrapper): the wrapper joins a low surrogate only with the high surrogate of the event right before it,
     * see {@code surrogateWithoutItsOtherHalfIsNotSent}. A report sends its press through the same
     * {@code sendKeyPress} as the listener, so it ends the pair the same way; a high surrogate kept across it would
     * join the low surrogate of another character.
     */
    @Test
    void reportedPressBetweenTheHalvesOfACharacterBreaksThePair() throws Exception {
        JLabel source = onEdt(JLabel::new);

        listenerGets(keyEvent(source, 1_000L, KeyEvent.KEY_TYPED, 0, KeyEvent.VK_UNDEFINED, '\uD83D'));
        report(keyEvent(source, 1_010L, KeyEvent.KEY_PRESSED, 0, KeyEvent.VK_LEFT, KeyEvent.CHAR_UNDEFINED));
        listenerGets(keyEvent(source, 1_020L, KeyEvent.KEY_TYPED, 0, KeyEvent.VK_UNDEFINED, '\uDE00'));

        assertEquals(List.of(new Sent(PRESS, 0xFF51, "Left")), sentKeyEvents());
    }

    /**
     * Checks: in a row of typed surrogates the wrapper joins only a high surrogate with the low surrogate right
     * after it, and every pair once: two high surrogates and a low one give the character of the second high one,
     * a pair and a second low surrogate give one character, two equal pairs give two characters, and a low
     * surrogate before a pair is dropped.
     * <p>
     * Why (wrapper): the wrapper keeps the high surrogate of the last typed event, see
     * {@code characterOutsideTheBmpTypedAsTwoSurrogatesIsOneKeyPress}. It must replace a kept high surrogate with a
     * new one, and forget it once it joined a low one: a high surrogate kept after the pair would join the second
     * low surrogate into a second character.
     */
    @Test
    void rowsOfSurrogatesJoinOnlyNeighbors() throws Exception {
        assertTypedSurrogates(List.of(new Sent(PRESS, 0x0101F910, "\uD83E\uDD10")), '\uD83D', '\uD83E', '\uDD10');
        assertTypedSurrogates(List.of(new Sent(PRESS, 0x0101F600, "\uD83D\uDE00")), '\uD83D', '\uDE00', '\uDE00');
        assertTypedSurrogates(List.of(new Sent(PRESS, 0x0101F600, "\uD83D\uDE00"),
                new Sent(PRESS, 0x0101F600, "\uD83D\uDE00")), '\uD83D', '\uDE00', '\uD83D', '\uDE00');
        assertTypedSurrogates(List.of(new Sent(PRESS, 0x0101F600, "\uD83D\uDE00")), '\uDE00', '\uD83D', '\uDE00');
    }

    /**
     * Checks: the surrogates U+D800 and U+DC00 give the key press of U+10000, the first character outside the BMP,
     * with the keysym 0x01010000.
     * <p>
     * Why (wrapper): the code point of a pair is computed from both halves; at the lower edge of the range any
     * error of that computation, such as a missing 0x10000, gives a code point of the BMP or of another plane.
     */
    @Test
    void firstCharacterOutsideTheBmpIsJoinedFromItsSurrogates() throws Exception {
        assertTypedSurrogates(List.of(new Sent(PRESS, 0x01010000, "\uD800\uDC00")), '\uD800', '\uDC00');
    }

    /** Passes typed events of {@code characters} from one source to the AWT listener and checks what it sends. */
    private void assertTypedSurrogates(List<Sent> expected, char... characters) throws Exception {
        AtkWrapper.forgetFocusHistory();
        bridge.clear();
        JLabel source = onEdt(JLabel::new);
        long when = 1_000L;
        for (char character : characters) {
            listenerGets(keyEvent(source, when, KeyEvent.KEY_TYPED, 0, KeyEvent.VK_UNDEFINED, character));
            when += 10;
        }

        assertEquals(expected, sentKeyEvents(), () -> "events of " + new String(characters).chars()
                .mapToObj(c -> String.format("U+%04X", c)).toList());
    }

    /**
     * Checks: the press of a letter with Control whose control character is the one of a special key has the
     * keysym of the letter: Control and H, I, J or M, whose characters are the ones of BackSpace, Tab, Enter and
     * Return.
     * <p>
     * Why (Swing, wrapper): AWT turns the character of a letter with Control into a control character, see
     * {@code keyWithControlHasTheKeysymOfTheKey}, and the special keys BackSpace, Tab and Enter type the same
     * ones. The wrapper finds the special key by the character only while Control is not down, so that a shortcut
     * with Control is not taken for BackSpace or Enter.
     */
    @Test
    void controlLetterIsNotMistakenForASpecialKey() throws Exception {
        int control = InputEvent.CTRL_DOWN_MASK;

        assertKeysym('h', "\b", keyEvent(KeyEvent.KEY_PRESSED, control, KeyEvent.VK_H, '\b'));
        assertKeysym('i', "\t", keyEvent(KeyEvent.KEY_PRESSED, control, KeyEvent.VK_I, '\t'));
        assertKeysym('j', "\n", keyEvent(KeyEvent.KEY_PRESSED, control, KeyEvent.VK_J, '\n'));
        assertKeysym('m', "\r", keyEvent(KeyEvent.KEY_PRESSED, control, KeyEvent.VK_M, '\r'));
    }

    /**
     * Checks: Control and H, whose press, typed character and release all carry the character of BackSpace, give
     * the press and the release of "h" and no event of BackSpace.
     * <p>
     * Why (wrapper): the typed character of a sent press is not sent, and the wrapper finds that out by the
     * character of the events, before it turns a character into a keysym. A comparison of the keysyms instead, or a
     * typed character that went the way of a typed BackSpace without a press, see
     * {@code typedControlCharacterOfASpecialKeyIsThatKey}, would send a BackSpace that the user did not press.
     */
    @Test
    void controlLetterWithTheCharacterOfASpecialKeyIsOneKey() throws Exception {
        JLabel source = onEdt(JLabel::new);
        int control = InputEvent.CTRL_DOWN_MASK;

        listenerGets(keyEvent(source, 1_000L, KeyEvent.KEY_PRESSED, control, KeyEvent.VK_H, '\b'));
        listenerGets(keyEvent(source, 1_000L, KeyEvent.KEY_TYPED, control, KeyEvent.VK_UNDEFINED, '\b'));
        listenerGets(keyEvent(source, 1_050L, KeyEvent.KEY_RELEASED, control, KeyEvent.VK_H, '\b'));

        assertEquals(List.of(new Sent(PRESS, 'h', "\b"), new Sent(RELEASE, 'h', "\b")), sentKeyEvents());
    }

    /**
     * Checks: a printable character that a key types with AltGr, or with Control and Alt, keeps its own keysym:
     * "€" from the key E has {@code EuroSign}, not the keysym of "e".
     * <p>
     * Why (wrapper): the wrapper gives a key with Control the keysym of its letter only for a control character.
     * Control and Alt is AltGr on some layouts, and a printable character typed so is the character of the key.
     * This checks the events that the test builds; how a platform reports AltGr is another question.
     */
    @Test
    void printableCharacterWithModifiersKeepsItsKeysym() throws Exception {
        assertKeysym(0x20ac, "\u20AC",
                keyEvent(KeyEvent.KEY_PRESSED, InputEvent.ALT_GRAPH_DOWN_MASK, KeyEvent.VK_E, '\u20AC'));
        assertKeysym(0x20ac, "\u20AC", keyEvent(KeyEvent.KEY_PRESSED,
                InputEvent.CTRL_DOWN_MASK | InputEvent.ALT_DOWN_MASK, KeyEvent.VK_E, '\u20AC'));
    }

    /**
     * Checks: two key presses with equal fields, the same source, time, key and character, that are two events,
     * are both sent once, also when the application reports each of them before the AWT listener gets it, and the
     * time of each reaches the native layer.
     * <p>
     * Why (wrapper): the wrapper knows a sent press by its identity, see {@code sentKeyPresses}, because
     * {@code KeyEvent} does not override {@code equals}. A comparison by the fields would take the second press of
     * a fast repeated key for the first one and drop it. The other tests build a new source and take the current
     * time for every event, so they cannot see such a comparison.
     */
    @Test
    void differentEventsWithEqualFieldsAreBothSent() throws Exception {
        JLabel source = onEdt(JLabel::new);
        KeyEvent first = keyEvent(source, 1_000L, KeyEvent.KEY_PRESSED, 0, KeyEvent.VK_A, 'a');
        KeyEvent second = keyEvent(source, 1_000L, KeyEvent.KEY_PRESSED, 0, KeyEvent.VK_A, 'a');

        report(first);
        listenerGets(first);
        report(second);
        listenerGets(second);

        assertEquals(List.of(new Sent(PRESS, 'a', "a"), new Sent(PRESS, 'a', "a")), sentKeyEvents());
        for (RecordingNativeBridge.Call call : bridge.calls("dispatchKeyEvent")) {
            assertEquals(1_000L, field((AtkKeyEvent) call.args().get(0), "timestamp"));
        }
    }

    /**
     * Checks: two equal typed characters without a press before them are both sent.
     * <p>
     * Why (wrapper): a typed character whose press was not sent is the only event of that character, for example
     * from an input method, see {@code listenerSendsATypedCharacterWhosePressWasNotSent}. The wrapper drops a
     * typed character only as the character of a sent press, not because the last character was the same.
     */
    @Test
    void equalTypedCharactersWithoutPressesAreBothSent() throws Exception {
        JLabel source = onEdt(JLabel::new);

        listenerGets(keyEvent(source, 1_000L, KeyEvent.KEY_TYPED, 0, KeyEvent.VK_UNDEFINED, 'a'));
        listenerGets(keyEvent(source, 1_000L, KeyEvent.KEY_TYPED, 0, KeyEvent.VK_UNDEFINED, 'a'));

        assertEquals(List.of(new Sent(PRESS, 'a', "a"), new Sent(PRESS, 'a', "a")), sentKeyEvents());
    }

    /**
     * Checks: when the application reported two presses of the same key before the AWT listener got the first
     * one, the wrapper sends the two presses and the two releases, in this order, and no typed character.
     * <p>
     * Why (Swing, wrapper): {@code listenerDoesNotSendTheTypedCharactersOfPressesReportedAhead} checks this with
     * two different keys. With the same key the typed characters of both presses are the same character, and the
     * release of the first press has the key code of the second press, so a check of the wrapper by the key or by
     * the character instead of the event would mix the two presses up. Equal presses and equal releases look the
     * same in type, keysym and string, so the test tells them apart by their times.
     */
    @Test
    void twoPressesOfTheSameKeyReportedAheadAreSentInOrder() throws Exception {
        JLabel source = onEdt(JLabel::new);
        KeyEvent first = keyEvent(source, 1_000L, KeyEvent.KEY_PRESSED, 0, KeyEvent.VK_A, 'a');
        KeyEvent second = keyEvent(source, 1_100L, KeyEvent.KEY_PRESSED, 0, KeyEvent.VK_A, 'a');

        report(first);
        report(second);
        listenerGets(first);
        listenerGets(keyEvent(source, 1_000L, KeyEvent.KEY_TYPED, 0, KeyEvent.VK_UNDEFINED, 'a'));
        listenerGets(keyEvent(source, 1_050L, KeyEvent.KEY_RELEASED, 0, KeyEvent.VK_A, 'a'));
        listenerGets(second);
        listenerGets(keyEvent(source, 1_100L, KeyEvent.KEY_TYPED, 0, KeyEvent.VK_UNDEFINED, 'a'));
        listenerGets(keyEvent(source, 1_150L, KeyEvent.KEY_RELEASED, 0, KeyEvent.VK_A, 'a'));

        assertEquals(List.of(new Sent(PRESS, 'a', "a"), new Sent(PRESS, 'a', "a"), new Sent(RELEASE, 'a', "a"),
                new Sent(RELEASE, 'a', "a")), sentKeyEvents());
        // The times tell the events apart: both presses went with their reports, before the first release.
        assertEquals(List.of(1_000L, 1_100L, 1_050L, 1_150L), sentTimestamps());
    }

    /**
     * Checks: each modifier of a key press reaches the native layer as its own flag, and only that one: no
     * modifier, each of Shift, Control, Alt, Meta and AltGr alone, Control with Shift, and Control with Alt.
     * <p>
     * Why (ATK, wrapper): the native layer builds the {@code state} of the ATK key event from the five flags of
     * {@code AtkKeyEvent}, one bit for each, see {@code key_dispatch_handler}. The keysym of a key with Control
     * comes from the modifiers too, see {@code keyWithControlHasTheKeysymOfTheKey}, and a right keysym does not
     * prove that the flag of Control went on. The test checks the flags that must be off as well, so a mixed-up
     * mask or a flag of the previous event shows.
     */
    @Test
    void eachModifierReachesTheNativeLayerAsItsOwnFlag() throws Exception {
        assertModifiers(0);
        assertModifiers(InputEvent.SHIFT_DOWN_MASK, "isShiftKeyDown");
        assertModifiers(InputEvent.CTRL_DOWN_MASK, "isCtrlKeyDown");
        assertModifiers(InputEvent.ALT_DOWN_MASK, "isAltKeyDown");
        assertModifiers(InputEvent.META_DOWN_MASK, "isMetaKeyDown");
        assertModifiers(InputEvent.ALT_GRAPH_DOWN_MASK, "isAltGrKeyDown");
        assertModifiers(InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK, "isCtrlKeyDown", "isShiftKeyDown");
        assertModifiers(InputEvent.CTRL_DOWN_MASK | InputEvent.ALT_DOWN_MASK, "isCtrlKeyDown", "isAltKeyDown");
    }

    /** The flags of the modifiers in {@code AtkKeyEvent}. */
    private static final List<String> MODIFIER_FLAGS =
            List.of("isShiftKeyDown", "isCtrlKeyDown", "isAltKeyDown", "isMetaKeyDown", "isAltGrKeyDown");

    /** Sends the press of F1 with {@code modifiers} and checks that exactly the flags {@code on} are set. */
    private void assertModifiers(int modifiers, String... on) throws Exception {
        bridge.clear();
        listenerGets(keyEvent(KeyEvent.KEY_PRESSED, modifiers, KeyEvent.VK_F1, KeyEvent.CHAR_UNDEFINED));
        assertModifierFlags(sentKeyEvent(), on);
    }

    private static void assertModifierFlags(AtkKeyEvent sent, String... on) throws Exception {
        List<String> expected = List.of(on);
        for (String flag : MODIFIER_FLAGS) {
            assertEquals(expected.contains(flag), field(sent, flag), () -> flag + " for the modifiers " + expected);
        }
    }

    /**
     * Checks: the key press of a character outside the BMP joined from its two typed events keeps the modifiers
     * of the events: AltGr is on, and the other flags are off.
     * <p>
     * Why (wrapper): the wrapper sends the pair with the second event and builds the key event from it with the
     * joined code point, see {@code sendTypedCharacter}; the modifiers must come along. The other tests of pairs
     * have no modifiers, so they would not see the flags getting lost.
     */
    @Test
    void surrogatePairKeepsItsModifiers() throws Exception {
        JLabel source = onEdt(JLabel::new);
        int altGr = InputEvent.ALT_GRAPH_DOWN_MASK;

        listenerGets(keyEvent(source, 1_000L, KeyEvent.KEY_TYPED, altGr, KeyEvent.VK_UNDEFINED, '\uD83D'));
        listenerGets(keyEvent(source, 1_000L, KeyEvent.KEY_TYPED, altGr, KeyEvent.VK_UNDEFINED, '\uDE00'));

        assertEquals(List.of(new Sent(PRESS, 0x0101F600, "\uD83D\uDE00")), sentKeyEvents());
        assertModifierFlags(sentKeyEvent(), "isAltGrKeyDown");
    }

    /**
     * Checks: Enter on the numeric keypad has the keysym {@code KP_Enter}, 0xff8d, and the main Enter
     * {@code Return}, 0xff0d, although both type "\n".
     * <p>
     * Why (ATK, Orca, wrapper): {@code GNOMEKeyMapping} tells the keys by the code and the location of the key, and
     * an assistive technology gives the keys of the keypad commands of their own: Orca reads the keypad keys as
     * flat review commands. The way of a typed Enter, which finds the key by its character, must not make every
     * Enter the main one.
     */
    @Test
    void enterOnTheKeypadKeepsItsOwnKeysym() throws Exception {
        JLabel source = onEdt(JLabel::new);

        assertKeysym(0xFF0D, "Return", keyEvent(source, 1_000L, KeyEvent.KEY_PRESSED, 0, KeyEvent.VK_ENTER, '\n',
                KeyEvent.KEY_LOCATION_STANDARD));
        assertKeysym(0xFF8D, "KP_Enter", keyEvent(source, 1_010L, KeyEvent.KEY_PRESSED, 0, KeyEvent.VK_ENTER, '\n',
                KeyEvent.KEY_LOCATION_NUMPAD));
    }

    /**
     * Checks: the left and the right Shift and Control have the keysyms of their side, for the press and the
     * release: {@code Shift_L} 0xffe1 and {@code Shift_R} 0xffe2, {@code Control_L} 0xffe3 and {@code Control_R}
     * 0xffe4.
     * <p>
     * Why (wrapper): {@code GNOMEKeyMapping} adds an offset for the location to the code of the key. Without a
     * location a modifier is the right one there; a lost location would make every left key a right one, and
     * the release of a key must have the keysym of its press.
     */
    @Test
    void leftAndRightModifiersHaveTheKeysymsOfTheirSide() throws Exception {
        assertKeysymOfLocatedKey(0xFFE1, "Shift_L", KeyEvent.VK_SHIFT, KeyEvent.KEY_LOCATION_LEFT);
        assertKeysymOfLocatedKey(0xFFE2, "Shift_R", KeyEvent.VK_SHIFT, KeyEvent.KEY_LOCATION_RIGHT);
        assertKeysymOfLocatedKey(0xFFE3, "Control_L", KeyEvent.VK_CONTROL, KeyEvent.KEY_LOCATION_LEFT);
        assertKeysymOfLocatedKey(0xFFE4, "Control_R", KeyEvent.VK_CONTROL, KeyEvent.KEY_LOCATION_RIGHT);
    }

    /** Sends the press and the release of the key at {@code location} and checks the keysym of both. */
    private void assertKeysymOfLocatedKey(int keysym, String name, int keyCode, int location) throws Exception {
        bridge.clear();
        JLabel source = onEdt(JLabel::new);

        listenerGets(keyEvent(source, 1_000L, KeyEvent.KEY_PRESSED, 0, keyCode, KeyEvent.CHAR_UNDEFINED, location));
        listenerGets(keyEvent(source, 1_050L, KeyEvent.KEY_RELEASED, 0, keyCode, KeyEvent.CHAR_UNDEFINED, location));

        assertEquals(List.of(new Sent(PRESS, keysym, name), new Sent(RELEASE, keysym, name)), sentKeyEvents(),
                () -> "events of " + name);
    }

    /** Passes {@code event} to the wrapper and checks the keysym and the string of the event that it sends. */
    private void assertKeysym(int keysym, String string, KeyEvent event) throws Exception {
        bridge.clear();
        listenerGets(event);

        AtkKeyEvent sent = sentKeyEvent();
        assertEquals(keysym, field(sent, "keyval"), "keyval");
        assertEquals(string, field(sent, "string"), "string");
    }

    /** The type of {@code AtkKeyEvent} for a press, {@code ATK_KEY_EVENT_PRESS}. */
    private static final int PRESS = 0;

    /** The type of {@code AtkKeyEvent} for a release, {@code ATK_KEY_EVENT_RELEASE}. */
    private static final int RELEASE = 1;

    /** A key event as the native layer gets it: its type, its keysym and its string. */
    private record Sent(int type, int keyval, String string) {
    }

    /** The key events that reached the native layer, in their order. */
    private List<Sent> sentKeyEvents() throws Exception {
        List<Sent> sent = new ArrayList<>();
        for (RecordingNativeBridge.Call call : bridge.calls("dispatchKeyEvent")) {
            AtkKeyEvent event = (AtkKeyEvent) call.args().get(0);
            sent.add(new Sent((int) field(event, "type"), (int) field(event, "keyval"),
                    (String) field(event, "string")));
        }
        return sent;
    }

    /** The times of the key events that reached the native layer, in their order. */
    private List<Long> sentTimestamps() throws Exception {
        List<Long> timestamps = new ArrayList<>();
        for (RecordingNativeBridge.Call call : bridge.calls("dispatchKeyEvent")) {
            timestamps.add((Long) field((AtkKeyEvent) call.args().get(0), "timestamp"));
        }
        return timestamps;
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

    /** A key event of {@code source} at the time {@code when}, for the tests of rows of events of one component. */
    private static KeyEvent keyEvent(JLabel source, long when, int id, int modifiers, int keyCode, char keyChar)
            throws Exception {
        return onEdt(() -> new KeyEvent(source, id, when, modifiers, keyCode, keyChar));
    }

    /** A key event as above at the key location {@code location}; a typed event has only an unknown location. */
    private static KeyEvent keyEvent(JLabel source, long when, int id, int modifiers, int keyCode, char keyChar,
            int location) throws Exception {
        return onEdt(() -> new KeyEvent(source, id, when, modifiers, keyCode, keyChar, location));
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
