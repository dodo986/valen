/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.lyrics

import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import app.valen.ui.theme.Motion
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Per-row spring lag for lyrics auto-scroll. Sleeps when settled so idle lyrics don't burn frames.
 * (yes the trig below is overkill, no i'm not ripping it out now)
 */
@Stable
internal class LyricsStagger(rowCount: Int) {
    private val lags = FloatArray(rowCount)
    private val velocities = FloatArray(rowCount)
    private val version = mutableIntStateOf(0)
    private val moving = mutableStateOf(false)

    var anchorRow: Int = -1

    fun lagOf(row: Int): Float {
        version.intValue
        return if (row in lags.indices) lags[row] else 0f
    }

    fun velocityOf(row: Int): Float {
        version.intValue
        return if (row in velocities.indices) velocities[row] else 0f
    }

    fun holdBack(row: Int, px: Float, maxLagPx: Float) {
        if (row !in lags.indices || px == 0f) return
        lags[row] = (lags[row] + px).coerceIn(-maxLagPx, maxLagPx)
        version.intValue++
        moving.value = true
    }

    fun holdBackRange(first: Int, last: Int, px: Float, maxLagPx: Float) {
        if (px == 0f || first > last) return
        val lo = first.coerceAtLeast(0)
        val hi = last.coerceAtMost(lags.lastIndex)
        if (lo > hi) return
        for (row in lo..hi) {
            lags[row] = (lags[row] + px).coerceIn(-maxLagPx, maxLagPx)
        }
        version.intValue++
        moving.value = true
    }

    fun clear() {
        var changed = false
        for (i in lags.indices) {
            if (lags[i] != 0f || velocities[i] != 0f) {
                lags[i] = 0f
                velocities[i] = 0f
                changed = true
            }
        }
        if (changed) version.intValue++
        moving.value = false
    }

    suspend fun run() {
        while (true) {
            snapshotFlow { moving.value }.first { it }
            var lastNanos = 0L
            var active: Boolean
            do {
                active = withFrameNanos { now ->
                    val dt = if (lastNanos == 0L) 0.016f else ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.064f)
                    lastNanos = now
                    step(dt).also { version.intValue++ }
                }
            } while (active || anyLag())
            moving.value = false
        }
    }

    private fun step(dt: Float): Boolean {
        var any = false
        val zeta = Motion.LyricsStaggerDamping
        val under = sqrt((1f - zeta * zeta).coerceAtLeast(0.0001f))
        for (row in lags.indices) {
            val lag = lags[row]
            val v = velocities[row]
            if (lag == 0f && v == 0f) continue
            val k = abs(row - anchorRow).coerceIn(1, Motion.LyricsStaggerMaxRows)
            val omega = 1000f / (Motion.LyricsStaggerLagPerRowMs * k)
            val wd = omega * under
            val decay = exp(-zeta * omega * dt)
            val c = cos(wd * dt)
            val s = sin(wd * dt)
            val a = lag
            val b = (v + zeta * omega * lag) / wd
            val nextLag = decay * (a * c + b * s)
            val nextV = decay * ((b * wd - a * zeta * omega) * c - (a * wd + b * zeta * omega) * s)
            if (abs(nextLag) < 0.3f && abs(nextV) < 4f) {
                lags[row] = 0f
                velocities[row] = 0f
            } else {
                lags[row] = nextLag
                velocities[row] = nextV
                any = true
            }
        }
        return any
    }

    private fun anyLag(): Boolean {
        for (v in lags) if (v != 0f) return true
        return false
    }
}

/** Cascade follows the scroll's continuous position and velocity, never the next row's target.
 * Using the distance left to a newly selected target displaced every following row immediately,
 * before the spring had moved even one pixel. */
internal object LyricsFollow {
    /** Interpolate the velocity's pixel scale too: wrapped lines have different heights. */
    fun rowHeight(tops: IntArray, position: Float): Float {
        if (tops.size < 2) return 0f
        val p = position.coerceIn(0f, (tops.size - 2).toFloat())
        val row = floor(p).toInt()
        val here = (tops[row + 1] - tops[row]).toFloat()
        val next = if (row + 2 < tops.size) (tops[row + 2] - tops[row + 1]).toFloat() else here
        return here + (next - here) * (p - row)
    }

    fun cascadeOffset(distance: Float, velocityPx: Float, maxLagPx: Float): Float {
        val lag = (velocityPx * Motion.LyricsLagSeconds).coerceIn(-maxLagPx, maxLagPx)
        val share = if (distance > 0f) {
            distance.coerceAtMost(Motion.LyricsCascadeLines.toFloat()) * Motion.LyricsCascade
        } else {
            distance.coerceAtLeast(-2f) * Motion.LyricsCascade * 0.4f
        }
        return lag * share
    }
}

/**
 * Where the song is among the pane's rows, from the song's time alone. The row the words stand on
 * is the last one begun, the line being sung is that row while it has not ended, and the rows still
 * living (a mark being drawn, a light trailing off) gather under it.
 *
 * Pure: the same time always answers the same thing, whatever happened before. That is what makes a
 * pause hold the stage still, a seek land it where the song now is and a seek back unwind it — and
 * why songs cannot leak effects into each other, since each song builds its own stage.
 */
internal class LyricStage(
    private val starts: LongArray,
    private val ends: LongArray,
    /** For each row, the song time past which it no longer needs the clock. */
    private val liveUntil: LongArray,
) {
    /** The row the words stand on: the last one begun, or -1 before the first. The credit at the
     * end is not a row the song can stand on. */
    fun active(t: Long): Int {
        var lo = 0
        var hi = starts.size - 2
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (starts[mid] <= t) {
                found = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return found
    }

    /** The line being sung at [t], or -1 once the row on show has ended. */
    fun sung(t: Long, active: Int): Int = if (active >= 0 && active < ends.size && t < ends[active]) active else -1

    /**
     * The rows that still need the clock at [t]: the one being sung (if any) and the few past rows
     * under it whose marks or light have not finished.
     */
    fun trailing(t: Long, active: Int, sung: Int): IntRange {
        var first = active + 1
        for (i in active downTo maxOf(0, active - TRAILING_ROWS)) {
            if (i != sung && i < liveUntil.size && liveUntil[i] > t && starts[i] <= t) first = i
        }
        return if (first > active) IntRange.EMPTY else first..active
    }

    private companion object {
        /** Only the few rows just behind the song are ever kept alive by a mark or a light. */
        const val TRAILING_ROWS = 3
    }
}
