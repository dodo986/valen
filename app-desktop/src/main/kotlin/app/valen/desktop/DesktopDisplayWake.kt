/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.desktop

import androidx.compose.ui.awt.ComposeWindow
import java.awt.Component
import java.awt.Container
import java.awt.Frame
import java.awt.GraphicsConfiguration
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import java.beans.PropertyChangeListener
import javax.swing.SwingUtilities
import javax.swing.Timer

/**
 * Recovers Compose Desktop / Skiko rendering after a monitor turns off and back on (Windows
 * DisplayPort/HDMI DPMS `DXGI_ERROR_DEVICE_REMOVED` or Linux X11/Wayland DPMS vsync stall),
 * where background audio keeps playing but the Compose window stops painting frames.
 */
object DesktopDisplayWake {
    fun attach(window: ComposeWindow): () -> Unit {
        val state = WakeWatcher(window)
        val install = { if (!state.detached) state.attach() }
        if (SwingUtilities.isEventDispatchThread()) install() else SwingUtilities.invokeLater(install)
        return {
            if (SwingUtilities.isEventDispatchThread()) state.detach() else SwingUtilities.invokeLater { state.detach() }
        }
    }

    private class WakeWatcher(private val window: ComposeWindow) {
        var detached = false
        private var lastGc: GraphicsConfiguration? = window.graphicsConfiguration
        private var lastWakeAtMs = 0L
        private var lastActivityAtMs = System.currentTimeMillis()
        private var pendingRevalidate = false

        private val quickTimer = Timer(60) {
            if (!detached) kick(revalidate = pendingRevalidate)
        }.apply { isRepeats = false }

        private val settleTimer = Timer(340) {
            if (!detached) {
                val reval = pendingRevalidate
                pendingRevalidate = false
                kick(revalidate = reval)
            }
        }.apply { isRepeats = false }

        private fun scheduleWake(revalidate: Boolean) {
            if (detached) return
            if (revalidate) pendingRevalidate = true
            quickTimer.restart()
            settleTimer.restart()
        }

        private val windowListener = object : WindowAdapter() {
            override fun windowActivated(e: WindowEvent) {
                lastActivityAtMs = System.currentTimeMillis()
                scheduleWake(revalidate = gcChanged())
            }
            override fun windowDeiconified(e: WindowEvent) {
                lastActivityAtMs = System.currentTimeMillis()
                scheduleWake(revalidate = true)
            }
            override fun windowOpened(e: WindowEvent) {
                lastActivityAtMs = System.currentTimeMillis()
                scheduleWake(revalidate = false)
            }
        }

        private val focusListener = object : WindowFocusListener {
            override fun windowGainedFocus(e: WindowEvent) {
                lastActivityAtMs = System.currentTimeMillis()
                scheduleWake(revalidate = gcChanged())
            }
            override fun windowLostFocus(e: WindowEvent) = Unit
        }

        private val componentListener = object : ComponentAdapter() {
            override fun componentShown(e: ComponentEvent) = scheduleWake(revalidate = true)
            override fun componentResized(e: ComponentEvent) = scheduleWake(revalidate = false)
        }

        private val propertyListener = PropertyChangeListener {
            lastGc = window.graphicsConfiguration
            scheduleWake(revalidate = true)
        }

        // If the window stayed focused while the monitor slept and the user moves/clicks back in
        // after a real idle gap, nudge Skiko once without interrupting live interaction/animations.
        private val mouseListener = object : MouseAdapter() {
            override fun mouseEntered(e: MouseEvent) = onPointerActivity()
            override fun mousePressed(e: MouseEvent) = onPointerActivity()
        }

        private fun onPointerActivity() {
            val now = System.currentTimeMillis()
            val changed = gcChanged()
            val idleLongEnough = now - lastActivityAtMs >= IDLE_WAKE_MS
            lastActivityAtMs = now
            if (!changed && !idleLongEnough) return
            if (now - lastWakeAtMs < 2_000L && !changed) return
            lastWakeAtMs = now
            scheduleWake(revalidate = changed)
        }

        private fun gcChanged(): Boolean {
            val cur = window.graphicsConfiguration
            if (cur === lastGc) return false
            lastGc = cur
            return true
        }

        fun attach() {
            window.addWindowListener(windowListener)
            window.addWindowFocusListener(focusListener)
            window.addComponentListener(componentListener)
            window.addPropertyChangeListener("graphicsConfiguration", propertyListener)
            window.contentPane?.addMouseListener(mouseListener)
        }

        fun detach() {
            if (detached) return
            detached = true
            quickTimer.stop()
            settleTimer.stop()
            window.removeWindowListener(windowListener)
            window.removeWindowFocusListener(focusListener)
            window.removeComponentListener(componentListener)
            window.removePropertyChangeListener("graphicsConfiguration", propertyListener)
            window.contentPane?.removeMouseListener(mouseListener)
        }

        private fun kick(revalidate: Boolean) {
            if (detached || !window.isDisplayable || !window.isShowing) return
            if ((window.extendedState and Frame.ICONIFIED) != 0) return
            runCatching {
                if (revalidate) {
                    window.invalidate()
                    window.validate()
                }
                kickSkiaLayers(window, revalidate)
                // Avoid asking Swing to repaint the JFrame/JRootPane over Skia's heavyweight
                // canvas unless a real display/geometry change needs revalidation.
                if (revalidate) {
                    window.repaint()
                }
            }
        }

        private fun kickSkiaLayers(root: Component, revalidate: Boolean) {
            val clsName = root.javaClass.name
            if (clsName.contains("SkiaLayer")) {
                runCatching {
                    if (revalidate) {
                        root.invalidate()
                        root.validate()
                    }
                    val needRedraw = root.javaClass.methods.firstOrNull {
                        it.name == "needRedraw" && it.parameterCount == 0
                    }
                    needRedraw?.invoke(root)
                    if (revalidate) {
                        root.repaint()
                    }
                }
            }
            if (root is Container) {
                val count = root.componentCount
                for (i in 0 until count) {
                    kickSkiaLayers(root.getComponent(i), revalidate)
                }
            }
        }
    }

    private const val IDLE_WAKE_MS = 30_000L
}
