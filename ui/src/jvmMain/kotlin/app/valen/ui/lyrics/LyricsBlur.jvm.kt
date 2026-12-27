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
    private val blurred = object : LinkedHashMap<Float, RenderEffect>(RADII + 8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Float, RenderEffect>): Boolean = size > RADII
    }

    actual fun effect(radiusPx: Float): RenderEffect? {
        if (!supported) return null
        // Quantize to 0.5px steps so depth-of-field animations hit the LRU cache instead of churning filters.
        val key = (radiusPx * 2f).roundToInt() / 2f
        if (key <= 0.5f) return null
        blurred[key]?.let { return it }
        val made = ImageFilter.makeBlur(key / 2f, key / 2f, FilterTileMode.CLAMP).asComposeRenderEffect()
        blurred[key] = made
        return made
    }

    actual fun clear() {
        blurred.clear()
    }

    private const val RADII = 128
}
