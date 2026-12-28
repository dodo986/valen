/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.platform.LocalDensity
import app.valen.host.desktop.WindowsFrame
import app.valen.ui.components.CaptionButton
import app.valen.ui.components.LocalWindowCaption
import app.valen.ui.components.WindowButtons
import app.valen.ui.components.WindowCaption
import app.valen.ui.theme.Layout
import java.awt.Rectangle
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * The window's caption on Windows, its title bar gone and the page under Valen's own buttons
 * ([WindowsFrame]); null on Linux, where the desktop decides about frames, and wherever Windows'
 * bar stays.
 */
@Composable
internal fun rememberWindowsCaption(window: ComposeWindow, maximized: Boolean): WindowCaption? {
    val density = LocalDensity.current
    val strip = with(density) { Layout.captionHeight.roundToPx() }
    var attached by remember(window) { mutableStateOf(false) }
    var frame by remember(window) { mutableStateOf<WindowsFrame?>(null) }
    val caption = remember(window) {
        WindowCaption(
            onPress = { frame?.press(it.native()) },
            onPlaced = { button, at ->
                val left = floor(at.left).toInt()
                val top = floor(at.top).toInt()
                frame?.place(button.native(), Rectangle(left, top, at.right.roundToInt() - left, at.bottom.roundToInt() - top))
            },
        )
    }
    DisposableEffect(window) {
        val taken = WindowsFrame.attach(
            window,
            strip,
            object : WindowsFrame.Listener {
                override fun onAttached(taken: Boolean) {
                    attached = taken
                }

                override fun onPointer(hovered: WindowsFrame.Button?, held: WindowsFrame.Button?) {
                    caption.hovered = hovered?.drawn()
                    caption.held = held?.drawn()
                }
            },
        )
        frame = taken
        onDispose {
            frame = null
            taken?.close()
        }
    }
    LaunchedEffect(frame, strip) { frame?.strip = strip }
    LaunchedEffect(maximized) { caption.maximized = maximized }
    return caption.takeIf { attached }
}

private fun CaptionButton.native() = WindowsFrame.Button.valueOf(name)
private fun WindowsFrame.Button.drawn() = CaptionButton.valueOf(name)

/** [content] with the window's own buttons over it, where they are Valen's to draw. */
@Composable
internal fun WithCaption(caption: WindowCaption?, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalWindowCaption provides caption) {
        Box(Modifier.fillMaxSize()) {
            content()
            if (caption != null) WindowButtons(caption, Modifier.align(Alignment.TopEnd))
        }
    }
}
