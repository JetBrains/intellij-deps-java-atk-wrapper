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
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.CRC32;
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
     * Checks: each of the nine characters with two rows in the table has the keysym that
     * {@code gdk_unicode_to_keyval} returns for it.
     * <p>
     * Why (ATK, wrapper): the table of GDK 3.24.49 has two rows with different keysyms for nine characters, and
     * the binary search of GDK finds one of them, which depends on the steps of the search. The wrapper searches
     * the same table with the same steps; another search, or a table without the rows that no search finds, would
     * give the other keysym. The expected keysyms come from the algorithm of GDK run over its table.
     */
    @Test
    void characterWithTwoRowsHasTheKeysymThatGdkFinds() {
        int[][] characterAndKeysym = {
                {0x20A9, 0x20a9}, // WON SIGN
                {0x2227, 0x08de}, // LOGICAL AND
                {0x2228, 0x08df}, // LOGICAL OR
                {0x2229, 0x0bc3}, // INTERSECTION
                {0x222A, 0x08dd}, // UNION
                {0x2282, 0x08da}, // SUBSET OF
                {0x2283, 0x08db}, // SUPERSET OF
                {0x2502, 0x09f8}, // BOX DRAWINGS LIGHT VERTICAL
                {0x25CB, 0x0bcf}, // WHITE CIRCLE
        };
        for (int[] pair : characterAndKeysym) {
            assertEquals(pair[1], UnicodeKeysyms.keysymOf(pair[0]), String.format("keysym of U+%04X", pair[0]));
        }
    }

    /**
     * Checks: the characters at the edges of the ranges of {@code keysymOf} have the keysyms of
     * {@code gdk_unicode_to_keyval}: the first and the last printable character of both parts of Latin-1, U+0100
     * right behind Latin-1, the last character of the table and the one behind it, and the first and the last
     * character outside the BMP.
     * <p>
     * Why (ATK, wrapper): an off-by-one at an edge gives a character the keysym of the next range: U+00FF the
     * keysym of the table, U+318E the keysym 0x01000000 plus its code point, or U+318F a row of the table. A code
     * point outside the BMP must not be cut to the 16 bits of a {@code char} when the search compares it with the
     * table, and 0x01000000 plus U+10FFFF still fits the 25 bits of a keysym of X11. The expected keysyms come
     * from the algorithm of GDK run over its table.
     */
    @Test
    void charactersAtTheEdgesOfTheRangesHaveTheKeysymsOfGdk() {
        int[][] characterAndKeysym = {
                {0x0020, 0x0020},
                {0x007E, 0x007E},
                {0x00A0, 0x00A0},
                {0x00FF, 0x00FF},
                {0x0100, 0x03c0}, // LATIN CAPITAL LETTER A WITH MACRON, Amacron
                {0x318E, 0x0ef7}, // the last row of the table
                {0x318F, 0x0100318F},
                {0x10000, 0x01010000},
                {0x10FFFF, 0x0110FFFF},
        };
        for (int[] pair : characterAndKeysym) {
            assertEquals(pair[1], UnicodeKeysyms.keysymOf(pair[0]), String.format("keysym of U+%04X", pair[0]));
        }
    }

    /**
     * Checks: the keysyms of all characters of the BMP have the CRC-32 of the keysyms that
     * {@code gdk_unicode_to_keyval} of GTK 3.24.49 gives them, each as a big-endian 32-bit integer, in the order
     * of the code points.
     * <p>
     * Why (ATK, wrapper): the tests of single characters see only the rows they name. A row that is changed,
     * removed, added or moved changes the keysym of some character, also when it is another keysym of the same
     * character, which a comparison through {@code gdk_keyval_to_unicode} would not see. The CRC-32 was computed
     * from the table in {@code gdk/gdkkeyuni.c} of GTK 3.24.49 with the algorithm of
     * {@code gdk_unicode_to_keyval}, not from {@code UnicodeKeysyms}, by {@code wrapper/test/unicode_keysyms.py};
     * a call of {@code gdk_unicode_to_keyval} of GTK 3.24.49 for every character gives the same value. A change of
     * the table to another version of GDK changes this value on purpose: compute it again with the script from that
     * version. When the value differs, the test writes the keysyms of {@code UnicodeKeysyms} to a file in the format
     * of {@code unicode_keysyms.py dump}, so that a diff names the first character that differs.
     */
    @Test
    void keysymsOfTheBmpAreTheOnesOfGdk3_24_49() throws IOException {
        CRC32 crc = new CRC32();
        ByteBuffer keysym = ByteBuffer.allocate(Integer.BYTES).order(ByteOrder.BIG_ENDIAN);
        for (int character = 0; character <= 0xFFFF; character++) {
            keysym.clear();
            keysym.putInt(UnicodeKeysyms.keysymOf(character));
            crc.update(keysym.array());
        }

        if (crc.getValue() != 0xe5546966L) {
            StringBuilder dump = new StringBuilder();
            for (int character = 0; character <= 0xFFFF; character++) {
                dump.append(String.format("%04x %x%n", character, UnicodeKeysyms.keysymOf(character)));
            }
            Path file = Files.createTempFile("unicode-keysyms-", ".txt");
            Files.writeString(file, dump);
            fail(String.format("the CRC-32 is 0x%08x, not 0xe5546966; compare %s with the output of"
                    + " wrapper/test/unicode_keysyms.py dump", crc.getValue(), file));
        }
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
