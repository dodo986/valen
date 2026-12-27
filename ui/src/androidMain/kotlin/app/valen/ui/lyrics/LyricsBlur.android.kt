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
    private val blurred = object : LinkedHashMap<Float, RenderEffect>((RADII * 4 / 3) + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Float, RenderEffect>?): Boolean = size > RADII
    }

    actual fun effect(radiusPx: Float): RenderEffect? {
        if (!supported || !radiusPx.isFinite()) return null
        val rawSigma = (radiusPx / 2f).let { s -> if (Build.VERSION.SDK_INT <= 34) s.coerceAtMost(54f) else s }
        val sigma = (rawSigma * 2f).roundToInt() / 2f
        if (sigma <= 0.5f) return null
        synchronized(blurred) {
            blurred[sigma]?.let { return it }
            val made = runCatching {
                android.graphics.RenderEffect
                    .createBlurEffect(sigma, sigma, Shader.TileMode.CLAMP)
                    .asComposeRenderEffect()
            }.getOrNull() ?: return null
            blurred[sigma] = made
            return made
        }
    }

    actual fun clear() {
        synchronized(blurred) { blurred.clear() }
    }

    private const val RADII = 64
}
