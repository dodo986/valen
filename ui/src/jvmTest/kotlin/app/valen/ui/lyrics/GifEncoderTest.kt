/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.lyrics

import app.valen.core.LyricLine
import app.valen.core.LyricWord
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GifEncoderTest {

    @Test
    fun `mergeLyricWords joins syllables without space into whole words and preserves marks`() {
        val line = LyricLine(
            startMs = 0L,
            endMs = 2000L,
            text = "I'm not being subtle, really",
            words = listOf(
                LyricWord("I'm", 0L, 200L, space = true),
                LyricWord("not", 200L, 450L, space = true),
                LyricWord("be", 450L, 650L, space = false),
                LyricWord("ing", 650L, 900L, space = true),
                LyricWord("sub", 900L, 1150L, space = false),
                LyricWord("tle,", 1150L, 1450L, space = true),
                LyricWord("re", 1450L, 1600L, space = false),
                LyricWord("al", 1600L, 1780L, space = false),
                LyricWord("ly", 1780L, 2000L, space = true),
            ),
        )
        val marks = listOf<Mark?>(
            null,
            null,
            null,
            Mark(Scribble.Swipe, seed = 7, startMs = 700L, durationMs = 400),
            Mark(Scribble.Crown, seed = 11, startMs = 950L, durationMs = 500),
            null,
            null,
            null,
            null,
        )

        val merged = mergeLyricWords(
            lineIdx = 2,
            line = line,
            lineMarks = marks,
            overrides = emptyMap(),
            showMarks = true,
        )

        assertEquals("I'm not being subtle, really", merged.fullText)
        assertEquals(5, merged.words.size)
        assertEquals("being", merged.words[2].text)
        assertEquals(450L, merged.words[2].startMs)
        assertEquals(900L, merged.words[2].endMs)
        assertEquals(Scribble.Swipe, merged.words[2].scribble)
        assertEquals("subtle,", merged.words[3].text)
        assertEquals(Scribble.Crown, merged.words[3].scribble)
        assertEquals("really", merged.words[4].text)
        assertEquals("being", merged.fullText.substring(merged.words[2].charStart, merged.words[2].charEnd))
    }

    @Test
    fun `GifEncoder produces valid looping GIF89a bytes`() {
        val frames = List(4) { f ->
            val px = IntArray(64 * 64) { idx ->
                val x = idx % 64
                if (x < (f + 1) * 14) 0xFFFF6B5B.toInt() else 0xFF141418.toInt()
            }
            GifEncoder.ScaledFrame(64, 64, px)
        }
        val bytes = GifEncoder.encode(frames, intArrayOf(8, 8, 8, 110))
        val header = String(bytes, 0, 6, Charsets.US_ASCII)
        assertEquals("GIF89a", header)
        val bodyStr = String(bytes, Charsets.ISO_8859_1)
        assertTrue("NETSCAPE2.0" in bodyStr, "GIF should contain Netscape 2.0 infinite loop block")
        assertEquals(0x3B.toByte(), bytes.last(), "GIF should end with 0x3B trailer")
        assertTrue(bytes.size > 800, "GIF output should be non-trivial")
    }

    @Test
    fun `sanitizePosterFileName produces clean lowercase slug`() {
        assertEquals("overtonight-shut-up", sanitizePosterFileName("SHUT UP!", "overtonight"))
        assertEquals("valen-lyric-poster", sanitizePosterFileName("   ", "   "))
    }
}
