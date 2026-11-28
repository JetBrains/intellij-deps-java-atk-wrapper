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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.List;
import javax.accessibility.AccessibleContext;
import javax.accessibility.AccessibleEditableText;
import javax.accessibility.AccessibleState;
import javax.swing.JTextField;
import javax.swing.text.BadLocationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The ATK signals that the wrapper emits when the text of a Swing text component changes.
 */
class TextChangeTest extends AtkTestBase {

    private JTextField field;
    private AccessibleContext fieldContext;

    @BeforeEach
    void createField() throws Exception {
        onEdt(() -> {
            field = new JTextField("Hello world");
            fieldContext = field.getAccessibleContext();
            // What the native layer does for every object it exposes, see AtkWrapper.register_property_change_listener.
            fieldContext.addPropertyChangeListener(AtkWrapper.propertyChangeListener);
            return null;
        });
    }

    @AfterEach
    void removeListener() throws Exception {
        onEdt(() -> {
            fieldContext.removePropertyChangeListener(AtkWrapper.propertyChangeListener);
            return null;
        });
    }

    /** Fires the focused state the way Swing does when the field gets the focus. There is no real focus here. */
    private void focusField() throws Exception {
        onEdt(() -> {
            fieldContext.firePropertyChange(AccessibleContext.ACCESSIBLE_STATE_PROPERTY, null, AccessibleState.FOCUSED);
            return null;
        });
    }

    /** The signals of text changes. A change also moves the caret, which is not what these tests are about. */
    private List<RecordingNativeBridge.Call> textSignals() {
        return bridge.calls("emitSignal").stream()
                .filter(call -> !call.args().get(0).equals(AtkSignal.TEXT_CARET_MOVED))
                .toList();
    }

    private void remove(int offset, int length) throws Exception {
        onEdt(() -> {
            field.getDocument().remove(offset, length);
            return null;
        });
    }

    private void insert(int offset, String text) throws Exception {
        onEdt(() -> {
            field.getDocument().insertString(offset, text, null);
            return null;
        });
    }

    // IJPL-261906

    /**
     * Checks: Swing reports an insertion and a deletion in a {@code JTextField} as an
     * {@code ACCESSIBLE_TEXT_PROPERTY} change with the offset as an {@code Integer}, and without the text.
     * <p>
     * Why (Swing): this runs no wrapper code. {@code AccessibleJTextComponent} reports the change from its
     * {@code DocumentListener}, after the document changed, so the removed text is gone when the event comes. This
     * is why the wrapper keeps a snapshot of the text. If Swing sends an {@code AccessibleTextSequence} one day, the
     * snapshot is no longer necessary for Swing components.
     */
    @Test
    void precondition_swingReportsTheOffsetOnly() throws Exception {
        List<Object> values = new ArrayList<>();
        PropertyChangeListener recorder = event -> {
            if (AccessibleContext.ACCESSIBLE_TEXT_PROPERTY.equals(event.getPropertyName())) {
                values.add(event.getOldValue());
                values.add(event.getNewValue());
            }
        };
        onEdt(() -> {
            fieldContext.addPropertyChangeListener(recorder);
            return null;
        });
        try {
            remove(10, 1);
            insert(10, "d");
        }
        finally {
            onEdt(() -> {
                fieldContext.removePropertyChangeListener(recorder);
                return null;
            });
        }

        assertEquals(java.util.Arrays.asList(null, 10, null, 10), values);
    }

    /**
     * Checks: after the field got the focus, a deletion reaches the native layer as {@code text_remove} with the
     * offset, the length and the removed text, and not as the old {@code text_changed} signal.
     * <p>
     * Why (Swing, wrapper, Orca): Swing reports the deletion with the offset only (see the precondition). The old
     * signal has no text, and the AT-SPI bridge reads the text at the offset, which is already the next character
     * or nothing. Orca speaks the deleted character only from the text of the event, so it said nothing on
     * BackSpace. With the snapshot of the text, the wrapper sends the removed text.
     * <p>
     * May change when: Swing reports the removed text itself (see the precondition).
     */
    @Test
    void deletionSendsTheRemovedText() throws Exception {
        focusField();
        bridge.clear();

        remove(10, 1);
        remove(0, 1);

        assertEquals(List.of(
                        RecordingNativeBridge.Call.of("emitSignal", fieldContext,
                                AtkSignal.TEXT_PROPERTY_CHANGED_DELETE, new Object[] {10, 1, "d"}),
                        RecordingNativeBridge.Call.of("emitSignal", fieldContext,
                                AtkSignal.TEXT_PROPERTY_CHANGED_DELETE, new Object[] {0, 1, "H"})),
                textSignals());
    }

    /**
     * Checks: the offset and the length of a deletion count characters, not {@code char}s: an emoji outside the
     * BMP after "A" is the character 1 and has the length 1.
     * <p>
     * Why (Swing, ATK, wrapper): Swing counts in the {@code char}s of a Java {@code String}, where the emoji takes
     * two, and ATK counts in characters. With the offset in {@code char}s, Orca would read the text around the
     * wrong place, and every change after the emoji would point one character too far.
     */
    @Test
    void deletionCountsCharactersOutsideTheBmpAsOne() throws Exception {
        onEdt(() -> {
            field.setText("A\uD83D\uDE00BC");
            return null;
        });
        focusField();
        bridge.clear();

        remove(1, 2);
        remove(1, 1);

        assertEquals(List.of(
                        RecordingNativeBridge.Call.of("emitSignal", fieldContext,
                                AtkSignal.TEXT_PROPERTY_CHANGED_DELETE, new Object[] {1, 1, "\uD83D\uDE00"}),
                        RecordingNativeBridge.Call.of("emitSignal", fieldContext,
                                AtkSignal.TEXT_PROPERTY_CHANGED_DELETE, new Object[] {1, 1, "B"})),
                textSignals());
    }

    /**
     * Checks: after the field got the focus, an insertion reaches the native layer as {@code text_insert} with
     * the offset, the length and the inserted text, also after a deletion.
     * <p>
     * Why (wrapper): an insertion and a deletion share the snapshot. The old signal takes its length from the
     * character count that the native layer stored at the previous old signal, so an insertion after a deletion
     * with the text would get a wrong length. Both kinds of change therefore go with their text.
     */
    @Test
    void insertionSendsTheInsertedText() throws Exception {
        focusField();
        bridge.clear();

        remove(10, 1);
        insert(10, "X!");

        assertEquals(List.of(
                        RecordingNativeBridge.Call.of("emitSignal", fieldContext,
                                AtkSignal.TEXT_PROPERTY_CHANGED_DELETE, new Object[] {10, 1, "d"}),
                        RecordingNativeBridge.Call.of("emitSignal", fieldContext,
                                AtkSignal.TEXT_PROPERTY_CHANGED_INSERT, new Object[] {10, 2, "X!"})),
                textSignals());
    }

    /**
     * Checks: for an empty text component, Swing answers {@code getTextRange(0, 0)} with null, not with an empty
     * string. The test runs no wrapper code.
     * <p>
     * Why (Swing): {@code AccessibleJTextComponent.getTextRange} reads the document only when its two indices
     * differ, and returns null otherwise. The wrapper reads the text of its snapshot with this method, and null
     * is a text that it could not read. So it does not ask Swing for the text of an empty component and takes
     * the empty string. If Swing returns an empty string one day, the wrapper needs no case of its own for an
     * empty text.
     */
    @Test
    void precondition_swingGivesNoTextForAnEmptyRange() throws Exception {
        String range = onEdt(() -> {
            AccessibleEditableText text = new JTextField().getAccessibleContext().getAccessibleEditableText();
            assertEquals(0, text.getCharCount());
            return text.getTextRange(0, 0);
        });

        assertNull(range);
    }

    /**
     * Checks: a deletion that leaves the field empty reaches the native layer as {@code text_remove} with the
     * removed text, as the deletion before it does.
     * <p>
     * Why (Swing, wrapper, Orca): Swing gives no text for an empty component (see
     * {@link #precondition_swingGivesNoTextForAnEmptyRange}), so the wrapper had no snapshot of a field that
     * became empty and sent that deletion as the old {@code text_changed} signal. The bus then delivered no
     * event for it, or one with an empty text: the native layer takes the length of the old signal from the
     * character count that it stored at the previous old signal ({@code Previous_Count} in {@code AtkWrapper.c}),
     * and a signal with a text stores none. This is BackSpace on the last character of a field, and the
     * deletion of a selection that holds the whole text. Orca speaks a deleted character only from the text of
     * the event, see {@link #deletionSendsTheRemovedText}.
     */
    @Test
    void deletionThatEmptiesTheFieldSendsTheRemovedText() throws Exception {
        onEdt(() -> {
            field.setText("ab");
            return null;
        });
        focusField();
        bridge.clear();

        remove(1, 1);
        remove(0, 1);

        assertEquals(List.of(
                        RecordingNativeBridge.Call.of("emitSignal", fieldContext,
                                AtkSignal.TEXT_PROPERTY_CHANGED_DELETE, new Object[] {1, 1, "b"}),
                        RecordingNativeBridge.Call.of("emitSignal", fieldContext,
                                AtkSignal.TEXT_PROPERTY_CHANGED_DELETE, new Object[] {0, 1, "a"})),
                textSignals());
    }

    /**
     * Checks: in a field that is empty when it gets the focus, the first character reaches the native layer as
     * {@code text_insert} with its text, and the deletion of this only character as {@code text_remove} with the
     * removed text.
     * <p>
     * Why (Swing, wrapper): an empty field is where a user starts to type, a search field for example. The
     * wrapper takes its snapshot when the field gets the focus, and Swing gives no text for an empty component
     * (see {@link #precondition_swingGivesNoTextForAnEmptyRange}). Without a snapshot of the empty text, the first
     * character went as the old signal, and its deletion too, because the field was empty again.
     */
    @Test
    void emptyFieldSendsTheTextOfItsFirstCharacter() throws Exception {
        onEdt(() -> {
            field.setText("");
            return null;
        });
        focusField();
        bridge.clear();

        insert(0, "a");
        remove(0, 1);

        assertEquals(List.of(
                        RecordingNativeBridge.Call.of("emitSignal", fieldContext,
                                AtkSignal.TEXT_PROPERTY_CHANGED_INSERT, new Object[] {0, 1, "a"}),
                        RecordingNativeBridge.Call.of("emitSignal", fieldContext,
                                AtkSignal.TEXT_PROPERTY_CHANGED_DELETE, new Object[] {0, 1, "a"})),
                textSignals());
    }

    /**
     * Checks: without a snapshot of the field, a change still reaches the native layer as the old
     * {@code text_changed} signal with the offset.
     * <p>
     * Why (wrapper): the wrapper keeps the text of the last focused field only. A change of another field, for
     * example a field that a program changes without the focus, must still reach the assistive technology.
     */
    @Test
    void changeWithoutSnapshotSendsTheOffset() throws Exception {
        JTextField other = onEdt(() -> new JTextField("Other"));
        onEdt(() -> {
            other.getAccessibleContext().firePropertyChange(
                    AccessibleContext.ACCESSIBLE_STATE_PROPERTY, null, AccessibleState.FOCUSED);
            return null;
        });
        bridge.clear();

        remove(10, 1);

        assertEquals(List.of(
                        RecordingNativeBridge.Call.of("emitSignal", fieldContext,
                                AtkSignal.TEXT_PROPERTY_CHANGED, new Object[] {10})),
                textSignals());
    }

    /**
     * Checks: a change that the snapshot does not explain, because the text changed without an event, reaches
     * the native layer as the old {@code text_changed} signal, and the next change goes with its text again.
     * <p>
     * Why (wrapper): a wrong removed text is worse than no text, because Orca would say a character that the user
     * did not delete. The wrapper compares the text around the change with the snapshot and sends the text only
     * when they match.
     */
    @Test
    void changeThatTheSnapshotDoesNotExplainSendsTheOffset() throws Exception {
        focusField();
        onEdt(() -> {
            fieldContext.removePropertyChangeListener(AtkWrapper.propertyChangeListener);
            field.setText("Goodbye world");
            fieldContext.addPropertyChangeListener(AtkWrapper.propertyChangeListener);
            return null;
        });
        bridge.clear();

        remove(0, 1);
        remove(0, 1);

        assertEquals(List.of(
                        RecordingNativeBridge.Call.of("emitSignal", fieldContext,
                                AtkSignal.TEXT_PROPERTY_CHANGED, new Object[] {0}),
                        RecordingNativeBridge.Call.of("emitSignal", fieldContext,
                                AtkSignal.TEXT_PROPERTY_CHANGED_DELETE, new Object[] {0, 1, "o"})),
                textSignals());
    }

    /**
     * Checks: a change that Swing reports with an {@code AccessibleTextSequence} reaches the native layer with
     * the text of the sequence, as before the snapshot.
     * <p>
     * Why (wrapper): a component such as the editor of an IDE sends the removed text itself. The snapshot must
     * not change what such a component sends.
     */
    @Test
    void textSequenceKeepsItsText() throws Exception {
        focusField();
        bridge.clear();

        onEdt(() -> {
            fieldContext.firePropertyChange(AccessibleContext.ACCESSIBLE_TEXT_PROPERTY,
                    new javax.accessibility.AccessibleTextSequence(3, 5, "lo"), null);
            return null;
        });

        assertEquals(List.of(
                        RecordingNativeBridge.Call.of("emitSignal", fieldContext,
                                AtkSignal.TEXT_PROPERTY_CHANGED_DELETE, new Object[] {3, 2, "lo"})),
                textSignals());
        assertTrue(textSignals().stream()
                .noneMatch(call -> call.args().get(0).equals(AtkSignal.TEXT_PROPERTY_CHANGED)));
    }
}
