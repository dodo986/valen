/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.desktop

import app.valen.core.PlatformDirs
import app.valen.host.desktop.LinuxTray
import app.valen.host.desktop.TrayCommand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import javax.swing.SwingUtilities

/** Windows uses the native AWT tray. Prefer StatusNotifier on Linux, with XEmbed for old panels. */
internal class DesktopTray(
    private val image: BufferedImage,
    private val command: (TrayCommand) -> Unit,
    private val onUnavailable: () -> Unit,
) : AutoCloseable {
    private var awt: TrayIcon? = null
    @Volatile private var linux: LinuxTray? = null
    @Volatile private var closed = false
    var available = false
        private set

    private fun dispatch(action: TrayCommand) = SwingUtilities.invokeLater {
        if (!closed) command(action)
    }

    fun start(scope: CoroutineScope) {
        if (PlatformDirs.isWindows) return useAwt()
        scope.launch(Dispatchers.IO) {
            runCatching {
                val tray = LinuxTray(scope) { active ->
                    SwingUtilities.invokeLater {
                        if (!closed) {
                            if (active) {
                                removeAwt()
                                available = true
                            } else useAwt()
                        }
                    }
                }
                linux = tray
                if (closed) tray.close() else tray.start(image, ::dispatch)
            }.onFailure {
                System.err.println("valen: StatusNotifier unavailable: ${it.message}")
                SwingUtilities.invokeLater { if (!closed) useAwt() }
            }
        }
    }

    private fun useAwt() {
        if (awt != null) return
        available = runCatching {
            check(SystemTray.isSupported()) { "No system tray" }
            val menu = PopupMenu()
            for (action in TrayCommand.entries) {
                if (action == TrayCommand.Quit) menu.addSeparator()
                menu.add(MenuItem(action.label).apply { addActionListener { dispatch(action) } })
            }
            val tray = SystemTray.getSystemTray()
            val size = tray.trayIconSize
            val icon = TrayIcon(image.getScaledInstance(size.width, size.height, java.awt.Image.SCALE_SMOOTH), "Valen", menu)
            icon.isImageAutoSize = true
            icon.addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    if (SwingUtilities.isLeftMouseButton(e)) dispatch(TrayCommand.Show)
                    if (SwingUtilities.isMiddleMouseButton(e)) dispatch(TrayCommand.Toggle)
                }
            })
            tray.add(icon)
            awt = icon
            true
        }.onFailure { System.err.println("valen: tray unavailable: ${it.message}") }.getOrDefault(false)
        if (!available) onUnavailable()
    }

    private fun removeAwt() {
        awt?.let { SystemTray.getSystemTray().remove(it) }
        awt = null
    }

    override fun close() {
        closed = true
        removeAwt()
        linux?.close()
    }
}
