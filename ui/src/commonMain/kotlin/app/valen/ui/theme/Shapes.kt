/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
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
        val r = with(density) { reach.toPx() }.coerceAtMost(minOf(size.width, size.height) / 2f)
        if (r <= 0.5f) return Outline.Rectangle(Rect(0f, 0f, size.width, size.height))
        val key = OutlineKey(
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

private data class OutlineKey(val reachHalfPx: Int, val widthHalfPx: Int, val heightHalfPx: Int)

private object OutlineCache {
    private val map = object : LinkedHashMap<OutlineKey, Outline>(MaxCachedOutlines, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<OutlineKey, Outline>): Boolean =
            size > MaxCachedOutlines
    }

    @Synchronized
    fun get(key: OutlineKey): Outline? = map[key]

    @Synchronized
    fun put(key: OutlineKey, outline: Outline) {
        map[key] = outline
    }
}
