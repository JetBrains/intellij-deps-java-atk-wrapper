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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import javax.accessibility.AccessibleContext;
import javax.swing.JTextField;
import org.junit.jupiter.api.Test;

/**
 * The upcalls of {@code AtkText} and {@code AtkEditableText} for an empty text and for an empty range: the place
 * where an assistive technology inserts text into an empty field, the caret of an empty field, and the text of an
 * empty range. The upcalls run on the test thread, as the native layer calls them from the GLib thread.
 */
class EmptyTextTest extends AtkTestBase {

    // IJPL-264051

    /** U+1F600, a character outside the Basic Multilingual Plane: one ATK character, two {@code char}s. */
    private static final String EMOJI = "😀";

    private static JTextField field(String text) throws Exception {
        return onEdt(() -> new JTextField(text));
    }

    private static AtkText atkText(JTextField field) throws Exception {
        AtkText text = (AtkText) invokeStatic(AtkText.class, "create_atk_text",
                new Class<?>[] {AccessibleContext.class}, field.getAccessibleContext());
        assertNotNull(text, "create_atk_text failed");
        return text;
    }

    private static AtkEditableText atkEditableText(JTextField field) throws Exception {
        AtkEditableText text = (AtkEditableText) invokeStatic(AtkEditableText.class, "create_atk_editable_text",
                new Class<?>[] {AccessibleContext.class}, field.getAccessibleContext());
        assertNotNull(text, "create_atk_editable_text failed");
        return text;
    }

    /** Calls {@code insert_text} and waits for the insertion, which the wrapper posts to the EDT. */
    private static void insertText(JTextField field, String text, int offset) throws Exception {
        Method method = AtkEditableText.class.getDeclaredMethod("insert_text", String.class, int.class);
        method.setAccessible(true);
        method.invoke(atkEditableText(field), text, offset);
        onEdt(() -> null);
    }

    private static boolean setCaretOffset(JTextField field, int offset) throws Exception {
        Method method = AtkText.class.getDeclaredMethod("set_caret_offset", int.class);
        method.setAccessible(true);
        return (boolean) method.invoke(atkText(field), offset);
    }

    private static String getText(JTextField field, int start, int end) throws Exception {
        Method method = AtkText.class.getDeclaredMethod("get_text", int.class, int.class);
        method.setAccessible(true);
        return (String) method.invoke(atkText(field), start, end);
    }

    private static String textOf(JTextField field) throws Exception {
        return onEdt(field::getText);
    }

    /**
     * Checks: text that an assistive technology inserts at the offset 0 of an empty field is inserted.
     * <p>
     * Why (Swing, wrapper): the wrapper reads the whole text to convert the offset, and
     * {@code AccessibleJTextComponent.getTextRange(0, 0)} returns null, so for an empty field the wrapper had no
     * text and inserted nothing, while the native layer reported the position after the insertion. Voice control
     * and on-screen keyboards insert text this way, and the first text of an empty field was lost.
     */
    @Test
    void insertionIntoAnEmptyFieldInsertsTheText() throws Exception {
        JTextField field = field("");

        insertText(field, EMOJI, 0);

        assertEquals(EMOJI, textOf(field));
    }

    /**
     * Checks: text inserted at an offset past the end of a field is appended to the text.
     * <p>
     * Why (wrapper): the wrapper clamps the offset to the text, the native layer counts the position after the
     * insertion from the clamped offset, and both must agree; this test pins the Java half for a text that is
     * not empty, which worked before the fix too.
     */
    @Test
    void insertionPastTheEndAppendsTheText() throws Exception {
        JTextField field = field("A" + EMOJI);

        insertText(field, "B", 5);

        assertEquals("A" + EMOJI + "B", textOf(field));
    }

    /**
     * Checks: text inserted behind a character outside the BMP goes behind both of its {@code char}s: the ATK
     * offset 2 of "A", emoji, "B" is the {@code char} index 3.
     * <p>
     * Why (Swing, wrapper): Swing counts the emoji as two {@code char}s and ATK as one character. The conversion
     * of a position must stay the same for a text that is not empty when an empty one is accepted.
     */
    @Test
    void insertionBehindACharacterOutsideTheBmpKeepsItWhole() throws Exception {
        JTextField field = field("A" + EMOJI + "B");

        insertText(field, "x", 2);

        assertEquals("A" + EMOJI + "xB", textOf(field));
    }

    /**
     * Checks: the caret of an empty field can be set to the offset 0, and the upcall reports it as set.
     * <p>
     * Why (wrapper): the wrapper converted the offset as the offset of a character, which an empty text does not
     * have, so {@code set_caret_offset(0)} failed for an empty field, although 0 is the only caret position there.
     */
    @Test
    void caretOfAnEmptyFieldCanBeSetToTheStart() throws Exception {
        assertTrue(setCaretOffset(field(""), 0));
    }

    /**
     * Checks: the caret set to the ATK offset 2 of "A", emoji, "B" is at the {@code char} index 3, behind the
     * emoji.
     * <p>
     * Why (Swing, wrapper): the caret is a position between characters, and the emoji is two {@code char}s for
     * Swing. The new conversion of a position must keep that for a text that is not empty.
     */
    @Test
    void caretBehindACharacterOutsideTheBmpIsBehindBothChars() throws Exception {
        JTextField field = field("A" + EMOJI + "B");

        assertTrue(setCaretOffset(field, 2));

        assertEquals(3, (int) onEdt(field::getCaretPosition));
    }

    /**
     * Checks: the text of an empty range is an empty string, not null, also for the whole of an empty text.
     * <p>
     * Why (Swing, ATK): {@code atk_text_get_text} returns the text from the start offset up to, but not including,
     * the end offset, which for an empty range is the empty string. {@code getTextRange} of Swing returns null
     * for an empty range, and the wrapper passed it on, so the native layer returned no string.
     */
    @Test
    void textOfAnEmptyRangeIsTheEmptyString() throws Exception {
        assertEquals("", getText(field("A" + EMOJI + "B"), 1, 1));
        assertEquals("", getText(field(""), 0, -1));
    }

    /**
     * Checks: the text of a range that ends behind a character outside the BMP has the whole character.
     * <p>
     * Why (Swing, wrapper): a neighbor of {@link #textOfAnEmptyRangeIsTheEmptyString}: a range that is not empty
     * keeps its conversion to {@code char} indices.
     */
    @Test
    void textOfARangeWithACharacterOutsideTheBmpHasTheWholeCharacter() throws Exception {
        assertEquals(EMOJI + "B", getText(field("A" + EMOJI + "B"), 1, 3));
    }
}
