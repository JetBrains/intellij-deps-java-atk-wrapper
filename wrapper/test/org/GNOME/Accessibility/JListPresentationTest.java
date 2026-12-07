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
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.event.KeyEvent;
import java.lang.reflect.Method;
import java.util.List;
import javax.accessibility.Accessible;
import javax.accessibility.AccessibleContext;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JList;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The events that make the assistive technology present a focused {@link JList} again after its content
 * changed, as a completion list does when it narrows.
 * <p>
 * There is no display and no real focus, so the list of the tests says itself whether it is the focus owner.
 * The wrapper presents a list at the end of the event that changed it, so the tests wait for the EDT.
 */
class JListPresentationTest extends AtkTestBase {

    private DefaultListModel<String> model;
    private JList<String> list;
    private AccessibleContext listContext;
    private boolean listHasFocus = true;

    @BeforeEach
    void createList() throws Exception {
        onEdt(() -> {
            model = new DefaultListModel<>();
            model.addElement("println");
            model.addElement("print");
            model.addElement("printf");
            list = new JList<>(model) {
                @Override
                public boolean isFocusOwner() {
                    return listHasFocus;
                }
            };
            listContext = list.getAccessibleContext();
            // What the native layer does for every object it exposes, see AtkWrapper.register_property_change_listener.
            listContext.addPropertyChangeListener(AtkWrapper.propertyChangeListener);
            // The list gets the focus and then selects its first row, as a completion list does when it opens.
            // The wrapper forgets the reported active descendant at a change of the focus.
            AtkWrapper.dispatchFocusEvent(list);
            list.setSelectedIndex(0);
            return null;
        });
        bridge.clear();
    }

    @AfterEach
    void removeListener() throws Exception {
        onEdt(() -> {
            listContext.removePropertyChangeListener(AtkWrapper.propertyChangeListener);
            return null;
        });
    }

    /** Sends a key press to the wrapper the way its AWT listener does. */
    private void pressKey() throws Exception {
        onEdt(() -> {
            AtkWrapper.sendKeyEvent(new KeyEvent(list, KeyEvent.KEY_PRESSED, System.currentTimeMillis(), 0,
                    KeyEvent.VK_P, 'p'));
            return null;
        });
    }

    private void change(Runnable change) throws Exception {
        onEdt(() -> {
            change.run();
            return null;
        });
    }

    /** Reports the row as the active descendant again, the way an application does after it changed the model. */
    private void reportRowAgain(int index) throws Exception {
        onEdt(() -> {
            Accessible child = listContext.getAccessibleChild(index);
            listContext.firePropertyChange(AccessibleContext.ACCESSIBLE_ACTIVE_DESCENDANT_PROPERTY, null, child);
            return null;
        });
    }

    /** The two events of one presentation of the list, see {@code AtkWrapper.presentList}. */
    private List<RecordingNativeBridge.Call> presentation() {
        return List.of(
                RecordingNativeBridge.Call.of("focusNotify", listContext),
                RecordingNativeBridge.Call.of("emitSignal", listContext, AtkSignal.OBJECT_ACTIVE_DESCENDANT_CHANGED,
                        new Object[] {listContext}));
    }

    /** The focus notifications and the reports of an active descendant that reached the native layer, in order. */
    private List<RecordingNativeBridge.Call> focusAndActiveDescendantCalls() {
        return bridge.calls().stream()
                .filter(call -> call.method().equals("focusNotify")
                        || call.method().equals("emitSignal")
                        && call.args().get(0).equals(AtkSignal.OBJECT_ACTIVE_DESCENDANT_CHANGED))
                .toList();
    }

    /** Waits for the presentation that the wrapper posted to the EDT, if it posted one. */
    private void settle() throws Exception {
        onEdt(() -> null);
    }

    /** Calls the {@code ref_selection} upcall from the test thread, as the native layer does from the GLib thread. */
    private AccessibleContext selectedChild(int index) throws ReflectiveOperationException {
        AtkSelection selection = (AtkSelection) invokeStatic(AtkSelection.class, "create_atk_selection",
                new Class<?>[] {AccessibleContext.class}, listContext);
        Method method = AtkSelection.class.getDeclaredMethod("ref_selection", int.class);
        method.setAccessible(true);
        return (AccessibleContext) method.invoke(selection, index);
    }

    /** The context that the last {@code active-descendant-changed} of the list reported. */
    private AccessibleContext reportedActiveDescendant() {
        List<RecordingNativeBridge.Call> reports = bridge.signals(AtkSignal.OBJECT_ACTIVE_DESCENDANT_CHANGED);
        assertFalse(reports.isEmpty(), () -> "calls: " + bridge.calls());
        return (AccessibleContext) ((List<?>) reports.get(reports.size() - 1).args().get(1)).get(0);
    }

    // The model changes after a key.

    /**
     * Checks: when the model of a focused list changes after a key press, the wrapper sends the focus of the
     * list and then reports the list itself as its active descendant, once.
     * <p>
     * Why (Swing, Orca): a completion list narrows while the user types. {@code AccessibleJList} reports a change
     * of the model only as {@code ACCESSIBLE_VISIBLE_DATA_PROPERTY}, which becomes
     * {@code object:visible-data-changed}, and Orca 46 does not present this event. Orca says the number of items
     * of a list only when its focus comes to the list. The first event puts the focus of Orca on the selected
     * item: after an earlier presentation it is on the list, and an event that leaves it there has no effect.
     * The second event puts the focus of Orca on the list, and Orca says the selected item and the number of
     * items in its own words. The test of what Orca says is in {@code test_orca.py}.
     */
    @Test
    void modelChangeAfterAKeyPresentsTheList() throws Exception {
        pressKey();
        change(() -> model.remove(2));
        settle();

        assertEquals(presentation(), focusAndActiveDescendantCalls());
    }

    /**
     * Checks: a change of the model that leaves the same items in the list also presents the list after a key
     * press.
     * <p>
     * Why (wrapper, Orca): a completion list makes its content again for each typed character, also when the
     * character leaves the same items. Without a presentation the user hears only the echo of the key and does
     * not know whether the list is still there.
     */
    @Test
    void modelChangeWithTheSameItemsPresentsTheList() throws Exception {
        pressKey();
        change(() -> model.set(1, model.get(1)));
        settle();

        assertEquals(presentation(), focusAndActiveDescendantCalls());
    }

    /**
     * Checks: the press of a modifier key alone gives no presentation for a change of the model after it.
     * <p>
     * Why (wrapper): a modifier does not change a list. A list that fills itself while the user holds Shift is
     * not an answer to a key.
     */
    @Test
    void modifierKeyDoesNotPresentTheList() throws Exception {
        onEdt(() -> {
            AtkWrapper.sendKeyEvent(new KeyEvent(list, KeyEvent.KEY_PRESSED, System.currentTimeMillis(),
                    KeyEvent.SHIFT_DOWN_MASK, KeyEvent.VK_SHIFT, KeyEvent.CHAR_UNDEFINED));
            return null;
        });
        change(() -> model.remove(2));
        settle();

        assertFalse(bridge.signals(AtkSignal.OBJECT_VISIBLE_DATA_CHANGED).isEmpty(), () -> "calls: " + bridge.calls());
        assertTrue(focusAndActiveDescendantCalls().isEmpty(), () -> "calls: " + bridge.calls());
    }

    /**
     * Checks: several changes of the model after one key press give one presentation, and a report of the
     * selected row in the same step is not sent.
     * <p>
     * Why (wrapper, Orca): an application changes its model and then selects a row of the new content. The
     * presentation waits for the end of the event and says the selected item itself. Orca drops the events of a
     * presentation when a report of the row comes after them, because the report is newer and has the same type
     * and source.
     */
    @Test
    void changesOfOneKeyGiveOnePresentation() throws Exception {
        pressKey();
        change(() -> {
            model.remove(2);
            model.remove(0);
            list.setSelectedIndex(0);
        });
        settle();

        assertEquals(presentation(), focusAndActiveDescendantCalls());
    }

    /**
     * Checks: a change of the selection after a key press, with no change of the model, is
     * {@code active-descendant-changed} for the new row and no presentation of the list.
     * <p>
     * Why (Swing, wrapper): {@code AccessibleJList} fires {@code ACCESSIBLE_VISIBLE_DATA_PROPERTY} for a change
     * of the selection too, and {@code ACCESSIBLE_SELECTION_PROPERTY} directly after it. A list that presents
     * itself for each arrow key says its number of items again and again. The wrapper takes a change of the
     * visible data that a change of the selection follows for a change of the selection.
     */
    @Test
    void selectionChangeAfterAKeyDoesNotPresentTheList() throws Exception {
        pressKey();
        change(() -> list.setSelectedIndex(1));
        settle();

        assertFalse(bridge.signals(AtkSignal.OBJECT_VISIBLE_DATA_CHANGED).isEmpty(), () -> "calls: " + bridge.calls());
        assertEquals(1, bridge.signals(AtkSignal.OBJECT_ACTIVE_DESCENDANT_CHANGED).size(), () -> "calls: " + bridge.calls());
        assertTrue(bridge.calls("focusNotify").isEmpty(), () -> "calls: " + bridge.calls());
    }

    /**
     * Checks: an arrow key after a presentation of the list is {@code active-descendant-changed} for the new row,
     * as before.
     * <p>
     * Why (wrapper): the wrapper does not send a report of a row only while a presentation waits for the end of
     * its event. After the presentation the reports of the rows are the only events that say the selected item.
     */
    @Test
    void selectionChangeAfterAPresentationIsAnActiveDescendantChange() throws Exception {
        pressKey();
        change(() -> model.remove(2));
        settle();
        bridge.clear();

        pressKey();
        change(() -> list.setSelectedIndex(1));
        settle();

        assertEquals(1, bridge.signals(AtkSignal.OBJECT_ACTIVE_DESCENDANT_CHANGED).size(), () -> "calls: " + bridge.calls());
        assertTrue(bridge.calls("focusNotify").isEmpty(), () -> "calls: " + bridge.calls());
    }

    /**
     * Checks: when a key press changes the selection and then the model in the same event, the wrapper sends
     * {@code active-descendant-changed} for the new row and no presentation of the list.
     * <p>
     * Why (wrapper, Orca): a list can make its model again directly after it moved the selection for an arrow
     * key, also when the items stay the same. The change of the selection is the answer to the key and uses it
     * up. If the change of the model after it were an answer to the same key, Orca would say the number of items
     * after each arrow key. The two changes of the visible data show that the wrapper got both changes.
     */
    @Test
    void modelChangeAfterTheSelectionChangeOfAKeyDoesNotPresentTheList() throws Exception {
        pressKey();
        change(() -> {
            list.setSelectedIndex(1);
            model.set(1, model.get(1));
        });
        settle();

        assertEquals(2, bridge.signals(AtkSignal.OBJECT_VISIBLE_DATA_CHANGED).size(), () -> "calls: " + bridge.calls());
        assertEquals(1, bridge.signals(AtkSignal.OBJECT_ACTIVE_DESCENDANT_CHANGED).size(), () -> "calls: " + bridge.calls());
        assertTrue(bridge.calls("focusNotify").isEmpty(), () -> "calls: " + bridge.calls());
    }

    /**
     * Checks: a change of the model in a later event, after a key press that changed the selection, gives no
     * presentation of the list.
     * <p>
     * Why (wrapper): a list fills itself while the application looks for items, also after the user moved its
     * selection, and each of those changes would interrupt the user. The wrapper cannot tell such a change from
     * a key that an application answers with a change of the selection and, in a later event, with a change of
     * the model. That key gives no presentation either, and the assistive technology still presents the new
     * selected item.
     */
    @Test
    void modelChangeInALaterEventAfterTheSelectionChangeOfAKeyDoesNotPresentTheList() throws Exception {
        pressKey();
        change(() -> list.setSelectedIndex(1));
        settle();
        bridge.clear();

        change(() -> model.addElement("printStackTrace"));
        settle();

        assertFalse(bridge.signals(AtkSignal.OBJECT_VISIBLE_DATA_CHANGED).isEmpty(), () -> "calls: " + bridge.calls());
        assertTrue(focusAndActiveDescendantCalls().isEmpty(), () -> "calls: " + bridge.calls());
    }

    /**
     * Checks: after a key press that changed the selection, the next key press that the model answers with a
     * change presents the list.
     * <p>
     * Why (wrapper): a change of the selection uses up only its own key. A user who moves through a completion
     * list and then types a character must hear what the list has.
     */
    @Test
    void keyAfterTheSelectionChangeOfAKeyPresentsTheList() throws Exception {
        pressKey();
        change(() -> list.setSelectedIndex(1));
        settle();
        bridge.clear();

        pressKey();
        change(() -> model.remove(2));
        settle();

        assertEquals(presentation(), focusAndActiveDescendantCalls());
    }

    /**
     * Checks: when the application selects a row in a later event than the change of the model, the wrapper
     * sends the presentation of the list and then {@code active-descendant-changed} for the row.
     * <p>
     * Why (wrapper, Orca): the presentation waits for the end of the event that changed the model, and for
     * nothing else, so a selection in a later event comes after it. Orca drops an event when a newer event of the
     * same type and source waits in its queue, so the user can lose the number of items then. The report of the
     * row must still arrive: it says the selected item.
     */
    @Test
    void selectionInALaterEventIsReportedAfterThePresentation() throws Exception {
        pressKey();
        change(() -> {
            model.remove(2);
            SwingUtilities.invokeLater(() -> list.setSelectedIndex(1));
        });
        settle();
        settle();

        List<RecordingNativeBridge.Call> calls = focusAndActiveDescendantCalls();
        assertEquals(3, calls.size(), () -> "calls: " + bridge.calls());
        assertEquals(presentation(), calls.subList(0, 2));
        assertNotSame(listContext, ((List<?>) calls.get(2).args().get(1)).get(0));
    }

    /**
     * Checks: when the focus leaves the list before the presentation that a key posted runs, the wrapper sends
     * no event of the list.
     * <p>
     * Why (wrapper, Orca): the presentation runs at the end of the event, and the same event can move the focus,
     * as a key that closes a completion list and goes back to the editor does. A focus event of the list after
     * that would move the focus of Orca back to a list that does not have it.
     */
    @Test
    void focusChangeBeforeThePresentationCancelsIt() throws Exception {
        JButton other = onEdt(() -> new JButton("other"));

        pressKey();
        change(() -> {
            model.remove(2);
            listHasFocus = false;
            AtkWrapper.dispatchFocusEvent(other);
        });
        settle();

        assertEquals(List.of(RecordingNativeBridge.Call.of("focusNotify", other.getAccessibleContext())),
                focusAndActiveDescendantCalls());
    }

    /**
     * Checks: a key press that the application reports with {@code reportKeyEvent} also makes the next change of
     * the model a presentation, and a key release alone does not.
     * <p>
     * Why (Swing, wrapper): an application that handles a key in its event queue consumes the press, and the AWT
     * listener of the wrapper never gets it, see {@code KeyEventTest}. The report is then the only press that
     * the wrapper knows. A release follows a press that the wrapper already counted.
     */
    @Test
    void reportedKeyPressPresentsTheListAndAReleaseDoesNot() throws Exception {
        onEdt(() -> {
            AtkWrapper.sendKeyEvent(new KeyEvent(list, KeyEvent.KEY_RELEASED, System.currentTimeMillis(), 0,
                    KeyEvent.VK_P, 'p'));
            return null;
        });
        change(() -> model.remove(2));
        settle();
        assertTrue(focusAndActiveDescendantCalls().isEmpty(), () -> "calls: " + bridge.calls());

        onEdt(() -> {
            AtkWrapper.sendReportedKeyEvent(new KeyEvent(list, KeyEvent.KEY_PRESSED, System.currentTimeMillis(), 0,
                    KeyEvent.VK_P, 'p'));
            return null;
        });
        change(() -> model.remove(1));
        settle();
        assertEquals(presentation(), focusAndActiveDescendantCalls());
    }

    /**
     * Checks: a key press that leaves the list with no items, and so with no selected row, presents the list.
     * <p>
     * Why (wrapper): the presentation is the focus of the list and the list itself as its active descendant, and
     * needs no selected row. A list that a key emptied has nothing that a report of a row could say, so the
     * presentation is the only event that tells the user about the change.
     */
    @Test
    void keyThatEmptiesTheListPresentsTheList() throws Exception {
        pressKey();
        change(() -> model.clear());
        settle();

        assertEquals(-1, (int) onEdt(() -> list.getSelectedIndex()));
        assertEquals(presentation(), focusAndActiveDescendantCalls());
    }

    /**
     * Checks: a change of the model with no key press before it gives no presentation, and the wrapper still
     * sends {@code visible-data-changed}.
     * <p>
     * Why (wrapper): a completion list also fills itself while the application looks for items. Each of those
     * changes would interrupt the user. The signal shows that the wrapper got the change.
     */
    @Test
    void modelChangeWithoutAKeyDoesNotPresentTheList() throws Exception {
        change(() -> model.remove(2));
        settle();

        assertFalse(bridge.signals(AtkSignal.OBJECT_VISIBLE_DATA_CHANGED).isEmpty(), () -> "calls: " + bridge.calls());
        assertTrue(focusAndActiveDescendantCalls().isEmpty(), () -> "calls: " + bridge.calls());
    }

    /**
     * Checks: a list that does not hold the focus gives no presentation after a key press.
     * <p>
     * Why (wrapper, Orca): the key went to another component, such as a search field above a list of results.
     * A focus event of a list without the focus is false, and Orca presents the component that has the focus.
     */
    @Test
    void modelChangeOfAListWithoutFocusDoesNotPresentTheList() throws Exception {
        listHasFocus = false;

        pressKey();
        change(() -> model.remove(2));
        settle();

        assertFalse(bridge.signals(AtkSignal.OBJECT_VISIBLE_DATA_CHANGED).isEmpty(), () -> "calls: " + bridge.calls());
        assertTrue(focusAndActiveDescendantCalls().isEmpty(), () -> "calls: " + bridge.calls());
    }

    /**
     * Checks: a key press before a change of the focus gives no presentation for a change of the model after
     * that change of the focus.
     * <p>
     * Why (wrapper, Orca): the key that opens a completion list comes before the list gets the focus. Orca says
     * the number of items when the list gets the focus, and the list still fills itself then.
     */
    @Test
    void keyBeforeAFocusChangeIsForgotten() throws Exception {
        pressKey();
        onEdt(() -> {
            AtkWrapper.dispatchFocusEvent(new JButton("other"));
            AtkWrapper.dispatchFocusEvent(list);
            return null;
        });
        bridge.clear();

        change(() -> model.remove(2));
        settle();

        assertFalse(bridge.signals(AtkSignal.OBJECT_VISIBLE_DATA_CHANGED).isEmpty(), () -> "calls: " + bridge.calls());
        assertTrue(focusAndActiveDescendantCalls().isEmpty(), () -> "calls: " + bridge.calls());
    }

    // Another element comes into the selected row.

    /**
     * Checks: when the model puts another element into the row of the active descendant and the application
     * reports this row again, the wrapper presents the list and does not send the report of the row. No key
     * press is necessary.
     * <p>
     * Why (Swing, Orca): a child of a {@code JList} is bound to its index, see
     * {@link #precondition_childOfAListTakesItsNameFromTheModel}. After the change, the object that Orca has in
     * focus and a new object of the row have the same name and the same parent. The Java script of Orca 46
     * takes two such objects for one object and presents nothing, so a completion list that narrows under a
     * selected first row stays silent. The application reports the row only when its element changed, so the
     * report itself shows a change that the user must hear.
     */
    @Test
    void newElementInTheActiveRowPresentsTheList() throws Exception {
        change(() -> model.set(0, "printf"));
        bridge.clear();
        reportRowAgain(0);
        settle();

        assertEquals(presentation(), focusAndActiveDescendantCalls());
    }

    /**
     * Checks: each new element in the active row gives one presentation of the list.
     * <p>
     * Why (wrapper): the wrapper compares the name of the row with the name at the last report. A list that
     * narrows with each typed character changes the row more than once.
     */
    @Test
    void eachNewElementInTheActiveRowPresentsTheList() throws Exception {
        change(() -> model.set(0, "printf"));
        reportRowAgain(0);
        settle();
        change(() -> model.set(0, "print"));
        reportRowAgain(0);
        settle();

        assertEquals(2, bridge.calls("focusNotify").size(), () -> "calls: " + bridge.calls());
    }

    /**
     * Checks: a new element in the active row of a list without the focus is {@code active-descendant-changed}
     * with the context of the row, as before, and no presentation.
     * <p>
     * Why (wrapper): a focus event of a list without the focus is false. The event of the active descendant is
     * the only report that the assistive technology can get.
     */
    @Test
    void newElementInAListWithoutFocusIsAnActiveDescendantChange() throws Exception {
        listHasFocus = false;

        change(() -> model.set(0, "printf"));
        bridge.clear();
        reportRowAgain(0);
        settle();

        List<RecordingNativeBridge.Call> reports = bridge.signals(AtkSignal.OBJECT_ACTIVE_DESCENDANT_CHANGED);
        assertEquals(1, reports.size(), () -> "calls: " + bridge.calls());
        assertNotSame(listContext, ((List<?>) reports.get(0).args().get(1)).get(0));
        assertTrue(bridge.calls("focusNotify").isEmpty(), () -> "calls: " + bridge.calls());
    }

    /**
     * Checks: a report of the active row whose element did not change is {@code active-descendant-changed}, as
     * before, with no presentation of the list.
     * <p>
     * Why (wrapper): the name of the row is the one that the assistive technology already presented, so a
     * presentation of the list repeats it.
     */
    @Test
    void reportOfAnUnchangedRowIsStillAnActiveDescendantChange() throws Exception {
        reportRowAgain(0);
        settle();

        assertEquals(1, bridge.signals(AtkSignal.OBJECT_ACTIVE_DESCENDANT_CHANGED).size(), () -> "calls: " + bridge.calls());
        assertTrue(bridge.calls("focusNotify").isEmpty(), () -> "calls: " + bridge.calls());
    }

    // IJPL-264110: the selected child of the list.

    /**
     * Checks: after an arrow key, the selected child that the wrapper gives for the list is the context that it
     * reported as the active descendant, not a new context of the same row.
     * <p>
     * Why (Swing, Orca): {@code AccessibleJList.getAccessibleSelection} makes a new context for the row, and a
     * new context gets a new ATK object. Orca asks for the selected child after {@code selection-changed}.
     * Orca 46 took two objects with the same role, name and position for one object. Orca 47 removed that
     * check (https://gitlab.gnome.org/GNOME/orca/-/issues/521) and compares by identity: Orca 50 took the new
     * object for a new focus, stopped its speech and said the row again.
     */
    @Test
    void selectedChildIsTheReportedActiveDescendant() throws Exception {
        change(() -> list.setSelectedIndex(1));
        settle();
        AccessibleContext reported = reportedActiveDescendant();

        assertSame(reported, selectedChild(0));
        assertSame(reported, selectedChild(0));
    }

    /**
     * Checks: in a list with two selected rows, only the row of the active descendant keeps its context.
     * <p>
     * Why (wrapper): the wrapper knows one object that the assistive technology has in focus, the last active
     * descendant. Each other row has no reported object, so Swing makes its context as before.
     */
    @Test
    void onlyTheRowOfTheActiveDescendantKeepsItsContext() throws Exception {
        change(() -> list.setSelectionInterval(0, 1));
        settle();
        AccessibleContext reported = reportedActiveDescendant();

        assertEquals("print", onEdt(reported::getAccessibleName));
        assertNotSame(reported, selectedChild(0));
        assertSame(reported, selectedChild(1));
    }

    /**
     * Checks: when the model puts another element into the selected row with no report from the list, the
     * selected child is a new context.
     * <p>
     * Why (Orca, wrapper): the reported context then has the name of the new element. A new object is how an
     * assistive technology that compares by identity learns that the row has another element.
     */
    @Test
    void selectedChildWithNewNameIsNewContext() throws Exception {
        change(() -> list.setSelectedIndex(1));
        settle();
        AccessibleContext reported = reportedActiveDescendant();

        change(() -> model.set(1, "printf"));

        AccessibleContext selected = selectedChild(0);
        assertNotSame(reported, selected);
        assertEquals("printf", onEdt(selected::getAccessibleName));
    }

    /**
     * Checks: after a presentation of the list, the selected child is a new context, also for the row of the
     * reported active descendant.
     * <p>
     * Why (Orca, wrapper): the presentation starts with the focus of the list. Orca 47 and later then ask for
     * the selected child and say it only when it is not the object that they have in focus. With the reported
     * context as the answer, Orca 50 said the number of items and not the selected item.
     */
    @Test
    void selectedChildAfterAPresentationIsNewContext() throws Exception {
        change(() -> list.setSelectedIndex(1));
        settle();
        AccessibleContext reported = reportedActiveDescendant();
        bridge.clear();

        pressKey();
        change(() -> model.remove(2));
        settle();

        assertEquals(presentation(), focusAndActiveDescendantCalls(), () -> "calls: " + bridge.calls());
        assertNotSame(reported, selectedChild(0));
    }

    /**
     * Checks: Swing makes a new accessible child for each request of a row, and a child made before a change of
     * the model has the name of the new element of its row. The test runs no wrapper code.
     * <p>
     * Why (Swing): {@code AccessibleJList.getAccessibleChild} returns a new {@code AccessibleJListChild}, which
     * keeps the index and reads the element from the model for each request of the name. The wrapper relies on
     * both facts to find that a new context stands for the reported one.
     * <p>
     * May change when: Swing caches the children of a list or binds a child to its element. An object of the row
     * then keeps its identity or its old name, and the presentation of the list for a new element in the row is
     * no longer necessary.
     */
    @Test
    void precondition_childOfAListTakesItsNameFromTheModel() throws Exception {
        onEdt(() -> {
            AccessibleContext before = listContext.getAccessibleChild(0).getAccessibleContext();
            assertEquals("println", before.getAccessibleName());

            model.set(0, "printf");

            assertEquals("printf", before.getAccessibleName());
            assertNotSame(before, listContext.getAccessibleChild(0).getAccessibleContext());
            return null;
        });
    }
}
