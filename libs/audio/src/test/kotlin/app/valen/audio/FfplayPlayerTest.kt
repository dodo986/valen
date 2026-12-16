/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import app.valen.core.SoundEffects
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/**
 * The desktop's real player, run against a real ffplay on SDL's silent dummy driver: the position
 * is the song's own (from ffplay's clock), at any speed; pause holds it; a crowd of commands leaves
 * one process and none after a stop; a stream that stops arriving is reported stalled.
 */
class FfplayPlayerTest {

    @TempDir
    lateinit var dir: Path

    private val ffplay = FfplayPlayer.findBinary()
    private val ffmpeg = DiskShelf.tool("ffmpeg", "VALEN_FFMPEG_BIN")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterEach
    fun after() {
        scope.cancel()
        // JUnit removes the temporary folder right after this. On Windows a stream that is still
        // being torn down keeps its file open, and that cleanup then fails the test with
        // "Failed to close extension context" instead of what it was testing.
        val deadline = System.currentTimeMillis() + 3_000
        while (ffplays() > 0 && System.currentTimeMillis() < deadline) Thread.sleep(50)
        ProcessHandle.current().descendants().forEach { handle ->
            if (handle.isAlive && ffplayNamed(handle)) runCatching { handle.destroyForcibly() }
        }
    }

    private fun player(stallAfterMs: Long = 12_000L) =
        FfplayPlayer(scope, ffplay, dir.resolve("rooms"), mapOf("SDL_AUDIODRIVER" to "dummy"), stallAfterMs)

    /** Two minutes of a tone as Opus in WebM, the shape of a YouTube stream. */
    private fun tone(seconds: Int = 120): ResolvedStream {
        val file = dir.resolve("tone-$seconds.webm")
        if (!Files.exists(file)) {
            val p = ProcessBuilder(ffmpeg, "-hide_banner", "-loglevel", "error", "-y", "-f", "lavfi", "-i", "sine=frequency=440:duration=$seconds", "-c:a", "libopus", "-b:a", "64k", file.toString())
                .redirectErrorStream(true).start()
            p.waitFor(60, TimeUnit.SECONDS)
        }
        return ResolvedStream(url = file.toString(), durationMs = seconds * 1000L)
    }

    /** ffplay processes of this JVM still alive. */
    private fun ffplayPids(): List<Long> = ProcessHandle.current().descendants()
        .filter { it.isAlive && ffplayNamed(it) }.map { it.pid() }.toList()

    private fun ffplays(): Int = ffplayPids().size

    /**
     * Whether [handle] is an ffplay. The whole command line is only readable through /proc on
     * Linux; Windows answers with the program's own path, which is enough to name it.
     */
    private fun ffplayNamed(handle: ProcessHandle): Boolean {
        val fromProc = runCatching { Files.readAllBytes(Path.of("/proc/${handle.pid()}/cmdline")) }.getOrNull()
            ?.let { String(it).substringBefore('\u0000').endsWith("ffplay") }
        return fromProc ?: runCatching { handle.info().command().orElse("").endsWith("ffplay.exe") }.getOrDefault(false)
    }

    private suspend fun FfplayPlayer.awaitSound(ms: Long = 8_000) =
        assertNotNull(withTimeoutOrNull(ms) { while (!state.value.started) delay(20); true }, "no sound came out")

    @Test
    @Timeout(60)
    fun `the position is the song's own, from where it started`() = runBlocking {
        assumeTrue(ffplay != null && ffmpeg != null)
        val p = player()
        p.play(tone(), 30_000)
        p.awaitSound()
        val from = p.state.value.positionMs
        // ffplay's -ss lands on the container's nearest seek point, so the song may begin a few
        // seconds before the time asked for (that is what `soundedAt` reports honestly); 30 s is a
        // request, not a promise.
        assertTrue(from in 20_000..30_400, "started at $from")
        delay(1_500)
        val moved = p.state.value.positionMs - from
        assertTrue(abs(moved - 1_500) < 300, "moved $moved ms in 1500")
        p.stop()
    }

    @Test
    @Timeout(60)
    fun `at twice the speed and on a turntable at half, the position counts the song's time`() = runBlocking {
        assumeTrue(ffplay != null && ffmpeg != null)
        for ((effects, expected) in listOf(SoundEffects(speed = 2f) to 3_000L, SoundEffects(speed = 0.5f, vinyl = true) to 750L)) {
            val p = player()
            p.setEffects(effects)
            p.play(tone(), 20_000)
            p.awaitSound()
            val from = p.state.value.positionMs
            delay(1_500)
            val moved = p.state.value.positionMs - from
            // 1.5 s of a 2× stream is 3 s of song. The window is wide because the test's silent
            // sink (SDL's dummy driver) is what paces the clock here, not a sound card.
            assertTrue(abs(moved - expected) < 900, "$effects moved $moved ms, expected $expected")
            p.stop()
        }
    }

    @Test
    @Timeout(60)
    fun `pause holds the place and resume goes on from it`() = runBlocking {
        assumeTrue(ffplay != null && ffmpeg != null)
        val p = player()
        p.play(tone(), 10_000)
        p.awaitSound()
        delay(500)
        p.pause()
        val held = p.state.value.positionMs
        delay(1_000)
        assertEquals(held, p.state.value.positionMs)
        p.resume()
        delay(2_000)
        val moved = p.state.value.positionMs - held
        // It goes on from where it was held — not from the start, and not a jump to the end. The
        // window is wide because the test's silent sink (SDL's dummy driver) is what paces the
        // clock here, and where a paused stream is reopened it gives its buffer out in one push.
        // The settle is generous: on a machine that cannot stop a process (Windows) pause closes
        // the stream and resume starts ffplay again, whose startup alone can take a second.
        assertTrue(moved in 250..5_000, "moved $moved after resume")
        assertTrue(!p.state.value.stalled)
        p.stop()
    }

    @Test
    @Timeout(120)
    fun `a crowd of seeks, pauses and effect changes leaves one process, and a stop none`() = runBlocking {
        assumeTrue(ffplay != null && ffmpeg != null)
        val p = player()
        val random = Random(42)
        p.play(tone(), 0)
        repeat(80) {
            when (random.nextInt(6)) {
                0, 1 -> p.seek(random.nextLong(0, 110_000))
                2 -> p.pause()
                3 -> p.resume()
                4 -> p.setEffects(if (random.nextBoolean()) SoundEffects() else SoundEffects(reverb = random.nextFloat(), speed = 0.8f + random.nextFloat() * 0.4f))
                else -> p.setVolume(random.nextFloat())
            }
            delay(random.nextLong(5, 80))
        }
        p.resume()
        val target = 60_000L
        p.seek(target)
        p.awaitSound()
        delay(1_200)
        // A terminated stream is reaped a moment later, and on Windows that moment is longer: the
        // steady state is what matters, one stream and no other.
        val settled = withTimeoutOrNull(3_000) {
            while (ffplays() != 1) delay(50)
            1
        }
        assertEquals(1, settled ?: ffplays(), "ffplay processes after the crowd")
        val s = p.state.value
        assertNull(s.error)
        assertTrue(s.playing && !s.stalled)
        assertTrue(s.positionMs in target - 10_000..target + 3_000, "position ${s.positionMs}")
        p.stop()
        delay(1_500)
        val gone = withTimeoutOrNull(3_000) {
            while (ffplays() != 0) delay(50)
            0
        }
        assertEquals(0, gone ?: ffplays(), "ffplay processes after a stop")
    }

    @Test
    @Timeout(60)
    fun `a short stream ends as an end, and one that cannot open is an error`() = runBlocking {
        assumeTrue(ffplay != null && ffmpeg != null)
        val p = player()
        p.play(tone(2), 0)
        assertNotNull(withTimeoutOrNull(8_000) { while (!p.state.value.ended) delay(50); true })
        assertNull(p.state.value.error)

        p.play(ResolvedStream(url = dir.resolve("missing.webm").toString(), durationMs = 1_000), 0)
        assertNotNull(withTimeoutOrNull(8_000) { while (p.state.value.error == null) delay(50); true })
        assertTrue(!p.state.value.ended, "a stream that never opened is not an end")
        // ffplay names the file it could not open; the reason at the end of the line is the point.
        assertTrue(
            p.state.value.error.orEmpty().contains("No such file or directory"),
            "said ${p.state.value.error}",
        )
    }

    @Test
    @Timeout(20)
    fun `a cached file without catalogue duration learns its length and can seek`() = runBlocking {
        assumeTrue(ffplay != null && ffmpeg != null)
        val p = player()
        p.play(tone(12).copy(durationMs = 0), 0)
        p.awaitSound()
        assertTrue(p.state.value.durationMs in 12_000..12_100, "missing container duration: ${p.state.value}")
        p.seek(6_000)
        p.awaitSound()
        assertTrue(p.state.value.durationMs in 12_000..12_100)
        assertTrue(p.state.value.positionMs in 4_500..7_000)
        assertFalse(p.state.value.ended)
        p.stop()
    }

    @Test
    @Timeout(10)
    fun `exit zero without a clock is a failure and never an end`() = runBlocking {
        // A program that says why it refused and exits 0, the way ffplay does for a stream it
        // could not open. A shell script on POSIX, a batch file on Windows.
        val windows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
        val refused = dir.resolve(if (windows) "refused-ffplay.cmd" else "refused-ffplay").toFile()
        if (windows) {
            refused.writeText("@echo [error] stream refused\r\n@exit /b 0\r\n")
        } else {
            refused.writeText("#!/bin/sh\necho '[error] stream refused'\nexit 0\n")
            assertTrue(refused.setExecutable(true))
        }
        val p = FfplayPlayer(scope, binary = refused.absolutePath)
        p.play(ResolvedStream("unused", durationMs = 200_000), 0)
        assertNotNull(withTimeoutOrNull(5_000) { while (p.state.value.error == null) delay(20); true })
        assertFalse(p.state.value.ended)
        assertEquals("stream refused", p.state.value.error)
        assertEquals(0, p.state.value.positionMs)
        p.stop()
    }

    @Test
    @Timeout(30)
    fun `an early stream end retries and never advances the queue`() = runBlocking {
        assumeTrue(ffplay != null && ffmpeg != null)
        val p = player()
        val short = tone(2).copy(durationMs = 30_000, checkEarlyEnd = true)
        p.play(short, 0)
        assertNotNull(withTimeoutOrNull(12_000) { while (p.state.value.error == null) delay(50); true }, "no failure after a truncated stream")
        assertTrue(!p.state.value.ended, "a truncated stream was reported as a natural end")
        assertTrue(p.state.value.positionMs < 6_000, "retry did not resume where it stopped")
        p.stop()
    }

    @Test
    @Timeout(30)
    fun `a preview with the full track duration ends normally`() = runBlocking {
        assumeTrue(ffplay != null && ffmpeg != null)
        val p = player()
        p.play(tone(2).copy(durationMs = 30_000), 0)
        assertNotNull(withTimeoutOrNull(8_000) { while (!p.state.value.ended) delay(50); true })
        assertNull(p.state.value.error)
        p.stop()
    }

    @Test
    @Timeout(30)
    fun `volume drags are coalesced rather than restarting on every move`() = runBlocking {
        assumeTrue(ffplay != null && ffmpeg != null)
        val p = player()
        p.play(tone(), 0)
        p.awaitSound()
        repeat(8) {
            p.setVolume(0.1f + it * 0.1f)
            assertTrue(p.state.value.started, "a slider move restarted playback immediately")
            delay(30)
        }
        assertEquals(0.8f, p.state.value.volume, 0.001f)
        assertNotNull(withTimeoutOrNull(2_000) { while (p.state.value.started) delay(10); true }, "no settled restart")
        p.awaitSound()
        assertEquals(0.8f, p.state.value.volume, 0.001f)
        p.stop()
    }

    @Test
    @Timeout(30)
    fun `the old speed remains in effect while a new preset is settling`() = runBlocking {
        assumeTrue(ffplay != null && ffmpeg != null)
        val p = player()
        p.play(tone(), 10_000)
        p.awaitSound()
        delay(500)
        val before = p.state.value.positionMs
        p.setEffects(SoundEffects(speed = 2f))
        delay(120)
        p.pause()
        val moved = p.state.value.positionMs - before
        // Between two readings of the same stream: a jump would be a whole restart's worth.
        assertTrue(moved in -200..700, "position jumped $moved ms before the new speed was applied")
        p.stop()
    }

    @Test
    @Timeout(60)
    fun `a stream that stops arriving is reported stalled`() = runBlocking {
        assumeTrue(ffplay != null && ffmpeg != null)
        // A FIFO is how a dead connection is imitated here, and it is POSIX's.
        assumeTrue(
            !System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true),
            "a named pipe stands in for a dead connection",
        )
        // A pipe that gives eight seconds of sound and then nothing, as a dead connection does (more
        // than ffplay reads to recognise the stream before it starts).
        val fifo = dir.resolve("live.wav")
        ProcessBuilder("mkfifo", fifo.toString()).start().waitFor(5, TimeUnit.SECONDS)
        val writer = thread(isDaemon = true) {
            runCatching {
                FileOutputStream(fifo.toFile()).use { out ->
                    out.write(wavHeader(48_000, 600))
                    out.write(pcm(48_000, 8))
                    out.flush()
                    Thread.sleep(30_000)
                }
            }
        }
        val p = player(stallAfterMs = 1_500)
        p.play(ResolvedStream(url = fifo.toString(), durationMs = 600_000), 0)
        p.awaitSound()
        assertNotNull(withTimeoutOrNull(16_000) { while (!p.state.value.stalled) delay(50); true }, "never noticed the stall")
        assertTrue(p.state.value.positionMs in 6_000..8_500, "stalled at ${p.state.value.positionMs}")
        p.stop()
        writer.interrupt()
    }

    /** A tone in [container] whose seek points are [clusterMs] apart (WebM's clusters, as YouTube's are). */
    private fun coarse(container: String, clusterMs: Int = 5_000, seconds: Int = 120): ResolvedStream {
        val file = dir.resolve("coarse-$seconds.$container")
        if (!Files.exists(file)) {
            val codec = if (container == "webm") listOf("-c:a", "libopus", "-b:a", "64k", "-cluster_time_limit", "$clusterMs")
            else listOf("-c:a", "aac", "-b:a", "128k", "-f", "mpegts")
            val p = ProcessBuilder(listOf(ffmpeg, "-hide_banner", "-loglevel", "error", "-y", "-f", "lavfi", "-i", "sine=frequency=440:duration=$seconds") + codec + file.toString())
                .redirectErrorStream(true).start()
            p.waitFor(60, TimeUnit.SECONDS)
        }
        return ResolvedStream(url = file.toString(), durationMs = seconds * 1000L)
    }

    // ffplay's -ss lands on a seek point. The lyrics follow the position, so it must be where sound
    // really began (the cluster before 37.3 s), not the time asked for — at any speed, on a turntable,
    // and in a stream whose clock starts at 1.4 s (MPEG-TS).
    @Test
    @Timeout(90)
    fun `the position is where sound really began, not where it was asked to`() = runBlocking {
        assumeTrue(ffplay != null && ffmpeg != null)
        val cases = listOf(
            Triple(coarse("webm"), SoundEffects(), 34_700L..35_300L),
            Triple(coarse("webm"), SoundEffects(speed = 1.25f), 34_700L..35_300L),
            Triple(coarse("webm"), SoundEffects(speed = 1.25f, vinyl = true), 34_700L..35_300L),
            Triple(coarse("ts"), SoundEffects(), 36_900L..37_500L),
        )
        for ((stream, effects, expected) in cases) {
            val p = player()
            p.setEffects(effects)
            p.play(stream, 37_300)
            p.awaitSound()
            // The first reading anchors the position; a moment later it has moved on from there.
            delay(150)
            val at = p.state.value.positionMs - (150 * FfmpegEffects.rate(effects)).toLong()
            assertTrue(at in expected, "${stream.url.substringAfterLast('.')} $effects began at $at, expected $expected")
            p.stop()
        }
    }

    @Test
    fun `ffplay's tagged lines and its first clock give the song's time`() {
        assertEquals("info" to "  Duration: 00:02:59.93, start: 1.400000, bitrate: 159 kb/s",
            FfplayPlayer.splitLevel("[info]   Duration: 00:02:59.93, start: 1.400000, bitrate: 159 kb/s"))
        assertEquals(null to "plain line", FfplayPlayer.splitLevel("plain line"))
        assertEquals(1.4, FfplayPlayer.streamStartOf("  Duration: 00:02:59.93, start: 1.400000, bitrate: 159 kb/s"))
        assertNull(FfplayPlayer.streamStartOf("  Stream #0:0: Audio: opus, 48000 Hz"))
        assertEquals(179_930L, FfplayPlayer.durationOf("  Duration: 00:02:59.93, start: 1.400000, bitrate: 159 kb/s"))
        assertEquals(3_723_456L, FfplayPlayer.durationOf("Duration: 01:02:03.456, start: 0.000000"))
        assertNull(FfplayPlayer.durationOf("Duration: N/A, start: 0.000000"))
        assertNull(FfplayPlayer.durationOf("Duration: 00:00:00.00"))
        // WebM at a cluster, a turntable (timestamps scaled), an MPEG-TS (clock from 1.4 s).
        assertEquals(34_980L, FfplayPlayer.soundedAt(34.98, 0.0, 1.0, 37_300))
        assertEquals(34_950L, FfplayPlayer.soundedAt(27.96, 0.0, 1.25, 37_300))
        assertEquals(37_160L, FfplayPlayer.soundedAt(38.56, 1.4, 1.0, 37_300))
        // Unknown start, or an answer nowhere near the request: the request stands.
        assertNull(FfplayPlayer.soundedAt(34.98, Double.NaN, 1.0, 37_300))
        assertNull(FfplayPlayer.soundedAt(500.0, 0.0, 1.0, 37_300))
        assertEquals(1.25, FfmpegEffects.clockScale("aresample=48000,asetrate=60000,aresample=48000,volume=1"), 1e-9)
        assertEquals(1.0, FfmpegEffects.clockScale("aresample=48000,atempo=1.25"), 1e-9)
        assertEquals(1.0, FfmpegEffects.clockScale(null), 1e-9)

        assertEquals("afade=t=in:st=0:d=4.00", FfplayPlayer.appendAudioFilter(null, "afade=t=in:st=0:d=4.00"))
        assertEquals(
            "equalizer=f=1000:t=q:w=1:g=2,afade=t=in:st=0:d=4.00",
            FfplayPlayer.appendAudioFilter("equalizer=f=1000:t=q:w=1:g=2", "afade=t=in:st=0:d=4.00"),
        )
        assertEquals(
            "[in]aresample=48000,volume=0.8[dry];[dry]amix=inputs=2,afade=t=out:st=0:d=5.00[out]",
            FfplayPlayer.appendAudioFilter(
                "[in]aresample=48000,volume=0.8[dry];[dry]amix=inputs=2[out]",
                "afade=t=out:st=0:d=5.00",
            ),
        )
    }

    @Test
    fun `a fallback fade trims to the exact song position and wraps complex effects`() {
        assertEquals(
            "asetpts=PTS-STARTPTS,afade=t=out:st=0:d=2:curve=qsin",
            FfplayPlayer.fadeOutGraph(null, 0, 0.0, 2_000),
        )
        assertEquals(
            "atrim=start=37.3,asetpts=PTS-STARTPTS,afade=t=out:st=0:d=2:curve=qsin",
            FfplayPlayer.fadeOutGraph(null, 37_300, 0.0, 2_000),
        )
        // The overlap is song time: at twice the speed it is half as long in the filter's clock.
        assertEquals(
            "atrim=start=37.3,asetpts=PTS-STARTPTS,afade=t=out:st=0:d=1:curve=qsin",
            FfplayPlayer.fadeOutGraph(null, 37_300, 0.0, 2_000, 2.0),
        )
        assertEquals(
            "[in]atrim=start=38.7,asetpts=PTS-STARTPTS[vpre];[vpre]equalizer=f=1000:t=q:w=1:g=2[vpost];" +
                "[vpost]afade=t=out:st=0:d=1.5:curve=qsin[out]",
            FfplayPlayer.fadeOutGraph(
                "equalizer=f=1000:t=q:w=1:g=2",
                37_300,
                1.4,
                1_500,
            ),
        )
        val complex = "[in]aresample=48000,volume=0.8[dry];[dry]amix=inputs=2[out]"
        assertEquals(
            "[in]asetpts=PTS-STARTPTS[vpre];[vpre]aresample=48000,volume=0.8[dry];" +
                "[dry]amix=inputs=2[vpost];[vpost]adelay=500:all=1," +
                "afade=t=in:st=0.5:d=1:curve=qsin[out]",
            FfplayPlayer.wrapAudioGraph(
                complex,
                listOf("asetpts=PTS-STARTPTS"),
                listOf("adelay=500:all=1", "afade=t=in:st=0.5:d=1:curve=qsin"),
            ),
        )
    }

    @Test
    @Timeout(60)
    fun `a planned crossfade lets the outgoing stream fade itself in place`() = runBlocking {
        assumeTrue(ffplay != null && ffmpeg != null)
        val p = player()
        p.playPlanned(coarse("webm"), 0, fadeOutAtMs = 3_000, fadeOverlapMs = 1_500)
        p.awaitSound()
        assertNotNull(
            withTimeoutOrNull(8_000) { while (p.state.value.positionMs < 2_500) delay(20); true },
            "never reached the crossfade lead",
        )
        val outgoingPid = ffplayPids().single()
        p.crossfadeToPlanned(coarse("webm"), 1_500, fadeOutAtMs = null, fadeOverlapMs = 0, alignToPlan = true)
        // The incoming stream waits in its lead silence, so its song is still at the start.
        assertTrue(p.state.value.positionMs < 250, "incoming began at ${p.state.value.positionMs}")
        delay(700)
        // The outgoing process is the original one, fading itself on its own timeline. A fallback
        // fade-out process would have replaced it (and sought back to an earlier keyframe).
        val during = ffplayPids()
        assertTrue(outgoingPid in during, "the outgoing stream was restarted instead of fading in place")
        assertTrue(during.size <= 2, "a planned crossfade left ${during.size} players running")
        val early = p.state.value.positionMs
        assertNotNull(
            withTimeoutOrNull(5_000) { while (p.state.value.positionMs < 400) delay(20); true },
            "incoming never started after its lead silence",
        )
        delay(300)
        assertTrue(p.state.value.positionMs > early, "incoming did not advance from its start")
        assertNotNull(
            withTimeoutOrNull(6_000) { while (ffplayPids().size != 1) delay(40); true },
            "the outgoing stream was not reaped after its fade",
        )
        assertTrue(outgoingPid !in ffplayPids())
        assertNull(p.state.value.error)
        p.stop()
    }

    @Test
    @Timeout(60)
    fun `a pre-armed fade keeps the song's time at speed and on a turntable`() = runBlocking {
        assumeTrue(ffplay != null && ffmpeg != null)
        for ((effects, expected) in listOf(SoundEffects(speed = 2f) to 3_000L, SoundEffects(speed = 0.5f, vinyl = true) to 750L)) {
            val p = player()
            p.setEffects(effects)
            p.playPlanned(tone(), 0, fadeOutAtMs = 20_000, fadeOverlapMs = 1_500)
            p.awaitSound()
            val from = p.state.value.positionMs
            delay(1_500)
            val moved = p.state.value.positionMs - from
            assertTrue(abs(moved - expected) < 900, "$effects moved $moved ms, expected $expected")
            assertNull(p.state.value.error)
            p.stop()
        }
    }

    @Test
    @Timeout(45)
    fun `a restart part-way through trims to the exact place and disarms a stale fade`() = runBlocking {
        assumeTrue(ffplay != null && ffmpeg != null)
        val p = player()
        p.playPlanned(coarse("webm"), 0, fadeOutAtMs = 100_000, fadeOverlapMs = 2_000)
        p.awaitSound()
        delay(100)
        p.seek(17_300)
        p.awaitSound()
        delay(150)
        val at = p.state.value.positionMs
        assertTrue(at in 17_200..18_000, "the seek landed at $at, not 17.3 s")
        val before = ffplayPids().single()
        // Removing the armed fade must reopen the stream without the stale fade-out filter.
        p.setFadeOutPlan(null, 0)
        assertNotNull(
            withTimeoutOrNull(5_000) {
                while (true) {
                    val now = ffplayPids()
                    if (now.isNotEmpty() && before !in now) break
                    delay(25)
                }
                true
            },
            "the stale armed fade was not disarmed",
        )
        p.awaitSound()
        delay(150)
        val after = p.state.value.positionMs
        assertTrue(after in 17_200..19_500, "the restart went back to $after")
        assertEquals(1, ffplayPids().size)
        assertNull(p.state.value.error)
        p.stop()
    }

    private fun wavHeader(rate: Int, seconds: Int): ByteArray {
        val data = rate * 2 * 2 * seconds
        return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + data); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(2); putInt(rate); putInt(rate * 4); putShort(4); putShort(16)
            put("data".toByteArray()); putInt(data)
        }.array()
    }

    private fun pcm(rate: Int, seconds: Int): ByteArray {
        val frames = rate * seconds
        val buf = ByteBuffer.allocate(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            val v = (sin(2 * PI * 440 * i / rate) * 8000).toInt().toShort()
            buf.putShort(v); buf.putShort(v)
        }
        return buf.array()
    }
}
