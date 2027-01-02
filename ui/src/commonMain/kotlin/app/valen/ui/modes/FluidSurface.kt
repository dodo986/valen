/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.modes

import androidx.compose.ui.graphics.ImageBitmap

/**
 * Reusable pixel-upload surface for the real-time 2D liquid-graffiti fluid simulation.
 * Accepts premultiplied ARGB_8888 [IntArray] pixels (`0xAARRGGBB`) with zero per-frame allocations.
 */
internal expect class FluidBitmap(width: Int, height: Int) {
    val image: ImageBitmap
    fun upload(argbPremul: IntArray)
    fun close()
}
