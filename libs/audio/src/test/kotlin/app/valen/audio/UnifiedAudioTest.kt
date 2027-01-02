/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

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
    fun `VolumeCurve matches Spotify cubic audio taper and round trips`() {
        assertEquals(0f, VolumeCurve.amplitudeFor(0f), 1e-5f)
        assertEquals(1f, VolumeCurve.amplitudeFor(1f), 1e-5f)
        assertEquals(0.125f, VolumeCurve.amplitudeFor(0.5f), 1e-4f)
        assertEquals(13, VolumeCurve.ffplayPercent(0.5f))
        for (v in listOf(0.1f, 0.25f, 0.5f, 0.72f, 0.85f, 1.0f)) {
            assertEquals(v, VolumeCurve.sliderFor(VolumeCurve.amplitudeFor(v)), 1e-4f)
        }
    }

    @Test
    fun `LoudnessLeveler tames loud masters and lifts quiet tracks to -14 LUFS while gating silence`() {
        val sr = 48_000
        val block = 1024

        // 1. Loud track (~ -5 LUFS, amp = 0.60 stereo 1 kHz sine) -> converges near -14 LUFS.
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
        // Target -14 LUFS for stereo 1 kHz sine has per-channel RMS ≈ -16.3 dBFS (since sum of 2 ch adds +3 dB).
        assertTrue(loud.appliedGainDb < -5.5f, "Expected strong attenuation on loud master, got ${loud.appliedGainDb} dB")
        assertTrue(loudOutDb in -19.5..-13.5, "Expected loud output near -16.3 dBFS RMS, got $loudOutDb dBFS")

        // 2. Quiet track (~ -25 LUFS, amp = 0.06 stereo 1 kHz sine) -> lifts toward -14 LUFS.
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
        assertTrue(quiet.appliedGainDb > 6.0f, "Expected positive lift on quiet track, got ${quiet.appliedGainDb} dB")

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
            reset(knownLoudnessDb = 6.0f) // +6 dB louder than -14 LUFS -> -6 dB gain immediately
        }
        assertEquals(-6.0f, leveler.appliedGainDb, 0.01f)
        val buf = FloatArray(256 * 2) { 0.5f }
        leveler.process(buf, 256, applyGain = true)
        val expected = 0.5f * 10f.pow(-6f / 20f)
        assertEquals(expected, buf[buf.lastIndex], 0.03f)

        assertEquals(2.0f, LoudnessLeveler.parseReplayGainTag("-6.0 dB")!!, 0.01f)
        assertEquals(-9.0f, LoudnessLeveler.fromR128GainQ78(0), 0.01f)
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

    private fun writeTestWav(file: File, durationSec: Double): File {
        val sr = 48_000
        val frames = (sr * durationSec).toInt()
        val dataBytes = frames * 4
        val buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray()).putInt(36 + dataBytes).put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(sr).putInt(sr * 4).putShort(4).putShort(16)
        buf.put("data".toByteArray()).putInt(dataBytes)
        for (i in 0 until frames) {
            val s = (sin(2.0 * PI * 440.0 * i / sr) * 12000.0).toInt().toShort()
            buf.putShort(s).putShort(s)
        }
        file.writeBytes(buf.array())
        return file
    }
}
