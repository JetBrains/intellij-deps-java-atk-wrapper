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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import javax.accessibility.AccessibleContext;
import javax.accessibility.AccessibleSelection;
import javax.swing.JComboBox;
import javax.swing.JList;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.MenuElement;
import javax.swing.MenuSelectionManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The selected children that the {@code get_selection_count} and {@code ref_selection} upcalls of
 * {@code AtkSelection} report for a combo box, and the count for the roles that the combo box case must leave alone.
 */
class ComboBoxSelectionTest extends AtkTestBase {

    private static final String[] ITEMS = {"Small", "Medium", "Large"};

    @AfterEach
    void clearMenuSelection() throws Exception {
        onEdt(() -> {
            MenuSelectionManager.defaultManager().clearSelectedPath();
            return null;
        });
    }

    private static AccessibleContext comboBoxContext(int selectedIndex) throws Exception {
        return onEdt(() -> {
            JComboBox<String> comboBox = new JComboBox<>(ITEMS);
            comboBox.setSelectedIndex(selectedIndex);
            return comboBox.getAccessibleContext();
        });
    }

    private static AtkSelection atkSelection(AccessibleContext context) throws ReflectiveOperationException {
        AtkSelection selection = (AtkSelection) invokeStatic(AtkSelection.class, "create_atk_selection",
                new Class<?>[] {AccessibleContext.class}, context);
        assertNotNull(selection, "create_atk_selection failed for " + context);
        return selection;
    }

    /** Calls the upcall from the test thread, as the native layer calls it from the GLib thread. */
    private static int selectionCount(AccessibleContext context) throws ReflectiveOperationException {
        Method method = AtkSelection.class.getDeclaredMethod("get_selection_count");
        method.setAccessible(true);
        return (int) method.invoke(atkSelection(context));
    }

    private static AccessibleContext selectedChild(AccessibleContext context, int index)
            throws ReflectiveOperationException {
        Method method = AtkSelection.class.getDeclaredMethod("ref_selection", int.class);
        method.setAccessible(true);
        return (AccessibleContext) method.invoke(atkSelection(context), index);
    }

    /**
     * Checks: for a {@code JComboBox} with the second item selected, Swing reports one selected child, but answers
     * {@code isAccessibleChildSelected} for the index of the item and not for the only child, the popup. The test
     * runs no wrapper code.
     * <p>
     * Why (Swing): {@code AccessibleJComboBox.isAccessibleChildSelected(i)} returns {@code getSelectedIndex() == i},
     * while {@code getAccessibleChildrenCount} counts the popup, and the editor of an editable combo box. A count of
     * the selected children is then 1 only when the first item is selected. The wrapper asks
     * {@code getAccessibleSelectionCount} for a combo box only for this reason.
     */
    @Test
    void precondition_swingAnswersForItemIndexNotForChildIndex() throws Exception {
        AccessibleContext context = comboBoxContext(1);

        onEdt(() -> {
            AccessibleSelection selection = context.getAccessibleSelection();
            assertEquals(1, context.getAccessibleChildrenCount());
            assertFalse(selection.isAccessibleChildSelected(0));
            assertTrue(selection.isAccessibleChildSelected(1));
            assertEquals(1, selection.getAccessibleSelectionCount());
            return null;
        });
    }

    /**
     * Checks: a combo box whose selected item is not the first one reports one selected child, and that child has
     * the name of the selected item.
     * <p>
     * Why (Swing, Orca): since IJPL-262106 the name of a combo box is its label, so the selected item reaches a
     * screen reader only through the selection. The count over the children gave 0 for every item but the first
     * one, see the precondition test. Orca 50 then said the label and the role of the combo box, and not the
     * selected item.
     */
    @Test
    void comboBoxReportsItsSelectedItemAsSelectedChild() throws Exception {
        AccessibleContext context = comboBoxContext(1);

        assertEquals(1, selectionCount(context));
        AccessibleContext selected = selectedChild(context, 0);
        assertNotNull(selected);
        assertEquals("Medium", onEdt(selected::getAccessibleName));
    }

    /**
     * Checks: a combo box without a selected item reports no selected child.
     * <p>
     * Why (wrapper): the count of a combo box comes from {@code getAccessibleSelectionCount}, which is 0 when
     * {@code getSelectedItem} is null. A count of 1 would make a screen reader ask for a child that
     * {@code ref_selection} cannot give.
     */
    @Test
    void comboBoxWithoutSelectedItemReportsNoSelectedChild() throws Exception {
        AccessibleContext context = comboBoxContext(-1);

        assertEquals(0, selectionCount(context));
        assertNull(selectedChild(context, 0));
    }

    /**
     * Checks: a list reports the number of its selected items.
     * <p>
     * Why (wrapper): the children of a list are its items, so the count over the children is right there. The
     * combo box case must not change it.
     */
    @Test
    void listCountsItsSelectedItems() throws Exception {
        AccessibleContext context = onEdt(() -> {
            JList<String> list = new JList<>(ITEMS);
            list.setSelectedIndices(new int[] {0, 2});
            return list.getAccessibleContext();
        });

        assertEquals(2, selectionCount(context));
    }

    /**
     * Checks: an open menu with no selected item reports no selected child, although Swing gives a selection count
     * of 1 for it.
     * <p>
     * Why (Swing, wrapper): {@code AccessibleJMenu.getAccessibleSelectionCount} returns 1 as soon as the selected
     * menu path goes on after the menu, and the next element is the popup of the menu, not an item. The count over
     * the children is right for a menu, so only the combo box takes the count of Swing.
     */
    @Test
    void openMenuWithoutSelectedItemReportsNoSelectedChild() throws Exception {
        AccessibleContext context = onEdt(() -> {
            JMenu fileMenu = new JMenu("File");
            fileMenu.add(new JMenuItem("Open"));
            JMenuBar menuBar = new JMenuBar();
            menuBar.add(fileMenu);
            MenuSelectionManager.defaultManager().setSelectedPath(
                    new MenuElement[] {menuBar, fileMenu, fileMenu.getPopupMenu()});
            return fileMenu.getAccessibleContext();
        });

        assertEquals(1, (int) onEdt(() -> context.getAccessibleSelection().getAccessibleSelectionCount()));
        assertEquals(0, selectionCount(context));
    }
}
