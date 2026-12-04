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
import java.util.concurrent.TimeUnit;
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
    private JPanel nextWindow;
    private AccessibleContext nextWindowContext;

    @BeforeEach
    void createWindows() throws Exception {
        onEdt(() -> {
            window = new JPanel();
            windowContext = window.getAccessibleContext();
            nextWindow = new JPanel();
            nextWindowContext = nextWindow.getAccessibleContext();
            return null;
        });
    }

    /** Waits until the wrapper made the expected calls, for a report that the wrapper makes after a delay. */
    private void waitForCalls(List<RecordingNativeBridge.Call> expected) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!expected.equals(bridge.calls()) && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertEquals(expected, bridge.calls());
    }

    /** Waits longer than the wrapper waits with the report of a deactivation, and for the EDT to finish it. */
    private static void waitUntilDeactivationWouldBeReported() throws Exception {
        Thread.sleep(2L * AtkWrapper.DEACTIVATION_REPORT_DELAY_MS);
        onEdt(() -> null);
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
     * Checks: a window that lost the activation is reported without the state ACTIVE, not at once but after a
     * delay, when no window of the application became active. At its next activation it is reported with the
     * state again.
     * <p>
     * Why (wrapper, Orca): the wrapper remembers the reported window to report an activation once, see
     * {@link #anActiveWindowIsReportedOnce}. It must forget the window at the deactivation, or the return to a
     * window is never reported. Orca 50 presents a window for the state only when the window is not its active
     * window, and it drops its active window when that window loses the state. The delay is for
     * {@link #deactivationIsNotReportedWhenNextWindowOfApplicationBecomesActive}.
     */
    @Test
    void aWindowIsReportedAsInactiveAfterDelayAndAgainAsActive() throws Exception {
        onEdt(() -> {
            AtkWrapper.reportActiveWindow(window);
            AtkWrapper.reportInactiveWindow(window);
            assertEquals(List.of(activeState(windowContext, true)), bridge.calls());
            return null;
        });
        waitForCalls(List.of(activeState(windowContext, true), activeState(windowContext, false)));

        onEdt(() -> {
            AtkWrapper.reportActiveWindow(window);
            return null;
        });

        assertEquals(
                List.of(activeState(windowContext, true), activeState(windowContext, false),
                        activeState(windowContext, true)),
                bridge.calls());
    }

    /**
     * Checks: when the next window of the application becomes active after a window lost the activation, only
     * the next window is reported, with the state ACTIVE. The window before is not reported without the state,
     * also not later.
     * <p>
     * Why (Swing, Orca): AWT deactivates a window at the moment when the next window of the application becomes
     * active, or a few milliseconds before it. Orca 50 drops an event that comes less than 0.1 s after an event
     * of the same type from the same application ({@code EventManager._ignore_by_spam_filter}), and the two
     * changes of the state have one type. While the wrapper reported the deactivation first, Orca dropped the
     * activation of a dialog that followed another dialog and did not say its title. Orca makes the next window
     * its active window for the activation alone.
     * <p>
     * May change when: Orca tells the two values of the state apart in that filter. The delay then only makes
     * the report of a deactivation late.
     */
    @Test
    void deactivationIsNotReportedWhenNextWindowOfApplicationBecomesActive() throws Exception {
        onEdt(() -> {
            AtkWrapper.reportActiveWindow(window);
            AtkWrapper.reportInactiveWindow(window);
            AtkWrapper.reportActiveWindow(nextWindow);
            return null;
        });
        List<RecordingNativeBridge.Call> activations =
                List.of(activeState(windowContext, true), activeState(nextWindowContext, true));
        assertEquals(activations, bridge.calls());

        waitUntilDeactivationWouldBeReported();

        assertEquals(activations, bridge.calls());
    }

    /**
     * Checks: a window that lost the activation and gets it back at once is reported with the state ACTIVE
     * again, and not without the state.
     * <p>
     * Why (wrapper, Orca): a window of another application can be active between the two events, and a screen
     * reader then presents that window. It presents the window of this application again only for a new report
     * of the state. The report costs nothing when no other window was active: Orca 50 does nothing for the
     * state of the window that is its active window.
     */
    @Test
    void aWindowThatIsActiveAgainAtOnceIsReportedAsActiveAgain() throws Exception {
        onEdt(() -> {
            AtkWrapper.reportActiveWindow(window);
            AtkWrapper.reportInactiveWindow(window);
            AtkWrapper.reportActiveWindow(window);
            return null;
        });
        List<RecordingNativeBridge.Call> activations =
                List.of(activeState(windowContext, true), activeState(windowContext, true));
        assertEquals(activations, bridge.calls());

        waitUntilDeactivationWouldBeReported();

        assertEquals(activations, bridge.calls());
    }

    /**
     * Checks: a window that was never reported as active is still reported without the state ACTIVE after it
     * lost the activation.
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

        waitForCalls(List.of(activeState(windowContext, false)));
    }

    /**
     * Checks: a focus event without an active window does not drop the report of a deactivation: the window is
     * still reported without the state ACTIVE.
     * <p>
     * Why (Swing, wrapper): at each focus event the wrapper passes on the result of
     * {@code KeyboardFocusManager.getActiveWindow()}, which is null when the application has no active window.
     * Only a window that becomes active shows that the activation stays in the application.
     */
    @Test
    void deactivationIsReportedWhenNoWindowBecomesActive() throws Exception {
        onEdt(() -> {
            AtkWrapper.reportActiveWindow(window);
            AtkWrapper.reportInactiveWindow(window);
            AtkWrapper.reportActiveWindow(null);
            return null;
        });

        waitForCalls(List.of(activeState(windowContext, true), activeState(windowContext, false)));
    }

    /**
     * Checks: when a second window loses the activation while the report of the first one waits, and no window
     * becomes active, both windows are reported without the state ACTIVE, once each and in the order of their
     * deactivation.
     * <p>
     * Why (Swing, wrapper, Orca): the wrapper reports the activation of a window at the focus of its component,
     * so a window with no component that can take the focus becomes active and inactive again with no report.
     * The wrapper waited with the report of one window only, and the second deactivation replaced the first one.
     * The first window then kept the state ACTIVE, and Orca 50 drops its active window only when that window
     * loses the state.
     */
    @Test
    void everyWindowThatLostTheActivationIsReportedAsInactive() throws Exception {
        onEdt(() -> {
            AtkWrapper.reportActiveWindow(window);
            AtkWrapper.reportInactiveWindow(window);
            AtkWrapper.reportInactiveWindow(nextWindow);
            AtkWrapper.reportInactiveWindow(window);
            return null;
        });

        waitForCalls(List.of(activeState(windowContext, true), activeState(windowContext, false),
                activeState(nextWindowContext, false)));
    }

    /**
     * Checks: an activation drops the reports of all the windows that wait for their deactivation.
     * <p>
     * Why (wrapper, Orca): the screen reader learns from the activation that the windows before it are not
     * active, see {@link #deactivationIsNotReportedWhenNextWindowOfApplicationBecomesActive}. A report of one of
     * them right after the activation would make Orca 50 drop the activation.
     */
    @Test
    void activationDropsTheReportsOfAllWaitingWindows() throws Exception {
        onEdt(() -> {
            AtkWrapper.reportActiveWindow(window);
            AtkWrapper.reportInactiveWindow(window);
            AtkWrapper.reportInactiveWindow(nextWindow);
            AtkWrapper.reportActiveWindow(window);
            return null;
        });
        List<RecordingNativeBridge.Call> activations =
                List.of(activeState(windowContext, true), activeState(windowContext, true));
        assertEquals(activations, bridge.calls());

        waitUntilDeactivationWouldBeReported();

        assertEquals(activations, bridge.calls());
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
