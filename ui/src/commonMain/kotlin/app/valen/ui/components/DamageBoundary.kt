/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.ui.Modifier

/**
 * Isolates an animated subtree's invalidation bounds so HWUI does not dirty the entire window
 * and force liquid-glass backdrops to re-record and re-blur every frame.
 */
expect fun Modifier.damageBoundary(): Modifier
