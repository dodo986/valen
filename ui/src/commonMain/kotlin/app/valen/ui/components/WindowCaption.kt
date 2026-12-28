/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.FilterNone
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.valen.ui.theme.Layout
import app.valen.ui.theme.Motion
import app.valen.ui.theme.ValenColors

enum class CaptionButton { Minimize, Maximize, Close }

/**
 * A window whose title bar is Valen's to draw (Windows): its three buttons sit in the page's top
 * right corner, and the strip they are in ([Layout.captionHeight]) is what the window is dragged by.
 *
 * Windows takes the buttons for its own (that is what brings up the snap layouts over Maximise), so
 * the mouse over them is reported here by the host rather than seen by the page.
 */
@Stable
class WindowCaption(
    val onPress: (CaptionButton) -> Unit,
    /** Where a button is, in the window's pixels: the host answers Windows with it. */
    val onPlaced: (CaptionButton, Rect) -> Unit,
) {
    var hovered by mutableStateOf<CaptionButton?>(null)
    var held by mutableStateOf<CaptionButton?>(null)
    var maximized by mutableStateOf(false)
}

/** Null wherever the system draws the window's title bar, or there is none. */
val LocalWindowCaption = staticCompositionLocalOf<WindowCaption?> { null }

/** The window's own buttons. They go over everything, sheets and the welcome included. */
@Composable
fun WindowButtons(caption: WindowCaption, modifier: Modifier = Modifier) {
    Row(modifier) {
        CaptionButton.entries.forEach { WindowButton(it, caption) }
    }
}

@Composable
private fun WindowButton(button: CaptionButton, caption: WindowCaption) {
    val source = rememberInteraction()
    val hoveredHere by source.collectIsHoveredAsState()
    val heldHere by source.collectIsPressedAsState()
    val hovered = hoveredHere || caption.hovered == button
    val held = heldHere || caption.held == button
    val close = button == CaptionButton.Close
    val fill by animateColorAsState(
        when {
            held -> if (close) ValenColors.Primary.copy(alpha = 0.8f) else ValenColors.FillStrong
            hovered -> if (close) ValenColors.Primary else ValenColors.Fill
            else -> Color.Transparent
        },
        Motion.fade(),
        label = "caption",
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(Layout.captionButtonWidth, Layout.captionHeight)
            .onGloballyPositioned { caption.onPlaced(button, it.boundsInWindow()) }
            .background(fill)
            // Not a stop for the Tab key: Windows' own are not, and Alt + Space reaches them.
            .focusProperties { canFocus = false }
            .tap(onClick = { caption.onPress(button) }, source = source)
            .semantics {
                contentDescription = when (button) {
                    CaptionButton.Minimize -> "Minimise"
                    CaptionButton.Maximize -> if (caption.maximized) "Restore" else "Maximise"
                    CaptionButton.Close -> "Close"
                }
            },
    ) {
        Icon(
            imageVector = when (button) {
                CaptionButton.Minimize -> Icons.Rounded.Remove
                CaptionButton.Maximize -> if (caption.maximized) Icons.Rounded.FilterNone else Icons.Rounded.CropSquare
                CaptionButton.Close -> Icons.Rounded.Close
            },
            contentDescription = null,
            tint = when {
                close && (hovered || held) -> ValenColors.OnPrimary
                hovered || held -> ValenColors.Text
                else -> ValenColors.Text2
            },
            modifier = Modifier.size(if (button == CaptionButton.Maximize) Layout.captionIconSmall else Layout.captionIcon),
        )
    }
}
