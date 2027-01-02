/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.modes

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.nio.ByteBuffer

internal actual class FluidBitmap actual constructor(
    private val width: Int,
    private val height: Int,
) {
    private val raw = ByteArray(width * height * 4)
    private val buffer = ByteBuffer.wrap(raw)
    private val androidBitmap: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    actual val image: ImageBitmap = androidBitmap.asImageBitmap()

    actual fun upload(argbPremul: IntArray) {
        val count = minOf(argbPremul.size, width * height)
        var j = 0
        for (i in 0 until count) {
            val c = argbPremul[i]
            // Android ARGB_8888 copyPixelsFromBuffer takes premultiplied RGBA bytes directly.
            raw[j] = ((c ushr 16) and 0xFF).toByte()     // R
            raw[j + 1] = ((c ushr 8) and 0xFF).toByte()  // G
            raw[j + 2] = (c and 0xFF).toByte()           // B
            raw[j + 3] = ((c ushr 24) and 0xFF).toByte() // A
            j += 4
        }
        buffer.rewind()
        androidBitmap.copyPixelsFromBuffer(buffer)
    }

    actual fun close() {
        if (!androidBitmap.isRecycled) androidBitmap.recycle()
    }
}
