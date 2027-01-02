/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

/**
 * A–B section loop on a single track. While [isActive] is true, playback reaching [endMs]
 * wraps seamlessly back to [startMs]. Automatically cleared when switching tracks.
 */
data class AbLoop(
    val trackKey: String,
    val startMs: Long? = null,
    val endMs: Long? = null,
    val enabled: Boolean = true,
    val loopCount: Int = 0,
) {
    /** True when both A and B are set, ordered, and at least [MIN_SPAN_MS] apart. */
    val isActive: Boolean
        get() = enabled && startMs != null && endMs != null && endMs >= startMs + MIN_SPAN_MS

    val hasStart: Boolean get() = startMs != null
    val hasEnd: Boolean get() = endMs != null

    /** True when the player's current position should wrap back to [startMs]. */
    fun shouldWrap(positionMs: Long): Boolean {
        if (!isActive) return false
        val end = endMs ?: return false
        return positionMs >= (end - WRAP_LEAD_MS).coerceAtLeast(startMs ?: 0L)
    }

    fun normalized(durationMs: Long): AbLoop {
        val cap = durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
        val a = startMs?.coerceIn(0L, cap)
        val b = endMs?.coerceIn(0L, cap)
        return if (a != null && b != null && b < a) {
            copy(startMs = b, endMs = a)
        } else {
            copy(startMs = a, endMs = b)
        }
    }

    companion object {
        const val MIN_SPAN_MS = 500L
        const val WRAP_LEAD_MS = 180L
        const val WRAP_COOLDOWN_MS = 450L
    }
}
