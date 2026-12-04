/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.desktop

import app.valen.core.PlayerSnapshot
import app.valen.core.ProviderId
import app.valen.core.Track
import com.sun.jna.Native
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import java.awt.GraphicsEnvironment
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import javax.imageio.ImageIO
import javax.swing.JFrame

/**
 * Windows' media controls: what the session shows for a player state (everywhere), and a real
 * session on a real window (Windows only — the release job's Windows tests are where it runs),
 * which is what proves the vtable slots: a wrong slot is a failed HRESULT or a crash, not a quiet
 * wrong answer.
 */
class WindowsMediaControlsTest {

    private val song = Track(ProviderId.SOUNDCLOUD, "1", "Invented Song", "Nobody In Particular", album = "Test Pressing")
    private val other = song.copy(id = "2", title = "Another One")

    @Test
    fun `nothing playing and nothing queued is no session`() {
        val state = SmtcState.of(null, emptyList(), -1)
        assertFalse(state.enabled)
        assertFalse(state.canNext)
        assertFalse(state.canPrevious)
    }

    @Test
    fun `a playing song shows as playing, with next only when the queue has more`() {
        val playing = PlayerSnapshot(track = song, isPlaying = true)
        val last = SmtcState.of(playing, listOf(other, song), 1)
        assertEquals(SmtcState(enabled = true, playing = true, canNext = false, canPrevious = true), last)
        val first = SmtcState.of(playing, listOf(song, other), 0)
        assertTrue(first.canNext)
    }

    @Test
    fun `a paused song is paused, and a song that cannot be skipped offers no next`() {
        val paused = SmtcState.of(PlayerSnapshot(track = song, isPlaying = false, canSkip = false), listOf(song, other), 0)
        assertTrue(paused.enabled)
        assertFalse(paused.playing)
        assertFalse(paused.canNext)
    }

    @Test
    fun `a cover is read from a file path, a file uri, and nothing else odd`() {
        val png = Files.createTempFile("valen-cover", ".png")
        val empty = Files.createTempFile("valen-cover-empty", ".png")
        val dir = Files.createTempDirectory("valen-cover-dir")
        try {
            Files.write(png, pngBytes())
            assertNotNull(WindowsMediaControls.fetchCover(png.toString()))
            assertNotNull(WindowsMediaControls.fetchCover(png.toUri().toString()))
            assertEquals(null, WindowsMediaControls.fetchCover(empty.toString()))
            assertEquals(null, WindowsMediaControls.fetchCover(empty.toUri().toString()))
            assertEquals(null, WindowsMediaControls.fetchCover(dir.toString()))
            assertEquals(null, WindowsMediaControls.fetchCover(dir.toUri().toString()))
            assertEquals(null, WindowsMediaControls.fetchCover(png.resolveSibling("missing-valen-cover.png").toString()))
            assertEquals(null, WindowsMediaControls.fetchCover("not a cover"))
        } finally {
            Files.deleteIfExists(png)
            Files.deleteIfExists(empty)
            Files.deleteIfExists(dir)
        }
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    fun `a session opens on a window and takes the state, the song and its cover`() {
        assumeFalse(GraphicsEnvironment.isHeadless(), "no desktop")
        val frame = JFrame("Valen SMTC test")
        frame.addNotify() // a native window without showing one
        try {
            val session = SmtcSession.open(Native.getWindowPointer(frame)) {}.getOrThrow()
            try {
                runBlocking {
                    assertTrue(session.show(SmtcState(enabled = true, playing = true, canNext = true, canPrevious = true)))
                    assertTrue(session.describe(song.title, song.artist, song.album))
                    assertTrue(session.cover(pngBytes()))
                    assertTrue(session.show(SmtcState(enabled = true, playing = false, canNext = false, canPrevious = true)))
                    assertTrue(session.show(SmtcState(enabled = false, playing = false, canNext = false, canPrevious = false)))
                }
            } finally {
                session.close()
            }
        } finally {
            frame.dispose()
        }
    }

    private fun pngBytes(): ByteArray {
        val image = BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB)
        for (x in 0 until 16) for (y in 0 until 16) image.setRGB(x, y, (x * 16 shl 16) or (y * 16 shl 8) or 0x80)
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }
}
