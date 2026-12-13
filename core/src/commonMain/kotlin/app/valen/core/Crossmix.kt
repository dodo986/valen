/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

/**
 * Planned overlap window between an outgoing [Track] and the next [Track] when opt-in
 * crossfade / DJ crossmix is enabled. Consecutive tracks from the same album keep a
 * 0 ms overlap so gapless albums remain uninterrupted.
 */
data class CrossmixPlan(
    val overlapMs: Int,
    val startFadeOutAtMs: Long,
)

object CrossmixPlanner {
    private const val MIN_TRACK_MS = 20_000L
    private const val MAX_CROSSFADE_MS = 12_000

    fun plan(
        current: Track,
        next: Track?,
        crossfadeMs: Int,
        crossmix: Boolean,
        preserveGaplessAlbums: Boolean = true,
    ): CrossmixPlan {
        if (next == null || crossfadeMs <= 0) return CrossmixPlan(0, Long.MAX_VALUE)
        if (current.durationMs < MIN_TRACK_MS) return CrossmixPlan(0, Long.MAX_VALUE)

        // Preserve gapless transitions for consecutive tracks on the same album when requested.
        if (preserveGaplessAlbums) {
            val sameAlbum = !current.album.isNullOrBlank() &&
                current.album.equals(next.album, ignoreCase = true)
            if (sameAlbum) return CrossmixPlan(0, Long.MAX_VALUE)
        }

        val base = crossfadeMs.coerceIn(0, MAX_CROSSFADE_MS)
        val overlap = if (crossmix) {
            // Smart DJ crossmix slightly trims overlap on shorter tracks (< 2.5 min)
            if (current.durationMs < 150_000L) (base * 2) / 3 else base
        } else {
            base
        }.coerceAtMost((current.durationMs / 4L).toInt())

        val startAt = (current.durationMs - overlap).coerceAtLeast(0L)
        return CrossmixPlan(overlapMs = overlap, startFadeOutAtMs = startAt)
    }
}
