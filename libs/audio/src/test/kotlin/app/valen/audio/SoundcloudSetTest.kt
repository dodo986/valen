/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A SoundCloud set read against a fake site: it inlines only its first rows and sends the rest as
 * bare ids, so the set is only whole once those ids are fetched — and a set with no cover of its
 * own shows its first song's. All words and ids invented.
 */
class SoundcloudSetTest {

    private val clientId = "QhVEWrrJKvW4uSU5u5EoI0FTXYUGzy5k"
    private val home = """<script>window.__sc_hydration = [{"hydratable":"apiClient","data":{"id":"$clientId","isExpiring":true}}];</script>"""
    private val requests = CopyOnWriteArrayList<Request>()

    private fun audio(answer: (Request) -> String) = SoundcloudAudio(
        http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val body = if (request.url.host == "soundcloud.com") home else answer(request)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(body.toResponseBody()).build()
        }.build(),
    )

    private fun track(id: String, title: String, artwork: String? = null, user: String = "x") =
        """{"kind":"track","id":$id,"title":"$title","duration":1000,
           "permalink_url":"https://soundcloud.com/$user/$id",
           "artwork_url":${artwork?.let { "\"$it\"" } ?: "null"},"user":{"username":"$user"}}"""

    /** The bare row SoundCloud sends for every song after a set's first few. */
    private fun stub(id: String) =
        """{"kind":"track","id":$id,"monetization_model":"NOT_APPLICABLE","policy":"ALLOW"}"""

    private fun set(rows: String, trackCount: Int, artwork: String? = null) = """
        {"kind":"playlist","id":7,"title":"unreleased","track_count":$trackCount,
         "artwork_url":${artwork?.let { "\"$it\"" } ?: "null"},
         "permalink_url":"https://soundcloud.com/x/sets/unreleased",
         "user":{"username":"x"},"tracks":[$rows]}
    """.trimIndent()

    @Test
    fun `a set's bare rows are fetched whole and keep the set's order`() = runBlocking {
        val audio = audio { request ->
            when (request.url.encodedPath) {
                "/resolve" -> set(
                    rows = listOf(track("1", "first"), stub("2"), track("3", "third"), stub("4")).joinToString(","),
                    trackCount = 4,
                )

                // The batch answers in its own order, not the set's.
                "/tracks" -> "[${track("4", "fourth", "https://i1.sndcdn.com/artworks-4-large.jpg")}," +
                    "${track("2", "second", "https://i1.sndcdn.com/artworks-2-large.jpg")}]"

                else -> "{}"
            }
        }

        val read = audio.playlist("https://soundcloud.com/x/sets/unreleased")

        assertEquals(listOf("first", "second", "third", "fourth"), read.tracks.map { it.title })
        assertEquals(4, read.trackCount)
        assertFalse(read.truncated)
        // The set has no cover of its own: the first song's stands in, in a size a page can use.
        assertEquals("https://i1.sndcdn.com/artworks-2-t500x500.jpg", read.artworkUrl)

        val batch = requests.single { it.url.encodedPath == "/tracks" }
        assertEquals("2,4", batch.url.queryParameter("ids"))
        assertNull(batch.header("Authorization"), "a public set is read without a session")
        assertEquals(clientId, batch.url.queryParameter("client_id"))
    }

    @Test
    fun `a row SoundCloud will not answer is left out and the set says it is short`() = runBlocking {
        val audio = audio { request ->
            when (request.url.encodedPath) {
                "/resolve" -> set(
                    rows = listOf(track("1", "first"), stub("2"), stub("3")).joinToString(","),
                    trackCount = 3,
                )

                // Row 3 is gone: the set is read short rather than invented.
                "/tracks" -> "[${track("2", "second")}]"

                else -> "{}"
            }
        }

        val read = audio.playlist("https://soundcloud.com/x/sets/unreleased")

        assertEquals(listOf("first", "second"), read.tracks.map { it.title })
        assertTrue(read.truncated)
        assertEquals(3, read.trackCount)
    }

    @Test
    fun `a set found by name shows its first song's cover when it has none`() = runBlocking {
        val listing = """
            {"collection":[
              {"kind":"playlist","id":11,"title":"no art","track_count":2,
               "permalink_url":"https://soundcloud.com/x/sets/no-art","artwork_url":null,
               "tracks":[${stub("21")},${stub("22")}]},
              {"kind":"playlist","id":12,"title":"own art","track_count":1,
               "permalink_url":"https://soundcloud.com/x/sets/own-art",
               "artwork_url":"https://i1.sndcdn.com/artworks-own-large.jpg",
               "tracks":[${stub("31")}]}
            ]}
        """.trimIndent()
        val audio = audio { request ->
            when (request.url.encodedPath) {
                "/search/playlists" -> listing
                "/tracks" -> "[${track("21", "first", "https://i1.sndcdn.com/artworks-21-large.jpg")}]"
                else -> "{}"
            }
        }

        val found = audio.searchPlaylists("no art", 5)

        assertEquals(
            listOf("https://i1.sndcdn.com/artworks-21-t500x500.jpg", "https://i1.sndcdn.com/artworks-own-t500x500.jpg"),
            found.map { it.artworkUrl },
        )
        // One request for the covers, and only the set without one is asked about.
        val batch = requests.single { it.url.encodedPath == "/tracks" }
        assertEquals("21", batch.url.queryParameter("ids"))
    }
}
