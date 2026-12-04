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
import javax.accessibility.AccessibleContext;
import javax.accessibility.AccessibleText;
import javax.swing.JEditorPane;
import javax.swing.JTextArea;
import javax.swing.text.JTextComponent;
import org.junit.jupiter.api.Test;

/**
 * The line that the {@code get_string_at_offset} and {@code get_text_at_offset} upcalls of {@code AtkText} report
 * for an offset, for a text that starts with a line break that Swing does not draw.
 */
class TextLineTest extends AtkTestBase {

    private static final String MESSAGE = "Copy finished without errors.";
    private static final String HTML = "<html><head></head><body>" + MESSAGE + "</body></html>";

    /** A line of text as the native layer gets it: the text and its code point offsets. */
    private record Line(String text, int start, int end) {
    }

    /** Creates a read-only HTML pane with a layout, as a pane has in a window. */
    private static AccessibleContext htmlPaneContext(String html, boolean withLayout) throws Exception {
        return onEdt(() -> {
            JEditorPane pane = new JEditorPane();
            pane.setContentType("text/html");
            pane.setEditable(false);
            pane.setText(html);
            if (withLayout) {
                giveLayout(pane);
            }
            return pane.getAccessibleContext();
        });
    }

    /** Swing computes the bounds of a character only for a component with a size. */
    private static void giveLayout(JTextComponent component) {
        component.setSize(400, 200);
    }

    private static AtkText atkText(AccessibleContext context) throws ReflectiveOperationException {
        AtkText text = (AtkText) invokeStatic(AtkText.class, "create_atk_text",
                new Class<?>[] {AccessibleContext.class}, context);
        assertNotNull(text, "create_atk_text failed for " + context);
        return text;
    }

    /** Calls a line upcall from the test thread, as the native layer calls it from the GLib thread. */
    private static Line line(AccessibleContext context, String upcall, int offset, int unit)
            throws ReflectiveOperationException {
        Line line = lineOrNull(context, upcall, offset, unit);
        assertNotNull(line, upcall + " returned no text at offset " + offset);
        return line;
    }

    /** Calls a line upcall as {@link #line} does, and returns null when the upcall returns no text. */
    private static Line lineOrNull(AccessibleContext context, String upcall, int offset, int unit)
            throws ReflectiveOperationException {
        Method method = AtkText.class.getDeclaredMethod(upcall, int.class, int.class);
        method.setAccessible(true);
        Object sequence = method.invoke(atkText(context), offset, unit);
        if (sequence == null) {
            return null;
        }
        return new Line((String) component(sequence, "str"), (int) component(sequence, "start_offset"),
                (int) component(sequence, "end_offset"));
    }

    private static Object component(Object sequence, String name) throws ReflectiveOperationException {
        Method accessor = sequence.getClass().getDeclaredMethod(name);
        accessor.setAccessible(true);
        return accessor.invoke(sequence);
    }

    private static Line lineAt(AccessibleContext context, int offset) throws ReflectiveOperationException {
        return line(context, "get_string_at_offset", offset, AtkTextGranularity.LINE);
    }

    /**
     * Checks: the text of a Swing HTML pane starts with a line break before the text of its body, and the bounds
     * of this line break have no height, while the first character of the body has a height. The test runs no
     * wrapper code.
     * <p>
     * Why (Swing): {@code HTMLDocument} keeps the {@code head} element as a paragraph of one line break at
     * offset 0, and the views of the {@code head} have no size. The wrapper finds a line break that is not on the
     * screen by the missing height of its bounds.
     */
    @Test
    void precondition_htmlTextStartsWithLineBreakWithoutHeight() throws Exception {
        AccessibleContext context = htmlPaneContext(HTML, true);

        onEdt(() -> {
            AccessibleText text = context.getAccessibleText();
            assertEquals("\n", text.getAtIndex(AccessibleText.CHARACTER, 0));
            assertEquals(MESSAGE.substring(0, 1), text.getAtIndex(AccessibleText.CHARACTER, 1));
            Rectangle lineBreakBounds = text.getCharacterBounds(0);
            assertNotNull(lineBreakBounds);
            assertEquals(0, lineBreakBounds.height);
            assertTrue(text.getCharacterBounds(1).height > 0);
            return null;
        });
    }

    /**
     * Checks: for offset 0 of an HTML pane, {@code get_string_at_offset} with the line granularity returns the
     * first line of the body, from offset 0 to the end of that line.
     * <p>
     * Why (Swing, Orca): the caret of an HTML pane that was not edited is at offset 0, before the line break of
     * the {@code head} element. The wrapper ends a line at each line break, so the line at the caret was empty.
     * Orca 50 speaks the line at the caret when a text gets the focus, and said only the role of a read-only HTML
     * pane.
     * <p>
     * May change when: Swing stops keeping the {@code head} element in the text of the document. The text then
     * starts with the body, and the line needs no correction.
     */
    @Test
    void lineAtStartOfHtmlTextIsFirstLineOfBody() throws Exception {
        AccessibleContext context = htmlPaneContext(HTML, true);

        assertEquals(new Line("\n" + MESSAGE, 0, MESSAGE.length() + 1), lineAt(context, 0));
    }

    /**
     * Checks: the deprecated {@code get_text_at_offset} upcall returns the same first line for offset 0 of an HTML
     * pane, for the boundary types of a line start and of a line end.
     * <p>
     * Why (ATK): the AT-SPI bridge answers {@code GetTextAtOffset} with this upcall, and a client that does not
     * use {@code GetStringAtOffset} reads the line at the caret through it.
     */
    @Test
    void deprecatedLineAtStartOfHtmlTextIsFirstLineOfBody() throws Exception {
        AccessibleContext context = htmlPaneContext(HTML, true);
        Line firstLine = new Line("\n" + MESSAGE, 0, MESSAGE.length() + 1);

        assertEquals(firstLine, line(context, "get_text_at_offset", 0, AtkTextBoundary.LINE_START));
        assertEquals(firstLine, line(context, "get_text_at_offset", 0, AtkTextBoundary.LINE_END));
    }

    /**
     * Checks: an offset in the first line of the body of an HTML pane has the same line as offset 0.
     * <p>
     * Why (wrapper, Orca): the lines of a text do not overlap. Orca compares the range of the line at the old
     * and at the new caret offset to decide whether the caret is on a new line.
     */
    @Test
    void offsetInFirstLineOfBodyHasSameLineAsStartOfHtmlText() throws Exception {
        AccessibleContext context = htmlPaneContext(HTML, true);

        assertEquals(lineAt(context, 0), lineAt(context, 1));
        assertEquals(lineAt(context, 0), lineAt(context, MESSAGE.length()));
    }

    /**
     * Checks: the second paragraph of an HTML pane is a line of its own, without the line break that ends the
     * first paragraph.
     * <p>
     * Why (wrapper): only the line breaks at the start of the text that are not on the screen stop being the end
     * of a line. A line break between two paragraphs still ends a line.
     */
    @Test
    void secondParagraphOfHtmlTextIsLineOfItsOwn() throws Exception {
        AccessibleContext context = htmlPaneContext("<html><body><p>First</p><p>Second</p></body></html>", true);

        assertEquals(new Line("\nFirst", 0, 6), lineAt(context, 0));
        assertEquals(new Line("Second", 7, 13), lineAt(context, 7));
    }

    /**
     * Checks: an empty first line of a text area stays a line of its own: the line at offset 0 is empty, and the
     * second line starts after the line break.
     * <p>
     * Why (Swing, wrapper): the line break of an empty line is on the screen, and its bounds have the height of
     * the line. The wrapper must not join such a line with the next one, or a screen reader skips the empty line.
     */
    @Test
    void emptyFirstLineOfTextAreaStaysLineOfItsOwn() throws Exception {
        AccessibleContext context = onEdt(() -> {
            JTextArea area = new JTextArea("\nSecond line");
            giveLayout(area);
            return area.getAccessibleContext();
        });

        assertEquals(new Line("", 0, 0), lineAt(context, 0));
        assertEquals(new Line("Second line", 1, 12), lineAt(context, 1));
    }

    /**
     * Checks: for an HTML pane without a size, the upcall returns the empty line at offset 0 and does not fail.
     * <p>
     * Why (Swing): Swing computes no bounds of a character for a component without a size
     * ({@code AccessibleJTextComponent.getCharacterBounds} returns null). The wrapper then cannot tell whether
     * the line break is on the screen and keeps it as the end of a line. A component with the focus has a size.
     */
    @Test
    void htmlPaneWithoutSizeKeepsLineBreakAtStart() throws Exception {
        AccessibleContext context = htmlPaneContext(HTML, false);

        assertNull(onEdt(() -> context.getAccessibleText().getCharacterBounds(0)));
        assertEquals(new Line("", 0, 0), lineAt(context, 0));
    }

    /**
     * Checks: the text of an empty HTML pane is one line from offset 0 to its end, the line break of the
     * {@code head} element, for offset 0 and for the offset at the end of the text.
     * <p>
     * Why (Swing, wrapper, Orca): the text of an empty {@code HTMLDocument} is that line break alone, and the
     * line break is not on the screen. A line that it does not end reaches the end of the text. The line contains
     * offset 0, where the caret is: Orca rejects a line that does not contain the offset it asked for.
     */
    @Test
    void emptyHtmlTextIsOneLineWithTheLineBreakAtStart() throws Exception {
        AccessibleContext context = htmlPaneContext("<html><head></head><body></body></html>", true);
        Line onlyLine = new Line("\n", 0, 1);

        assertEquals(onlyLine, lineAt(context, 0));
        assertEquals(onlyLine, lineAt(context, 1));
    }

    /**
     * Checks: an empty first paragraph of an HTML pane stays a line of its own: the line at offset 0 ends before
     * the line break of that paragraph, and the next paragraph is the next line.
     * <p>
     * Why (Swing, wrapper): the line break of an empty paragraph is on the screen, and its bounds have the height
     * of the line. Only the line break of the {@code head} element before it does not end a line, so the empty
     * paragraph is the first line, as in {@link #emptyFirstLineOfTextAreaStaysLineOfItsOwn}.
     */
    @Test
    void emptyFirstParagraphOfHtmlTextStaysLineOfItsOwn() throws Exception {
        AccessibleContext context = htmlPaneContext("<html><head></head><body><p></p><p>Second</p></body></html>",
                true);

        assertEquals(new Line("\n", 0, 1), lineAt(context, 0));
        assertEquals(new Line("Second", 2, 8), lineAt(context, 2));
    }

    /**
     * Checks: an offset before the start or behind the end of the text of an HTML pane has no line for either
     * upcall, and the offset at the end of the text has the last line.
     * <p>
     * Why (ATK, wrapper): the line upcalls of ATK return no text for an offset outside the text, and a line that
     * the wrapper joins with the line break at the start must not reach past the text. The caret of a text
     * stands at its end after the user went there, and Orca asks for the line at that offset.
     */
    @Test
    void offsetsOutsideTheHtmlTextHaveNoLine() throws Exception {
        AccessibleContext context = htmlPaneContext(HTML, true);
        int end = MESSAGE.length() + 1;

        for (int offset : new int[] {-1, end + 1}) {
            assertNull(lineOrNull(context, "get_string_at_offset", offset, AtkTextGranularity.LINE));
            assertNull(lineOrNull(context, "get_text_at_offset", offset, AtkTextBoundary.LINE_START));
        }
        assertEquals(new Line("\n" + MESSAGE, 0, end), lineAt(context, end));
    }
}
