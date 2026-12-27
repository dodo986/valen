/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * A rectangle whose corners are superellipse quarters instead of circle quarters, so the curve
 * eases into each straight edge rather than starting abruptly. Covers and the surfaces that hold
 * them share it, which is what makes a cover inside a tile read as one object.
 *
 * [reach] is how far along each edge the corner extends. A superellipse corner looks tighter than
 * a circular one of the same reach, so the values in [Radii] are larger than a circular radius
 * would be for the same visual roundness.
 *
 * The idea of using one superellipse for covers and their containers is Mochy Music's
 * (`SmoothCornerShape`); this implementation is Valen's own. See NOTICE.
 */
@Immutable
data class Squircle(val reach: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val minDim = minOf(size.width, size.height)
        val r = with(density) { reach.toPx() }.coerceAtMost(minDim / 2f)
        if (r <= 0.5f) return Outline.Rectangle(Rect(0f, 0f, size.width, size.height))
        // On Android (phones & tablets) and for small desktop covers/thumbnails, use hardware
        // Outline.Rounded with the superellipse-matched visual radius (~0.78*r) so HWUI clips via
        // its fast RenderNode outline path instead of stencil/path rasterization per scrolling item.
        if (app.valen.ui.isAndroid || (reach <= 16.dp && minDim <= 200f)) {
            val cr = CornerRadius(r * 0.78f, r * 0.78f)
            return Outline.Rounded(RoundRect(0f, 0f, size.width, size.height, cr))
        }
        val key = packOutlineKey(
            reachHalfPx = (r * 2f).roundToInt(),
            widthHalfPx = (size.width * 2f).roundToInt(),
            heightHalfPx = (size.height * 2f).roundToInt(),
        )
        OutlineCache.get(key)?.let { return it }
        val w = size.width
        val h = size.height
        val handle = r * CubicHandle
        val path = Path().apply {
            moveTo(w - r, 0f)
            // Top-right corner
            cubicTo(w - r + handle, 0f, w, r - handle, w, r)
            lineTo(w, h - r)
            // Bottom-right corner
            cubicTo(w, h - r + handle, w - r + handle, h, w - r, h)
            lineTo(r, h)
            // Bottom-left corner
            cubicTo(r - handle, h, 0f, h - r + handle, 0f, h - r)
            lineTo(0f, r)
            // Top-left corner
            cubicTo(0f, r - handle, r - handle, 0f, r, 0f)
            close()
        }
        return Outline.Generic(path).also { OutlineCache.put(key, it) }
    }
}

/** Matches the $x^5 + y^5 = 1$ superellipse midpoint while keeping corners strictly convex. */
private const val CubicHandle = 0.988f
private const val MaxCachedOutlines = 64

private fun packOutlineKey(reachHalfPx: Int, widthHalfPx: Int, heightHalfPx: Int): Long =
    ((reachHalfPx.toLong() and 0xFFFFFL) shl 44) or
        ((widthHalfPx.toLong() and 0x3FFFFFL) shl 22) or
        (heightHalfPx.toLong() and 0x3FFFFFL)

private object OutlineCache {
    private val map = object : LinkedHashMap<Long, Outline>(MaxCachedOutlines, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Outline>): Boolean =
            size > MaxCachedOutlines
    }

    @Synchronized
    fun get(key: Long): Outline? = map[key]

    @Synchronized
    fun put(key: Long, outline: Outline) {
        map[key] = outline
    }
}
