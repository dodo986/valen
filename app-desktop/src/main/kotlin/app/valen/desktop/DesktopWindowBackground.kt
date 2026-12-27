/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.desktop

import androidx.compose.ui.awt.ComposeWindow
import java.awt.Color
import java.awt.Component
import java.awt.Container
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.plaf.ColorUIResource

/**
 * Replaces Swing/AWT's default `#EEEEEE` panel/control background with Valen's black ground so
 * XWayland/AWT exposes, buffer-swap races, and geometry resyncs never flash a light-grey frame
 * across the desktop window.
 */
internal object DesktopWindowBackground {
    val color: Color = Color.BLACK

    private val uiKeys = arrayOf(
        "Panel.background",
        "control",
        "window",
        "Viewport.background",
        "OptionPane.background",
        "SplitPane.background",
        "ScrollPane.background",
        "RootPane.background",
        "Desktop.background",
    )

    fun installDefaults() {
        val uiColor = ColorUIResource(color)
        for (key in uiKeys) {
            UIManager.put(key, uiColor)
        }
    }

    fun apply(window: ComposeWindow) {
        val run = {
            installDefaults()
            applyToTree(window)
        }
        if (SwingUtilities.isEventDispatchThread()) {
            run()
            // Re-run once after Compose finishes attaching SkiaLayer to the content pane.
            SwingUtilities.invokeLater { if (window.isDisplayable) applyToTree(window) }
        } else {
            SwingUtilities.invokeLater {
                run()
                SwingUtilities.invokeLater { if (window.isDisplayable) applyToTree(window) }
            }
        }
    }

    private fun applyToTree(root: Component) {
        if (root.background != color) {
            root.background = color
        }
        if (root.javaClass.name.contains("SkiaLayer")) {
            // SkiaLayer.setBackground already updates its heavyweight HardwareLayer canvas
            // while preserving transparency if enabled.
            return
        }
        if (root is ComposeWindow) {
            root.rootPane?.let { applyToTree(it) }
            root.contentPane?.let { applyToTree(it) }
            return
        }
        if (root is Container) {
            val count = root.componentCount
            for (i in 0 until count) {
                applyToTree(root.getComponent(i))
            }
        }
    }
}
