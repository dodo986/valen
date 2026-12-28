/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.lyrics

import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.ImageFilter
import kotlin.math.roundToInt

/** Skia blurs a layer on every desktop; the stage's depth of field always has its blur here. */
internal actual object LyricsBlur {
    actual val supported: Boolean =
        System.getProperty("skiko.renderApi")?.startsWith("SOFTWARE", ignoreCase = true) != true
    private val blurred = object : LinkedHashMap<Long, RenderEffect>(RADII + 8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, RenderEffect>): Boolean = size > RADII
    }

    actual fun effect(radiusPx: Float): RenderEffect? = effect(radiusPx, radiusPx)

    actual fun effect(radiusXPx: Float, radiusYPx: Float): RenderEffect? {
        if (!supported) return null
        // 0.5px steps so animations actually hit the LRU cache
        val qx = (radiusXPx.coerceAtLeast(0f) * 2f).roundToInt()
        val qy = (radiusYPx.coerceAtLeast(0f) * 2f).roundToInt()
        if (qx <= 1 && qy <= 1) return null
        val key = (qx.toLong() shl 32) or (qy.toLong() and 0xFFFF_FFFFL)
        blurred[key]?.let { return it }
        val sx = (qx / 4f).coerceAtLeast(0f)
        val sy = (qy / 4f).coerceAtLeast(0f)
        val made = ImageFilter.makeBlur(sx, sy, FilterTileMode.DECAL).asComposeRenderEffect()
        blurred[key] = made
        return made
    }

    actual fun clear() {
        blurred.clear()
    }

    private const val RADII = 192
}
