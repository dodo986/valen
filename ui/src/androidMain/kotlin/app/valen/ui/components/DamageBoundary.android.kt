/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer

actual fun Modifier.damageBoundary(): Modifier = this
    .graphicsLayer {
        clip = true
        compositingStrategy = CompositingStrategy.Auto
    }
    .clipToBounds()
