/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.modes

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

internal actual class FluidBitmap actual constructor(
    private val width: Int,
    private val height: Int,
) {
    private val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
    private val raw = ByteArray(width * height * 4)
    private val skiaBitmap = Bitmap().apply { allocPixels(info) }
    actual val image: ImageBitmap = skiaBitmap.asComposeImageBitmap()

    actual fun upload(argbPremul: IntArray) {
        val count = minOf(argbPremul.size, width * height)
        var j = 0
        for (i in 0 until count) {
            val c = argbPremul[i]
            raw[j] = (c and 0xFF).toByte()           // B
            raw[j + 1] = ((c ushr 8) and 0xFF).toByte()  // G
            raw[j + 2] = ((c ushr 16) and 0xFF).toByte() // R
            raw[j + 3] = ((c ushr 24) and 0xFF).toByte() // A
            j += 4
        }
        skiaBitmap.installPixels(info, raw, width * 4)
    }

    actual fun close() {
        runCatching { skiaBitmap.close() }
    }
}
