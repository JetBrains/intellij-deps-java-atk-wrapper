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
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.awt.Dimension;
import java.awt.image.BufferedImage;
import java.lang.ref.Reference;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import javax.accessibility.AccessibleContext;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import org.junit.jupiter.api.Test;

/**
 * The upcalls of an image after a garbage collection, and the Swing objects that the wrapper holds weakly.
 * <p>
 * The wrapper holds the context and the interface objects of Swing weakly, so that the native layer, which holds
 * the wrapper objects, does not keep a component alive. A test holds the context, as the component does in a
 * window, and then runs a full garbage collection, which clears every object that only a weak reference reaches.
 */
class CollectedInterfaceTest extends AtkTestBase {

    // IJPL-264051

    /**
     * Checks: the image of a label keeps its description and the size of its icon after a garbage collection.
     * <p>
     * Why (Swing, wrapper): {@code AccessibleJLabel.getAccessibleIcon} returns a new {@code AccessibleIcon[]} on
     * every call, which nothing but the weak reference of {@code AtkImage} held. After the next garbage collection
     * the image had no description, and its size fell back to the bounds of the label. {@code AtkImage} now asks
     * the context for its icons in every upcall.
     */
    @Test
    void labelImageKeepsItsIconAfterGarbageCollection() throws Exception {
        AccessibleContext context = onEdt(() -> new JLabel(icon("Folder")).getAccessibleContext());
        Object image = atkImage(context);

        collectGarbage();

        assertEquals("Folder", invoke(image, "get_image_description"));
        assertEquals(new Dimension(3, 2), invoke(image, "get_image_size"));
        Reference.reachabilityFence(context);
    }

    /**
     * Checks: the image of a button keeps the description of its icon after a garbage collection.
     * <p>
     * Why (Swing, wrapper): {@code AccessibleAbstractButton.getAccessibleIcon} builds a new array on every call too,
     * so the image of every button with an icon lost its description the same way as a label.
     */
    @Test
    void buttonImageKeepsItsIconAfterGarbageCollection() throws Exception {
        AccessibleContext context = onEdt(() -> new JButton(icon("Save")).getAccessibleContext());
        Object image = atkImage(context);

        collectGarbage();

        assertEquals("Save", invoke(image, "get_image_description"));
        Reference.reachabilityFence(context);
    }

    /**
     * Checks: the image of a label gives the description of the icon that the label has now, after the label got
     * another icon.
     * <p>
     * Why (wrapper): the image asks the context for its icons in every upcall, so it follows {@code setIcon}; the
     * array that it kept before could only give the icon of the moment the image was created, as long as the
     * array lived.
     */
    @Test
    void labelImageFollowsANewIcon() throws Exception {
        JLabel label = onEdt(() -> new JLabel(icon("Folder")));
        Object image = atkImage(onEdt(label::getAccessibleContext));

        onEdt(() -> {
            label.setIcon(icon("File"));
            return null;
        });

        assertEquals("File", invoke(image, "get_image_description"));
        Reference.reachabilityFence(label);
    }

    /**
     * Checks: a label gives a new array of icons on every call, which a garbage collection clears at once.
     * <p>
     * Why (Swing): this runs no wrapper code. It pins the reason for asking the context for the icons in every
     * upcall: if Swing keeps the array, a weak reference to it would stay while the context lives.
     */
    @Test
    void precondition_labelBuildsItsIconsAnewOnEveryCall() throws Exception {
        AccessibleContext label = onEdt(() -> new JLabel(icon("Folder")).getAccessibleContext());
        onEdt(() -> {
            assertNotSame(label.getAccessibleIcon(), label.getAccessibleIcon());
            return null;
        });
        WeakReference<Object> icons = onEdt(() -> new WeakReference<>(label.getAccessibleIcon()));

        collectGarbage();

        assertNull(icons.get(), "the icons of the label stayed reachable");
        Reference.reachabilityFence(label);
    }

    /**
     * Checks: an HTML pane gives a new text on every call, and the pane keeps each of them reachable, also after
     * it got another document.
     * <p>
     * Why (Swing): this runs no wrapper code. {@code AtkText} and {@code AtkHypertext} keep the text of a context
     * weakly, and for an HTML pane it is a new {@code JEditorPaneAccessibleHypertextSupport} on every call. It
     * stays because it is an {@code AccessibleJTextComponent}, whose constructor adds it to the caret listeners of
     * the pane. If Swing stops doing that, the text of an HTML pane is lost at the next garbage collection, and
     * those classes need to get it from the context again, as {@code AtkImage} does with its icons.
     */
    @Test
    void precondition_htmlPaneKeepsEveryTextItGives() throws Exception {
        JEditorPane pane = onEdt(() -> new JEditorPane("text/html", "<html><body>Old</body></html>"));
        AccessibleContext context = onEdt(pane::getAccessibleContext);
        onEdt(() -> {
            assertNotSame(context.getAccessibleText(), context.getAccessibleText());
            return null;
        });
        WeakReference<Object> text = onEdt(() -> new WeakReference<>(context.getAccessibleText()));
        onEdt(() -> {
            pane.setDocument(pane.getEditorKit().createDefaultDocument());
            pane.setText("<html><body>New</body></html>");
            return null;
        });

        collectGarbage();

        assertNotNull(text.get(), "the text of the HTML pane was collected while the pane lives");
        Reference.reachabilityFence(pane);
    }

    private static ImageIcon icon(String description) {
        return new ImageIcon(new BufferedImage(3, 2, BufferedImage.TYPE_INT_ARGB), description);
    }

    private static Object atkImage(AccessibleContext context) throws Exception {
        Object image = invokeStatic(AtkImage.class, "create_atk_image", new Class<?>[] {AccessibleContext.class},
                context);
        assertNotNull(image);
        return image;
    }

    /**
     * Runs full garbage collections until an object that only a weak reference reaches is cleared. A full
     * collection clears all such objects at once, the ones of the wrapper too. Fails when no collection ran.
     */
    private static void collectGarbage() throws InterruptedException {
        WeakReference<Object> probe = new WeakReference<>(new Object());
        for (int i = 0; i < 50 && probe.get() != null; i++) {
            System.gc();
            Thread.sleep(10);
        }
        assertNull(probe.get(), "no garbage collection cleared a weakly reachable object");
    }

    /** Calls an upcall of {@code AtkImage} from the test thread, as the native layer calls it from GLib. */
    private static Object invoke(Object image, String upcall) throws ReflectiveOperationException {
        Method method = AtkImage.class.getDeclaredMethod(upcall);
        method.setAccessible(true);
        return method.invoke(image);
    }
}
