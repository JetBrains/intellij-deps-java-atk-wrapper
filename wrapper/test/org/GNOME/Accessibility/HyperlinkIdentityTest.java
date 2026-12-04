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

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.lang.reflect.Method;
import javax.accessibility.AccessibleContext;
import javax.swing.JEditorPane;
import org.junit.jupiter.api.Test;

/**
 * The {@code AtkHyperlink} objects that the {@code get_link} upcall of {@code AtkHypertext} returns. The native
 * layer keeps the ATK object of a link index while the upcall returns the same Java object for it, and it replaces
 * the ATK object when the Java object changes; see {@code jaw_hypertext_get_link} in {@code jni/src/jawhypertext.c}.
 */
class HyperlinkIdentityTest extends AtkTestBase {

    private static final String TWO_LINKS =
            "<html><body><a href=\"https://example.com/one\">one</a> <a href=\"https://example.com/two\">two</a>"
                    + "</body></html>";

    // IJPL-264051

    /**
     * Checks: two {@code get_link} calls for the same link return the same {@code AtkHyperlink}.
     * <p>
     * Why (ATK, wrapper): {@code atk_hypertext_get_link} returns its link without a reference of the caller, so the
     * native layer owns every link it returns. It keeps one ATK object per link index and gives it back while the
     * upcall returns the same Java object. A new Java object on every call made it create a new ATK object every
     * time, and before it kept them, every read of a link over AT-SPI leaked an ATK object and a JNI global
     * reference.
     */
    @Test
    void sameLinkGivesTheSameObject() throws Exception {
        Object hypertext = hypertext(htmlPane(TWO_LINKS));

        assertSame(link(hypertext, 0), link(hypertext, 0));
    }

    /**
     * Checks: two different links of a hypertext have different {@code AtkHyperlink} objects, and so does the link
     * of an index after the document changed.
     * <p>
     * Why (Swing, wrapper): the native layer replaces the ATK object of an index when the Java object differs, so
     * the cache must not give one link the object of another. Swing builds new {@code AccessibleHyperlink} objects
     * for a changed document, and the new link at the index is another link, with its own text and URI.
     */
    @Test
    void otherLinkGivesAnotherObject() throws Exception {
        JEditorPane pane = onEdt(() -> new JEditorPane("text/html", TWO_LINKS));
        Object hypertext = hypertext(onEdt(pane::getAccessibleContext));
        Object first = link(hypertext, 0);

        assertNotSame(first, link(hypertext, 1));

        onEdt(() -> {
            pane.setText("<html><body><a href=\"https://example.com/three\">three</a></body></html>");
            return null;
        });
        assertNotSame(first, link(hypertext, 0));
    }

    private static AccessibleContext htmlPane(String html) throws Exception {
        return onEdt(() -> new JEditorPane("text/html", html).getAccessibleContext());
    }

    private static Object hypertext(AccessibleContext context) throws Exception {
        Object hypertext = invokeStatic(AtkHypertext.class, "create_atk_hypertext",
                new Class<?>[] {AccessibleContext.class}, context);
        assertNotNull(hypertext);
        return hypertext;
    }

    private static Object link(Object hypertext, int index) throws ReflectiveOperationException {
        Method getLink = AtkHypertext.class.getDeclaredMethod("get_link", int.class);
        getLink.setAccessible(true);
        Object link = getLink.invoke(hypertext, index);
        assertNotNull(link, "the link " + index);
        return link;
    }
}
