/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.native

import app.myspoti.ytmusic.InnerTube
import app.valen.audio.SoundcloudAudio
import app.valen.audio.SoundcloudSession
import app.valen.core.PlaylistLink
import app.valen.core.ProviderId
import app.valen.core.Track
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class PlaylistWriteTest {
    private fun response(request: Request, body: String, code: Int = 200) = Response.Builder()
        .request(request).protocol(Protocol.HTTP_1_1).code(code).message("fixture").body(body.toResponseBody()).build()
    private fun body(request: Request): JsonObject = Json.parseToJsonElement(Buffer().also { request.body!!.writeTo(it) }.readUtf8()).jsonObject

    @Test fun `YouTube adds through authenticated edit playlist and checks body status`() = runBlocking {
        val link = PlaylistLink(ProviderId.YOUTUBE_MUSIC, "PLfixture", "https://music.youtube.com/playlist?list=PLfixture")
        val track = Track(ProviderId.YOUTUBE_MUSIC, "abcdefghijk", "Paper stars", "Night Drive")
        for (status in listOf("STATUS_SUCCEEDED", "STATUS_FAILED", "")) {
            var writes = 0
            val http = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                writes++
                assertEquals("/youtubei/v1/browse/edit_playlist", request.url.encodedPath)
                assertEquals("SAPISID=fixture", request.header("Cookie"))
                assertTrue(request.header("Authorization")!!.startsWith("SAPISIDHASH "))
                val body = body(request)
                assertEquals("PLfixture", body["playlistId"]!!.jsonPrimitive.content)
                val action = body["actions"]!!.jsonArray.single().jsonObject
                assertEquals("ACTION_ADD_VIDEO", action["action"]!!.jsonPrimitive.content)
                assertEquals(track.id, action["addedVideoId"]!!.jsonPrimitive.content)
                assertNull(action["dedupeOption"], "do not explicitly allow duplicates")
                response(request, """{"status":"$status"}""")
            }.build()
            val api = InnerTube(http, { "SAPISID=fixture" })
            val result = runCatching { YtmusicPlaylistCatalog(api, api).addTrack(link, track) }
            assertEquals(status == "STATUS_SUCCEEDED", result.isSuccess)
            assertEquals(1, writes)
        }
    }

    @Test fun `YouTube with missing auth never sends a mutation`() = runBlocking {
        val api = InnerTube(OkHttpClient.Builder().addInterceptor { error("must not make a request") }.build(), { null })
        assertTrue(runCatching { api.addPlaylistTrack("PLfixture", "abcdefghijk") }.isFailure)
    }

    @Test fun `SoundCloud preserves unavailable ids and original duplicates when appending`() = runBlocking {
        var writes = 0
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val r = chain.request()
            val text = when {
                r.url.host == "soundcloud.com" -> """<script>window.__sc_hydration=[{"hydratable":"apiClient","data":{"id":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}}]</script>"""
                r.url.encodedPath == "/me" -> """{"id":7}"""
                r.method == "GET" -> """{"id":12,"user":{"id":7},"track_count":3,"tracks":[{"id":1},{"id":99},{"id":1}]}"""
                else -> {
                    writes++
                    assertEquals("PUT", r.method)
                    assertEquals("/playlists/12", r.url.encodedPath)
                    assertEquals("OAuth fixture", r.header("Authorization"))
                    val ids = body(r)["playlist"]!!.jsonObject["tracks"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.int }
                    assertEquals(listOf(1, 99, 1, 2), ids)
                    """{"id":12,"tracks":[{"id":1},{"id":99},{"id":1},{"id":2}]}"""
                }
            }
            response(r, text)
        }.build()
        val catalog = SoundcloudPlaylistCatalog(SoundcloudAudio(http)) { SoundcloudSession("fixture") }
        catalog.addTrack(PlaylistLink(ProviderId.SOUNDCLOUD, "12", "https://soundcloud.com/test/sets/test"), Track(ProviderId.SOUNDCLOUD, "2", "Paper stars", "Night Drive"))
        assertEquals(1, writes)
    }

    @Test fun `SoundCloud refuses incomplete lists or someone else's playlist without a put`() = runBlocking {
        for ((owner, count) in listOf(7 to 4, 8 to 3)) {
            val http = OkHttpClient.Builder().addInterceptor { chain ->
                val r = chain.request()
                assertEquals("GET", r.method)
                response(r, when {
                    r.url.host == "soundcloud.com" -> """<script>window.__sc_hydration=[{"hydratable":"apiClient","data":{"id":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}}]</script>"""
                    r.url.encodedPath == "/me" -> """{"id":7}"""
                    else -> """{"id":12,"user":{"id":$owner},"track_count":$count,"tracks":[{"id":1},{"id":99},{"id":1}]}"""
                })
            }.build()
            assertTrue(runCatching { SoundcloudAudio(http).addPlaylistTrack("12", "2", SoundcloudSession("fixture")) }.isFailure)
        }
    }
}
