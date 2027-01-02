/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.desktop

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream

class ValenPulseProxyTest {

    @Test
    fun `rewrites Chromium proplist entries to Valen and injects missing icon and music role`() {
        val packet = buildCommandPacket(
            cmd = 9, // PA_COMMAND_SET_CLIENT_NAME
            props = listOf(
                "application.name" to "Chromium",
                "application.icon_name" to "chromium-browser",
                "application.process.id" to "12345",
            ),
        )
        val rewritten = ValenPulseProxy.rewritePayload(packet)
        val asText = String(rewritten, Charsets.ISO_8859_1)

        assertTrue("application.name\u0000" in asText)
        assertTrue("Valen\u0000" in asText)
        assertTrue("valen\u0000" in asText)
        assertTrue("app.valen\u0000" in asText)
        assertTrue("music\u0000" in asText)
        assertTrue("12345\u0000" in asText)
        assertTrue("Chromium\u0000" !in asText)
        assertTrue("chromium-browser\u0000" !in asText)
    }

    @Test
    fun `leaves non-proplist PulseAudio commands untouched`() {
        val authPacket = buildCommandPacket(cmd = 8, props = emptyList()) // PA_COMMAND_AUTH
        val out = ValenPulseProxy.rewritePayload(authPacket)
        assertSame(authPacket, out)
        assertArrayEquals(authPacket, out)
    }

    private fun buildCommandPacket(cmd: Int, props: List<Pair<String, String>>): ByteArray {
        val out = ByteArrayOutputStream()
        fun u32(v: Int) {
            out.write((v ushr 24) and 0xFF)
            out.write((v ushr 16) and 0xFF)
            out.write((v ushr 8) and 0xFF)
            out.write(v and 0xFF)
        }
        out.write('L'.code); u32(cmd)
        out.write('L'.code); u32(1) // tag
        if (props.isNotEmpty()) {
            out.write('P'.code)
            for ((k, v) in props) {
                val kb = k.toByteArray(Charsets.UTF_8)
                val vb = (v + "\u0000").toByteArray(Charsets.UTF_8)
                out.write('t'.code); out.write(kb); out.write(0)
                out.write('L'.code); u32(vb.size)
                out.write('x'.code); u32(vb.size); out.write(vb)
            }
            out.write('N'.code)
        }
        return out.toByteArray()
    }
}
