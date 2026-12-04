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

import java.awt.Rectangle;
import java.lang.reflect.Method;
import javax.accessibility.AccessibleContext;
import javax.accessibility.AccessibleExtendedText;
import javax.swing.JTextField;
import org.junit.jupiter.api.Test;

/**
 * The bounds that the {@code get_range_extents} upcall of {@code AtkText} reports for a range of characters, which
 * starts at an ATK offset and ends before another one. The tests use coordinates relative to the parent, which is
 * the location of the component, (0, 0) for a field without a parent, so the bounds are the ones that Swing
 * reports for the characters of the component.
 */
class RangeExtentsTest extends AtkTestBase {

    // IJPL-264051

    /** U+1F600, a character outside the Basic Multilingual Plane: one ATK character, two {@code char}s. */
    private static final String EMOJI = "😀";

    /** A text field with {@code text} and a size, so that Swing computes the bounds of its characters. */
    private static AccessibleContext field(String text) throws Exception {
        return onEdt(() -> {
            JTextField field = new JTextField(text);
            field.setSize(400, 30);
            return field.getAccessibleContext();
        });
    }

    /** Calls {@code get_range_extents} from the test thread, as the native layer calls it from the GLib thread. */
    private static Rectangle rangeExtents(AccessibleContext context, int start, int end) throws Exception {
        AtkText text = (AtkText) invokeStatic(AtkText.class, "create_atk_text",
                new Class<?>[] {AccessibleContext.class}, context);
        assertNotNull(text, "create_atk_text failed for " + context);
        Method method = AtkText.class.getDeclaredMethod("get_range_extents", int.class, int.class, int.class);
        method.setAccessible(true);
        return (Rectangle) method.invoke(text, start, end, AtkCoordType.PARENT);
    }

    /** The bounds that Swing reports for the character that starts at the {@code char} index {@code index}. */
    private static Rectangle characterBounds(AccessibleContext context, int index) throws Exception {
        return onEdt(() -> context.getAccessibleText().getCharacterBounds(index));
    }

    private static int right(Rectangle bounds) {
        return bounds.x + bounds.width;
    }

    /**
     * Checks: a range that ends at the end of the text has the bounds from the left edge of its first character to
     * the right edge of its last one, also when the last character is outside the BMP.
     * <p>
     * Why (Swing, wrapper): {@code AccessibleExtendedText.getTextBounds} takes an exclusive end, but
     * {@code JTextComponent} rejects an end at the end of the text and returns null, so the wrapper used to report
     * no bounds for the whole text and for every range that contains its last character. A screen reader or a
     * magnifier that highlights the text being read then has nothing to show for the end of a line or a field.
     */
    @Test
    void rangeThatEndsAtTheEndOfTheTextHasBounds() throws Exception {
        AccessibleContext context = field("AB" + EMOJI);

        Rectangle bounds = rangeExtents(context, 0, 3);

        assertNotNull(bounds, "the bounds of the whole text");
        Rectangle first = characterBounds(context, 0);
        Rectangle emoji = characterBounds(context, 2);
        assertEquals(first.x, bounds.x, "the left edge of the first character");
        assertEquals(right(emoji), right(bounds), "the right edge of the emoji");
    }

    /**
     * Checks: the range of only the last character of the text has the bounds of that character.
     * <p>
     * Why (Swing, wrapper): the range starts at the last character, so there is no text before it whose bounds
     * {@code getTextBounds} could give; the bounds are the ones of the character alone. Before the fix, the range
     * had no bounds, see {@link #rangeThatEndsAtTheEndOfTheTextHasBounds}.
     */
    @Test
    void lastCharacterHasItsOwnBounds() throws Exception {
        AccessibleContext context = field("AB" + EMOJI);

        assertEquals(characterBounds(context, 2), rangeExtents(context, 2, 3));
    }

    /**
     * Checks: a range that ends before the end of the text has the bounds that {@code getTextBounds} gives for it:
     * from the left edge of its first character to the right edge of its last one, not of the character after it.
     * <p>
     * Why (Swing, wrapper): the end of {@code getTextBounds} is exclusive, like the end of an ATK range, so the
     * wrapper passes the end on and joins bounds only at the end of the text. Passing the last character instead
     * of the end, as for an inclusive end, would leave the last character of every range out.
     */
    @Test
    void rangeBeforeTheEndKeepsTheBoundsOfSwing() throws Exception {
        AccessibleContext context = field("ABC");

        Rectangle bounds = rangeExtents(context, 0, 2);

        Rectangle expected = onEdt(() ->
                ((AccessibleExtendedText) context.getAccessibleText()).getTextBounds(0, 2));
        assertEquals(expected, bounds);
        assertEquals(right(characterBounds(context, 1)), right(bounds), "the right edge of the second character");
    }

    /**
     * Checks: the range of a character outside the BMP inside the text has the bounds of that character: the ATK
     * offsets 1 and 2 of "A", emoji, "B" are the {@code char}s 1 and 3.
     * <p>
     * Why (Swing, wrapper): Swing counts the emoji as two {@code char}s and ATK as one character, so the wrapper
     * converts both ends of the range. Without the conversion of the end, the range would end in the middle of
     * the emoji.
     */
    @Test
    void rangeOfACharacterOutsideTheBmpHasItsBounds() throws Exception {
        AccessibleContext context = field("A" + EMOJI + "B");

        Rectangle bounds = rangeExtents(context, 1, 2);

        Rectangle emoji = characterBounds(context, 1);
        assertNotNull(bounds, "the bounds of the emoji");
        assertEquals(emoji.x, bounds.x, "the left edge of the emoji");
        assertEquals(right(emoji), right(bounds), "the right edge of the emoji");
    }

    /**
     * Checks: an empty range at the end of the text has no bounds.
     * <p>
     * Why (wrapper): an empty range has no character to bound, and the joining of bounds at the end of the text
     * applies only to a range with a last character.
     */
    @Test
    void emptyRangeAtTheEndHasNoBounds() throws Exception {
        assertNull(rangeExtents(field("AB"), 2, 2));
    }

    /**
     * Checks: for a text that itself gives bounds for a range up to its end, {@code get_range_extents} returns those
     * bounds, also when the text gives no bounds for a single character.
     * <p>
     * Why (Swing, wrapper): only {@code JTextComponent} rejects a range that ends at the end of its text, and the
     * wrapper joins the bounds of the last character for it. A component with another implementation of
     * {@code AccessibleExtendedText} can answer the whole range, and the way around must not replace its answer or
     * depend on its {@code getCharacterBounds}.
     */
    @Test
    void textThatGivesBoundsUpToItsEndKeepsThem() throws Exception {
        Rectangle boundsOfTheText = new Rectangle(7, 3, 120, 16);
        AccessibleContext context = onEdt(() -> new JTextField("AB") {
            @Override
            public AccessibleContext getAccessibleContext() {
                if (accessibleContext == null) {
                    accessibleContext = new AccessibleJTextField() {
                        @Override
                        public Rectangle getTextBounds(int startIndex, int endIndex) {
                            return endIndex == getCharCount() ? new Rectangle(boundsOfTheText) : null;
                        }

                        @Override
                        public Rectangle getCharacterBounds(int index) {
                            return null;
                        }
                    };
                }
                return accessibleContext;
            }
        }.getAccessibleContext());

        assertEquals(boundsOfTheText, rangeExtents(context, 0, 2));
    }
}
