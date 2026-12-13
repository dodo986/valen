/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds

actual fun Modifier.damageBoundary(): Modifier = clipToBounds()
