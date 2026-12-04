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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Rectangle;
import java.lang.reflect.Method;
import java.util.List;
import javax.accessibility.AccessibleContext;
import javax.accessibility.AccessibleState;
import javax.swing.JTextArea;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The offsets of the {@code AtkText} and {@code AtkEditableText} upcalls for a text with a character outside the
 * Basic Multilingual Plane, and the insertion event of such a character.
 * <p>
 * ATK counts a text in characters, Swing in the {@code char}s of a Java {@code String}, where the emoji
 * U+1F600 takes two. Every offset, length and range that crosses between them is converted, and an emoji is never
 * split. The texts put the emoji before the part that a test reads, so that an unconverted offset lands one
 * character off. These tests pin behavior that is correct: the conversion of the caret event, of the text
 * changes without a snapshot, of the hyperlinks, of the ranges at the end of the text and of an empty text are
 * tested where they are fixed.
 */
class TextOffsetsTest extends AtkTestBase {

    private static final String EMOJI = "😀";

    /** Three characters for ATK and four {@code char}s for Swing: "B" is the character 2 and the {@code char} 3. */
    private static final String TEXT = "A" + EMOJI + "B";

    /**
     * The text of the tests of words, sentences and lines. The emoji is the character 0, so every word after it
     * starts one character before its {@code char} index: "there" is the characters 5 to 10, "Next" 17 to 21.
     */
    private static final String SENTENCES = EMOJI + " Hi there. Bye.\nNext";

    private static final int PARENT = AtkCoordType.PARENT;

    private JTextArea area;
    private AccessibleContext areaContext;

    /** A text of {@code StringSequence} as the native layer reads it: the text and its character offsets. */
    private record Sequence(String text, int start, int end) {
    }

    @AfterEach
    void removeListener() throws Exception {
        if (areaContext != null) {
            onEdt(() -> {
                areaContext.removePropertyChangeListener(AtkWrapper.propertyChangeListener);
                return null;
            });
        }
    }

    /** Creates an editable text area with {@code text} and a size, so that Swing computes character bounds. */
    private AccessibleContext area(String text) throws Exception {
        return onEdt(() -> {
            area = new JTextArea(text);
            area.setSize(400, 200);
            areaContext = area.getAccessibleContext();
            return areaContext;
        });
    }

    private String areaText() throws Exception {
        // Waits for the work that the upcalls of AtkEditableText post with invokeLater.
        return onEdt(() -> area.getText());
    }

    private static Object atkText(AccessibleContext context) throws ReflectiveOperationException {
        Object text = invokeStatic(AtkText.class, "create_atk_text", new Class<?>[] {AccessibleContext.class}, context);
        assertNotNull(text, "create_atk_text failed for " + context);
        return text;
    }

    private static Object atkEditableText(AccessibleContext context) throws ReflectiveOperationException {
        Object text = invokeStatic(AtkEditableText.class, "create_atk_editable_text",
                new Class<?>[] {AccessibleContext.class}, context);
        assertNotNull(text, "create_atk_editable_text failed for " + context);
        return text;
    }

    /** Calls an upcall from the test thread, as the native layer calls it from the GLib thread. */
    private static Object call(Object target, String upcall, Class<?>[] parameterTypes, Object... args)
            throws ReflectiveOperationException {
        Method method = target.getClass().getDeclaredMethod(upcall, parameterTypes);
        method.setAccessible(true);
        return method.invoke(target, args);
    }

    private static Object callInt(Object target, String upcall, int... args) throws ReflectiveOperationException {
        Class<?>[] types = new Class<?>[args.length];
        Object[] values = new Object[args.length];
        for (int i = 0; i < args.length; i++) {
            types[i] = int.class;
            values[i] = args[i];
        }
        return call(target, upcall, types, values);
    }

    private static Sequence sequence(Object target, String upcall, int offset, int unit)
            throws ReflectiveOperationException {
        Object sequence = callInt(target, upcall, offset, unit);
        assertNotNull(sequence, upcall + " returned no text at offset " + offset);
        return new Sequence((String) component(sequence, "str"), (int) component(sequence, "start_offset"),
                (int) component(sequence, "end_offset"));
    }

    private static Object component(Object sequence, String name) throws ReflectiveOperationException {
        Method accessor = sequence.getClass().getDeclaredMethod(name);
        accessor.setAccessible(true);
        return accessor.invoke(sequence);
    }

    /** The characters {@code start} to {@code end} of {@code text}, counted in code points. */
    private static String characters(String text, int start, int end) {
        return text.substring(text.offsetByCodePoints(0, start), text.offsetByCodePoints(0, end));
    }

    // AtkText: text and characters

    /**
     * Checks: {@code get_text} reads a range of characters: the emoji is the range 1 to 2, "B" the range 2 to 3,
     * the end -1 is the end of the text, a negative start is the start of the text and an end past the text is its
     * end.
     * <p>
     * Why (ATK, wrapper): ATK gives the range in characters and the native layer passes it on. Without the
     * conversion to {@code char}s, the range 1 to 2 would be half of the emoji, which has no UTF-8 form.
     */
    @Test
    void getTextReadsRangesOfCharacters() throws Exception {
        Object text = atkText(area(TEXT));

        assertEquals(EMOJI, callInt(text, "get_text", 1, 2));
        assertEquals("B", callInt(text, "get_text", 2, 3));
        assertEquals(EMOJI + "B", callInt(text, "get_text", 1, -1));
        assertEquals(TEXT, callInt(text, "get_text", 0, -1));
        assertEquals("A" + EMOJI, callInt(text, "get_text", -5, 2));
        assertEquals(EMOJI + "B", callInt(text, "get_text", 1, 100));
    }

    /**
     * Checks: {@code get_character_count} counts the emoji as one character, {@code get_character_at_offset}
     * gives its code point at the offset 1 and "B" at the offset 2, and an offset at or past the end gives 0.
     * <p>
     * Why (ATK, wrapper): a screen reader reads a text character by character up to the count. A count in
     * {@code char}s would give one character more than ATK finds, and the code point at the offset 1 would be a
     * surrogate.
     */
    @Test
    void charactersAreCodePoints() throws Exception {
        Object text = atkText(area(TEXT));

        assertEquals(3, callInt(text, "get_character_count"));
        assertEquals((int) 'A', callInt(text, "get_character_at_offset", 0));
        assertEquals(EMOJI.codePointAt(0), callInt(text, "get_character_at_offset", 1));
        assertEquals((int) 'B', callInt(text, "get_character_at_offset", 2));
        assertEquals(0, callInt(text, "get_character_at_offset", 3));
    }

    // AtkText: the caret and the selection

    /**
     * Checks: {@code set_caret_offset} and {@code get_caret_offset} count characters: the offset 2, between the
     * emoji and "B", is the {@code char} index 3 in Swing and comes back as 2; an offset past the end puts the
     * caret at the end.
     * <p>
     * Why (ATK, wrapper): an assistive technology moves the caret to the offset of a word that it found with
     * {@code get_string_at_offset}. Without the conversion the caret would land inside the emoji or one
     * character too early.
     */
    @Test
    void caretOffsetCountsCharacters() throws Exception {
        Object text = atkText(area(TEXT));

        assertEquals(true, callInt(text, "set_caret_offset", 2));
        assertEquals(3, onEdt(() -> area.getCaretPosition()));
        assertEquals(2, callInt(text, "get_caret_offset"));

        assertEquals(true, callInt(text, "set_caret_offset", 100));
        assertEquals(4, onEdt(() -> area.getCaretPosition()));
        assertEquals(3, callInt(text, "get_caret_offset"));
    }

    /**
     * Checks: {@code set_selection} and {@code add_selection} select a range of characters, and
     * {@code get_n_selections} and {@code get_selection} report it in characters, with the selected text: the
     * range 1 to 3 is the emoji and "B", the {@code char}s 1 to 4.
     * <p>
     * Why (ATK, wrapper): Orca reads the selected text and its offsets to present a selection. Without the
     * conversion the selection would start inside the emoji, and its offsets would point past "B".
     */
    @Test
    void selectionCountsCharacters() throws Exception {
        Object text = atkText(area(TEXT));

        assertEquals(true, callInt(text, "set_selection", 0, 1, 3));
        assertEquals(List.of(1, 4), onEdt(() -> List.of(area.getSelectionStart(), area.getSelectionEnd())));
        assertEquals(1, callInt(text, "get_n_selections"));
        assertEquals(new Sequence(EMOJI + "B", 1, 3), selection(text));

        assertEquals(true, callInt(text, "remove_selection", 0));
        assertEquals(0, callInt(text, "get_n_selections"));

        assertEquals(true, callInt(text, "add_selection", 1, 2));
        assertEquals(new Sequence(EMOJI, 1, 2), selection(text));
    }

    private static Sequence selection(Object text) throws ReflectiveOperationException {
        Object sequence = callInt(text, "get_selection");
        assertNotNull(sequence, "get_selection returned no selection");
        return new Sequence((String) component(sequence, "str"), (int) component(sequence, "start_offset"),
                (int) component(sequence, "end_offset"));
    }

    // AtkText: geometry

    /**
     * Checks: {@code get_character_extents} of the emoji covers the whole glyph, up to where "B" starts, and
     * {@code get_offset_at_point} gives back the character offset of the emoji and of "B" for a point in them.
     * <p>
     * Why (Swing, wrapper): Swing gives the bounds and the index of a {@code char}. The offset 2 is "B", the
     * {@code char} 3; unconverted, it would be the second half of the emoji. A point on "B" is the {@code char}
     * index 3 in Swing and must come back as the character 2, or a screen reader would review the wrong
     * character under the mouse.
     */
    @Test
    void geometryCountsCharacters() throws Exception {
        Object text = atkText(area(TEXT));

        Rectangle emoji = (Rectangle) callInt(text, "get_character_extents", 1, PARENT);
        Rectangle b = (Rectangle) callInt(text, "get_character_extents", 2, PARENT);
        assertNotNull(emoji, "no bounds for the emoji");
        assertNotNull(b, "no bounds for B");
        assertTrue(emoji.width > 0, "the emoji has no width: " + emoji);
        // Swing rounds the advance of each glyph, so "B" can start one pixel inside the bounds of the emoji.
        assertTrue(Math.abs(emoji.x + emoji.width - b.x) <= 1,
                "B does not start where the emoji ends: " + emoji + ", " + b);
        assertNull(callInt(text, "get_character_extents", 3, PARENT));

        assertEquals(1, callInt(text, "get_offset_at_point", emoji.x + 1, emoji.y + emoji.height / 2, PARENT));
        assertEquals(2, callInt(text, "get_offset_at_point", b.x + 1, b.y + b.height / 2, PARENT));
    }

    // AtkText: words, sentences and lines

    /**
     * Checks: {@code get_string_at_offset} gives the character, the word, the sentence and the line at an offset
     * behind the emoji, with their character offsets, and its text is the text between them.
     * <p>
     * Why (ATK, Orca, wrapper): Orca reads a text by these units and moves on from the end offset it got. The
     * boundaries come from Swing and {@code BreakIterator} in {@code char}s; unconverted, every unit after the
     * emoji would be reported one character too far, and Orca would skip or repeat a character.
     */
    @Test
    void stringAtOffsetCountsCharacters() throws Exception {
        Object text = atkText(area(SENTENCES));

        assertEquals(new Sequence(EMOJI, 0, 1), sequence(text, "get_string_at_offset", 0, AtkTextGranularity.CHAR));
        assertEquals(new Sequence("t", 5, 6), sequence(text, "get_string_at_offset", 5, AtkTextGranularity.CHAR));
        assertEquals(new Sequence("there", 5, 10),
                sequence(text, "get_string_at_offset", 7, AtkTextGranularity.WORD));
        assertEquals(new Sequence("Next", 17, 21),
                sequence(text, "get_string_at_offset", 18, AtkTextGranularity.WORD));
        assertUnitIsItsText(sequence(text, "get_string_at_offset", 7, AtkTextGranularity.SENTENCE), 0);
        assertUnitIsItsText(sequence(text, "get_string_at_offset", 13, AtkTextGranularity.SENTENCE), 12);
        assertUnitIsItsText(sequence(text, "get_string_at_offset", 7, AtkTextGranularity.LINE), 0);
        assertEquals(new Sequence("Next", 17, 21), sequence(text, "get_string_at_offset", 18, AtkTextGranularity.LINE));
        assertNull(callInt(text, "get_string_at_offset", 22, AtkTextGranularity.CHAR));
    }

    /**
     * Checks: {@code get_string_at_offset} gives the paragraph at an offset behind the emoji with its character
     * offsets; a paragraph ends at a blank line.
     * <p>
     * Why (wrapper): the wrapper finds paragraphs itself, by searching for {@code "\n\n"} in {@code char}s, and
     * converts the result on the same path as the other units.
     */
    @Test
    void paragraphAtOffsetCountsCharacters() throws Exception {
        Object text = atkText(area(EMOJI + " One.\n\nTwo"));

        assertEquals(new Sequence(EMOJI + " One.", 0, 6),
                sequence(text, "get_string_at_offset", 2, AtkTextGranularity.PARAGRAPH));
        assertEquals(new Sequence("Two", 8, 11),
                sequence(text, "get_string_at_offset", 9, AtkTextGranularity.PARAGRAPH));
    }

    /**
     * Checks: the deprecated {@code get_text_at_offset} gives the character, the word, the sentence and the line
     * at an offset behind the emoji with their character offsets, for the start and the end boundaries.
     * <p>
     * Why (ATK, wrapper): the AT-SPI bridge still serves {@code GetTextAtOffset} with it for older clients, and it
     * converts its boundaries on its own path, apart from {@code get_string_at_offset}.
     */
    @Test
    void textAtOffsetCountsCharacters() throws Exception {
        Object text = atkText(area(SENTENCES));

        assertEquals(new Sequence(EMOJI, 0, 1), sequence(text, "get_text_at_offset", 0, AtkTextBoundary.CHAR));
        assertEquals(new Sequence("t", 5, 6), sequence(text, "get_text_at_offset", 5, AtkTextBoundary.CHAR));
        assertEquals(new Sequence("there", 5, 10), sequence(text, "get_text_at_offset", 7, AtkTextBoundary.WORD_START));
        assertEquals(new Sequence("there", 5, 10), sequence(text, "get_text_at_offset", 7, AtkTextBoundary.WORD_END));
        assertUnitIsItsText(sequence(text, "get_text_at_offset", 13, AtkTextBoundary.SENTENCE_START), 12);
        assertUnitIsItsText(sequence(text, "get_text_at_offset", 13, AtkTextBoundary.SENTENCE_END), 12);
        assertEquals(new Sequence("Next", 17, 21),
                sequence(text, "get_text_at_offset", 18, AtkTextBoundary.LINE_START));
        assertEquals(new Sequence("Next", 17, 21), sequence(text, "get_text_at_offset", 18, AtkTextBoundary.LINE_END));
    }

    /**
     * Asserts that a unit starts at the character {@code start} and that its text is the text between its
     * offsets, so that its end offset counts characters too.
     */
    private static void assertUnitIsItsText(Sequence unit, int start) {
        assertEquals(start, unit.start(), "the start of " + unit);
        assertTrue(unit.end() > unit.start(), "an empty unit: " + unit);
        assertEquals(characters(SENTENCES, unit.start(), unit.end()), unit.text(), "the text of " + unit);
    }

    // AtkEditableText

    /**
     * Checks: {@code insert_text} inserts at a character offset: the offset 2 is between the emoji and "B", for an
     * ASCII text and for an emoji.
     * <p>
     * Why (ATK, wrapper): an assistive technology such as a dictation tool inserts at the caret offset that ATK
     * reported. Unconverted, the offset 2 would split the emoji, which leaves two unpaired surrogates in the text.
     */
    @Test
    void insertTextInsertsAtACharacterOffset() throws Exception {
        Object editable = atkEditableText(area(TEXT));

        call(editable, "insert_text", new Class<?>[] {String.class, int.class}, "x", 2);
        assertEquals("A" + EMOJI + "xB", areaText());

        call(editable, "insert_text", new Class<?>[] {String.class, int.class}, EMOJI, 1);
        assertEquals("A" + EMOJI + EMOJI + "xB", areaText());
    }

    /**
     * Checks: {@code delete_text} removes a range of characters: the range 1 to 2 is the whole emoji, and the
     * range 1 to 2 of the result is "B".
     * <p>
     * Why (ATK, wrapper): unconverted, the range 1 to 2 would remove one surrogate of the emoji and leave the
     * other one in the text.
     */
    @Test
    void deleteTextRemovesARangeOfCharacters() throws Exception {
        Object editable = atkEditableText(area(TEXT + "C"));

        callInt(editable, "delete_text", 1, 2);
        assertEquals("ABC", areaText());

        callInt(editable, "delete_text", 1, 2);
        assertEquals("AC", areaText());
    }

    /**
     * Checks: {@code cut_text} removes a range of characters, and {@code paste_text} inserts what it cut at a
     * character offset: the emoji cut from the range 1 to 2 goes behind "B", the offset 2 of "AB".
     * <p>
     * Why (Swing, wrapper): both convert their offsets to {@code char}s before they call Swing. A headless JDK
     * gives Swing a clipboard of the application instead of the system clipboard, so the cut text comes back in
     * the paste.
     */
    @Test
    void cutAndPasteUseCharacterOffsets() throws Exception {
        Object editable = atkEditableText(area(TEXT));

        callInt(editable, "cut_text", 1, 2);
        assertEquals("AB", areaText());

        callInt(editable, "paste_text", 2);
        assertEquals("AB" + EMOJI, areaText());
    }

    /**
     * Checks: {@code set_text_contents} sets a text with emoji as it is, and the text reads back with a character
     * count of one per emoji.
     * <p>
     * Why (wrapper): the native layer converts the UTF-8 of ATK to a Java string through UTF-16; the Java layer
     * must pass it to Swing unchanged.
     */
    @Test
    void setTextContentsKeepsCharactersOutsideTheBmp() throws Exception {
        AccessibleContext context = area("old");
        Object editable = atkEditableText(context);

        call(editable, "set_text_contents", new Class<?>[] {String.class}, EMOJI + EMOJI + "!");
        assertEquals(EMOJI + EMOJI + "!", areaText());
        assertEquals(3, callInt(atkText(context), "get_character_count"));
    }

    // The insertion event

    /**
     * Checks: after the text got the focus, the insertion of an emoji behind "A" reaches the native layer as
     * {@code text_insert} at the offset 1 with the length 1 and the emoji as its text, and an insertion behind
     * it at the offset 2.
     * <p>
     * Why (Swing, ATK, wrapper): Swing reports the insertion with its {@code char} offset only, and the wrapper
     * takes the text and the character offsets from its snapshot of the text. In {@code char}s the emoji would
     * have the length 2, and every change behind it would point one character too far.
     */
    @Test
    void insertionOfAnEmojiCountsItAsOneCharacter() throws Exception {
        AccessibleContext context = area("AB");
        onEdt(() -> {
            context.addPropertyChangeListener(AtkWrapper.propertyChangeListener);
            context.firePropertyChange(AccessibleContext.ACCESSIBLE_STATE_PROPERTY, null, AccessibleState.FOCUSED);
            return null;
        });
        bridge.clear();

        onEdt(() -> {
            area.getDocument().insertString(1, EMOJI, null);
            area.getDocument().insertString(3, "x", null);
            return null;
        });

        assertEquals(List.of(
                        RecordingNativeBridge.Call.of("emitSignal", context,
                                AtkSignal.TEXT_PROPERTY_CHANGED_INSERT, new Object[] {1, 1, EMOJI}),
                        RecordingNativeBridge.Call.of("emitSignal", context,
                                AtkSignal.TEXT_PROPERTY_CHANGED_INSERT, new Object[] {2, 1, "x"})),
                bridge.calls("emitSignal").stream()
                        .filter(call -> !call.args().get(0).equals(AtkSignal.TEXT_CARET_MOVED))
                        .toList());
    }
}
