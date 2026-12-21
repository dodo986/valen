/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.profile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import app.valen.ui.artwork.artworkSource
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Rect
import java.io.File
import java.net.URI
import kotlin.math.roundToInt

/** Desktop: a GIF is decoded by Skia's own codec into its frames, composed in order, and played. */
@Composable
actual fun rememberPicturePainter(uri: String?): Painter? {
    if (uri == null) return null
    val context = LocalPlatformContext.current
    val request = remember(uri, context) {
        ImageRequest.Builder(context)
            .data(artworkSource(uri))
            .size(512, 512)
            .build()
    }
    if (!isGif(uri)) return rememberAsyncImagePainter(request)
    val frames by produceState<Frames?>(null, uri) { value = withContext(Dispatchers.IO) { decodeFrames(uri) } }
    val loaded = frames
    // Until the frames are ready (or if the file is a still GIF), the still image stands in.
    if (loaded == null || loaded.images.size < 2) return rememberAsyncImagePainter(request)
    val painter = remember(loaded) { FramePainter(loaded.images) }
    LaunchedEffect(loaded) {
        while (true) {
            for (i in loaded.images.indices) {
                painter.index = i
                delay(loaded.durations[i])
            }
        }
    }
    return painter
}

@Composable
internal actual fun rememberGifBytesPainter(
    key: Any,
    bytes: ByteArray?,
    maxEdge: Int,
    animate: Boolean,
): Painter? {
    if (bytes == null) return null
    val frames by produceState<Frames?>(null, key, bytes, maxEdge) {
        value = withContext(Dispatchers.IO) {
            decodeGifBytes(bytes, maxEdge = maxEdge, frameBudget = 44L * 1024 * 1024, allowSingleFrame = true)
        }
    }
    val loaded = frames ?: return null
    val painter = remember(loaded) { FramePainter(loaded.images) }
    LaunchedEffect(loaded, animate) {
        if (!animate || loaded.images.size < 2) {
            painter.index = 0
            return@LaunchedEffect
        }
        while (true) {
            for (i in loaded.images.indices) {
                painter.index = i
                delay(loaded.durations[i])
            }
        }
    }
    return painter
}

internal class Frames(val images: List<ImageBitmap>, val durations: LongArray)

/** No more than this many bytes of decoded frames are kept; a longer GIF keeps every n-th frame. */
private const val FrameBudget = 24L * 1024 * 1024
private const val MaxGifEdge = 320

private fun decodeFrames(uri: String): Frames? = runCatching {
    File(URI(uri)).readBytes()
}.getOrNull()?.let { decodeGifBytes(it) }

private fun decodeGifBytes(
    bytes: ByteArray,
    maxEdge: Int = MaxGifEdge,
    frameBudget: Long = FrameBudget,
    allowSingleFrame: Boolean = false,
): Frames? = runCatching {
    val data = Data.makeFromBytes(bytes)
    var codec: Codec? = null
    val scratch = Bitmap()
    val prev = Bitmap()
    try {
        codec = Codec.makeFromData(data)
        val count = codec.frameCount
        if (count < if (allowSingleFrame) 1 else 2) return@runCatching null
        val info = codec.imageInfo
        val maxSide = maxOf(info.width, info.height).coerceAtLeast(1)
        val scale = if (maxSide > maxEdge) maxEdge.toFloat() / maxSide else 1f
        val dstW = (info.width * scale).roundToInt().coerceAtLeast(1)
        val dstH = (info.height * scale).roundToInt().coerceAtLeast(1)
        val dstInfo = ImageInfo.makeN32Premul(dstW, dstH)
        val frameBytes = dstW.toLong() * dstH * 4
        val step = ((frameBytes * count) / frameBudget + 1).toInt().coerceAtLeast(1)
        val infos = codec.framesInfo
        scratch.allocPixels(info)
        prev.allocPixels(info)
        val images = ArrayList<ImageBitmap>()
        val durations = ArrayList<Long>()
        var pending = 0L
        for (i in 0 until count) {
            val required = infos[i].requiredFrame
            if (required >= 0) {
                prev.readPixels(info, info.minRowBytes, 0, 0)?.let { scratch.installPixels(info, it, info.minRowBytes) }
                codec.readPixels(scratch, i, required)
            } else {
                codec.readPixels(scratch, i)
            }
            scratch.readPixels(info, info.minRowBytes, 0, 0)?.let { prev.installPixels(info, it, info.minRowBytes) }
            pending += infos[i].duration.toLong().coerceAtLeast(20)
            if (i % step == 0) {
                val out = Bitmap()
                out.allocPixels(dstInfo)
                if (dstW == info.width && dstH == info.height) {
                    scratch.readPixels(info, info.minRowBytes, 0, 0)?.let { out.installPixels(dstInfo, it, dstInfo.minRowBytes) }
                } else {
                    val img = Image.makeFromBitmap(scratch)
                    try {
                        Canvas(out).drawImageRect(
                            img,
                            Rect.makeWH(info.width.toFloat(), info.height.toFloat()),
                            Rect.makeWH(dstW.toFloat(), dstH.toFloat()),
                        )
                    } finally {
                        img.close()
                    }
                }
                images += out.asComposeImageBitmap()
                durations += pending
                pending = 0L
            }
        }
        if (pending > 0 && durations.isNotEmpty()) durations[durations.lastIndex] = durations.last() + pending
        Frames(images, durations.toLongArray())
    } finally {
        scratch.close()
        prev.close()
        codec?.close()
        data.close()
    }
}.onFailure { System.err.println("valen: the GIF could not be decoded: ${it.message}") }.getOrNull()

/** Draws one of [frames], the one [index] names; reading it in the draw redraws on each frame. */
private class FramePainter(private val frames: List<ImageBitmap>) : Painter() {
    var index by mutableIntStateOf(0)
    override val intrinsicSize: Size = Size(frames[0].width.toFloat(), frames[0].height.toFloat())

    override fun DrawScope.onDraw() {
        val image = frames[index.coerceIn(0, frames.lastIndex)]
        drawImage(
            image,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(image.width, image.height),
            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
            filterQuality = FilterQuality.High,
        )
    }
}
