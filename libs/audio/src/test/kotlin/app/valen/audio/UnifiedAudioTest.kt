/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import app.valen.core.SoundEffects
import app.valen.core.VolumeCurve
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

class UnifiedAudioTest {

    @Test
    fun `VolumeCurve applies gentle perceptual taper and round trips`() {
        assertEquals(0f, VolumeCurve.amplitudeFor(0f), 1e-5f)
        assertEquals(1f, VolumeCurve.amplitudeFor(1f), 1e-5f)
        // v^1.5 at 0.5 -> ~0.3536 (-9 dB) instead of crushing -18 dB cubic drop.
        assertEquals(0.3536f, VolumeCurve.amplitudeFor(0.5f), 1e-3f)
        assertEquals(35, VolumeCurve.ffplayPercent(0.5f))
        assertTrue(VolumeCurve.amplitudeFor(0.75f) > 0.64f)
        for (v in listOf(0.1f, 0.25f, 0.5f, 0.72f, 0.85f, 1.0f)) {
            assertEquals(v, VolumeCurve.sliderFor(VolumeCurve.amplitudeFor(v)), 1e-4f)
        }
    }

    @Test
    fun `LoudnessLeveler tames loud masters and lifts quiet tracks to -11 LUFS while gating silence`() {
        val sr = 48_000
        val block = 1024

        // 1. Loud track (~ -5 LUFS, amp = 0.60 stereo 1 kHz sine) -> converges near -11 LUFS.
        val loud = LoudnessLeveler().apply { configure(sr, 2) }
        var phase = 0.0
        var lastRms = 0.0
        repeat(180) { // ~3.8 s
            val buf = FloatArray(block * 2)
            for (f in 0 until block) {
                val s = (sin(phase) * 0.60).toFloat()
                buf[f * 2] = s
                buf[f * 2 + 1] = s
                phase += 2.0 * PI * 1000.0 / sr
            }
            loud.process(buf, block, applyGain = true)
            if (it >= 150) {
                var sumSq = 0.0
                for (v in buf) sumSq += v * v
                lastRms = sqrt(sumSq / buf.size)
            }
        }
        val loudOutDb = 20.0 * log10(lastRms.coerceAtLeast(1e-6))
        // Target -11 LUFS for stereo 1 kHz sine has per-channel RMS ≈ -13.3 dBFS.
        assertTrue(loud.appliedGainDb < -3.0f, "Expected attenuation on loud master, got ${loud.appliedGainDb} dB")
        assertTrue(loudOutDb in -16.5..-10.5, "Expected loud output near -13.3 dBFS RMS, got $loudOutDb dBFS")

        // 2. Quiet track (~ -25 LUFS, amp = 0.06 stereo 1 kHz sine) -> lifts toward -11 LUFS.
        val quiet = LoudnessLeveler().apply { configure(sr, 2) }
        phase = 0.0
        repeat(200) { // ~4.2 s
            val buf = FloatArray(block * 2)
            for (f in 0 until block) {
                val s = (sin(phase) * 0.06).toFloat()
                buf[f * 2] = s
                buf[f * 2 + 1] = s
                phase += 2.0 * PI * 1000.0 / sr
            }
            quiet.process(buf, block, applyGain = true)
        }
        assertTrue(quiet.appliedGainDb > 8.0f, "Expected strong positive lift on quiet track, got ${quiet.appliedGainDb} dB")

        // 3. Silence (-70 dBFS) stays gated below -48 LUFS (never lifts noise floor).
        val silent = LoudnessLeveler().apply { configure(sr, 2) }
        repeat(100) {
            val buf = FloatArray(block * 2) { 0.0003f }
            silent.process(buf, block, applyGain = true)
        }
        assertEquals(0f, silent.appliedGainDb, 0.01f)
    }

    @Test
    fun `LoudnessLeveler applies static metadata gain at sample 0 and parses ReplayGain and R128`() {
        val leveler = LoudnessLeveler().apply {
            configure(48_000, 2)
            reset(knownLoudnessDb = 6.0f) // +6 dB louder than -11 LUFS -> -6 dB gain immediately
        }
        assertEquals(-6.0f, leveler.appliedGainDb, 0.01f)
        val buf = FloatArray(256 * 2) { 0.5f }
        leveler.process(buf, 256, applyGain = true)
        val expected = 0.5f * 10f.pow(-6f / 20f)
        assertEquals(expected, buf[buf.lastIndex], 0.03f)

        // ReplayGain -9 dB (rel -18 LUFS -> -9 LUFS) is +2 dB above -11 LUFS.
        assertEquals(2.0f, LoudnessLeveler.parseReplayGainTag("-9.0 dB")!!, 0.01f)
        // R128 gain 0 (rel -23 LUFS -> -23 LUFS) is -12 dB below -11 LUFS.
        assertEquals(-12.0f, LoudnessLeveler.fromR128GainQ78(0), 0.01f)
    }

    @Test
    fun `ValenAudioServer runs real-time EQ strictly after LoudnessLeveler without fighting boosts or restarting`(@TempDir dir: Path) = runBlocking {
        val ffmpeg = FfmpegPcmPlayer.findBinary()
        assumeTrue(ffmpeg != null, "ffmpeg not installed")

        // quiet 125 Hz tone so +9 dB stays under the 0.95 ceiling
        val wav = writeTestWav(dir.resolve("bass125.wav").toFile(), durationSec = 4.0, freqHz = 125.0, amp = 3_000.0)
        val flatRmsList = java.util.Collections.synchronizedList(mutableListOf<Double>())
        val eqRmsList = java.util.Collections.synchronizedList(mutableListOf<Double>())
        val backFlatRmsList = java.util.Collections.synchronizedList(mutableListOf<Double>())
        val phase = java.util.concurrent.atomic.AtomicInteger(0)
        val dummySink = object : PcmAudioSink {
            override val sinkName: String = "Valen Audio · Test"
            override fun open(): Boolean = true
            override fun write(samples: FloatArray, frames: Int): Boolean {
                var sumSq = 0.0
                val count = frames * 2
                for (i in 0 until count) sumSq += samples[i] * samples[i]
                val rms = sqrt(sumSq / count.coerceAtLeast(1))
                when (phase.get()) {
                    0 -> flatRmsList += rms
                    1 -> eqRmsList += rms
                    else -> backFlatRmsList += rms
                }
                Thread.sleep(15L)
                return true
            }
            override fun flush() {}
            override fun close() {}
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val cache = LoudnessCache(dir.resolve("loudness-v2.json").toFile())
        val server = ValenAudioServer(dummySink, loudnessCache = cache)
        val player = FfmpegPcmPlayer(scope, server, binary = ffmpeg, roomDir = dir.resolve("rooms"), loudnessCache = cache)
        try {
            player.play(ResolvedStream(url = wav.absolutePath, durationMs = 4_000L, cacheKey = "test-125", loudnessDb = 0f), startMs = 0L)
            val deadline = System.currentTimeMillis() + 5_000L
            while (!player.state.value.started && System.currentTimeMillis() < deadline) delay(25L)
            assertTrue(player.state.value.started)
            delay(450L)

            // +9 dB at 125 Hz live — shouldn't restart ffmpeg or get eaten by the leveler
            phase.set(1)
            player.setEffects(SoundEffects(on = true, bands = listOf(0f, 0f, 9f, 0f, 0f, 0f, 0f, 0f, 0f, 0f), peakLimiter = true))
            delay(550L)
            assertTrue(player.state.value.started, "EQ change must stay live without restarting FFmpeg")

            phase.set(2)
            player.setEffects(SoundEffects.FLAT)
            delay(450L)

            val flatTail = flatRmsList.takeLast(8).average()
            val eqTail = eqRmsList.takeLast(8).average()
            val backFlatTail = backFlatRmsList.takeLast(8).average()
            val gainDb = 20.0 * log10((eqTail / flatTail.coerceAtLeast(1e-6)).coerceAtLeast(1e-6))
            val returnDb = 20.0 * log10((backFlatTail / flatTail.coerceAtLeast(1e-6)).coerceAtLeast(1e-6))
            assertTrue(gainDb in 8.0..10.0, "Expected exact +9 dB EQ boost after LoudnessLeveler, got $gainDb dB")
            assertTrue(abs(returnDb) < 0.5, "Expected flat reset to return to baseline RMS, got $returnDb dB")
        } finally {
            player.release()
            server.release()
            scope.cancel()
        }
    }

    @Test
    fun `LoudnessCache persists and reloads measured loudness`(@TempDir dir: Path) {
        val file = dir.resolve("loudness.json").toFile()
        val cache = LoudnessCache(file)
        cache.put("sc:123", 4.74f)
        assertEquals(4.7f, cache.get("sc:123")!!, 0.01f)

        val reloaded = LoudnessCache(file)
        assertEquals(4.7f, reloaded.get("sc:123")!!, 0.01f)
    }

    @Test
    fun `FfmpegPcmPlayer plays, pauses, resumes, changes volume without restart, and ends cleanly`(@TempDir dir: Path) = runBlocking {
        val ffmpeg = FfmpegPcmPlayer.findBinary()
        assumeTrue(ffmpeg != null, "ffmpeg not installed")

        val wav = writeTestWav(dir.resolve("tone.wav").toFile(), durationSec = 2.0)
        val writtenFrames = AtomicInteger(0)
        val flushCount = AtomicInteger(0)
        val dummySink = object : PcmAudioSink {
            override val sinkName: String = "Valen Audio · Test"
            override fun open(): Boolean = true
            override fun write(samples: FloatArray, frames: Int): Boolean {
                writtenFrames.addAndGet(frames)
                Thread.sleep(10L)
                return true
            }
            override fun flush() { flushCount.incrementAndGet() }
            override fun close() {}
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val server = ValenAudioServer(dummySink)
        val player = FfmpegPcmPlayer(scope, server, binary = ffmpeg, roomDir = dir.resolve("rooms"))
        try {
            player.play(ResolvedStream(url = wav.absolutePath, durationMs = 2_000L), startMs = 0L)
            val deadline = System.currentTimeMillis() + 5_000L
            while (!player.state.value.started && System.currentTimeMillis() < deadline) delay(30L)
            assertTrue(player.state.value.started, "Player should emit audio frames")
            assertEquals("Valen Audio · Test", player.state.value.signal?.outputSink)

            // Instant volume change must NOT restart or drop started state.
            player.setVolume(0.5f)
            assertEquals(0.5f, player.state.value.volume, 1e-4f)
            assertTrue(player.state.value.started)

            // Pause & resume cleanly.
            player.pause()
            assertTrue(!player.state.value.playing)
            assertTrue(flushCount.get() >= 1)
            player.resume()
            assertTrue(player.state.value.playing)

            // Let 2-second test clip finish naturally.
            val endBy = System.currentTimeMillis() + 6_000L
            while (!player.state.value.ended && System.currentTimeMillis() < endBy) delay(40L)
            assertTrue(player.state.value.ended, "Short clip should end cleanly (state=${player.state.value})")
            assertTrue(writtenFrames.get() > 20_000)
        } finally {
            player.release()
            server.release()
            scope.cancel()
        }
    }

    private fun writeTestWav(file: File, durationSec: Double, freqHz: Double = 440.0, amp: Double = 12000.0): File {
        val sr = 48_000
        val frames = (sr * durationSec).toInt()
        val dataBytes = frames * 4
        val buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray()).putInt(36 + dataBytes).put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(sr).putInt(sr * 4).putShort(4).putShort(16)
        buf.put("data".toByteArray()).putInt(dataBytes)
        for (i in 0 until frames) {
            val s = (sin(2.0 * PI * freqHz * i / sr) * amp).toInt().toShort()
            buf.putShort(s).putShort(s)
        }
        file.writeBytes(buf.array())
        return file
    }
}
