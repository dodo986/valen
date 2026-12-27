/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.sync

import app.valen.core.ColorPreset
import app.valen.core.QrMatrix
import app.valen.core.SyncPairingCode
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.BasicStroke
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.util.EnumMap

/**
 * Proves that Valen's pure-Kotlin ISO QR encoder AND themed QR poster design (rounded modules,
 * deep-hue finder eyes across every ColorPreset, and centered Valen V medallion under ECC-H)
 * decode reliably through ZXing's real camera QR reader — including under blur/downscaling.
 */
class QrCodeScannabilityTest {

    private val reader = QRCodeReader()
    private val hints = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java).apply {
        put(DecodeHintType.POSSIBLE_FORMATS, listOf(BarcodeFormat.QR_CODE))
        put(DecodeHintType.TRY_HARDER, true)
        put(DecodeHintType.CHARACTER_SET, "UTF-8")
    }

    @Test
    fun `raw QR matrix decodes via ZXing across pairing payloads and ECC levels`() {
        val payloads = listOf(
            "valen:s1:abcdef1234567890:MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY:47821:192.168.1.42:Studio+PC",
            SyncPairingCode.encode(
                deviceId = SyncCrypto.newDeviceId(),
                secretBase64 = SyncCrypto.newSecretBase64(),
                port = 47821,
                hosts = listOf("192.168.1.42", "10.0.0.15"),
                deviceName = "Dodo's Arch Desktop",
            ),
            SyncPairingCode.encode(
                deviceId = SyncCrypto.newDeviceId(),
                secretBase64 = SyncCrypto.newSecretBase64(),
                port = 51234,
                hosts = listOf("192.168.50.101", "172.16.0.9", "10.10.10.2"),
                deviceName = "Müzik Bilgisayarı",
            ),
        )
        for (payload in payloads) {
            for (ecc in QrMatrix.EccLevel.entries) {
                val matrix = QrMatrix.encode(payload, ecc)
                val img = renderPlain(matrix, cellPx = 6)
                val decoded = decodeImage(img)
                assertEquals(payload, decoded, "Failed decode at ecc=$ecc for payload=$payload")
            }
        }
    }

    @Test
    fun `themed Valen QR with rounded modules, center medallion, and every ColorPreset decodes via ZXing`() {
        val payload = SyncPairingCode.encode(
            deviceId = SyncCrypto.newDeviceId(),
            secretBase64 = SyncCrypto.newSecretBase64(),
            port = 47821,
            hosts = listOf("192.168.1.42", "10.0.0.18"),
            deviceName = "Valen Desktop",
        )
        val matrix = QrMatrix.encode(payload, QrMatrix.EccLevel.H)

        for (preset in ColorPreset.entries) {
            val rgb = (preset.seedHex and 0xFFFFFFL).toInt()
            val accent = Color(rgb)
            val sharp = renderThemed(matrix, accent, edgePx = 420)
            val decodedSharp = decodeImage(sharp)
            assertEquals(payload, decodedSharp, "Sharp themed QR failed to decode for preset ${preset.label}")

            // Also simulate a lower-res mobile camera capture (downscaled to 220x220)
            val downscaled = BufferedImage(220, 220, BufferedImage.TYPE_INT_RGB)
            val g = downscaled.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.drawImage(sharp, 0, 0, 220, 220, null)
            g.dispose()
            val decodedLowRes = decodeImage(downscaled)
            assertEquals(payload, decodedLowRes, "Downscaled themed QR failed to decode for preset ${preset.label}")
        }
    }

    @Test
    fun `pairing code codec validates and rejects malformed inputs`() {
        val encoded = SyncPairingCode.encode(
            deviceId = "abcDEF123456_-90",
            secretBase64 = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY",
            port = 47821,
            hosts = listOf("192.168.1.42", "999.999.1.1", "10.0.0.5"),
            deviceName = "My Desktop",
        )
        val parsed = SyncPairingCode.decode(encoded)
        assertNotNull(parsed)
        assertEquals("abcDEF123456_-90", parsed!!.deviceId)
        assertEquals(47821, parsed.port)
        assertEquals(listOf("192.168.1.42", "10.0.0.5"), parsed.hosts)
        assertEquals("My Desktop", parsed.deviceName)

        assertTrue(SyncPairingCode.decode("https://open.spotify.com/track/123") == null)
        assertTrue(SyncPairingCode.decode("valen:s1:short:bad:99999:1.2.3.4:x") == null)
    }

    private fun renderPlain(matrix: QrMatrix, cellPx: Int): BufferedImage {
        val quiet = 4
        val side = (matrix.size + quiet * 2) * cellPx
        val img = BufferedImage(side, side, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.color = Color.WHITE
        g.fillRect(0, 0, side, side)
        g.color = Color.BLACK
        for (y in 0 until matrix.size) {
            for (x in 0 until matrix.size) {
                if (matrix[x, y]) {
                    g.fillRect((x + quiet) * cellPx, (y + quiet) * cellPx, cellPx, cellPx)
                }
            }
        }
        g.dispose()
        return img
    }

    /** Mirrors ValenQrCode.kt's exact geometry, warm paper, deepened eye ink, and center medallion. */
    private fun renderThemed(matrix: QrMatrix, accent: Color, edgePx: Int): BufferedImage {
        val img = BufferedImage(edgePx, edgePx, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)

        val paper = Color(0xF4, 0xEE, 0xE2)
        val deepInk = Color(
            ((0.055f + (accent.red / 255f) * 0.08f) * 255f).toInt().coerceIn(0, 255),
            ((0.048f + (accent.green / 255f) * 0.08f) * 255f).toInt().coerceIn(0, 255),
            ((0.068f + (accent.blue / 255f) * 0.08f) * 255f).toInt().coerceIn(0, 255),
        )
        val eyeInk = deepenEyeAwt(accent)

        g.color = paper
        g.fillRect(0, 0, edgePx, edgePx)

        val n = matrix.size
        val quiet = 4.0
        val cell = edgePx / (n + quiet * 2.0)
        val origin = quiet * cell

        val badgeModules = ((n * 0.17).toInt().coerceIn(5, 9)).let { if (it % 2 == n % 2) it else it + 1 }
        val badgeStart = (n - badgeModules) / 2
        val badgeEnd = badgeStart + badgeModules - 1
        fun inBadge(x: Int, y: Int): Boolean = x in badgeStart..badgeEnd && y in badgeStart..badgeEnd

        g.color = deepInk
        for (y in 0 until n) {
            for (x in 0 until n) {
                if (!matrix[x, y] || matrix.isFinder(x, y) || inBadge(x, y)) continue
                g.fill(
                    RoundRectangle2D.Double(
                        origin + x * cell,
                        origin + y * cell,
                        cell + 0.4,
                        cell + 0.4,
                        cell * 0.55,
                        cell * 0.55,
                    ),
                )
            }
        }

        fun drawFinder(fx: Int, fy: Int) {
            val ox = origin + fx * cell
            val oy = origin + fy * cell
            g.color = deepInk
            g.fill(RoundRectangle2D.Double(ox, oy, 7 * cell, 7 * cell, 2.8 * cell, 2.8 * cell))
            g.color = paper
            g.fill(RoundRectangle2D.Double(ox + cell, oy + cell, 5 * cell, 5 * cell, 1.8 * cell, 1.8 * cell))
            g.color = eyeInk
            g.fill(RoundRectangle2D.Double(ox + 2 * cell, oy + 2 * cell, 3 * cell, 3 * cell, 1.2 * cell, 1.2 * cell))
        }
        drawFinder(0, 0)
        drawFinder(n - 7, 0)
        drawFinder(0, n - 7)

        // Centered Valen medallion (paper halo + dark container + V strokes)
        val bx = origin + badgeStart * cell
        val by = origin + badgeStart * cell
        val bs = badgeModules * cell
        g.color = paper
        g.fill(RoundRectangle2D.Double(bx - cell * 0.45, by - cell * 0.45, bs + cell * 0.9, bs + cell * 0.9, bs * 0.34, bs * 0.34))
        g.color = eyeInk
        g.fill(RoundRectangle2D.Double(bx + cell * 0.2, by + cell * 0.2, bs - cell * 0.4, bs - cell * 0.4, bs * 0.28, bs * 0.28))
        g.color = accent
        g.stroke = BasicStroke((bs * 0.1f).toFloat(), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.drawLine((bx + bs * 0.3).toInt(), (by + bs * 0.3).toInt(), (bx + bs * 0.5).toInt(), (by + bs * 0.72).toInt())
        g.drawLine((bx + bs * 0.5).toInt(), (by + bs * 0.72).toInt(), (bx + bs * 0.72).toInt(), (by + bs * 0.28).toInt())

        g.dispose()
        return img
    }

    private fun deepenEyeAwt(accent: Color): Color {
        fun luma(c: Color): Double {
            fun lin(v: Int): Double {
                val s = v / 255.0
                return if (s <= 0.04045) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * lin(c.red) + 0.7152 * lin(c.green) + 0.0722 * lin(c.blue)
        }
        var scale = 0.55
        var c = Color((accent.red * scale).toInt(), (accent.green * scale).toInt(), (accent.blue * scale).toInt())
        while (luma(c) > 0.105 && scale > 0.08) {
            scale *= 0.82
            c = Color((accent.red * scale).toInt(), (accent.green * scale).toInt(), (accent.blue * scale).toInt())
        }
        return c
    }

    private fun decodeImage(image: BufferedImage): String {
        val w = image.width
        val h = image.height
        val pixels = IntArray(w * h)
        image.getRGB(0, 0, w, h, pixels, 0, w)
        val lum = ByteArray(w * h)
        for (i in pixels.indices) {
            val rgb = pixels[i]
            val r = (rgb ushr 16) and 0xFF
            val g = (rgb ushr 8) and 0xFF
            val b = rgb and 0xFF
            lum[i] = ((306 * r + 601 * g + 117 * b) ushr 10).toByte()
        }
        val source = object : LuminanceSource(w, h) {
            override fun getRow(y: Int, row: ByteArray?): ByteArray {
                val out = if (row == null || row.size < w) ByteArray(w) else row
                System.arraycopy(lum, y * w, out, 0, w)
                return out
            }
            override fun getMatrix(): ByteArray = lum
        }
        return try {
            reader.decode(BinaryBitmap(HybridBinarizer(source)), hints).text
        } finally {
            reader.reset()
        }
    }
}
