/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.profile

import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import javax.imageio.stream.MemoryCacheImageOutputStream
import kotlin.math.roundToInt

actual fun encodeCoverJpeg(fileUri: String, maxBytes: Int, maxSide: Int): ByteArray? {
    val file = runCatching { File(URI(fileUri)) }.getOrNull()?.takeIf { it.isFile } ?: return null
    val source = runCatching { ImageIO.read(file) }.getOrNull() ?: return null
    var scaled = renderOpaqueRgb(source, maxSide)
    val qualities = floatArrayOf(0.90f, 0.80f, 0.70f, 0.55f, 0.40f)
    for (q in qualities) {
        val bytes = writeJpeg(scaled, q) ?: continue
        if (bytes.size <= maxBytes) return bytes
    }
    val smallerSide = (maxOf(scaled.width, scaled.height) * 0.75).roundToInt().coerceAtLeast(120)
    scaled = renderOpaqueRgb(scaled, smallerSide)
    var fallback: ByteArray? = null
    for (q in floatArrayOf(0.70f, 0.50f)) {
        val bytes = writeJpeg(scaled, q) ?: continue
        fallback = bytes
        if (bytes.size <= maxBytes) return bytes
    }
    return fallback
}

private fun renderOpaqueRgb(source: BufferedImage, maxSide: Int): BufferedImage {
    val srcW = source.width.coerceAtLeast(1)
    val srcH = source.height.coerceAtLeast(1)
    val longest = maxOf(srcW, srcH)
    val (dstW, dstH) = if (longest > maxSide) {
        val scale = maxSide.toDouble() / longest.toDouble()
        (srcW * scale).roundToInt().coerceAtLeast(1) to (srcH * scale).roundToInt().coerceAtLeast(1)
    } else {
        srcW to srcH
    }
    val rgb = BufferedImage(dstW, dstH, BufferedImage.TYPE_INT_RGB)
    val g = rgb.createGraphics()
    try {
        g.color = Color.BLACK
        g.fillRect(0, 0, dstW, dstH)
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        g.drawImage(source, 0, 0, dstW, dstH, null)
    } finally {
        g.dispose()
    }
    return rgb
}

private fun writeJpeg(image: BufferedImage, quality: Float): ByteArray? {
    val writers = ImageIO.getImageWritersByFormatName("jpeg")
    if (!writers.hasNext()) return null
    val writer = writers.next()
    return try {
        val out = ByteArrayOutputStream()
        val param = writer.defaultWriteParam.apply {
            if (canWriteCompressed()) {
                compressionMode = ImageWriteParam.MODE_EXPLICIT
                compressionQuality = quality
            }
        }
        MemoryCacheImageOutputStream(out).use { stream ->
            writer.output = stream
            writer.write(null, IIOImage(image, null, null), param)
            stream.flush()
        }
        out.toByteArray()
    } finally {
        writer.dispose()
    }
}
