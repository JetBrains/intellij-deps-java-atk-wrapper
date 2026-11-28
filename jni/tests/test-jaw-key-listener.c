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

/*
 * The key listeners of ATK and the accessibility bus.
 *
 * libatspi takes the D-Bus daemon at AT_SPI_BUS_ADDRESS for the accessibility
 * bus. The test starts such a daemon itself, and the address is in the
 * environment before the JVM starts. After the test the bus is gone, and the
 * wrapper gives no key event to a key listener for the rest of the process.
 * So this program has only this test; every other native test belongs to
 * test-jaw-object.c.
 */

#include "jaw-test-jvm.h"
#include "jawutil.h"
#include <atspi/atspi.h>
#include <dbus/dbus.h>
#include <glib/gstdio.h>
#include <signal.h>
#include <sys/prctl.h>
#include <sys/types.h>
#include <sys/wait.h>

#define BUS_DAEMON "dbus-daemon"

/* The directory of the socket of the bus, the socket and its address. */
static gchar *bus_directory = NULL;
static gchar *bus_socket = NULL;
static gchar *bus_address = NULL;

/* An AtkKeySnoopFunc that counts its calls in the gint at @data. */
static gint count_key_event(AtkKeyEventStruct *event, gpointer data) {
    (void)event;
    *(gint *)data += 1;
    return FALSE;
}

/* Runs in the daemon before it starts: the daemon ends with the test. */
static void end_with_the_test(gpointer data) {
    (void)data;
    prctl(PR_SET_PDEATHSIG, SIGKILL);
}

/*
 * Starts a D-Bus daemon at bus_address and returns when it accepts
 * connections. stop_bus ends it.
 */
static GPid start_bus(void) {
    gchar *address_option = g_strdup_printf("--address=%s", bus_address);
    gchar *arguments[] = {BUS_DAEMON,     "--session",         "--nofork",
                          address_option, "--print-address=1", NULL};
    GPid daemon = 0;
    gint output = -1;
    GError *error = NULL;

    g_spawn_async_with_pipes(
        NULL, arguments, NULL, G_SPAWN_SEARCH_PATH | G_SPAWN_DO_NOT_REAP_CHILD,
        end_with_the_test, NULL, &daemon, NULL, &output, NULL, &error);
    g_assert_no_error(error);
    g_free(address_option);

    /* The daemon prints its address when it listens there. */
    GIOChannel *channel = g_io_channel_unix_new(output);
    g_io_channel_set_close_on_unref(channel, TRUE);
    gchar *printed_address = NULL;
    GIOStatus status =
        g_io_channel_read_line(channel, &printed_address, NULL, NULL, &error);
    g_assert_no_error(error);
    g_assert_cmpint(status, ==, G_IO_STATUS_NORMAL);
    g_free(printed_address);
    g_io_channel_unref(channel);

    return daemon;
}

/* Ends the daemon and leaves nothing at bus_address. */
static void stop_bus(GPid daemon) {
    kill(daemon, SIGTERM);
    waitpid(daemon, NULL, 0);
    g_spawn_close_pid(daemon);
    g_unlink(bus_socket);
}

/*
 * A key listener of ATK gets key events while the accessibility bus is there,
 * and none after the bus is gone, also when a new bus is at its address
 * (IJPL-252515). For every key event the key listener of the AT-SPI bridge
 * makes libatspi attach the connection of the bus to another main context
 * (send_and_allow_reentry and atspi_set_main_context, at-spi2-core 2.52 and
 * 2.56). libatspi passes a NULL connection on, and libdbus aborts the process
 * on it; the ticket has that abort from the same call of libatspi at the exit
 * of the JVM. The bridge connects to the bus once, when it starts, so a new
 * bus does not bring it back, and the wrapper does not make libatspi look for
 * a bus at every key. Without dbus-daemon the test checks only that a
 * listener gets no key when the bus was never there.
 */
static void
test_key_listener_gets_keys_until_the_accessibility_bus_is_gone(void) {
    gint calls = 0;
    guint listener = atk_add_key_event_listener(count_key_event, &calls);
    g_assert_cmpuint(listener, !=, 0);

    /* The key a. */
    AtkKeyEventStruct event = {0};
    event.type = ATK_KEY_EVENT_PRESS;
    event.keyval = 0x61;
    event.length = 1;
    event.string = (gchar *)"a";

    gchar *daemon_path = g_find_program_in_path(BUS_DAEMON);
    if (daemon_path == NULL) {
        /* Nothing ever listened at the address of the bus. */
        jaw_util_dispatch_key_event(&event);
        atk_remove_key_event_listener(listener);
        g_rmdir(bus_directory);

        g_assert_cmpint(calls, ==, 0);
        g_test_skip(BUS_DAEMON " is not installed, so the test checked only "
                               "a bus that was never there");
        return;
    }
    g_free(daemon_path);

    GPid daemon = start_bus();
    /* libatspi takes the daemon for the accessibility bus. */
    DBusConnection *bus = atspi_get_a11y_bus();
    g_assert_nonnull(bus);
    jaw_util_dispatch_key_event(&event);
    gint calls_with_the_bus = calls;
    stop_bus(daemon);

    /*
     * libatspi sees the end of the bus when it reads from the connection.
     * The main loop does that in an application; this program has none.
     */
    for (gint reads = 0; reads < 50; reads++) {
        if (!dbus_connection_read_write(bus, 100)) {
            break;
        }
    }
    g_assert_false(dbus_connection_get_is_connected(bus));
    jaw_util_dispatch_key_event(&event);
    gint calls_after_the_bus = calls;

    /* A new bus at the same address. */
    daemon = start_bus();
    jaw_util_dispatch_key_event(&event);
    gint calls_with_a_new_bus = calls;
    stop_bus(daemon);

    atk_remove_key_event_listener(listener);
    g_rmdir(bus_directory);

    g_assert_cmpint(calls_with_the_bus, ==, 1);
    g_assert_cmpint(calls_after_the_bus, ==, 1);
    g_assert_cmpint(calls_with_a_new_bus, ==, 1);
}

int main(int argc, char **argv) {
    /*
     * The environment is complete before the JVM starts its threads.
     * With SSH_CONNECTION libatspi does not warn about a bus that it cannot
     * reach, and a warning ends a GLib test.
     */
    GError *error = NULL;
    bus_directory = g_dir_make_tmp("jaw-test-bus-XXXXXX", &error);
    g_assert_no_error(error);
    bus_socket = g_build_filename(bus_directory, "bus", NULL);
    bus_address = g_strdup_printf("unix:path=%s", bus_socket);
    g_setenv("AT_SPI_BUS_ADDRESS", bus_address, TRUE);
    g_setenv("SSH_CONNECTION", "test-jaw-key-listener", TRUE);

    jaw_test_init(&argc, &argv);

    jaw_test_add(
        "/jaw/util/key-listener-gets-keys-until-the-bus-is-gone",
        test_key_listener_gets_keys_until_the_accessibility_bus_is_gone);

    return jaw_test_run();
}
