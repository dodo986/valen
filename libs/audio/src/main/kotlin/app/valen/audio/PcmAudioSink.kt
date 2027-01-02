/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

/**
 * Hardware audio output consumed by [ValenAudioServer]: one persistent stereo float32 PCM sink
 * owned directly by the Valen process so the OS volume mixer identifies playback as Valen rather
 * than `ffplay`.
 */
interface PcmAudioSink {
    /** Human-readable sink description surfaced in the Signal Path inspector. */
    val sinkName: String

    val sampleRate: Int get() = 48_000
    val channels: Int get() = 2

    /** Approximate hardware playback buffer latency in ms (subtracted from frame-counted clock). */
    val latencyMs: Long get() = 45L

    /** Opens the OS audio stream. Returns true on success. */
    fun open(): Boolean

    /** Writes [frames] interleaved stereo float32 samples in `[-1, 1]`, blocking at hardware pace. */
    fun write(samples: FloatArray, frames: Int): Boolean

    /** Drops any buffered audio immediately so pause, seek, and stop feel instantaneous. */
    fun flush()

    /** Releases the OS audio stream cleanly (called when idle or shutting down). */
    fun close()
}
