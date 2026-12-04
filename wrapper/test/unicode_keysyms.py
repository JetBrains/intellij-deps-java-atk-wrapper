#!/usr/bin/env python3
"""The reference of UnicodeKeysyms and UnicodeKeysymsTest, made from gdk/gdkkeyuni.c of GTK.

The table of UnicodeKeysyms is gdk_unicode_to_keysym_tab of GTK 3.24.49, and its search follows the one of
gdk_unicode_to_keyval. This script reads the table from a gdkkeyuni.c and runs that algorithm, so the values do not
come from the Java code that the tests check.

    unicode_keysyms.py crc  GDKKEYUNI_C   the CRC-32 of keysymsOfTheBmpAreTheOnesOfGdk3_24_49
    unicode_keysyms.py dump GDKKEYUNI_C   "code point keysym" in hex for U+0000 to U+FFFF, one per line, the format
                                          of the file that the test writes when the CRC-32 differs; compare the two
                                          with diff to find the first code point that differs
    unicode_keysyms.py table GDKKEYUNI_C  the rows of UnicodeKeysyms.TABLE

gdkkeyuni.c of GTK 3.24.49: https://gitlab.gnome.org/GNOME/gtk/-/raw/3.24.49/gdk/gdkkeyuni.c
"""
import re
import struct
import sys
import zlib


def read_table(path):
    source = open(path, encoding='utf-8').read()
    table = source[source.index('gdk_unicode_to_keysym_tab'):]
    table = table[:table.index('};')]
    return [(int(ucs, 16), int(keysym, 16))
            for keysym, ucs in re.findall(r'\{\s*0x([0-9a-fA-F]+),\s*0x([0-9a-fA-F]+)\s*\}', table)]


def keysym_of(rows, character):
    """gdk_unicode_to_keyval: Latin-1, then the binary search of GDK, then 0x01000000 plus the code point."""
    if 0x20 <= character <= 0x7e or 0xa0 <= character <= 0xff:
        return character
    low, high = 0, len(rows) - 1
    while high >= low:
        middle = (low + high) // 2
        if rows[middle][0] < character:
            low = middle + 1
        elif rows[middle][0] > character:
            high = middle - 1
        else:
            return rows[middle][1]
    return character | 0x01000000


def main():
    if len(sys.argv) != 3 or sys.argv[1] not in ('crc', 'dump', 'table'):
        sys.exit(__doc__)
    command, path = sys.argv[1:]
    rows = read_table(path)
    if command == 'crc':
        crc = 0
        for character in range(0x10000):
            crc = zlib.crc32(struct.pack('>i', keysym_of(rows, character)), crc)
        print('0x%08x' % crc)
    elif command == 'dump':
        for character in range(0x10000):
            print('%04x %x' % (character, keysym_of(rows, character)))
    else:
        for i in range(0, len(rows), 6):
            print('            ' + ' '.join('0x%04x, 0x%04x,' % row for row in rows[i:i + 6]))


if __name__ == '__main__':
    main()
