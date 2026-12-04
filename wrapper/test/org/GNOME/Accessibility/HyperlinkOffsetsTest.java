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
import javax.swing.JEditorPane;
import org.junit.jupiter.api.Test;

/**
 * The offsets of the links of a hypertext that the upcalls of {@code AtkHypertext} and {@code AtkHyperlink} report
 * and take: {@code get_start_index}, {@code get_end_index} and {@code get_link_index}.
 * <p>
 * Swing counts the text of an HTML pane in the {@code char}s of a Java {@code String}, where an emoji outside the
 * BMP takes two, and ATK counts characters. The HTML pane gives its text a line break at the start: the text of
 * {@code EMOJI + " <a>link</a> end"} is {@code "\n" + EMOJI + " link end"}, and the link is at the {@code char}s 4 to
 * 8 and at the characters 3 to 7.
 */
class HyperlinkOffsetsTest extends AtkTestBase {

    private static final String EMOJI = "😀";

    // IJPL-264051

    /**
     * Checks: behind an emoji, the start and the end of a link are character offsets: the link "link" after
     * "\n", the emoji and a space starts at 3 and ends at 7.
     * <p>
     * Why (Swing, ATK, wrapper): {@code AccessibleHyperlink.getStartIndex} and {@code getEndIndex} are indices into
     * the {@code char}s of the text, and the native layer passes the result to ATK as it is. ATK reads it as a
     * character offset, which every other upcall of the text reports, so an assistive technology that reads the
     * text of a link from these offsets would read one character too far for every emoji in front of it.
     */
    @Test
    void linkBehindEmojiHasCharacterOffsets() throws Exception {
        Object link = link(htmlPane(EMOJI + " <a href=\"https://example.com/\">link</a> end"));

        assertEquals(3, invokeInt(link, "get_start_index"));
        assertEquals(7, invokeInt(link, "get_end_index"));
    }

    /**
     * Checks: behind an emoji, {@code get_link_index} takes a character offset: the characters 3 to 6 of
     * "\n", emoji, " link end" belong to the link 0, and the space at 2 and the space at 7 belong to no link.
     * <p>
     * Why (Swing, ATK, wrapper): {@code AccessibleHypertext.getLinkIndex} takes an index into the {@code char}s of
     * the text, and the native layer passes it the character offset of ATK. Without the conversion, the character
     * offset 3, the "l" of the link, is the space in front of the link for Swing, and the last character of the
     * link belongs to no link.
     */
    @Test
    void linkIndexBehindEmojiTakesCharacterOffsets() throws Exception {
        Object hypertext = hypertext(htmlPane(EMOJI + " <a href=\"https://example.com/\">link</a> end"));

        assertEquals(-1, linkIndex(hypertext, 2));
        for (int offset = 3; offset < 7; offset++) {
            assertEquals(0, linkIndex(hypertext, offset), "the link index at " + offset);
        }
        assertEquals(-1, linkIndex(hypertext, 7));
    }

    /**
     * Checks: without a character outside the BMP, the offsets of a link are those of Swing, and an offset outside
     * the text belongs to no link: the link "link" after "\n", "A" and a space is at 3 to 7, and -1 and the offset
     * behind the last character give -1.
     * <p>
     * Why (wrapper): the conversion must leave a text of one {@code char} per character alone, and it must not move
     * an offset outside the text into it, where it could belong to a link.
     */
    @Test
    void linkWithoutEmojiKeepsTheOffsetsOfSwing() throws Exception {
        AccessibleContext pane = htmlPane("A <a href=\"https://example.com/\">link</a> end");
        Object link = link(pane);
        Object hypertext = hypertext(pane);

        assertEquals(3, invokeInt(link, "get_start_index"));
        assertEquals(7, invokeInt(link, "get_end_index"));
        assertEquals(0, linkIndex(hypertext, 3));
        assertEquals(-1, linkIndex(hypertext, -1));
        assertEquals(-1, linkIndex(hypertext, 11));
    }

    private static AccessibleContext htmlPane(String body) throws Exception {
        return onEdt(() -> new JEditorPane("text/html", "<html><body>" + body + "</body></html>")
                .getAccessibleContext());
    }

    private static Object hypertext(AccessibleContext context) throws Exception {
        Object hypertext = invokeStatic(AtkHypertext.class, "create_atk_hypertext",
                new Class<?>[] {AccessibleContext.class}, context);
        assertNotNull(hypertext);
        return hypertext;
    }

    /** The link 0 of the hypertext of {@code context}, as the {@code get_link} upcall gives it. */
    private static Object link(AccessibleContext context) throws Exception {
        Method getLink = AtkHypertext.class.getDeclaredMethod("get_link", int.class);
        getLink.setAccessible(true);
        Object link = getLink.invoke(hypertext(context), 0);
        assertNotNull(link);
        return link;
    }

    private static int linkIndex(Object hypertext, int offset) throws ReflectiveOperationException {
        Method method = AtkHypertext.class.getDeclaredMethod("get_link_index", int.class);
        method.setAccessible(true);
        return (int) method.invoke(hypertext, offset);
    }

    private static int invokeInt(Object link, String upcall) throws ReflectiveOperationException {
        Method method = AtkHyperlink.class.getDeclaredMethod(upcall);
        method.setAccessible(true);
        return (int) method.invoke(link);
    }
}
