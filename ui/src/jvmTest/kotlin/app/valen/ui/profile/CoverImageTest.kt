/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.profile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.File
import javax.imageio.ImageIO

class CoverImageTest {

    @Test
    fun `encodes transparent PNG and oversized image as bounded JPEG`(@TempDir dir: File) {
        val img = BufferedImage(1600, 1200, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        try {
            g.color = Color(255, 80, 120, 180)
            g.fillRect(100, 100, 1400, 1000)
        } finally {
            g.dispose()
        }
        val png = File(dir, "cover.png")
        ImageIO.write(img, "png", png)

        val jpeg = encodeCoverJpeg(png.toURI().toString(), maxBytes = 80_000, maxSide = 800)
        assertNotNull(jpeg)
        jpeg!!
        assertTrue(jpeg.size <= 80_000, "Expected <= 80000 bytes, got ${jpeg.size}")
        assertEquals(0xFF.toByte(), jpeg[0])
        assertEquals(0xD8.toByte(), jpeg[1])

        val decoded = ImageIO.read(ByteArrayInputStream(jpeg))
        assertNotNull(decoded)
        assertTrue(maxOf(decoded.width, decoded.height) <= 800)
    }

    @Test
    fun `missing file returns null`(@TempDir dir: File) {
        val missing = File(dir, "missing.png").toURI().toString()
        assertNull(encodeCoverJpeg(missing))
    }
}
