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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import javax.accessibility.AccessibleContext;
import javax.accessibility.AccessibleState;
import javax.swing.JPanel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The state ACTIVE that the wrapper reports for the active window.
 * <p>
 * A headless test cannot create a window, so a {@code JPanel} stands for one: the code under test uses only the
 * accessible context of the window. The AWT events that call this code are covered in {@code tests/atspi/}.
 */
class ActiveWindowTest extends AtkTestBase {

    private JPanel window;
    private AccessibleContext windowContext;

    @BeforeEach
    void createWindow() throws Exception {
        onEdt(() -> {
            window = new JPanel();
            windowContext = window.getAccessibleContext();
            return null;
        });
    }

    private static RecordingNativeBridge.Call activeState(AccessibleContext context, boolean value) {
        return RecordingNativeBridge.Call.of("objectStateChange", context, AccessibleState.ACTIVE, value);
    }

    // IJPL-261986

    /**
     * Checks: the active window is reported with the state ACTIVE once, also when the wrapper learns about it
     * again, and its context is registered with the native layer.
     * <p>
     * Why (wrapper, Orca): the wrapper looks at the active window at each focus event, and most focus events
     * stay in one window. A screen reader presents a window when it becomes active, so a second report of the
     * same activation would be a change that did not happen. The native layer finds the ATK object of a context
     * only after its registration, see {@code AtkWrapperDisposer}.
     */
    @Test
    void anActiveWindowIsReportedOnce() throws Exception {
        onEdt(() -> {
            AtkWrapper.reportActiveWindow(window);
            AtkWrapper.reportActiveWindow(window);
            return null;
        });

        assertEquals(List.of(activeState(windowContext, true)), bridge.calls());
        assertTrue(bridge.createdResources().contains(windowContext), "the context of the window is registered");
    }

    /**
     * Checks: a window that lost the activation is reported without the state ACTIVE, and with the state again
     * at its next activation.
     * <p>
     * Why (wrapper, Orca): the wrapper remembers the reported window to report an activation once, see
     * {@link #anActiveWindowIsReportedOnce}. It must forget the window at the deactivation, or the return to a
     * window is never reported. Orca 50 presents a window for the state only when the window is not its active
     * window, and it drops its active window when that window loses the state.
     */
    @Test
    void aWindowIsReportedAgainAfterItWasInactive() throws Exception {
        onEdt(() -> {
            AtkWrapper.reportActiveWindow(window);
            AtkWrapper.reportInactiveWindow(window);
            AtkWrapper.reportActiveWindow(window);
            return null;
        });

        assertEquals(
                List.of(activeState(windowContext, true), activeState(windowContext, false),
                        activeState(windowContext, true)),
                bridge.calls());
    }

    /**
     * Checks: a window that was never reported as active is still reported without the state ACTIVE when it
     * loses the activation.
     * <p>
     * Why (wrapper): the wrapper reports an activation only at a focus event, so it has no report for a window
     * that was active before the wrapper started. That window loses the state as any other does, and a screen
     * reader that took it for the active window learns that only from this report.
     */
    @Test
    void aWindowThatWasNotReportedIsStillReportedAsInactive() throws Exception {
        onEdt(() -> {
            AtkWrapper.reportInactiveWindow(window);
            return null;
        });

        assertEquals(List.of(activeState(windowContext, false)), bridge.calls());
    }

    /**
     * Checks: nothing is reported while no window of the application is active.
     * <p>
     * Why (Swing, wrapper): at each focus event the wrapper passes on the result of
     * {@code KeyboardFocusManager.getActiveWindow()}, which is null when the application has no active window.
     */
    @Test
    void noWindowIsReportedWhileNoneIsActive() throws Exception {
        onEdt(() -> {
            AtkWrapper.reportActiveWindow(null);
            return null;
        });

        assertEquals(List.of(), bridge.calls());
    }
}
