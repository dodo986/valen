/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Shared v^1.5 volume taper for native backends. Cubic crushed the mid range too hard.
 */
object VolumeCurve {
    private const val EXPONENT = 1.5

    /** Maps a UI slider level in `[0, 1]` to linear audio amplitude in `[0, 1]`. */
    fun amplitudeFor(slider: Float): Float {
        val v = slider.coerceIn(0f, 1f)
        if (v <= 0.0001f) return 0f
        if (v >= 0.9999f) return 1f
        return v.toDouble().pow(EXPONENT).toFloat()
    }

    /** Inverse of [amplitudeFor]: maps linear amplitude in `[0, 1]` back to a slider value. */
    fun sliderFor(amplitude: Float): Float {
        val a = amplitude.coerceIn(0f, 1f)
        if (a <= 0.0001f) return 0f
        if (a >= 0.9999f) return 1f
        return a.toDouble().pow(1.0 / EXPONENT).toFloat().coerceIn(0f, 1f)
    }

    /** Integer `0..100` linear gain expected by `ffplay -volume` matching [amplitudeFor]. */
    fun ffplayPercent(slider: Float): Int =
        (amplitudeFor(slider) * 100f).roundToInt().coerceIn(0, 100)
}
