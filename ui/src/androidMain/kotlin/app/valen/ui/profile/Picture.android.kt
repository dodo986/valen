/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.profile

import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import kotlin.math.roundToInt

/** Android: a GIF is the platform's own animated drawable, started while it is shown. */
@Composable
actual fun rememberPicturePainter(uri: String?): Painter? {
    if (uri == null) return null
    val context = LocalPlatformContext.current
    val request = remember(uri, context) {
        ImageRequest.Builder(context)
            .data(uri)
            .size(512, 512)
            .build()
    }
    if (!isGif(uri) || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return rememberAsyncImagePainter(request)
    val drawable by produceState<Drawable?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            runCatching { decodeScaledGif(ImageDecoder.createSource(File(URI(uri))), 512) }.getOrNull()
        }
    }
    val loaded = drawable ?: return rememberAsyncImagePainter(request)
    val painter = remember(loaded) { DrawablePainter(loaded) }
    DisposableEffect(loaded) {
        (loaded as? Animatable)?.start()
        onDispose {
            (loaded as? Animatable)?.stop()
            painter.dispose()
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
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
        val staticPainter by produceState<Painter?>(null, key, bytes, maxEdge) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    val longest = maxOf(opts.outWidth, opts.outHeight)
                    val sample = if (maxEdge > 0 && longest > maxEdge) {
                        var s = 1
                        while (longest / (s * 2) >= maxEdge) s *= 2
                        s
                    } else 1
                    val bmp = BitmapFactory.decodeByteArray(
                        bytes,
                        0,
                        bytes.size,
                        BitmapFactory.Options().apply { inSampleSize = sample },
                    ) ?: return@runCatching null
                    BitmapPainter(bmp.asImageBitmap())
                }.getOrNull()
            }
        }
        return staticPainter
    }
    val drawable by produceState<Drawable?>(null, key, bytes, maxEdge) {
        value = withContext(Dispatchers.IO) {
            runCatching { decodeScaledGif(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes)), maxEdge) }.getOrNull()
        }
    }
    val loaded = drawable ?: return null
    val painter = remember(loaded) { DrawablePainter(loaded) }
    DisposableEffect(loaded, animate) {
        if (animate) (loaded as? Animatable)?.start()
        onDispose {
            (loaded as? Animatable)?.stop()
            painter.dispose()
        }
    }
    return painter
}

@androidx.annotation.RequiresApi(Build.VERSION_CODES.P)
private fun decodeScaledGif(source: ImageDecoder.Source, maxEdge: Int): Drawable =
    ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
        val w = info.size.width
        val h = info.size.height
        val longest = maxOf(w, h)
        if (maxEdge > 0 && longest > maxEdge) {
            val scale = maxEdge.toFloat() / longest.toFloat()
            val targetW = (w * scale).roundToInt().coerceAtLeast(1)
            val targetH = (h * scale).roundToInt().coerceAtLeast(1)
            decoder.setTargetSize(targetW, targetH)
        }
    }

/** A drawable as a painter; each invalidation the drawable asks for redraws whoever draws this. */
private class DrawablePainter(private val drawable: Drawable) : Painter() {
    private var tick by mutableIntStateOf(0)
    private val main = Handler(Looper.getMainLooper())

    // Held here: a drawable keeps only a weak reference to its callback.
    private val callback = object : Drawable.Callback {
        override fun invalidateDrawable(who: Drawable) { tick++ }
        override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) { main.postAtTime(what, `when`) }
        override fun unscheduleDrawable(who: Drawable, what: Runnable) { main.removeCallbacks(what) }
    }

    init {
        drawable.callback = callback
    }

    fun dispose() {
        main.removeCallbacksAndMessages(null)
        if (drawable.callback === callback) drawable.callback = null
    }

    override val intrinsicSize: Size = Size(drawable.intrinsicWidth.toFloat(), drawable.intrinsicHeight.toFloat())

    override fun DrawScope.onDraw() {
        @Suppress("UNUSED_VARIABLE")
        val frame = tick
        drawIntoCanvas { canvas ->
            drawable.setBounds(0, 0, size.width.roundToInt(), size.height.roundToInt())
            drawable.draw(canvas.nativeCanvas)
        }
    }
}
