/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.lyrics

import app.valen.core.LyricsQuery
import app.valen.core.LyricsTiming
import app.valen.core.LyricsUnavailable
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/** Local HTTP server standing in for lrc.red; all lyrics and tracks are invented. */
class LrcRedLyricsTest {
    private class Hit(val path: String, val headers: Map<String, String>)
    private class Reply(val code: Int, val body: String, val headers: Map<String, String> = emptyMap())

    private val hits = CopyOnWriteArrayList<Hit>()
    private var server: HttpServer? = null
    private var now = 1_700_000_000_000L

    private fun serve(answer: (Hit) -> Reply): String {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/") { ex ->
            val hit = Hit(
                ex.requestURI.toString(),
                ex.requestHeaders.entries.associate { it.key.lowercase() to it.value.first() },
            )
            hits += hit
            val reply = answer(hit)
            reply.headers.forEach { (k, v) -> ex.responseHeaders.add(k, v) }
            val bytes = reply.body.toByteArray()
            ex.sendResponseHeaders(reply.code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) ex.responseBody.use { it.write(bytes) }
            ex.close()
        }
        s.start()
        server = s
        return "http://127.0.0.1:${s.address.port}/"
    }

    @AfterEach
    fun stop() {
        server?.stop(0)
    }

    private fun source(base: String) = LrcRedLyrics(
        http = OkHttpClient(),
        base = base.toHttpUrl(),
        clock = { now },
    )

    private val query = LyricsQuery("Paper Moons", "The Walls", album = "Glass", durationMs = 181_000)

    private val ttmlSample = """
        <tt xmlns="http://www.w3.org/ns/ttml" xmlns:lrc="http://lrc.red/lyric-ttml-internal" xmlns:ttm="http://www.w3.org/ns/ttml#metadata" lrc:timing="Word">
          <head><metadata><ttm:agent type="person" xml:id="v1"/></metadata></head>
          <body dur="3:01.000">
            <div>
              <p begin="1.000" end="2.500" ttm:agent="v1"><span begin="1.000" end="1.400">chalk</span> <span begin="1.400" end="2.100">li</span><span begin="2.100" end="2.500">nes</span><span ttm:role="x-bg" begin="1.800" end="2.400">(ooh)</span></p>
            </div>
          </body>
        </tt>
    """.trimIndent()

    @Test
    fun `search goes straight to TTML in two requests with User-Agent and credit URL`() = runBlocking {
        val base = serve { hit ->
            when {
                hit.path.startsWith("/search.json") -> Reply(
                    200,
                    """{"hits":[{"isrc":"XXVALEN00001","title":"Paper Moons","artist":"The Walls","album":"Glass","duration":181.2}]}""",
                )
                hit.path == "/s/XXVALEN00001.ttml" -> Reply(200, ttmlSample)
                else -> Reply(404, "")
            }
        }
        val lyrics = source(base).find(query)!!
        assertEquals(2, hits.size)
        assertTrue(hits[0].path.startsWith("/search.json?q="))
        assertEquals("/s/XXVALEN00001.ttml", hits[1].path)
        assertEquals(LRC_RED_USER_AGENT, hits[0].headers["user-agent"])
        assertEquals(LRC_RED_USER_AGENT, hits[1].headers["user-agent"])
        assertEquals("lrc.red", lyrics.source)
        assertEquals("https://lrc.red/s/XXVALEN00001", lyrics.sourceUrl)
        assertEquals(LyricsTiming.Words, lyrics.timing)
        assertEquals(listOf("chalk", "li", "nes"), lyrics.lines[0].words.map { it.text })
        assertEquals("ooh", lyrics.lines[0].backingText)
        assertEquals("v1", lyrics.lines[0].voice)
    }

    @Test
    fun `rejects wrong artist, version mismatch, and duration mismatch`() = runBlocking {
        val base = serve { hit ->
            when {
                hit.path.startsWith("/search.json") -> Reply(
                    200,
                    """{"hits":[
                        {"isrc":"XXVALEN00002","title":"Paper Moons","artist":"Someone Else","duration":181.0},
                        {"isrc":"XXVALEN00003","title":"Paper Moons (Acoustic)","artist":"The Walls","duration":181.0},
                        {"isrc":"XXVALEN00004","title":"Paper Moons","artist":"The Walls","duration":240.0}
                    ]}""",
                )
                else -> Reply(404, "")
            }
        }
        assertNull(source(base).find(query))
    }

    @Test
    fun `prefers curated hit over byModel hit`() = runBlocking {
        val base = serve { hit ->
            when {
                hit.path.startsWith("/search.json") -> Reply(
                    200,
                    """{"hits":[
                        {"isrc":"XXMODEL00001","title":"Paper Moons","artist":"The Walls","duration":181.0,"byModel":true},
                        {"isrc":"XXCURATED001","title":"Paper Moons","artist":"The Walls","duration":181.0,"byModel":false}
                    ]}""",
                )
                hit.path == "/s/XXCURATED001.ttml" -> Reply(200, ttmlSample)
                else -> Reply(404, "")
            }
        }
        val lyrics = source(base).find(query)!!
        assertEquals("https://lrc.red/s/XXCURATED001", lyrics.sourceUrl)
        assertEquals("/s/XXCURATED001.ttml", hits[1].path)
    }

    @Test
    fun `falls back to LRC when TTML is 404`() = runBlocking {
        val base = serve { hit ->
            when {
                hit.path.startsWith("/search.json") -> Reply(
                    200,
                    """{"hits":[{"isrc":"XXVALEN00005","title":"Paper Moons","artist":"The Walls","duration":181.0}]}""",
                )
                hit.path == "/s/XXVALEN00005.ttml" -> Reply(404, "")
                hit.path == "/s/XXVALEN00005.lrc" -> Reply(200, "[00:01.00]chalk lines")
                else -> Reply(404, "")
            }
        }
        val lyrics = source(base).find(query)!!
        assertEquals(LyricsTiming.Lines, lyrics.timing)
        assertEquals("https://lrc.red/s/XXVALEN00005", lyrics.sourceUrl)
        assertEquals(listOf("chalk lines"), lyrics.lines.map { it.text })
    }

    @Test
    fun `retries with title only when title plus artist has no matching hit`() = runBlocking {
        val base = serve { hit ->
            when {
                hit.path == "/search.json?q=Paper%20Moons%20The%20Walls" -> Reply(200, """{"hits":[]}""")
                hit.path == "/search.json?q=Paper%20Moons" -> Reply(
                    200,
                    """{"hits":[{"isrc":"XXVALEN00006","title":"Paper Moons","artist":"The Walls","duration":181.0}]}""",
                )
                hit.path == "/s/XXVALEN00006.ttml" -> Reply(200, ttmlSample)
                else -> Reply(404, "")
            }
        }
        val lyrics = source(base).find(query)!!
        assertEquals("https://lrc.red/s/XXVALEN00006", lyrics.sourceUrl)
        assertEquals(3, hits.size)
    }

    @Test
    fun `honors 429 Retry-After backoff and reports 503 as unavailable`() {
        val base = serve { Reply(429, "", mapOf("Retry-After" to "30")) }
        val s = source(base)
        assertThrows<LyricsUnavailable> { runBlocking { s.find(query) } }
        assertEquals(1, hits.size)
        // Within backoff window, no network call is made.
        assertThrows<LyricsUnavailable> { runBlocking { s.find(query) } }
        assertEquals(1, hits.size)

        now += 31_000L
        server?.stop(0)
        val base503 = serve { Reply(503, "busy") }
        assertThrows<LyricsUnavailable> { runBlocking { source(base503).find(query) } }
    }
}
