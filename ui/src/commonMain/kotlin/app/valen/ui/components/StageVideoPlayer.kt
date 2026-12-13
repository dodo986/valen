/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Lightweight muted video surface for the Immersive Now Playing stage.
 * Calls [onReady] once the first frame is ready to be shown so the stage can fade over artwork.
 */
@Composable
expect fun StageVideoPlayer(
    url: String,
    playing: Boolean,
    positionMs: () -> Long,
    onReady: () -> Unit,
    modifier: Modifier = Modifier,
)
