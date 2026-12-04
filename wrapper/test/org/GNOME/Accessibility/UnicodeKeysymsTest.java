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

import java.lang.reflect.Field;
import org.junit.jupiter.api.Test;

/**
 * The keysym that {@link UnicodeKeysyms} gives a character, and the table it takes from GDK.
 */
class UnicodeKeysymsTest {

    // IJPL-264051

    /**
     * Checks: the table is a list of pairs sorted by the character, and every keysym in it is one from the time
     * before Unicode, below 0x01000000.
     * <p>
     * Why (wrapper): {@code keysymOf} finds a character with a binary search, which misses characters in a table
     * that is not sorted. A row that someone adds at the end, or a keysym 0x01000000 plus a code point in the
     * table, would pass the tests of single characters.
     */
    @Test
    void tableIsSortedByCharacter() throws Exception {
        Field field = UnicodeKeysyms.class.getDeclaredField("TABLE");
        field.setAccessible(true);
        char[] table = (char[]) field.get(null);

        assertEquals(0, table.length % 2, "the table has pairs");
        for (int i = 2; i < table.length; i += 2) {
            assertTrue(table[i - 2] <= table[i], "the table is not sorted at the pair " + i / 2);
        }
        for (int i = 1; i < table.length; i += 2) {
            assertTrue(table[i] >= 0x100, "the keysym of the pair " + i / 2);
        }
    }

    /**
     * Checks: a character with two rows in the table has the keysym that {@code gdk_unicode_to_keyval} returns for
     * it: 0x20a9 for U+20A9, 0x8de for U+2227 and 0xbc3 for U+2229.
     * <p>
     * Why (ATK, wrapper): the table of GDK 3.24.49 has two rows with different keysyms for nine characters, and
     * the binary search of GDK finds one of them, which depends on the steps of the search. The wrapper searches
     * the same table with the same steps; another search, or a table without the rows that no search finds, would
     * give the other keysym. The expected keysyms come from the algorithm of GDK run over its table.
     */
    @Test
    void characterWithTwoRowsHasTheKeysymThatGdkFinds() {
        assertEquals(0x20a9, UnicodeKeysyms.keysymOf(0x20A9));
        assertEquals(0x8de, UnicodeKeysyms.keysymOf(0x2227));
        assertEquals(0xbc3, UnicodeKeysyms.keysymOf(0x2229));
    }

    /**
     * Checks: every printable character of Latin-1 is its own keysym, also the five that the table has a row for,
     * such as "." and "_".
     * <p>
     * Why (ATK, wrapper): {@code gdk_unicode_to_keyval} returns a character of Latin-1 before it searches the
     * table. The table has rows for five of them with other keysyms, which a search without that check would find.
     */
    @Test
    void printableCharacterOfLatin1IsItsOwnKeysym() {
        for (int character = 0x20; character <= 0xff; character++) {
            if (character > 0x7e && character < 0xa0) {
                continue;
            }
            assertEquals(character, UnicodeKeysyms.keysymOf(character), "keysym of " + (char) character);
        }
    }

    /**
     * Checks: a character outside the BMP has the keysym 0x01000000 plus its code point.
     * <p>
     * Why (ATK, wrapper): the table has no character from U+10000 on, and the keysyms of X11 for Unicode reach up
     * to U+10FFFF. The search compares a code point with the {@code char}s of the table and must not cut it to
     * 16 bits.
     */
    @Test
    void characterOutsideTheBmpHasItsUnicodeKeysym() {
        assertEquals(0x0101F600, UnicodeKeysyms.keysymOf(0x1F600));
    }
}
