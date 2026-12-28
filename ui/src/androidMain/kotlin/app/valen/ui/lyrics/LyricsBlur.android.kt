/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.lyrics

import android.graphics.Shader
import android.os.Build
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import kotlin.math.roundToInt

/**
 * Android blurs a layer from 12 (API 31). Below that the stage's depth of field keeps every word
 * crisp and carries the recede with opacity and tone ([LyricsDepth.alpha] with `blur = false`).
 */
internal actual object LyricsBlur {
    actual val supported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    // High-density screens use more than 64 quarter-pixel radii. Evict the least-recently-used
    // entry once full so later radii do not permanently miss and recreate RenderEffects.
    private val blurred = object : LinkedHashMap<Long, RenderEffect>((RADII * 4 / 3) + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, RenderEffect>?): Boolean = size > RADII
    }

    actual fun effect(radiusPx: Float): RenderEffect? = effect(radiusPx, radiusPx)

    actual fun effect(radiusXPx: Float, radiusYPx: Float): RenderEffect? {
        if (!supported || !radiusXPx.isFinite() || !radiusYPx.isFinite()) return null
        val maxSigma = if (Build.VERSION.SDK_INT <= 34) 54f else 80f
        val sx = ((radiusXPx.coerceAtLeast(0f) / 2f).coerceAtMost(maxSigma) * 2f).roundToInt() / 2f
        val sy = ((radiusYPx.coerceAtLeast(0f) / 2f).coerceAtMost(maxSigma) * 2f).roundToInt() / 2f
        if (sx <= 0.5f && sy <= 0.5f) return null
        val key = ((sx * 2f).roundToInt().toLong() shl 32) or ((sy * 2f).roundToInt().toLong() and 0xFFFF_FFFFL)
        synchronized(blurred) {
            blurred[key]?.let { return it }
            val made = runCatching {
                android.graphics.RenderEffect
                    .createBlurEffect(sx, sy, Shader.TileMode.DECAL)
                    .asComposeRenderEffect()
            }.getOrNull() ?: return null
            blurred[key] = made
            return made
        }
    }

    actual fun clear() {
        synchronized(blurred) { blurred.clear() }
    }

    private const val RADII = 96
}
