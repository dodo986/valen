/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.lyrics

import app.valen.core.Programs
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO

/**
 * The video poster's encoder: the shape of the FFmpeg command (a quietly wrong flag makes a video
 * that plays nowhere), the window the words get, and — on a machine with FFmpeg — a real encode
 * read back by ffprobe.
 */
class VideoEncoderTest {

    private fun word(text: String, start: Long, end: Long) =
        MergedPosterWord("w:$text", text, 0, text.length, start, end, null, text.hashCode())

    @Test
    fun `the command cuts the song at the window, pads a short file, and fades the end`() {
        val cmd = VideoEncoder.command(
            ffmpeg = "ffmpeg",
            framePattern = "/tmp/x/frame-%04d.png",
            fps = 15,
            audio = "/tmp/song.m4a",
            window = PosterWindow(12_500L, 24_800L),
            title = "Shut Up!",
            artist = "overtonight",
            out = "/tmp/out.mp4",
        )
        fun all(flag: String): List<String> =
            cmd.mapIndexedNotNull { i, arg -> if (arg == flag) cmd.getOrNull(i + 1) else null }

        assertEquals(listOf("15"), all("-framerate"))
        assertEquals(listOf("0"), all("-start_number"))
        assertTrue("/tmp/x/frame-%04d.png" in cmd)
        assertTrue("/tmp/song.m4a" in cmd)
        // The song is cut from the window's start, read a little past its end so the fade has room.
        assertEquals(listOf("12.500"), all("-ss"))
        assertEquals(listOf("12.800", "12.300"), all("-t"))
        // H.264 for anywhere, even dimensions, silence padded in, a fade at the end, faststart out.
        assertEquals(listOf("scale=trunc(iw/2)*2:trunc(ih/2)*2"), all("-vf"))
        assertEquals(listOf("libx264"), all("-c:v"))
        assertEquals(listOf("yuv420p"), all("-pix_fmt"))
        assertEquals(listOf("aac"), all("-c:a"))
        val af = all("-af").single()
        assertTrue("apad" in af, af)
        assertTrue("afade=t=out:st=11.950:d=0.35" in af, af)
        assertEquals(listOf("+faststart"), all("-movflags"))
        // The song rides in as tags, exactly as named.
        val meta = all("-metadata")
        assertTrue("title=Shut Up!" in meta)
        assertTrue("artist=overtonight" in meta)
        assertEquals("/tmp/out.mp4", cmd.last())
    }

    @Test
    fun `the window gives the words a lead-in, a tail, and a bound`() {
        val lines = listOf(
            MergedPosterLine(0, "a b", listOf(word("a", 1_000L, 1_400L), word("b", 1_400L, 1_800L))),
            MergedPosterLine(1, "c d", listOf(word("c", 5_000L, 5_300L), word("d", 5_300L, 5_900L))),
        )
        val w = PosterVideo.windowOf(lines)
        assertEquals(300L, w.startMs)
        assertEquals(7_100L, w.endMs)

        // With no words chosen, the video is the card over the song's opening.
        val blind = PosterVideo.windowOf(emptyList())
        assertEquals(0L, blind.startMs)
        assertEquals(PosterVideo.BLIND_CARD_MS, blind.endMs)

        // A selection far longer than the bound is trimmed, and an early song never goes negative.
        val long = PosterVideo.windowOf(
            listOf(MergedPosterLine(0, "x", listOf(word("x", 0L, PosterVideo.MAX_WINDOW_MS + 60_000L)))),
        )
        assertTrue(long.lengthMs <= PosterVideo.MAX_WINDOW_MS)
        assertEquals(0L, PosterVideo.windowOf(listOf(MergedPosterLine(0, "x", listOf(word("x", 100L, 200L))))).startMs)
    }

    @Test
    fun `frames cover the window at the frame rate`() {
        val w = PosterWindow(0L, 12_000L)
        assertEquals(288, PosterVideo.frameCount(w))
        assertEquals(0L, PosterVideo.frameTimeMs(w, 0))
        assertEquals(11_958L, PosterVideo.frameTimeMs(w, 287))
        assertEquals(PosterVideo.MAX_FRAMES, PosterVideo.frameCount(PosterWindow(0L, 600_000L)))
    }

    @Test
    fun `the timed reveal follows the song's clock, word by word`() {
        val w = PosterWindow(0L, 10_000L)
        // A word sung from 2 s to 2.4 s rises in dim from 1.65 s, arriving just before its turn.
        assertEquals(0f, PosterVideo.wordAppear(TimedAnim(w, 1_600L), 2_000L))
        assertEquals(0f, PosterVideo.wordAppear(TimedAnim(w, 1_650L), 2_000L))
        assertEquals(0.5f, PosterVideo.wordAppear(TimedAnim(w, 1_800L), 2_000L))
        assertEquals(1f, PosterVideo.wordAppear(TimedAnim(w, 1_950L), 2_000L))
        assertEquals(1f, PosterVideo.wordAppear(TimedAnim(w, 9_000L), 2_000L))
        // It fills across its own sung span: dark before, half at its middle, whole after.
        assertEquals(0f, PosterVideo.wordReveal(TimedAnim(w, 1_900L), 2_000L, 2_400L))
        assertEquals(0.5f, PosterVideo.wordReveal(TimedAnim(w, 2_200L), 2_000L, 2_400L))
        assertEquals(1f, PosterVideo.wordReveal(TimedAnim(w, 2_400L), 2_000L, 2_400L))
        assertEquals(1f, PosterVideo.wordReveal(TimedAnim(w, 9_000L), 2_000L, 2_400L))
        // An instant word starts dark at its millisecond and is whole the one after.
        assertEquals(0f, PosterVideo.wordReveal(TimedAnim(w, 3_000L), 3_000L, 3_000L))
        assertEquals(1f, PosterVideo.wordReveal(TimedAnim(w, 3_001L), 3_000L, 3_000L))
        // A mark is written as its word ends, and complete a little after.
        assertEquals(0f, PosterVideo.markInk(TimedAnim(w, 1_000L), 3_000L))
        assertEquals(1f, PosterVideo.markInk(TimedAnim(w, 3_300L), 3_000L))
    }

    @Test
    fun `ffmpeg turns frames and a slice of the song into a playable MP4`() {
        val found = Programs.findString("ffmpeg", "VALEN_FFMPEG_BIN")
        assumeTrue(found != null, "needs FFmpeg")
        val ffmpeg = found!!
        val ffprobe = Programs.findString("ffprobe", "VALEN_FFPROBE_BIN")
        val dir = java.nio.file.Files.createTempDirectory("valen-video-test").toFile()
        try {
            // Two seconds of video: a moving checker, one frame per 1/24 s.
            val window = PosterWindow(1_000L, 3_000L)
            val count = PosterVideo.frameCount(window)
            repeat(count) { i ->
                val img = BufferedImage(96, 120, BufferedImage.TYPE_INT_RGB)
                for (y in 0 until 120) {
                    for (x in 0 until 96) {
                        img.setRGB(x, y, if ((x + y + i * 8) % 32 < 16) 0xFF202030.toInt() else 0xFFE84C8B.toInt())
                    }
                }
                ImageIO.write(img, "png", File(dir, String.format(Locale.ROOT, "frame-%04d.png", i)))
            }
            // A 20 s tone, so the 1 s..3 s cut has song around it.
            val audio = File(dir, "song.m4a")
            val gen = ProcessBuilder(
                ffmpeg, "-y", "-loglevel", "error", "-f", "lavfi", "-i", "sine=f=440:d=20",
                "-c:a", "aac", audio.absolutePath,
            ).start()
            assertEquals(0, gen.waitFor())

            val out = File(dir, "poster.mp4")
            val ok = VideoEncoder.run(
                VideoEncoder.command(
                    ffmpeg = ffmpeg,
                    framePattern = File(dir, "frame-%04d.png").absolutePath,
                    fps = PosterVideo.FPS,
                    audio = audio.absolutePath,
                    window = window,
                    title = "Test Song",
                    artist = "Test Artist",
                    out = out.absolutePath,
                ),
                out,
            ) { }
            assertTrue(ok, "FFmpeg did not produce the video")
            assertTrue(out.length() > 4 * 1024, "the video is implausibly small: ${out.length()} bytes")

            if (ffprobe != null) {
                val probe = ProcessBuilder(
                    ffprobe, "-v", "error",
                    "-show_entries", "format=duration:format_tags=title,artist:stream=codec_type,codec_name",
                    "-of", "default=nw=1", out.absolutePath,
                ).start()
                val text = probe.inputStream.bufferedReader().readText()
                probe.errorStream.bufferedReader().readText()
                probe.waitFor()
                assertTrue("codec_name=h264" in text, text)
                assertTrue("codec_name=aac" in text, text)
                assertTrue("title=Test Song" in text, text)
                val duration = Regex("duration=([0-9.]+)").find(text)?.groupValues?.get(1)?.toDoubleOrNull()
                assertTrue(duration != null && duration in 1.8..2.3, "the video ran ${duration}s, wanted ~2s")
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}