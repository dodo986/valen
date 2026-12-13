/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

private const val VIDEO_WIDTH = 480
private const val VIDEO_HEIGHT = 270
private const val FRAME_BYTES = VIDEO_WIDTH * VIDEO_HEIGHT * 4

@Composable
actual fun StageVideoPlayer(
    url: String,
    playing: Boolean,
    positionMs: () -> Long,
    onReady: () -> Unit,
    modifier: Modifier,
) {
    val latestOnReady by rememberUpdatedState(onReady)
    val latestPositionMs by rememberUpdatedState(positionMs)
    val info = remember { ImageInfo(VIDEO_WIDTH, VIDEO_HEIGHT, ColorType.BGRA_8888, ColorAlphaType.PREMUL) }
    val buffers = remember { Array(2) { Bitmap().apply { allocPixels(info) } } }
    val images = remember(buffers) { Array(2) { i -> buffers[i].asComposeImageBitmap() } }
    val procRef = remember { AtomicReference<Process?>(null) }
    var activeFrame by remember(url) { mutableIntStateOf(-1) }
    var frameTick by remember(url) { mutableIntStateOf(0) }

    DisposableEffect(Unit) {
        onDispose {
            procRef.getAndSet(null)?.destroyForcibly()
            buffers.forEach { runCatching { it.close() } }
        }
    }

    DisposableEffect(url, playing) {
        onDispose {
            procRef.getAndSet(null)?.destroyForcibly()
        }
    }

    LaunchedEffect(url, playing) {
        if (!playing) return@LaunchedEffect
        val ffmpeg = findFfmpegBinary() ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            var process: Process? = null
            try {
                val startSec = (latestPositionMs().coerceAtLeast(0L) / 1000.0)
                val cmd = mutableListOf(
                    ffmpeg,
                    "-hide_banner",
                    "-loglevel", "error",
                    "-threads", "2",
                    "-fflags", "nobuffer",
                    "-probesize", "100000",
                    "-analyzeduration", "200000",
                    "-re",
                )
                if (startSec >= 0.5) {
                    cmd += listOf("-ss", String.format(Locale.ROOT, "%.2f", startSec))
                }
                cmd += listOf(
                    "-stream_loop", "-1",
                    "-i", url,
                    "-an",
                    "-vf", "scale=$VIDEO_WIDTH:$VIDEO_HEIGHT:force_original_aspect_ratio=increase,crop=$VIDEO_WIDTH:$VIDEO_HEIGHT,fps=12",
                    "-f", "rawvideo",
                    "-pix_fmt", "bgra",
                    "-",
                )
                process = ProcessBuilder(cmd)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
                procRef.getAndSet(process)?.let { old -> if (old !== process) runCatching { old.destroyForcibly() } }
                val input = process.inputStream
                val rawBuffer = ByteArray(FRAME_BYTES)
                var notified = false
                var bufIdx = 0

                while (isActive) {
                    var offset = 0
                    while (offset < FRAME_BYTES) {
                        val read = input.read(rawBuffer, offset, FRAME_BYTES - offset)
                        if (read <= 0) break
                        offset += read
                    }
                    if (offset < FRAME_BYTES) break

                    bufIdx = (bufIdx + 1) and 1
                    buffers[bufIdx].installPixels(info, rawBuffer, VIDEO_WIDTH * 4)
                    val readyIdx = bufIdx
                    withContext(Dispatchers.Main) {
                        activeFrame = readyIdx
                        frameTick++
                        if (!notified) {
                            notified = true
                            latestOnReady()
                        }
                    }
                }
            } catch (_: Exception) {
                // Keep artwork visible if video stream fails
            } finally {
                val current = process
                if (current != null) {
                    procRef.compareAndSet(current, null)
                    runCatching { current.destroyForcibly() }
                }
            }
        }
    }

    VideoFrameCanvas(
        images = images,
        activeFrame = { activeFrame },
        frameTick = { frameTick },
        modifier = modifier,
    )
}

@Composable
private fun VideoFrameCanvas(
    images: Array<ImageBitmap>,
    activeFrame: () -> Int,
    frameTick: () -> Int,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        // Read tick in draw phase only so 12fps video updates trigger zero recompositions.
        frameTick()
        val idx = activeFrame()
        if (idx !in images.indices) return@Canvas
        val img = images[idx]
        val dstW = size.width.roundToInt().coerceAtLeast(1)
        val dstH = size.height.roundToInt().coerceAtLeast(1)
        val srcRatio = img.width.toFloat() / img.height.toFloat()
        val dstRatio = size.width / size.height.coerceAtLeast(1f)
        val srcOffset: IntOffset
        val srcSize: IntSize
        if (srcRatio > dstRatio) {
            val cropW = (img.height * dstRatio).roundToInt().coerceIn(1, img.width)
            srcOffset = IntOffset((img.width - cropW) / 2, 0)
            srcSize = IntSize(cropW, img.height)
        } else {
            val cropH = (img.width / dstRatio).roundToInt().coerceIn(1, img.height)
            srcOffset = IntOffset(0, (img.height - cropH) / 2)
            srcSize = IntSize(img.width, cropH)
        }
        drawImage(
            image = img,
            srcOffset = srcOffset,
            srcSize = srcSize,
            dstSize = IntSize(dstW, dstH),
            filterQuality = FilterQuality.Low,
        )
    }
}

private fun findFfmpegBinary(): String? {
    System.getenv("VALEN_FFMPEG_BIN")?.takeIf { it.isNotBlank() }?.let { path ->
        val f = File(path)
        if (f.isFile && f.canExecute()) return f.absolutePath
    }
    val windows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
    val names = if (windows) listOf("ffmpeg.exe", "ffmpeg") else listOf("ffmpeg")
    for (dir in System.getenv("PATH").orEmpty().split(File.pathSeparatorChar)) {
        if (dir.isBlank()) continue
        for (name in names) {
            val f = File(dir, name)
            if (f.isFile && (windows || f.canExecute())) return f.absolutePath
        }
    }
    return null
}
