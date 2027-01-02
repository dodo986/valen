/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlin.math.cbrt
import kotlin.math.roundToInt

/**
 * Single perceptual volume curve shared by every Valen audio backend (desktop `ValenAudioServer`,
 * `FfplayPlayer`, Android `ExoAudioPlayer`) so slider positions produce the same perceived
 * loudness as Spotify's Web Player (`_cubicVolume`, `v³`).
 *
 * Without a shared taper, linear sinks (`ffplay` / `ExoPlayer`) play 12–24 dB louder than Spotify
 * at mid-to-low slider positions (e.g. at 50%: linear is −6 dB while cubic is −18 dB).
 */
object VolumeCurve {
    /** Maps a UI slider level in `[0, 1]` to linear audio amplitude in `[0, 1]`. */
    fun amplitudeFor(slider: Float): Float {
        val v = slider.coerceIn(0f, 1f)
        if (v <= 0.0001f) return 0f
        if (v >= 0.9999f) return 1f
        return v * v * v
    }

    /** Inverse of [amplitudeFor]: maps linear amplitude in `[0, 1]` back to a slider value. */
    fun sliderFor(amplitude: Float): Float {
        val a = amplitude.coerceIn(0f, 1f)
        if (a <= 0.0001f) return 0f
        if (a >= 0.9999f) return 1f
        return cbrt(a.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    /** Integer `0..100` linear gain expected by `ffplay -volume` matching [amplitudeFor]. */
    fun ffplayPercent(slider: Float): Int =
        (amplitudeFor(slider) * 100f).roundToInt().coerceIn(0, 100)
}
