/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * One stream a provider can hand to a player: the address, how long it is, and whatever headers
 * its host insists on. A resolver produces it; nothing else in the app sees a media URL.
 */
data class ResolvedStream(
    val url: String,
    val durationMs: Long = 0L,
    val headers: Map<String, String> = emptyMap(),
    /** The resolver expects this stream to cover the stated duration (not, for example, a preview). */
    val checkEarlyEnd: Boolean = false,
    /** Explicitly marks a preview/snip stream so [NativePlayback] does not treat its end as a drop. */
    val preview: Boolean = false,
    /**
     * The song's [StreamCache] key, when it may be kept on disk: a player that caches what it
     * streams (Android's) files it under this key rather than the address, which expires.
     */
    val cacheKey: String? = null,
    /** Optional track loudness in dB (e.g. YouTube loudnessDb or ReplayGain) for normalization. */
    val loudnessDb: Float? = null,
)

/** What a player is doing with the stream it holds. */
data class AudioState(
    val hasStream: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val ended: Boolean = false,
    val error: String? = null,
    val volume: Float = 1f,
    /** Sound has really come out of this stream (not just a process started). */
    val started: Boolean = false,
    /** The stream stopped moving while it should play (a dead connection): it needs opening again. */
    val stalled: Boolean = false,
)

/**
 * The platform's audio output. A provider resolves a stream and hands it here; the player reports
 * the transport back. There is no page and no browser behind this on the desktop.
 *
 * A player is expected to survive a failed stream: the next [play] starts cleanly.
 */
interface AudioPlayer {
    val state: StateFlow<AudioState>

    /** True when the player can start part-way into the stream. */
    val canSeek: Boolean

    suspend fun play(stream: ResolvedStream, startMs: Long)
    suspend fun pause()
    suspend fun resume()
    suspend fun seek(positionMs: Long)
    suspend fun setVolume(volume: Float)
    suspend fun stop()
    suspend fun release()

    /** Whether [setEffects] does anything here. */
    val takesEffects: Boolean get() = false

    /** Valen's sound effects for this stream and the ones after it (already flat while they are off). */
    suspend fun setEffects(effects: app.valen.core.SoundEffects) {}

    /** Optionally queues the next stream for gapless transition when supported. */
    suspend fun prepareNext(stream: ResolvedStream) {}

    /** Transitions from the currently playing stream to [stream] with an overlapping [durationMs] crossfade. */
    suspend fun crossfadeTo(stream: ResolvedStream, durationMs: Int) {
        play(stream, 0L)
    }

    /** Hints whether the UI is actively in the foreground so background polling can slow down. */
    fun setForeground(foreground: Boolean) {}
}

/**
 * Shares one underlying [AudioPlayer] across multiple providers (e.g. YouTube Music, SoundCloud,
 * Local on Android) so switching providers never tears down the audio sink and enables gapless
 * transitions. Each provider gets its own [lease] that only controls [delegate] while active.
 */
class SharedAudioPlayer(
    private val delegate: AudioPlayer,
    scope: CoroutineScope,
) {
    private val owner = java.util.concurrent.atomic.AtomicReference<Lease?>(null)

    init {
        scope.launch {
            delegate.state.collect { s ->
                owner.get()?.update(s)
            }
        }
    }

    fun lease(): AudioPlayer = Lease()

    fun setForeground(foreground: Boolean) = delegate.setForeground(foreground)

    suspend fun release() {
        owner.getAndSet(null)?.reset(delegate.state.value.volume)
        delegate.release()
    }

    private inner class Lease : AudioPlayer {
        private val _state = MutableStateFlow(AudioState(volume = delegate.state.value.volume))
        override val state: StateFlow<AudioState> = _state.asStateFlow()
        override val canSeek: Boolean get() = delegate.canSeek
        override val takesEffects: Boolean get() = delegate.takesEffects

        private fun isOwner(): Boolean = owner.get() === this

        fun update(s: AudioState) {
            _state.value = s
        }

        fun reset(volume: Float) {
            _state.value = AudioState(volume = volume)
        }

        override suspend fun play(stream: ResolvedStream, startMs: Long) {
            val prev = owner.getAndSet(this)
            if (prev !== this) prev?.reset(delegate.state.value.volume)
            delegate.play(stream, startMs)
        }

        override suspend fun crossfadeTo(stream: ResolvedStream, durationMs: Int) {
            val prev = owner.getAndSet(this)
            if (prev !== this) prev?.reset(delegate.state.value.volume)
            delegate.crossfadeTo(stream, durationMs)
        }

        override suspend fun prepareNext(stream: ResolvedStream) {
            if (isOwner()) delegate.prepareNext(stream)
        }

        override suspend fun pause() {
            if (isOwner()) delegate.pause()
        }

        override suspend fun resume() {
            if (isOwner()) delegate.resume()
        }

        override suspend fun seek(positionMs: Long) {
            if (isOwner()) delegate.seek(positionMs)
        }

        override suspend fun setVolume(volume: Float) = delegate.setVolume(volume)

        override suspend fun setEffects(effects: app.valen.core.SoundEffects) = delegate.setEffects(effects)

        override suspend fun stop() {
            if (owner.compareAndSet(this, null)) {
                reset(delegate.state.value.volume)
                delegate.stop()
            }
        }

        override suspend fun release() {
            stop()
        }

        override fun setForeground(foreground: Boolean) = delegate.setForeground(foreground)
    }
}
