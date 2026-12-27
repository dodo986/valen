/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Tactile feedback shaped around Valen's three physical materials:
 * - Liquid glass: taut meniscus ticks, snaps, and gulps.
 * - Paint & ink: wet dips, heart-fill pulses, and soft drains.
 * - Paper & tape: dry lift, crisp slap, and fine ruler/reorder ticks.
 *
 * No-op on desktop; LRA-calibrated primitives with tiered fallbacks on Android.
 */
enum class HapticCue {
    /** Light meniscus tick (tab drag crossing, droplet step). */
    GlassTap,
    /** Taut glass snap (swipe threshold crossed, toggle switch, menu pour). */
    GlassSnap,
    /** Elastic gulp (island pull-up bloom, queued drop swallowed). */
    GlassGulp,
    /** Soft paint dip (seek scrub pickup, swipe-row commit, detent catch). */
    PaintDip,
    /** Warm two-beat pulse (heart filling with primary ink). */
    PaintHeart,
    /** Quiet drain (unliking, clearing). */
    PaintDrain,
    /** Ultra-fine dry tick (queue reorder step, EQ/ruler ticks). */
    PaperTick,
    /** Crisp lift off the wall (long-press menu, holding a queue row). */
    PaperLift,
    /** Firm flat land (stage cover skip, row slap-down, notebook page turn). */
    PaperSlap,
    /** Soft wall resistance (queue boundary bump where swipe cannot go). */
    Bump,
}

@Stable
interface ValenHaptics {
    fun play(cue: HapticCue)

    object None : ValenHaptics {
        override fun play(cue: HapticCue) = Unit
    }
}

@Composable
internal expect fun rememberPlatformHaptics(): ValenHaptics

val LocalHaptics = staticCompositionLocalOf<ValenHaptics> { ValenHaptics.None }
