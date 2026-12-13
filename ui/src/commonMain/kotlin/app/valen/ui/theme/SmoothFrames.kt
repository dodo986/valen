/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.theme

import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * Caps per-frame time deltas to [MAX_DELTA_NANOS] (25 ms) so a single heavy composition spike on
 * a newly opened screen slows the spring by one frame instead of jumping past half the transition.
 */
private class CappedFrameClock(private val upstream: MonotonicFrameClock) : MonotonicFrameClock {
    private var lastRealNanos = Long.MIN_VALUE
    private var virtualNanos = 0L

    override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R =
        upstream.withFrameNanos { real ->
            if (lastRealNanos == Long.MIN_VALUE) {
                lastRealNanos = real
                virtualNanos = real
            } else {
                val dt = (real - lastRealNanos).coerceIn(0L, MAX_DELTA_NANOS)
                lastRealNanos = real
                virtualNanos += dt
            }
            onFrame(virtualNanos)
        }

    private companion object {
        const val MAX_DELTA_NANOS = 25_000_000L
    }
}

suspend fun <T> smoothFrames(block: suspend () -> T): T {
    val clock = coroutineContext[MonotonicFrameClock] ?: return block()
    return withContext(CappedFrameClock(clock)) { block() }
}
