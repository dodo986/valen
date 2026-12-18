/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.desktop

import kotlinx.coroutines.runBlocking
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.types.Variant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class LinuxTrayTest {
    @Test fun `a panel can read the icon and invoke every menu entry`() = runBlocking {
        // Run under dbus-run-session, never take the real desktop's watcher name.
        assumeTrue(System.getenv("VALEN_TEST_PRIVATE_BUS") == "1")
        val actions = LinkedBlockingQueue<TrayCommand>()
        val states = LinkedBlockingQueue<Boolean>()
        val watcher = object : TrayWatcher, ReadOnlyTray("/StatusNotifierWatcher", mapOf(
            "IsStatusNotifierHostRegistered" to Variant(true),
        )) {
            lateinit var destination: String
            override fun RegisterStatusNotifierItem(service: String) {
                destination = org.freedesktop.dbus.connections.AbstractConnection.getCallInfo().source
            }
        }
        DBusConnectionBuilder.forSessionBus().withShared(false).build().use { bus ->
            bus.exportObject(watcher.objectPath, watcher)
            bus.requestBusName("org.kde.StatusNotifierWatcher")
            LinuxTray(this, states::offer).use { tray ->
                tray.start(BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), actions::offer)
                assertEquals(true, states.poll())
                fun call(path: String, method: String, vararg args: String): String {
                    val p = ProcessBuilder("gdbus", "call", "--session", "--dest", watcher.destination,
                        "--object-path", path, "--method", method, "--", *args).redirectErrorStream(true).start()
                    val result = p.inputStream.bufferedReader().readText()
                    assertEquals(0, p.waitFor(), result.take(500))
                    return result
                }
                val item = "org.kde.StatusNotifierItem"
                val props = call("/StatusNotifierItem", "org.freedesktop.DBus.Properties.GetAll", item)
                assertTrue(props.contains("IconPixmap") && props.contains("/Menu"))
                call("/StatusNotifierItem", "$item.Activate", "0", "0")
                assertEquals(TrayCommand.Show, actions.poll())
                val menu = "com.canonical.dbusmenu"
                val layout = call("/Menu", "$menu.GetLayout", "0", "-1", "[]")
                TrayCommand.entries.forEach {
                    assertTrue(layout.contains(it.label), layout)
                    call("/Menu", "$menu.Event", (it.ordinal + 1).toString(), "clicked", "<0>", "0")
                    assertEquals(it, actions.poll())
                }
                bus.releaseBusName("org.kde.StatusNotifierWatcher")
                assertEquals(false, states.poll(5, TimeUnit.SECONDS))
            }
        }
    }
}
