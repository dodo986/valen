/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Real-time audio spectrum & beat-onset snapshot supplied by the platform's live audio tap
 * (e.g. PipeWire/PulseAudio output monitor on Linux) so visualizers react tightly to the actual
 * kick drums, 808s, vocals, snares, and breakdowns playing out of the speakers.
 */
@Immutable
data class AudioBeatFrame(
    /** Normalized sub-bass & kick energy (0..1). */
    val bass: Float = 0f,
    /** Normalized mid / vocal / snare-body energy (0..1). */
    val mid: Float = 0f,
    /** Normalized high / hi-hat / snare-snap energy (0..1). */
    val high: Float = 0f,
    /** Sharp percussive beat transient pulse (0..1), spiking on real detected hits. */
    val beat: Float = 0f,
    /** Monotonic counter incremented on every real detected beat hit. */
    val beatCount: Int = 0,
    /** Overall normalized RMS loudness (0..1); near 0 during quiet passages or silence. */
    val rms: Float = 0f,
    /** True when backed by live captured playback audio; false when unavailable. */
    val live: Boolean = false,
)

/**
 * Reference-counted live audio beat feed. Calling [retain] starts audio analysis only while at
 * least one visible visualizer needs it; invoking the returned release handle stops capture.
 */
interface AudioBeatFeed {
    val frame: StateFlow<AudioBeatFrame>
    fun retain(): () -> Unit
}

val LocalAudioBeat = compositionLocalOf<AudioBeatFeed?> { null }

private val IdleBeatFlow = MutableStateFlow(AudioBeatFrame())

/**
 * Subscribes to [LocalAudioBeat] while [active] is true and returns the latest [AudioBeatFrame].
 * Automatically releases the underlying audio capture whenever paused or disposed.
 */
@Composable
fun rememberAudioBeatFrame(active: Boolean): State<AudioBeatFrame> {
    val feed = LocalAudioBeat.current
    DisposableEffect(feed, active) {
        val release = if (active && feed != null) feed.retain() else null
        onDispose { release?.invoke() }
    }
    val flow = if (active && feed != null) feed.frame else IdleBeatFlow
    val collected = flow.collectAsState()
    return rememberUpdatedState(collected.value)
}
