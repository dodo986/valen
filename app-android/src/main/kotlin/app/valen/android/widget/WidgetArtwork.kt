/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.android.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.util.LruCache
import app.valen.host.android.AndroidPlayback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Collections
import java.util.concurrent.TimeUnit

/**
 * Asynchronous, memory-bounded artwork decoder and subtle tonal seed extractor for Valen's
 * home screen widgets. Bitmaps are downsampled and clipped cleanly to stay well beneath
 * Android's RemoteViews Binder IPC ceiling.
 */
internal object WidgetArtwork {
    data class Entry(
        val thumb: Bitmap,
        val poster: Bitmap,
        val tintColor: Int,
    )

    private const val CACHE_MAX_BYTES = 4 * 1024 * 1024
    private const val THUMB_PX = 160
    private const val POSTER_PX = 320

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = Collections.synchronizedSet(HashSet<String>())

    private val cache = object : LruCache<String, Entry>(CACHE_MAX_BYTES) {
        override fun sizeOf(key: String, value: Entry): Int =
            value.thumb.byteCount + value.poster.byteCount
    }

    private val fallbackHttp by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Returns the cached [Entry] for [rawUrl] immediately if present, or triggers a single
     * deduplicated background decode and invokes [onReady] on completion.
     */
    fun getOrLoad(context: Context, rawUrl: String?, onReady: () -> Unit): Entry? {
        val url = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val cached = cache.get(url)
        if (cached != null && !cached.thumb.isRecycled && !cached.poster.isRecycled) {
            return cached
        }
        if (!inFlight.add(url)) return null
        val app = context.applicationContext
        scope.launch {
            try {
                val entry = loadSync(app, url)
                if (entry != null) {
                    cache.put(url, entry)
                    onReady()
                }
            } finally {
                inFlight.remove(url)
            }
        }
        return null
    }

    fun clear() {
        cache.evictAll()
    }

    private fun loadSync(context: Context, rawUrl: String): Entry? = runCatching {
        val bytes = fetchBytes(context, rawUrl) ?: return null
        val decoded = decodeSampled(bytes, POSTER_PX) ?: return null
        try {
            val thumb = roundedCenterCrop(decoded, THUMB_PX, THUMB_PX * 0.22f)
            val poster = tapedPosterCrop(decoded, POSTER_PX, POSTER_PX * 0.16f)
            val tint = extractSubtleTint(thumb)
            Entry(thumb = thumb, poster = poster, tintColor = tint)
        } finally {
            if (!decoded.isRecycled) decoded.recycle()
        }
    }.getOrNull()

    private fun fetchBytes(context: Context, rawUrl: String): ByteArray? {
        val http = AndroidPlayback.http ?: fallbackHttp
        return when {
            rawUrl.startsWith("http://") || rawUrl.startsWith("https://") -> {
                http.newCall(Request.Builder().url(rawUrl).build()).execute().use { r ->
                    if (r.isSuccessful) r.body.bytes() else null
                }
            }
            rawUrl.startsWith("spotify:image:") -> {
                val resolved = "https://i.scdn.co/image/" + rawUrl.removePrefix("spotify:image:")
                http.newCall(Request.Builder().url(resolved).build()).execute().use { r ->
                    if (r.isSuccessful) r.body.bytes() else null
                }
            }
            rawUrl.startsWith("/") -> File(rawUrl).takeIf { it.isFile }?.readBytes()
            else -> context.contentResolver.openInputStream(Uri.parse(rawUrl))?.use { it.readBytes() }
        }
    }

    private fun decodeSampled(bytes: ByteArray, targetPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= targetPx) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun roundedCenterCrop(source: Bitmap, sizePx: Int, radiusPx: Float): Bitmap {
        val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val scale = maxOf(sizePx.toFloat() / source.width, sizePx.toFloat() / source.height)
        val dx = (sizePx - source.width * scale) * 0.5f
        val dy = (sizePx - source.height * scale) * 0.5f
        shader.setLocalMatrix(Matrix().apply {
            setScale(scale, scale)
            postTranslate(dx, dy)
        })
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            this.shader = shader
        }
        val rect = RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat())
        canvas.drawRoundRect(rect, radiusPx, radiusPx, paint)
        return out
    }

    /** Poster cover crop with Valen's translucent warm masking-tape strips across the top corners. */
    private fun tapedPosterCrop(source: Bitmap, sizePx: Int, radiusPx: Float): Bitmap {
        val out = roundedCenterCrop(source, sizePx, radiusPx)
        val canvas = Canvas(out)
        val tapePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(175, 232, 214, 168)
            style = Paint.Style.FILL
        }
        val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(80, 255, 246, 218)
            style = Paint.Style.STROKE
            strokeWidth = sizePx * 0.004f
        }
        val tapeW = sizePx * 0.30f
        val tapeH = sizePx * 0.075f
        val inset = sizePx * 0.085f
        canvas.save()
        canvas.translate(inset, inset)
        canvas.rotate(-34f)
        val strip = RectF(-tapeW * 0.5f, -tapeH * 0.5f, tapeW * 0.5f, tapeH * 0.5f)
        canvas.drawRoundRect(strip, 3f, 3f, tapePaint)
        canvas.drawRoundRect(strip, 3f, 3f, edgePaint)
        canvas.restore()
        canvas.save()
        canvas.translate(sizePx - inset, inset)
        canvas.rotate(32f)
        canvas.drawRoundRect(strip, 3f, 3f, tapePaint)
        canvas.drawRoundRect(strip, 3f, 3f, edgePaint)
        canvas.restore()
        return out
    }

    /**
     * Derives a subtle, restrained tonal seed from the artwork (clamped in saturation and value
     * so it blends gently over Valen's dark obsidian wall without loud neon washes).
     */
    private fun extractSubtleTint(bitmap: Bitmap): Int {
        val stepX = (bitmap.width / 8).coerceAtLeast(1)
        val stepY = (bitmap.height / 8).coerceAtLeast(1)
        var rSum = 0L
        var gSum = 0L
        var bSum = 0L
        var count = 0L
        val hsv = FloatArray(3)
        var y = stepY / 2
        while (y < bitmap.height) {
            var x = stepX / 2
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                if (Color.alpha(pixel) > 180) {
                    Color.colorToHSV(pixel, hsv)
                    // Weight slightly more chromatic mid-tone pixels over pure black/white margins.
                    val weight = if (hsv[1] > 0.15f && hsv[2] in 0.15f..0.92f) 3L else 1L
                    rSum += Color.red(pixel) * weight
                    gSum += Color.green(pixel) * weight
                    bSum += Color.blue(pixel) * weight
                    count += weight
                }
                x += stepX
            }
            y += stepY
        }
        if (count == 0L) return Color.rgb(42, 42, 52)
        val avg = Color.rgb((rSum / count).toInt(), (gSum / count).toInt(), (bSum / count).toInt())
        Color.colorToHSV(avg, hsv)
        hsv[1] = hsv[1].coerceIn(0.18f, 0.55f)
        hsv[2] = hsv[2].coerceIn(0.32f, 0.62f)
        return Color.HSVToColor(hsv)
    }
}
