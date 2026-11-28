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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import javax.accessibility.AccessibleContext;
import javax.swing.JLabel;
import org.junit.jupiter.api.Test;

/**
 * The messages that an application sends with {@link AtkWrapper#announce} for the assistive technology to present.
 */
class AnnouncementTest extends AtkTestBase {

    // IJPL-261918

    /**
     * Checks: an announcement reaches the native layer with its context, its text and its politeness, and the
     * context has a native resource before the call.
     * <p>
     * Why (wrapper, Orca): the native layer emits the ATK signal on the ATK object of the context, and it finds
     * this object only through the record of the disposer. AT-SPI sends the signal as the
     * {@code object:announcement} event, and Orca 50 presents the text of this event.
     */
    @Test
    void announcementReachesTheNativeLayer() throws Exception {
        AccessibleContext context = onEdt(() -> new JLabel("source").getAccessibleContext());

        assertTrue(AtkWrapper.sendAnnouncement(context, "Branch restored", true));
        assertTrue(AtkWrapper.sendAnnouncement(context, "Indexing finished", false));

        assertEquals(List.of(context), bridge.createdResources());
        assertEquals(List.of(
                        RecordingNativeBridge.Call.of("emitAnnouncement", context, "Branch restored", true),
                        RecordingNativeBridge.Call.of("emitAnnouncement", context, "Indexing finished", false)),
                bridge.calls("emitAnnouncement"));
    }

    /**
     * Checks: the result of the native layer is the result of the announcement.
     * <p>
     * Why (wrapper): the native layer returns false when ATK has neither the {@code notification} signal nor the
     * {@code announcement} signal, which is ATK before 2.46. The application then knows that the wrapper sent
     * nothing, and it can announce in another way.
     */
    @Test
    void resultComesFromTheNativeLayer() throws Exception {
        bridge.announcementResult = false;
        AccessibleContext context = onEdt(() -> new JLabel("source").getAccessibleContext());

        assertFalse(AtkWrapper.sendAnnouncement(context, "Branch restored", true));
    }

    /**
     * Checks: a call without a context or without a text sends nothing and makes no native resource.
     * <p>
     * Why (wrapper): the native layer needs an ATK object to emit the signal on, and an empty text has nothing
     * to present.
     */
    @Test
    void incompleteAnnouncementSendsNothing() throws Exception {
        AccessibleContext context = onEdt(() -> new JLabel("source").getAccessibleContext());

        assertFalse(AtkWrapper.sendAnnouncement(null, "Branch restored", true));
        assertFalse(AtkWrapper.sendAnnouncement(context, null, true));
        assertFalse(AtkWrapper.sendAnnouncement(context, "", true));

        assertTrue(bridge.calls().isEmpty());
        assertTrue(bridge.createdResources().isEmpty());
    }

    /**
     * Checks: {@code announce} returns false and makes no native call while accessibility is not active.
     * <p>
     * Why (test setup, wrapper): the tests run without the native library, so accessibility is not active here.
     * An application can call {@code announce} after the wrapper failed to start, and a native call without the
     * library throws {@code UnsatisfiedLinkError}.
     */
    @Test
    void announceDoesNothingWithoutAccessibility() throws Exception {
        AccessibleContext context = onEdt(() -> new JLabel("source").getAccessibleContext());

        assertFalse(AtkWrapper.announce(context, "Branch restored", true));

        assertTrue(bridge.calls().isEmpty());
        assertTrue(bridge.createdResources().isEmpty());
    }
}
