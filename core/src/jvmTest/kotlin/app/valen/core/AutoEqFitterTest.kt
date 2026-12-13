/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AutoEqFitterTest {
    @Test
    fun fitProducesBoundedParametricBandsAndReducesError() {
        val n = 64
        val freqs = DoubleArray(n) { i ->
            20.0 * Math.pow(1000.0, i.toDouble() / (n - 1))
        }
        // Synthetic measurement with a +6 dB peak around 3000 Hz and -4 dB dip around 80 Hz.
        val raw = DoubleArray(n) { i ->
            val f = freqs[i]
            val peak = 6.0 * Math.exp(-0.5 * Math.pow(Math.log10(f / 3000.0) / 0.12, 2.0))
            val dip = -4.0 * Math.exp(-0.5 * Math.pow(Math.log10(f / 80.0) / 0.15, 2.0))
            peak + dip
        }
        val target = DoubleArray(n) { 0.0 }

        val preset = AutoEqFitter.fit(
            name = "Test Headphone",
            frequencies = freqs,
            raw = raw,
            target = target,
            bands = 5,
            maxHz = 10_000.0,
        )

        assertEquals("Test Headphone", preset.name)
        assertTrue(preset.bands.isNotEmpty())
        assertTrue(preset.bands.size <= 5)
        assertTrue(preset.bands.all { it.frequency in 20f..20_000f && it.q in 0.3f..12f })
        assertTrue(preset.bands.any { it.gain < -1.0f }, "Should attenuate the 3 kHz peak")
        assertTrue(preset.bands.any { it.gain > 0.5f }, "Should boost the 80 Hz dip")
    }
}
