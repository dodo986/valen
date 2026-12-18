/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.lyrics

import app.valen.ui.theme.Motion

/**
 * What a paused song does to its words, as arithmetic over the animated pause factor (0 while
 * playing, 1 once the lights are down). The words do not move: their life goes out — effects fade
 * with [live], the sung edge flattens through `bright * live`, the words keep [alpha] of their
 * tone and lean [tint] toward the page so the whole stage reads as unlit rather than simply
 * darker. The factor is read in the draw, so the dimming costs no recomposition.
 */
internal object LyricsUnlit {
    fun live(paused: Float): Float = 1f - paused.coerceIn(0f, 1f)

    /** The share of its tone the stage keeps while paused. */
    fun alpha(paused: Float): Float =
        1f - paused.coerceIn(0f, 1f) * (1f - Motion.LyricPausedDim)

    /** The depth's own tint, leaning further toward the page as the stage dies down. */
    fun tint(paused: Float, depthTint: Float): Float {
        val p = paused.coerceIn(0f, 1f)
        val base = depthTint.coerceIn(0f, 1f)
        return (base + p * (1f - base) * Motion.LyricPausedTint).coerceIn(0f, 1f)
    }
}
