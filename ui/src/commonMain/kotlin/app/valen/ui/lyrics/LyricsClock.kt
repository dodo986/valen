/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.lyrics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import app.valen.core.PlaybackCoordinator
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.time.TimeSource

/**
 * Where the song is, for its words. The coordinator reports the position four times a second;
 * words are sung faster than that, so while [smooth] is asked for and the song plays, the time is
 * carried forward on the display's frames from the last report, at the speed the song plays at,
 * and eased onto each new report rather than jumping to it. A report far from the carried time
 * (a seek, a stall) is taken as it is.
 *
 * This is the one place outside the seek bars that asks for frames while a song plays, and only
 * while words with native or estimated timing are on screen. Reduced motion softens the
 * stage transitions, but must not quantize the sung sweep to the player's four reports a second.
 */
@Composable
internal fun rememberLyricsClock(coordinator: PlaybackCoordinator, playing: Boolean, smooth: Boolean): LongState {
    val sound by coordinator.sound.collectAsState()
    val active by coordinator.active.collectAsState()
    // Position reports belong to the clock coroutine. Only buffering changes need composition.
    val buffering by remember(coordinator) {
        coordinator.snapshot.map { it?.isBuffering == true }.distinctUntilChanged()
    }.collectAsState(initial = coordinator.snapshot.value?.isBuffering == true)
    // The speed the song really plays at: the effects' only on a service that applies them (Spotify
    // plays at 1× whatever the notebook says, and carrying its words at 1.25× ran them ahead).
    val rate = remember(sound, active) { coordinator.currentRate() }
    val clock = remember(coordinator) { mutableLongStateOf(coordinator.snapshot.value?.positionMs ?: 0L) }
    // A buffering player does not advance audio, so its lyric clock must not run ahead.
    val frames = smooth && playing && !buffering
    LaunchedEffect(coordinator, playing, frames, rate) {
        val since = TimeSource.Monotonic.markNow()
        // Carry on from what is on screen, not from the player's last (older) report: a pause
        // freezes the words exactly where they are, and a resume picks up from the same place
        // while the next reports ease the clock back onto the player's own time.
        val initial = clock.longValue
        val timebase = LyricsTimebase(initial, 0, rate)
        launch {
            coordinator.snapshot.collect { snapshot ->
                val reported = snapshot?.positionMs ?: 0L
                val now = since.elapsedNow().inWholeMilliseconds
                when {
                    frames -> timebase.report(reported, now)
                    // Untimed timing reads each report as it comes.
                    !smooth -> clock.longValue = reported
                    // Paused or buffering with a carried clock: keep the shown time across the
                    // player's slightly stale report, and follow only a real seek.
                    else -> clock.longValue = pausedLyricPosition(clock.longValue, reported)
                }
            }
        }
        if (!frames) return@LaunchedEffect
        while (true) {
            withFrameMillis {
                clock.longValue = timebase.positionAt(since.elapsedNow().inWholeMilliseconds)
            }
        }
    }
    return clock
}

/** A report this far from the paused display is a seek, not the player's rounding at pause. */
internal const val LYRIC_JUMP_MS = 400L

/** The time the words keep while the clock is stopped: the shown time unless the song jumped. */
internal fun pausedLyricPosition(heldMs: Long, reportedMs: Long): Long =
    if (abs(reportedMs - heldMs) > LYRIC_JUMP_MS) reportedMs else heldMs

/** A continuous display clock between player reports. Adding even a third of an error at the
 * report's arrival is still an instantaneous jump (or a freeze when backwards steps are held).
 * Spread drift corrections over future frames instead, with at most 20% speed adjustment. Large
 * discontinuities still land immediately, so a real seek never waits for the clock to catch up. */
internal class LyricsTimebase(positionMs: Long, atMs: Long, private val rate: Float = 1f) {
    private var anchorPos = positionMs.toDouble()
    private var anchorAt = atMs
    private var correction = 0.0
    private var correctionMs = CORRECTION_MS

    private fun carried(now: Long): Double {
        val elapsed = (now - anchorAt).coerceAtLeast(0).toDouble()
        val p = (elapsed / correctionMs).coerceIn(0.0, 1.0)
        val eased = p * p * (3.0 - 2.0 * p)
        return anchorPos + elapsed * rate + correction * eased
    }

    fun positionAt(now: Long): Long = carried(now).toLong().coerceAtLeast(0)

    fun report(positionMs: Long, atMs: Long) {
        val predicted = carried(atMs)
        val error = positionMs - predicted
        anchorAt = atMs
        if (abs(error) > LYRIC_JUMP_MS) {
            anchorPos = positionMs.toDouble()
            correction = 0.0
        } else {
            anchorPos = predicted
            correction = error
            // Smoothstep's peak slope is 1.5. Keep even a negative correction monotonic at
            // slower playback rates, without holding frames or changing the song's own cues.
            correctionMs = maxOf(CORRECTION_MS, abs(error) * 1.5 / (rate * MAX_RATE_CORRECTION))
        }
    }

    private companion object {
        const val CORRECTION_MS = 500.0
        const val MAX_RATE_CORRECTION = 0.2
    }
}
