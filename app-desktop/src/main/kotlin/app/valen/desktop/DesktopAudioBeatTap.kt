/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.desktop

import app.valen.core.PlatformDirs
import app.valen.ui.components.AudioBeatFeed
import app.valen.ui.components.AudioBeatFrame
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Real-time desktop audio beat & frequency-band tap.
 *
 * On Linux (PipeWire / PulseAudio), captures the default output monitor (`@DEFAULT_MONITOR@`) via
 * `parec` at 16 kHz / 20 ms latency — strictly output-only (never touches microphones), working
 * identically across SoundCloud, YouTube Music, Spotify, and local tracks.
 *
 * Reference-counted via [retain]: the capture process spawns only while at least one visualizer is
 * visible and playing, and terminates immediately when paused or dismissed.
 */
internal class DesktopAudioBeatTap : AudioBeatFeed {
    private val _frame = MutableStateFlow(AudioBeatFrame())
    override val frame: StateFlow<AudioBeatFrame> = _frame.asStateFlow()

    private val lock = Any()
    private val refCount = AtomicInteger(0)
    private val disposed = AtomicBoolean(false)
    @Volatile private var worker: Thread? = null
    @Volatile private var process: Process? = null
    @Volatile private var runToken = 0

    private val shutdownHook = Thread {
        dispose()
    }

    init {
        runCatching { Runtime.getRuntime().addShutdownHook(shutdownHook) }
    }

    override fun retain(): () -> Unit {
        if (disposed.get()) return {}
        val released = AtomicBoolean(false)
        val count = refCount.incrementAndGet()
        if (count == 1) startLocked()
        return {
            if (released.compareAndSet(false, true)) {
                val left = refCount.decrementAndGet().coerceAtLeast(0)
                if (left == 0) stopLocked()
            }
        }
    }

    fun dispose() {
        if (!disposed.compareAndSet(false, true)) return
        refCount.set(0)
        stopLocked()
        runCatching { Runtime.getRuntime().removeShutdownHook(shutdownHook) }
    }

    private fun startLocked() {
        if (PlatformDirs.isWindows) return
        val parec = findParec() ?: return
        synchronized(lock) {
            if (disposed.get() || refCount.get() <= 0 || worker != null) return
            val token = ++runToken
            val t = Thread({ captureLoop(parec, token) }, "valen-audio-beat").apply {
                isDaemon = true
            }
            worker = t
            t.start()
        }
    }

    private fun stopLocked() {
        synchronized(lock) {
            runToken++
            val p = process
            process = null
            worker = null
            if (p != null) {
                runCatching { p.destroy() }
                runCatching { p.destroyForcibly() }
            }
            _frame.value = AudioBeatFrame()
        }
    }

    private fun captureLoop(parecPath: String, token: Int) {
        val analyzer = RealTimeBeatAnalyzer()
        val buf = ByteArray(FFT_SIZE * 2) // 256 mono s16le samples = 16ms per frame (62.5 Hz)
        while (!disposed.get() && runToken == token && refCount.get() > 0) {
            val proc = try {
                ProcessBuilder(
                    parecPath,
                    "--raw",
                    "--format=s16le",
                    "--channels=1",
                    "--rate=$SAMPLE_RATE",
                    "--latency-msec=20",
                    "--device=@DEFAULT_MONITOR@",
                )
                    .redirectErrorStream(false)
                    .start()
            } catch (_: Throwable) {
                break
            }

            synchronized(lock) {
                if (disposed.get() || runToken != token || refCount.get() <= 0) {
                    runCatching { proc.destroyForcibly() }
                    return
                }
                process = proc
            }

            try {
                val input = proc.inputStream
                while (!disposed.get() && runToken == token && refCount.get() > 0) {
                    var read = 0
                    while (read < buf.size) {
                        val n = input.read(buf, read, buf.size - read)
                        if (n <= 0) break
                        read += n
                    }
                    if (read < buf.size) break
                    val frame = analyzer.processPcmS16Le(buf, System.nanoTime())
                    _frame.value = frame
                }
            } catch (_: Throwable) {
                // Stream ended or device switched; retry briefly if still retained
            } finally {
                synchronized(lock) {
                    if (process === proc) process = null
                }
                runCatching { proc.destroyForcibly() }
            }

            if (!disposed.get() && runToken == token && refCount.get() > 0) {
                _frame.value = AudioBeatFrame()
                runCatching { Thread.sleep(600L) }
            }
        }
        synchronized(lock) {
            if (runToken == token) {
                worker = null
                _frame.value = AudioBeatFrame()
            }
        }
    }

    companion object {
        internal const val SAMPLE_RATE = 16_000
        internal const val FFT_SIZE = 256

        private fun findParec(): String? {
            val pathEnv = System.getenv("PATH").orEmpty()
            for (dir in pathEnv.split(File.pathSeparatorChar)) {
                if (dir.isBlank()) continue
                val candidate = File(dir, "parec")
                if (candidate.isFile && candidate.canExecute()) return candidate.absolutePath
            }
            for (fallback in listOf("/usr/bin/parec", "/bin/parec", "/run/current-system/sw/bin/parec")) {
                val f = File(fallback)
                if (f.isFile && f.canExecute()) return f.absolutePath
            }
            return null
        }
    }
}

/**
 * Zero-allocation 256-point Radix-2 FFT + adaptive spectral-flux beat detector.
 * Processes 16 ms frames @ 16 kHz (62.5 Hz bin resolution).
 */
internal class RealTimeBeatAnalyzer {
    private val n = DesktopAudioBeatTap.FFT_SIZE
    private val real = FloatArray(n)
    private val imag = FloatArray(n)
    private val window = FloatArray(n) { i ->
        (0.5 - 0.5 * cos(2.0 * PI * i / (n - 1))).toFloat()
    }

    // Running adaptive peaks (AGC) so quiet acoustic tracks and loud masters both hit 0..1 cleanly
    private var peakBass = 0.05f
    private var peakMid = 0.05f
    private var peakHigh = 0.04f
    private var peakRms = 0.05f

    // Spectral-flux history for adaptive beat onset thresholding
    private var prevBassRaw = 0f
    private var prevMidRaw = 0f
    private val fluxHistory = FloatArray(32)
    private var fluxIdx = 0
    private var fluxCount = 0
    private var lastBeatNanos = 0L

    // Output envelopes
    private var smoothBass = 0f
    private var smoothMid = 0f
    private var smoothHigh = 0f
    private var beatPulse = 0f
    private var beatCount = 0

    fun processPcmS16Le(pcmBytes: ByteArray, nowNanos: Long): AudioBeatFrame {
        var sumSq = 0.0
        for (i in 0 until n) {
            val lo = pcmBytes[i * 2].toInt() and 0xFF
            val hi = pcmBytes[i * 2 + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort() / 32_768f
            sumSq += sample * sample
            real[i] = sample * window[i]
            imag[i] = 0f
        }
        val rmsRaw = sqrt(sumSq / n).toFloat()

        // True silence / noise-floor gate
        if (rmsRaw < 0.0018f) {
            smoothBass *= 0.72f
            smoothMid *= 0.72f
            smoothHigh *= 0.72f
            beatPulse *= 0.70f
            prevBassRaw *= 0.75f
            prevMidRaw *= 0.75f
            return AudioBeatFrame(
                bass = if (smoothBass < 0.005f) 0f else smoothBass,
                mid = if (smoothMid < 0.005f) 0f else smoothMid,
                high = if (smoothHigh < 0.005f) 0f else smoothHigh,
                beat = if (beatPulse < 0.005f) 0f else beatPulse,
                beatCount = beatCount,
                rms = 0f,
                live = true,
            )
        }

        fftInPlace(real, imag)

        // Bin spacing = 16000 / 256 = 62.5 Hz
        // Bass / Sub-kick: bins 1..4 (~62..250 Hz) + low punch bin 5 (~312 Hz)
        // Mid / Vocals / Snare body: bins 5..26 (~312..1625 Hz)
        // High / Hats / Snare snap: bins 26..108 (~1625..6750 Hz)
        var bassRaw = 0f
        for (b in 1..4) bassRaw += mag(b)
        bassRaw = (bassRaw / 4f) + mag(5) * 0.25f

        var midRaw = 0f
        for (b in 6..26) midRaw += mag(b)
        midRaw /= 21f

        var highRaw = 0f
        for (b in 27..108) highRaw += mag(b)
        highRaw /= 82f

        // Adaptive peak tracking (fast rise, gentle decay)
        peakBass = max(bassRaw, peakBass * 0.992f).coerceAtLeast(0.015f)
        peakMid = max(midRaw, peakMid * 0.992f).coerceAtLeast(0.010f)
        peakHigh = max(highRaw, peakHigh * 0.992f).coerceAtLeast(0.006f)
        peakRms = max(rmsRaw, peakRms * 0.993f).coerceAtLeast(0.015f)

        val normBass = (bassRaw / peakBass).coerceIn(0f, 1f)
        val normMid = (midRaw / peakMid).coerceIn(0f, 1f)
        val normHigh = (highRaw / peakHigh).coerceIn(0f, 1f)
        val normRms = (rmsRaw / peakRms).coerceIn(0f, 1f)

        // Half-wave rectified spectral flux weighted heavily toward kick & snare punch
        val bassFlux = max(0f, bassRaw - prevBassRaw) / peakBass
        val midFlux = max(0f, midRaw - prevMidRaw) / peakMid
        val flux = bassFlux * 1.45f + midFlux * 0.55f
        prevBassRaw = bassRaw
        prevMidRaw = midRaw

        var meanFlux = 0f
        if (fluxCount > 0) {
            for (i in 0 until fluxCount) meanFlux += fluxHistory[i]
            meanFlux /= fluxCount
        }
        fluxHistory[fluxIdx] = flux
        fluxIdx = (fluxIdx + 1) % fluxHistory.size
        if (fluxCount < fluxHistory.size) fluxCount++

        val minBeatIntervalNs = 165_000_000L // 165 ms refractory (~360 BPM max double-time)
        val threshold = max(meanFlux * 1.62f + 0.045f, 0.14f)
        val hit = flux > threshold && normBass > 0.22f && (nowNanos - lastBeatNanos) >= minBeatIntervalNs
        if (hit) {
            lastBeatNanos = nowNanos
            beatCount++
            beatPulse = (0.72f + (flux / (threshold * 1.4f)).coerceIn(0f, 0.28f)).coerceIn(0.72f, 1f)
        } else {
            beatPulse *= 0.80f
        }

        // Fast attack, snappy release so kicks slam upward immediately and recoil crisply
        smoothBass = follow(smoothBass, normBass, attack = 0.82f, release = 0.30f)
        smoothMid = follow(smoothMid, normMid, attack = 0.74f, release = 0.28f)
        smoothHigh = follow(smoothHigh, normHigh, attack = 0.78f, release = 0.34f)

        return AudioBeatFrame(
            bass = smoothBass,
            mid = smoothMid,
            high = smoothHigh,
            beat = beatPulse,
            beatCount = beatCount,
            rms = normRms,
            live = true,
        )
    }

    private fun mag(bin: Int): Float {
        val re = real[bin]
        val im = imag[bin]
        return sqrt(re * re + im * im) / (n / 2f)
    }

    private fun follow(cur: Float, target: Float, attack: Float, release: Float): Float {
        val k = if (target > cur) attack else release
        return cur + (target - cur) * k
    }

    private fun fftInPlace(re: FloatArray, im: FloatArray) {
        val size = re.size
        var j = 0
        for (i in 1 until size) {
            var bit = size shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= size) {
            val half = len shr 1
            val ang = (-2.0 * PI / len)
            val wStepRe = cos(ang).toFloat()
            val wStepIm = sin(ang).toFloat()
            var start = 0
            while (start < size) {
                var wRe = 1f
                var wIm = 0f
                for (k in 0 until half) {
                    val i0 = start + k
                    val i1 = i0 + half
                    val tRe = re[i1] * wRe - im[i1] * wIm
                    val tIm = re[i1] * wIm + im[i1] * wRe
                    re[i1] = re[i0] - tRe
                    im[i1] = im[i0] - tIm
                    re[i0] += tRe
                    im[i0] += tIm
                    val nextRe = wRe * wStepRe - wIm * wStepIm
                    wIm = wRe * wStepIm + wIm * wStepRe
                    wRe = nextRe
                }
                start += len
            }
            len = len shl 1
        }
    }
}
