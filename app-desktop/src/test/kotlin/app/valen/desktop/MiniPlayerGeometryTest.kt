/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.desktop

import app.valen.core.ColorPreset
import app.valen.core.PipBackdrop
import app.valen.core.PipConfig
import app.valen.core.PipStyle
import app.valen.desktop.MiniPlayerGeometry.ResizeEdge
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.Rectangle
import java.nio.file.Path

class MiniPlayerGeometryTest {
    @Test
    fun `hitTestResizeEdge detects all corners, edges, and center`() {
        val w = 320
        val h = 320
        assertEquals(ResizeEdge.NW, MiniPlayerGeometry.hitTestResizeEdge(2, 2, w, h))
        assertEquals(ResizeEdge.NE, MiniPlayerGeometry.hitTestResizeEdge(w - 2, 2, w, h))
        assertEquals(ResizeEdge.SW, MiniPlayerGeometry.hitTestResizeEdge(2, h - 2, w, h))
        assertEquals(ResizeEdge.SE, MiniPlayerGeometry.hitTestResizeEdge(w - 2, h - 2, w, h))
        assertEquals(ResizeEdge.N, MiniPlayerGeometry.hitTestResizeEdge(w / 2, 2, w, h))
        assertEquals(ResizeEdge.S, MiniPlayerGeometry.hitTestResizeEdge(w / 2, h - 2, w, h))
        assertEquals(ResizeEdge.W, MiniPlayerGeometry.hitTestResizeEdge(2, h / 2, w, h))
        assertEquals(ResizeEdge.E, MiniPlayerGeometry.hitTestResizeEdge(w - 2, h / 2, w, h))
        assertEquals(ResizeEdge.NONE, MiniPlayerGeometry.hitTestResizeEdge(w / 2, h / 2, w, h))
    }

    @Test
    fun `computeResizedBounds clamps dimensions and keeps opposite edge anchored`() {
        val start = Rectangle(500, 400, 320, 320)

        // SE grows right and down without moving origin
        assertEquals(
            Rectangle(500, 400, 380, 350),
            MiniPlayerGeometry.computeResizedBounds(start, ResizeEdge.SE, 60, 30),
        )

        // NW shrinks past min size: origin shifts only by the clamped delta, keeping bottom-right at (820, 720)
        val clampedNw = MiniPlayerGeometry.computeResizedBounds(start, ResizeEdge.NW, 500, 500)
        assertEquals(MiniPlayerGeometry.MIN_WIDTH, clampedNw.width)
        assertEquals(MiniPlayerGeometry.MIN_HEIGHT, clampedNw.height)
        assertEquals(start.x + start.width, clampedNw.x + clampedNw.width)
        assertEquals(start.y + start.height, clampedNw.y + clampedNw.height)

        // E grows past max size: clamped to MAX_WIDTH
        val clampedE = MiniPlayerGeometry.computeResizedBounds(start, ResizeEdge.E, 1000, 0)
        assertEquals(MiniPlayerGeometry.MAX_WIDTH, clampedE.width)
        assertEquals(start.x, clampedE.x)
    }

    @Test
    fun `defaultBounds places window at bottom-right inset by screen margin`() {
        val usable = Rectangle(0, 0, 1920, 1040)
        val bounds = MiniPlayerGeometry.defaultBounds(usable)
        assertEquals(MiniPlayerGeometry.DEFAULT_WIDTH, bounds.width)
        assertEquals(MiniPlayerGeometry.DEFAULT_HEIGHT, bounds.height)
        assertEquals(1920 - MiniPlayerGeometry.DEFAULT_WIDTH - MiniPlayerGeometry.SCREEN_MARGIN, bounds.x)
        assertEquals(1040 - MiniPlayerGeometry.DEFAULT_HEIGHT - MiniPlayerGeometry.SCREEN_MARGIN, bounds.y)
    }

    @Test
    fun `clampToScreens pulls off-screen bounds back onto primary display`() {
        val primary = Rectangle(0, 0, 1920, 1080)
        val offscreen = Rectangle(3000, 2000, 320, 320)
        val clamped = MiniPlayerGeometry.clampToScreens(offscreen, listOf(primary))
        assertEquals(1920 - 320, clamped.x)
        assertEquals(1080 - 320, clamped.y)
    }

    @Test
    fun `saveState and loadBounds + loadConfig round-trip cleanly`(@TempDir tempDir: Path) {
        val file = tempDir.resolve("mini-player.json").toFile()
        assertNull(MiniPlayerGeometry.loadBounds(file))
        assertEquals(PipConfig(), MiniPlayerGeometry.loadConfig(file))

        val saved = Rectangle(120, 240, 460, 136)
        val cfg = PipConfig(
            style = PipStyle.STREAM_HUD,
            backdrop = PipBackdrop.CHROMA_GREEN,
            lyricsMode = true,
            showIdleLyrics = true,
            showVisualizer = false,
            showTag = true,
            showTime = true,
            alwaysOnTop = false,
            cleanObsMode = true,
            accentOverride = ColorPreset.CYAN,
        )
        MiniPlayerGeometry.saveState(file, saved, cfg)
        assertEquals(saved, MiniPlayerGeometry.loadBounds(file))
        assertEquals(cfg, MiniPlayerGeometry.loadConfig(file))

        // Legacy file without boundsVersion falls back to first-launch default size while keeping config
        file.writeText("""{"width":640,"height":640,"x":0,"y":0,"config":${app.valen.core.PipProtocol.encodeConfig(cfg)}}""")
        assertNull(MiniPlayerGeometry.loadBounds(file))
        assertEquals(cfg, MiniPlayerGeometry.loadConfig(file))
    }

    @Test
    fun `RealTimeBeatAnalyzer detects silence vs bass kick onset`() {
        val analyzer = RealTimeBeatAnalyzer()
        val silent = ByteArray(DesktopAudioBeatTap.FFT_SIZE * 2)
        val quietFrame = analyzer.processPcmS16Le(silent, 1_000_000_000L)
        assertEquals(true, quietFrame.live)
        assertEquals(0f, quietFrame.rms)
        assertEquals(0, quietFrame.beatCount)

        // Feed a 125 Hz bass kick burst (bin 2 @ 16kHz / 256 FFT)
        val kickPcm = ByteArray(DesktopAudioBeatTap.FFT_SIZE * 2)
        for (i in 0 until DesktopAudioBeatTap.FFT_SIZE) {
            val sample = (kotlin.math.sin(2.0 * Math.PI * 125.0 * i / DesktopAudioBeatTap.SAMPLE_RATE) * 26000.0).toInt().toShort()
            kickPcm[i * 2] = (sample.toInt() and 0xFF).toByte()
            kickPcm[i * 2 + 1] = ((sample.toInt() ushr 8) and 0xFF).toByte()
        }
        val kickFrame = analyzer.processPcmS16Le(kickPcm, 1_500_000_000L)
        assertEquals(true, kickFrame.live)
        assertEquals(true, kickFrame.bass > 0.5f, "Bass band should spike on 125 Hz kick")
        assertEquals(1, kickFrame.beatCount, "Beat detector should fire on kick onset")
    }
}
