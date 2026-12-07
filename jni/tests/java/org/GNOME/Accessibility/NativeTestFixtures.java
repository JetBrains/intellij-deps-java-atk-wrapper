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

import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.lang.reflect.InvocationTargetException;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import javax.accessibility.AccessibleContext;
import javax.accessibility.AccessibleExtendedText;
import javax.accessibility.AccessibleTable;
import javax.accessibility.AccessibleText;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JRootPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.JTree;
import javax.swing.SwingUtilities;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;

/**
 * The Swing components of the native unit tests in {@code jni/tests/}. The C tests call these methods through JNI
 * and get the {@link AccessibleContext} of a component, built on the EDT.
 * <p>
 * The returned contexts must stay reachable while a test uses their ATK objects: the disposer releases the native
 * resource of a context that the garbage collector finds. The C tests hold them as JNI local references, which
 * stay alive on the test thread.
 */
final class NativeTestFixtures {

    private NativeTestFixtures() {
    }

    /** Loads {@code libatk-wrapper.so}, so that the JVM calls {@code JNI_OnLoad} and binds the native methods. */
    static void loadLibrary(String path) {
        System.load(path);
    }

    static AccessibleContext button(String text) throws Exception {
        return onEdt(() -> new JButton(text).getAccessibleContext());
    }



    /** A label with the text {@code text}. */
    static AccessibleContext label(String text) throws Exception {
        return onEdt(() -> new JLabel(text).getAccessibleContext());
    }

    /** A button "OK" whose accessible description is {@code description}. */
    static AccessibleContext buttonWithDescription(String description) throws Exception {
        return onEdt(() -> {
            AccessibleContext context = new JButton("OK").getAccessibleContext();
            context.setAccessibleDescription(description);
            return context;
        });
    }

    /** A button "OK" whose only action has the description {@code description}. */
    static AccessibleContext buttonWithActionDescription(String description) throws Exception {
        return onEdt(() -> new JButton("OK") {
            @Override
            public AccessibleContext getAccessibleContext() {
                if (accessibleContext == null) {
                    accessibleContext = new AccessibleJButton() {
                        @Override
                        public String getAccessibleActionDescription(int i) {
                            return i == 0 ? description : null;
                        }
                    };
                }
                return accessibleContext;
            }
        }.getAccessibleContext());
    }

    /** A label with a 1×1 image icon whose description is {@code description}. */
    static AccessibleContext labelWithImageDescription(String description) throws Exception {
        return onEdt(() -> new JLabel(new ImageIcon(new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB), description))
                .getAccessibleContext());
    }

    /**
     * A table of one cell whose row 0 and column 0 have the accessible description {@code description}, through
     * {@link AccessibleTable#setAccessibleRowDescription} and {@link AccessibleTable#setAccessibleColumnDescription},
     * so that it does not depend on the header renderer.
     */
    static AccessibleContext tableWithDescriptions(String description) throws Exception {
        return onEdt(() -> {
            AccessibleContext context = new JTable(1, 1).getAccessibleContext();
            AccessibleTable table = context.getAccessibleTable();
            JLabel rowDescription = new JLabel();
            rowDescription.getAccessibleContext().setAccessibleDescription(description);
            table.setAccessibleRowDescription(0, rowDescription);
            JLabel columnDescription = new JLabel();
            columnDescription.getAccessibleContext().setAccessibleDescription(description);
            table.setAccessibleColumnDescription(0, columnDescription);
            return context;
        });
    }

    /**
     * The key event that the wrapper sends for the typed character {@code codePoint}: for a character outside the
     * BMP the event of its low surrogate, joined with the high surrogate before it, as {@code AtkWrapper} sends it.
     */
    static AtkKeyEvent typedKeyEvent(int codePoint) throws Exception {
        char keyChar = Character.isBmpCodePoint(codePoint) ? (char) codePoint : Character.lowSurrogate(codePoint);
        KeyEvent typed = onEdt(() -> new KeyEvent(new JLabel(), KeyEvent.KEY_TYPED, 1_000L, 0,
                KeyEvent.VK_UNDEFINED, keyChar));
        return new AtkKeyEvent(typed, codePoint);
    }

    /** An HTML editor pane whose only content is the link "Open" to {@code uri}. */
    static AccessibleContext htmlLink(String uri) throws Exception {
        return onEdt(() -> new JEditorPane("text/html", "<html><body><a href=\"" + uri + "\">Open</a></body></html>")
                .getAccessibleContext());
    }

    /** The accessible name of {@code context}, read on the EDT after the changes that are queued there. */
    static String accessibleName(AccessibleContext context) throws Exception {
        return onEdt(context::getAccessibleName);
    }

    /** The accessible description of {@code context}, read on the EDT after the changes that are queued there. */
    static String accessibleDescription(AccessibleContext context) throws Exception {
        return onEdt(context::getAccessibleDescription);
    }

    /** An editable text field with the text {@code text}. */
    static AccessibleContext textField(String text) throws Exception {
        return onEdt(() -> new JTextField(text).getAccessibleContext());
    }

    /**
     * The whole text of the text component of {@code context}, "" for an empty one, read on the EDT after the
     * changes that are queued there.
     */
    static String textOf(AccessibleContext context) throws Exception {
        return onEdt(() -> {
            AccessibleText text = context.getAccessibleText();
            int count = text.getCharCount();
            return count == 0 ? "" : ((AccessibleExtendedText) text).getTextRange(0, count);
        });
    }

    /** A combo box with the items "Left" and {@code selectedItem}, the second one selected, labeled by a label. */
    static AccessibleContext labeledComboBox(String label, String selectedItem) throws Exception {
        return onEdt(() -> {
            JComboBox<String> comboBox = new JComboBox<>(new String[] {"Left", selectedItem});
            comboBox.setSelectedIndex(1);
            JLabel comboBoxLabel = new JLabel(label);
            comboBoxLabel.setLabelFor(comboBox);
            JPanel panel = new JPanel();
            panel.add(comboBoxLabel);
            panel.add(comboBox);
            return comboBox.getAccessibleContext();
        });
    }

    /**
     * The node "a" of the tree root → a → a1, with a hidden root and "a" collapsed. The context comes from the
     * tree, the way an assistive technology reaches it.
     */
    static AccessibleContext collapsedTreeNode() throws Exception {
        return onEdt(() -> {
            DefaultMutableTreeNode root = new DefaultMutableTreeNode("root");
            DefaultMutableTreeNode a = new DefaultMutableTreeNode("a");
            a.add(new DefaultMutableTreeNode("a1"));
            root.add(a);
            JTree tree = new JTree(new DefaultTreeModel(root));
            tree.setRootVisible(false);
            return tree.getAccessibleContext().getAccessibleChild(0).getAccessibleContext();
        });
    }

    /** The first item of a list with the items "first" and "second". The context comes from the list. */
    static AccessibleContext listItem() throws Exception {
        return onEdt(() -> new JList<>(new String[] {"first", "second"})
                .getAccessibleContext().getAccessibleChild(0).getAccessibleContext());
    }

    /** A root pane, as each Swing window has one. */
    static AccessibleContext rootPane() throws Exception {
        return onEdt(() -> new JRootPane().getAccessibleContext());
    }

    /** The contexts of the menu "File" in a menu bar and of its item "Open", in this order. */
    static AccessibleContext[] menuWithItem() throws Exception {
        return onEdt(() -> {
            JMenuBar menuBar = new JMenuBar();
            JMenu menu = new JMenu("File");
            JMenuItem item = new JMenuItem("Open");
            menuBar.add(menu);
            menu.add(item);
            return new AccessibleContext[] {menu.getAccessibleContext(), item.getAccessibleContext()};
        });
    }

    /**
     * The HTML panes of {@link #htmlPaneWithLinks}, so that {@link #setHtmlPaneText} finds the pane of a context.
     * A pane refers to its context, so an entry stays until the end of the test program, which is short.
     */
    private static final Map<AccessibleContext, JEditorPane> HTML_PANES = new WeakHashMap<>();

    /** An HTML editor pane with the links "one" and "two". */
    static AccessibleContext htmlPaneWithLinks() throws Exception {
        return onEdt(() -> {
            JEditorPane pane = new JEditorPane("text/html", "<html><body><a href=\"https://example.com/one\">one</a> "
                    + "<a href=\"https://example.com/two\">two</a></body></html>");
            AccessibleContext context = pane.getAccessibleContext();
            HTML_PANES.put(context, pane);
            return context;
        });
    }

    /** Replaces the text of the pane of {@link #htmlPaneWithLinks} with the single link "three". */
    static AccessibleContext setHtmlPaneText(AccessibleContext context) throws Exception {
        return onEdt(() -> {
            HTML_PANES.get(context)
                    .setText("<html><body><a href=\"https://example.com/three\">three</a></body></html>");
            return context;
        });
    }

    private static <T> T onEdt(Callable<T> action) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Exception> failure = new AtomicReference<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    result.set(action.call());
                } catch (Exception e) {
                    failure.set(e);
                }
            });
        } catch (InvocationTargetException e) {
            throw new IllegalStateException(e.getCause());
        }
        if (failure.get() != null) {
            throw failure.get();
        }
        return result.get();
    }
}
