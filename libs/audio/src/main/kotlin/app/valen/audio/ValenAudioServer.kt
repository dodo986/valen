/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import app.valen.core.SoundEffects
import app.valen.core.VolumeCurve
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/**
 * Valen's single desktop audio output server.
 *
 * Owns ONE persistent [PcmAudioSink] inside the Valen process and mixes up to two live PCM decoder
 * channels (primary track + outgoing crossfade tail) through per-channel ITU-R BS.1770-4
 * [LoudnessLeveler] (`-14 LUFS`) and a shared perceptual [VolumeCurve] (`v³`, matching Spotify).
 *
 * Benefits over spawning `ffplay` per track:
 * - OS mixers on both Linux and Windows show **Valen** (never `ffplay`).
 * - Dragging the volume slider is instantaneous and click-free (zero process restarts).
 * - Pause and resume are immediate (no `SIGSTOP` / `NtSuspendProcess`).
 * - Crossfades mix sample-accurately inside the same single output stream.
 * - Releases the OS audio sink cleanly after [IDLE_CLOSE_MS] of silence/pause (zero idle burn).
 */
class ValenAudioServer(
    private val sink: PcmAudioSink,
    private val loudnessCache: LoudnessCache? = null,
    /** Invoked on the server thread whenever the OS audio stream opens (e.g. Windows session grouping). */
    private val onSinkOpened: (() -> Unit)? = null,
) {
    val sinkName: String get() = sink.sinkName
    val sampleRate: Int get() = sink.sampleRate
    val channels: Int get() = sink.channels
    val latencyMs: Long get() = sink.latencyMs

    private val lock = Object()

    @Volatile private var released = false
    @Volatile private var paused = false
    @Volatile private var sliderVolume = 1f
    @Volatile private var normalizeLoudness = true
    @Volatile private var pendingDspReset = false

    // runs after LoudnessLeveler so EQ boosts don't get pumped back down
    private val dsp = SoundDsp().apply { setNormalizeLoudness(false) }

    private var primary: Channel? = null
    private var outgoing: Channel? = null
    private var sinkOpen = false
    private var idleSinceNanos = 0L

    private val worker = Thread(::runLoop, "valen-audio-server").apply {
        isDaemon = true
        priority = (Thread.NORM_PRIORITY + 2).coerceAtMost(Thread.MAX_PRIORITY)
        start()
    }

    /**
     * One decoded PCM stream flowing into the server. Reads interleaved 48 kHz stereo `f32le`
     * samples from [input] on the server thread.
     */
    class Channel(
        val input: InputStream,
        val cacheKey: String?,
        val knownLoudnessDb: Float?,
        val sampleRate: Int = 48_000,
        val channels: Int = 2,
        val fadeInFrames: Long = 0L,
        val fadeInDelayFrames: Long = 0L,
        val fadeOutAtFrame: Long = -1L,
        val fadeOutFrames: Long = 0L,
        val onFirstAudio: () -> Unit = {},
        val onEnded: () -> Unit = {},
    ) {
        val leveler = LoudnessLeveler().apply {
            configure(sampleRate, channels)
            reset(knownLoudnessDb)
        }

        @Volatile var framesConsumed: Long = 0L
            private set
        @Volatile var lastAudioNanos: Long = System.nanoTime()
            private set
        @Volatile var sounded: Boolean = false
            private set
        @Volatile var eof: Boolean = false
            private set
        @Volatile var closed: Boolean = false
            private set

        // Armed manual fade-out (triggered when this channel becomes the outgoing crossfade tail).
        @Volatile var manualFadeStartFrame: Long = -1L
        @Volatile var manualFadeFrames: Long = 0L
        @Volatile var plannedFadeOutAtFrame: Long = fadeOutAtFrame
        @Volatile var plannedFadeOutFrames: Long = fadeOutFrames

        private val byteBuf = ByteArray(BLOCK_FRAMES * channels * 4)
        private val floatBuf = FloatArray(BLOCK_FRAMES * channels)

        fun armManualFadeOut(durationFrames: Long) {
            manualFadeStartFrame = framesConsumed
            manualFadeFrames = durationFrames.coerceAtLeast(1L)
        }

        fun updatePlannedFadeOut(atFrame: Long, durationFrames: Long) {
            plannedFadeOutAtFrame = atFrame
            plannedFadeOutFrames = durationFrames.coerceAtLeast(0L)
        }

        /**
         * Reads up to [BLOCK_FRAMES] stereo float32 frames, levels them to `-14 LUFS`, applies
         * any active fade-in/fade-out envelope, and returns the frame count (`0` on EOF).
         */
        fun readBlock(normalize: Boolean): Pair<FloatArray, Int> {
            if (closed || eof) return floatBuf to 0
            val bytesPerFrame = channels * 4
            val wantBytes = BLOCK_FRAMES * bytesPerFrame
            var filled = 0
            while (filled < wantBytes) {
                val n = try {
                    input.read(byteBuf, filled, wantBytes - filled)
                } catch (_: Exception) {
                    -1
                }
                if (n <= 0) {
                    eof = true
                    break
                }
                filled += n
            }
            val frames = filled / bytesPerFrame
            if (frames <= 0) {
                if (eof) onEnded()
                return floatBuf to 0
            }

            val bb = ByteBuffer.wrap(byteBuf, 0, frames * bytesPerFrame).order(ByteOrder.LITTLE_ENDIAN)
            val totalSamples = frames * channels
            for (i in 0 until totalSamples) {
                val v = bb.float
                floatBuf[i] = if (v.isFinite()) v else 0f
            }

            // Per-channel EBU R128 -14 LUFS loudness unification BEFORE mixing.
            leveler.process(floatBuf, frames, applyGain = normalize)

            // Apply smooth equal-power (qsin) fade-in, leading crossfade delay, and fade-out.
            val baseFrame = framesConsumed
            val fiDelay = fadeInDelayFrames
            val fiLen = fadeInFrames
            val manStart = manualFadeStartFrame
            val manLen = manualFadeFrames
            val planStart = plannedFadeOutAtFrame
            val planLen = plannedFadeOutFrames

            var endedByFade = false
            for (f in 0 until frames) {
                val pos = baseFrame + f
                var env = 1f

                if (fiDelay > 0 && pos < fiDelay) {
                    env = 0f
                } else if (fiLen > 0) {
                    val elapsed = pos - fiDelay
                    if (elapsed < fiLen) {
                        val t = (elapsed.toDouble() / fiLen.toDouble()).coerceIn(0.0, 1.0)
                        env *= sin(t * PI * 0.5).toFloat()
                    }
                }

                if (manStart >= 0 && manLen > 0) {
                    val elapsed = pos - manStart
                    if (elapsed >= manLen) {
                        env = 0f
                        endedByFade = true
                    } else if (elapsed >= 0) {
                        val t = (elapsed.toDouble() / manLen.toDouble()).coerceIn(0.0, 1.0)
                        env *= cos(t * PI * 0.5).toFloat()
                    }
                } else if (planStart >= 0 && planLen > 0 && pos >= planStart) {
                    val elapsed = pos - planStart
                    if (elapsed >= planLen) {
                        env = 0f
                    } else {
                        val t = (elapsed.toDouble() / planLen.toDouble()).coerceIn(0.0, 1.0)
                        env *= cos(t * PI * 0.5).toFloat()
                    }
                }

                if (env != 1f) {
                    val idx = f * channels
                    floatBuf[idx] *= env
                    if (channels == 2) floatBuf[idx + 1] *= env
                }
            }

            framesConsumed += frames
            lastAudioNanos = System.nanoTime()
            if (!sounded) {
                sounded = true
                onFirstAudio()
            }
            if (endedByFade) {
                eof = true
                onEnded()
            }
            return floatBuf to frames
        }

        fun close() {
            if (closed) return
            closed = true
            runCatching { input.close() }
        }
    }

    fun setVolume(slider: Float) {
        sliderVolume = slider.coerceIn(0f, 1f)
    }

    fun setNormalizeLoudness(enabled: Boolean) {
        normalizeLoudness = enabled
    }

    fun isNormalizationEnabled(): Boolean = normalizeLoudness

    /**
     * Live EQ/tone/space after per-channel leveling, before master volume.
     */
    fun setEffects(effects: SoundEffects) {
        dsp.set(
            effects.effective().copy(
                speed = 1f,
                pitch = 0f,
                vinyl = false,
                skipSilence = false,
                normalizeVolume = false,
            ),
        )
    }

    /** Replaces the primary channel (closing any previous primary and outgoing channels). */
    fun setPrimary(channel: Channel?, startPaused: Boolean = false) {
        val oldPrimary: Channel?
        val oldOutgoing: Channel?
        synchronized(lock) {
            oldPrimary = primary
            oldOutgoing = outgoing
            primary = channel
            outgoing = null
            paused = startPaused
            pendingDspReset = true
            if (channel != null && !startPaused) idleSinceNanos = 0L
            lock.notifyAll()
        }
        recordMeasuredLoudness(oldPrimary)
        oldPrimary?.close()
        oldOutgoing?.close()
        if (channel == null || startPaused) {
            runCatching { sink.flush() }
        }
    }

    /**
     * Moves the current primary channel into the outgoing crossfade slot (ramping down over
     * [fadeOutFrames] unless [keepPlannedFade] is true and it already has an armed plan), and
     * installs [incoming] as the new primary channel inside the exact same single output stream.
     */
    fun crossfadeTo(incoming: Channel, fadeOutFrames: Long, keepPlannedFade: Boolean) {
        val discardedOutgoing: Channel?
        synchronized(lock) {
            discardedOutgoing = outgoing
            val prev = primary
            if (prev != null && !prev.eof && !prev.closed) {
                if (!keepPlannedFade) {
                    prev.armManualFadeOut(fadeOutFrames)
                }
                outgoing = prev
            } else {
                outgoing = null
                prev?.close()
            }
            primary = incoming
            paused = false
            idleSinceNanos = 0L
            lock.notifyAll()
        }
        recordMeasuredLoudness(discardedOutgoing)
        discardedOutgoing?.close()
    }

    fun setPaused(pause: Boolean) {
        synchronized(lock) {
            if (paused == pause) return
            paused = pause
            if (pause) {
                idleSinceNanos = System.nanoTime()
            } else {
                idleSinceNanos = 0L
            }
            lock.notifyAll()
        }
        if (pause) {
            runCatching { sink.flush() }
        }
    }

    fun clear() {
        setPrimary(null, startPaused = false)
    }

    fun release() {
        released = true
        val p: Channel?
        val o: Channel?
        synchronized(lock) {
            p = primary
            o = outgoing
            primary = null
            outgoing = null
            lock.notifyAll()
        }
        recordMeasuredLoudness(p)
        p?.close()
        o?.close()
        runCatching { worker.join(500L) }
        runCatching { sink.close() }
    }

    private fun recordMeasuredLoudness(ch: Channel?) {
        val cache = loudnessCache ?: return
        val key = ch?.cacheKey ?: return
        if (ch.knownLoudnessDb != null) return
        ch.leveler.measuredRelativeDb?.let { cache.put(key, it) }
    }

    private fun runLoop() {
        dsp.configure(sampleRate, channels)
        val mix = FloatArray(BLOCK_FRAMES * channels)
        var smoothedVol = VolumeCurve.amplitudeFor(sliderVolume)
        val volAlpha = (1f - exp(-1f / (0.012f * sampleRate))).coerceIn(0.0005f, 0.05f)
        var masterLimit = 1f
        val limitRelease = (1f - exp(-1f / (0.050f * sampleRate))).coerceIn(0.0002f, 0.02f)

        while (!released) {
            val activePrimary: Channel?
            val activeOutgoing: Channel?
            val isPaused: Boolean
            synchronized(lock) {
                while (!released) {
                    val hasWork = !paused && (primary != null || outgoing != null)
                    if (hasWork) break
                    if (sinkOpen) {
                        val now = System.nanoTime()
                        if (idleSinceNanos == 0L) idleSinceNanos = now
                        val elapsedMs = (now - idleSinceNanos) / 1_000_000L
                        if (elapsedMs >= IDLE_CLOSE_MS) {
                            runCatching { sink.close() }
                            sinkOpen = false
                            lock.wait()
                        } else {
                            lock.wait((IDLE_CLOSE_MS - elapsedMs).coerceIn(20L, 250L))
                        }
                    } else {
                        lock.wait()
                    }
                }
                if (released) break
                activePrimary = primary
                activeOutgoing = outgoing
                isPaused = paused
            }
            if (isPaused || (activePrimary == null && activeOutgoing == null)) continue

            val norm = normalizeLoudness
            val (pBuf, pFrames) = activePrimary?.readBlock(norm) ?: (mix to 0)
            val (oBuf, oFrames) = activeOutgoing?.readBlock(norm) ?: (mix to 0)

            // Clean up any finished channels cleanly under the lock.
            if (activePrimary != null && pFrames == 0 && activePrimary.eof) {
                recordMeasuredLoudness(activePrimary)
                synchronized(lock) {
                    if (primary === activePrimary) primary = null
                }
                activePrimary.close()
            }
            if (activeOutgoing != null && oFrames == 0 && activeOutgoing.eof) {
                recordMeasuredLoudness(activeOutgoing)
                synchronized(lock) {
                    if (outgoing === activeOutgoing) outgoing = null
                }
                activeOutgoing.close()
            }

            val frames = max(pFrames, oFrames)
            if (frames <= 0) continue

            if (!sinkOpen) {
                if (!sink.open()) {
                    Thread.sleep(40L)
                    continue
                }
                sinkOpen = true
                idleSinceNanos = 0L
                onSinkOpened?.invoke()
            }

            val chCount = channels
            for (f in 0 until frames) {
                val idx = f * chCount
                val l = (if (f < pFrames) pBuf[idx] else 0f) + (if (f < oFrames) oBuf[idx] else 0f)
                val r = if (chCount == 2) {
                    (if (f < pFrames) pBuf[idx + 1] else 0f) + (if (f < oFrames) oBuf[idx + 1] else 0f)
                } else l
                mix[idx] = l
                if (chCount == 2) mix[idx + 1] = r
            }

            // always call process so switching back to flat actually clears old filter state
            if (pendingDspReset) {
                pendingDspReset = false
                dsp.reset()
            }
            dsp.process(mix, frames)

            val targetVol = VolumeCurve.amplitudeFor(sliderVolume)
            for (f in 0 until frames) {
                smoothedVol += (targetVol - smoothedVol) * volAlpha
                val idx = f * chCount
                var l = mix[idx] * smoothedVol
                var r = (if (chCount == 2) mix[idx + 1] else mix[idx]) * smoothedVol

                // Master soft ceiling protects crossfade overlaps from ever clipping.
                masterLimit += (1f - masterLimit) * limitRelease
                val peak = max(abs(l), abs(r)) * masterLimit
                if (peak > MASTER_CEILING) masterLimit *= MASTER_CEILING / peak
                mix[idx] = l * masterLimit
                if (chCount == 2) mix[idx + 1] = r * masterLimit
            }

            if (!sink.write(mix, frames)) {
                runCatching { sink.close() }
                sinkOpen = false
                Thread.sleep(25L)
            }
        }
        if (sinkOpen) {
            runCatching { sink.close() }
            sinkOpen = false
        }
    }

    companion object {
        const val BLOCK_FRAMES = 1024 // ~21.3 ms at 48 kHz
        private const val IDLE_CLOSE_MS = 2_500L
        private const val MASTER_CEILING = 0.98f
    }
}
