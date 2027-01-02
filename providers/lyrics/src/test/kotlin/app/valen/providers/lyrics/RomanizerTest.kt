/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.lyrics

import app.valen.core.LyricsQuery
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

class RomanizerTest {

    private val http = OkHttpClient()

    @Test
    fun `HybridLyricsRomanizer handles Latin, offline scripts, CJK network batching, caching, and fallback`() = runBlocking {
        val requests = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/translate_a/single") { ex ->
            requests.incrementAndGet()
            val query = ex.requestURI.rawQuery.orEmpty()
            assertTrue("dt=rm" in query, "expected dt=rm in query: $query")
            val body = """
                [[[null,null,null,"Yoru ni kakeru\n@@@\nNǐ hǎo shìjiè"]],null,"ja"]
            """.trimIndent().toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()

        try {
            val endpoint = "http://127.0.0.1:${server.address.port}/translate_a/single"
            val romanizer = HybridLyricsRomanizer(http, endpoint)

            // Pure Latin + offline Hangul/Kana/Cyrillic/Greek need zero network calls
            val offlineOnly = romanizer.romanize(
                listOf("Hello world", "안녕하세요", "ありがとう", "Привет", "Καλημέρα"),
                cacheKey = "offline-song",
            )
            assertEquals(0, requests.get())
            assertNull(offlineOnly[0])
            assertNotNull(offlineOnly[1])
            assertEquals("arigatou", offlineOnly[2])
            assertEquals("Privet", offlineOnly[3])
            assertNotNull(offlineOnly[4])

            // Mixed batch with CJK Kanji & Hanzi triggers 1 network request and caches result
            val mixed = listOf("English line", "ありがとう", "夜に駆ける", "你好世界")
            val res = romanizer.romanize(mixed, cacheKey = "mixed-song")
            assertEquals(1, requests.get())
            assertNull(res[0])
            assertEquals("arigatou", res[1])
            assertEquals("Yoru ni kakeru", res[2])
            assertEquals("Nǐ hǎo shìjiè", res[3])

            // Cached call makes zero extra requests
            val cached = romanizer.romanize(mixed, cacheKey = "mixed-song")
            assertEquals(res, cached)
            assertEquals(1, requests.get())
        } finally {
            server.stop(0)
        }

        // Network failure falls back gracefully to offline romanizer
        val offlineFallback = HybridLyricsRomanizer(http, "http://127.0.0.1:1/translate_a/single")
        val fallbackRes = offlineFallback.romanize(listOf("夜に駆ける", "Hello"))
        assertNotNull(fallbackRes[0])
        assertTrue(fallbackRes[0]!!.contains("ni")) // kana portion still romanized offline
        assertNull(fallbackRes[1])
    }

    @Test
    fun `LyprioLyrics preserves romanized lines from MLX JSON and TTML x-roman`() = runBlocking {
        val key = Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v2/lyrics/search") { ex ->
            val mlxPayload = """
                {
                  "version": 2,
                  "lines": [
                    {"startMs": 1000, "endMs": 4000, "text": "夜に駆ける", "romanized": "Yoru ni kakeru"},
                    {"startMs": 4000, "endMs": 8000, "text": "騒がしい日々に", "romanized": "Sawagashii hibi ni"}
                  ]
                }
            """.trimIndent().replace("\"", "\\\"").replace("\n", "")
            val reply = """
                {
                  "complete": true,
                  "results": [
                    {"subprovider": "APPLE_MUSIC", "format": "mlx", "syncType": "line", "lyrics": "$mlxPayload"}
                  ]
                }
            """.trimIndent().toByteArray()
            ex.responseHeaders.add("X-Lyprio-Protocol", "2")
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, reply.size.toLong())
            ex.responseBody.use { it.write(reply) }
        }
        server.start()

        try {
            val endpoint = LyprioEndpoint.of("http://127.0.0.1:${server.address.port}", key, loopbackHttp = true)!!
            val source = LyprioLyrics(http, endpoint)
            val lyrics = source.find(LyricsQuery(title = "Into The Night", artist = "YOASOBI"))
            assertNotNull(lyrics)
            assertEquals(2, lyrics!!.lines.size)
            assertEquals("Yoru ni kakeru", lyrics.lines[0].romanized)
            assertEquals("Sawagashii hibi ni", lyrics.lines[1].romanized)
        } finally {
            server.stop(0)
        }
    }
}
