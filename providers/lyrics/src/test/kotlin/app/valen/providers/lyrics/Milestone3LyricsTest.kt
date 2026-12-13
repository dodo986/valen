/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.lyrics

import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test

class Milestone3LyricsTest {
    private val http = OkHttpClient()

    @Test
    fun googleLyricsTranslatorParsesChunkedResponse() {
        val body = """
            [[["Line one translated\n@@@\nLine two translated","Line one\n@@@\nLine two",null,null,1]],null,"ja"]
        """.trimIndent()
        val parsed = GoogleLyricsTranslator(http).parseResponse(body, expectedCount = 2)
        assertNotNull(parsed)
        assertEquals(listOf("Line one translated", "Line two translated"), parsed)
    }
}
