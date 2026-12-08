/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.artwork

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import coil3.Image
import coil3.toBitmap

internal actual fun Image.toSmallPixelMap(maxSize: Int): PixelMap? = runCatching {
    val raw = toBitmap()
    val soft = if (raw.config == Bitmap.Config.HARDWARE) {
        raw.copy(Bitmap.Config.ARGB_8888, false) ?: return@runCatching null
    } else {
        raw
    }
    val longest = maxOf(soft.width, soft.height)
    val scaled = if (longest > maxSize && longest > 0) {
        val ratio = maxSize.toFloat() / longest
        Bitmap.createScaledBitmap(
            soft,
            (soft.width * ratio).toInt().coerceAtLeast(1),
            (soft.height * ratio).toInt().coerceAtLeast(1),
            true,
        )
    } else {
        soft
    }
    val pixels = scaled.asImageBitmap().toPixelMap()
    if (scaled !== soft) scaled.recycle()
    if (soft !== raw) soft.recycle()
    PixelMap(pixels.width, pixels.height, pixels.buffer)
}.getOrNull()
