/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.profile

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import kotlin.math.roundToInt

actual fun encodeCoverJpeg(fileUri: String, maxBytes: Int, maxSide: Int): ByteArray? {
    val file = runCatching { File(URI(fileUri)) }.getOrNull()?.takeIf { it.isFile } ?: return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    val rawW = bounds.outWidth
    val rawH = bounds.outHeight
    if (rawW <= 0 || rawH <= 0) return null

    var sample = 1
    var longest = maxOf(rawW, rawH)
    while (longest / (sample * 2) >= maxSide) sample *= 2

    val decoded = BitmapFactory.decodeFile(
        file.path,
        BitmapFactory.Options().apply { inSampleSize = sample },
    ) ?: return null

    val sized = scaleDown(decoded, maxSide)
    if (sized !== decoded) decoded.recycle()

    val opaque = ensureOpaque(sized)
    if (opaque !== sized) sized.recycle()

    return try {
        compressUnder(opaque, maxBytes)
    } finally {
        opaque.recycle()
    }
}

private fun scaleDown(bitmap: Bitmap, maxSide: Int): Bitmap {
    val w = bitmap.width.coerceAtLeast(1)
    val h = bitmap.height.coerceAtLeast(1)
    val longest = maxOf(w, h)
    if (longest <= maxSide) return bitmap
    val scale = maxSide.toFloat() / longest.toFloat()
    val dstW = (w * scale).roundToInt().coerceAtLeast(1)
    val dstH = (h * scale).roundToInt().coerceAtLeast(1)
    return Bitmap.createScaledBitmap(bitmap, dstW, dstH, true)
}

private fun ensureOpaque(bitmap: Bitmap): Bitmap {
    if (!bitmap.hasAlpha()) return bitmap
    val out = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    canvas.drawColor(Color.BLACK)
    canvas.drawBitmap(bitmap, 0f, 0f, null)
    return out
}

private fun compressUnder(bitmap: Bitmap, maxBytes: Int): ByteArray? {
    val out = ByteArrayOutputStream()
    for (q in intArrayOf(90, 80, 70, 55, 40)) {
        out.reset()
        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, q, out)) continue
        val bytes = out.toByteArray()
        if (bytes.size <= maxBytes) return bytes
    }
    val smallerSide = (maxOf(bitmap.width, bitmap.height) * 0.75f).roundToInt().coerceAtLeast(120)
    val smaller = scaleDown(bitmap, smallerSide)
    return try {
        var fallback: ByteArray? = null
        for (q in intArrayOf(70, 50)) {
            out.reset()
            if (!smaller.compress(Bitmap.CompressFormat.JPEG, q, out)) continue
            val bytes = out.toByteArray()
            fallback = bytes
            if (bytes.size <= maxBytes) return bytes
        }
        fallback
    } finally {
        if (smaller !== bitmap) smaller.recycle()
    }
}
