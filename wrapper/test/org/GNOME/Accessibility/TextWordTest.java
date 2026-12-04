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

import java.lang.reflect.Method;
import javax.accessibility.AccessibleContext;
import javax.swing.JTextField;
import org.junit.jupiter.api.Test;

/**
 * The word that the upcalls {@code get_string_at_offset} with {@code AtkTextGranularity.WORD} and the deprecated
 * {@code get_text_at_offset} with {@code AtkTextBoundary.WORD_START} give for an offset between two words.
 */
class TextWordTest extends AtkTestBase {

    // IJPL-264051

    /** A word as the native layer gets it: the text and its character offsets. */
    private record Word(String text, int start, int end) {
    }

    /**
     * Checks: at the space right behind the first word of a text, both word upcalls give that first word.
     * <p>
     * Why (ATK, wrapper): ATK gives at an offset outside a word the word before it, the word that ends at or
     * before the offset. The wrapper looked for that word with {@code BreakIterator.preceding}, which skips the
     * word that ends at the offset, and found no word before the first one, so the upcalls returned no text.
     */
    @Test
    void wordAtTheSpaceBehindTheFirstWordIsTheFirstWord() throws Exception {
        AccessibleContext context = onEdt(() -> new JTextField("Hi there you").getAccessibleContext());

        assertEquals(new Word("Hi", 0, 2), word(context, "get_string_at_offset", 2, AtkTextGranularity.WORD));
        assertEquals(new Word("Hi", 0, 2), word(context, "get_text_at_offset", 2, AtkTextBoundary.WORD_START));
    }

    /**
     * Checks: at the space right behind a later word, both word upcalls give that word, not the word before it.
     * <p>
     * Why (ATK, wrapper): for the same reason as at the first word, {@code BreakIterator.preceding} skipped the
     * word that ends at the offset, and the wrapper gave the word before it: "Hi" at the space behind "there".
     */
    @Test
    void wordAtTheSpaceBehindALaterWordIsThatWord() throws Exception {
        AccessibleContext context = onEdt(() -> new JTextField("Hi there you").getAccessibleContext());

        assertEquals(new Word("there", 3, 8), word(context, "get_string_at_offset", 8, AtkTextGranularity.WORD));
        assertEquals(new Word("there", 3, 8), word(context, "get_text_at_offset", 8, AtkTextBoundary.WORD_START));
    }

    /**
     * Checks: at an offset inside a word or at its start, the word upcall gives that word.
     * <p>
     * Why (wrapper): such an offset has a word of its own, which the search for the word before the offset must
     * not replace; only an offset outside a word takes the word before it.
     */
    @Test
    void wordAtAnOffsetInsideAWordIsThatWord() throws Exception {
        AccessibleContext context = onEdt(() -> new JTextField("Hi there you").getAccessibleContext());

        assertEquals(new Word("Hi", 0, 2), word(context, "get_string_at_offset", 0, AtkTextGranularity.WORD));
        assertEquals(new Word("Hi", 0, 2), word(context, "get_string_at_offset", 1, AtkTextGranularity.WORD));
        assertEquals(new Word("there", 3, 8), word(context, "get_string_at_offset", 3, AtkTextGranularity.WORD));
        assertEquals(new Word("there", 3, 8), word(context, "get_string_at_offset", 5, AtkTextGranularity.WORD));
    }

    /** Calls a word upcall from the test thread, as the native layer calls it from the GLib thread. */
    private static Word word(AccessibleContext context, String upcall, int offset, int unit)
            throws ReflectiveOperationException {
        AtkText text = (AtkText) invokeStatic(AtkText.class, "create_atk_text",
                new Class<?>[] {AccessibleContext.class}, context);
        assertNotNull(text, "create_atk_text failed for " + context);
        Method method = AtkText.class.getDeclaredMethod(upcall, int.class, int.class);
        method.setAccessible(true);
        Object sequence = method.invoke(text, offset, unit);
        assertNotNull(sequence, upcall + " returned no word at offset " + offset);
        return new Word((String) component(sequence, "str"), (int) component(sequence, "start_offset"),
                (int) component(sequence, "end_offset"));
    }

    private static Object component(Object sequence, String name) throws ReflectiveOperationException {
        Method accessor = sequence.getClass().getDeclaredMethod(name);
        accessor.setAccessible(true);
        return accessor.invoke(sequence);
    }
}
