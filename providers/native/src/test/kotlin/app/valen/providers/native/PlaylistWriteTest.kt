/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.native

import app.myspoti.api.account.SignedOut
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

    @Test fun `YouTube removes by setVideoId, renames and creates playlists`() = runBlocking {
        val link = PlaylistLink(ProviderId.YOUTUBE_MUSIC, "PLfixture", "https://music.youtube.com/playlist?list=PLfixture")
        val track = Track(ProviderId.YOUTUBE_MUSIC, "abcdefghijk", "Paper stars", "Night Drive")
        val actions = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val payload = body(request)
            when (request.url.encodedPath) {
                "/youtubei/v1/browse" -> response(request, """
                    {"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{"musicPlaylistShelfRenderer":{"contents":[
                        {"musicResponsiveListItemRenderer":{
                            "playlistItemData":{"videoId":"abcdefghijk","playlistSetVideoId":"SET123"},
                            "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Paper stars"}]}}}]
                        }}
                    ]}}]}}}}]}}}
                """.trimIndent())
                "/youtubei/v1/browse/edit_playlist" -> {
                    val action = payload["actions"]!!.jsonArray.single().jsonObject
                    val kind = action["action"]!!.jsonPrimitive.content
                    actions += kind
                    if (kind == "ACTION_REMOVE_VIDEO") {
                        assertEquals("abcdefghijk", action["removedVideoId"]!!.jsonPrimitive.content)
                        assertEquals("SET123", action["setVideoId"]!!.jsonPrimitive.content)
                    } else if (kind == "ACTION_SET_PLAYLIST_NAME") {
                        assertEquals("New title", action["playlistName"]!!.jsonPrimitive.content)
                    }
                    response(request, """{"status":"STATUS_SUCCEEDED"}""")
                }
                "/youtubei/v1/playlist/create" -> {
                    actions += "CREATE"
                    assertEquals("Fresh mix", payload["title"]!!.jsonPrimitive.content)
                    assertEquals("PRIVATE", payload["privacyStatus"]!!.jsonPrimitive.content)
                    response(request, """{"playlistId":"PLnew123"}""")
                }
                else -> error("Unexpected path ${request.url.encodedPath}")
            }
        }.build()
        val api = InnerTube(http, { "SAPISID=fixture" })
        val catalog = YtmusicPlaylistCatalog(api, api)
        catalog.removeTrack(link, track)
        catalog.renamePlaylist(link, "New title")
        val created = catalog.createPlaylist("Fresh mix")
        assertEquals("PLnew123", created.playlistId)
        assertEquals(listOf("ACTION_REMOVE_VIDEO", "ACTION_SET_PLAYLIST_NAME", "CREATE"), actions)
    }

    @Test fun `SoundCloud removes preserving unavailable ids, renames and creates playlists`() = runBlocking {
        var calls = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val r = chain.request()
            val text = when {
                r.url.host == "soundcloud.com" -> """<script>window.__sc_hydration=[{"hydratable":"apiClient","data":{"id":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}}]</script>"""
                r.url.encodedPath == "/me" -> """{"id":7}"""
                r.method == "GET" -> """{"id":12,"user":{"id":7},"track_count":3,"tracks":[{"id":1},{"id":99},{"id":2}]}"""
                r.method == "PUT" -> {
                    val pl = body(r)["playlist"]!!.jsonObject
                    if ("tracks" in pl) {
                        calls += "REMOVE"
                        val ids = pl["tracks"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.int }
                        assertEquals(listOf(1, 99), ids)
                        """{"id":12,"tracks":[{"id":1},{"id":99}]}"""
                    } else {
                        calls += "RENAME"
                        assertEquals("Renamed set", pl["title"]!!.jsonPrimitive.content)
                        """{"id":12,"title":"Renamed set"}"""
                    }
                }
                r.method == "POST" && r.url.encodedPath == "/playlists" -> {
                    calls += "CREATE"
                    val pl = body(r)["playlist"]!!.jsonObject
                    assertEquals("New set", pl["title"]!!.jsonPrimitive.content)
                    assertEquals("private", pl["sharing"]!!.jsonPrimitive.content)
                    """{"id":55,"permalink_url":"https://soundcloud.com/test/sets/new-set"}"""
                }
                else -> error("Unexpected ${r.method} ${r.url}")
            }
            response(r, text)
        }.build()
        val catalog = SoundcloudPlaylistCatalog(SoundcloudAudio(http)) { SoundcloudSession("fixture") }
        val link = PlaylistLink(ProviderId.SOUNDCLOUD, "12", "https://soundcloud.com/test/sets/test")
        catalog.removeTrack(link, Track(ProviderId.SOUNDCLOUD, "2", "Paper stars", "Night Drive"))
        catalog.renamePlaylist(link, "Renamed set")
        val created = catalog.createPlaylist("New set")
        assertEquals("55", created.playlistId)
        assertEquals("https://soundcloud.com/test/sets/new-set", created.url)
        assertEquals(listOf("REMOVE", "RENAME", "CREATE"), calls)
    }

    @Test fun `YouTube sets and removes custom playlist cover through Scotty upload and edit_playlist`() = runBlocking {
        val link = PlaylistLink(ProviderId.YOUTUBE_MUSIC, "PLfixture", "https://music.youtube.com/playlist?list=PLfixture")
        val steps = mutableListOf<String>()
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val r = chain.request()
            when {
                r.url.encodedPath == "/playlist_image_upload/playlist_custom_thumbnail" &&
                    r.header("X-Goog-Upload-Command") == "start" -> {
                    steps += "START"
                    assertEquals("resumable", r.header("X-Goog-Upload-Protocol"))
                    assertEquals(jpeg.size.toString(), r.header("X-Goog-Upload-Header-Content-Length"))
                    assertEquals("image/jpeg", r.header("X-Goog-Upload-Header-Content-Type"))
                    assertEquals("SAPISID=fixture", r.header("Cookie"))
                    assertTrue(r.header("Authorization")!!.startsWith("SAPISIDHASH "))
                    Response.Builder()
                        .request(r).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .header("X-Goog-Upload-URL", "https://music.youtube.com/playlist_image_upload/playlist_custom_thumbnail?upload_id=UP1")
                        .body("".toResponseBody())
                        .build()
                }
                r.url.encodedPath == "/playlist_image_upload/playlist_custom_thumbnail" &&
                    r.url.queryParameter("upload_id") == "UP1" -> {
                    steps += "UPLOAD"
                    assertEquals("upload, finalize", r.header("X-Goog-Upload-Command"))
                    assertEquals("0", r.header("X-Goog-Upload-Offset"))
                    val sent = Buffer().also { r.body!!.writeTo(it) }.readByteArray()
                    assertArrayEquals(jpeg, sent)
                    response(r, ")]}'\n{\"encryptedBlobId\":\"BLOB_XYZ\"}")
                }
                r.url.encodedPath == "/youtubei/v1/browse/edit_playlist" -> {
                    val action = body(r)["actions"]!!.jsonArray.single().jsonObject
                    val kind = action["action"]!!.jsonPrimitive.content
                    steps += kind
                    if (kind == "ACTION_SET_CUSTOM_THUMBNAIL") {
                        val added = action["addedCustomThumbnail"]!!.jsonObject
                        assertEquals("BLOB_XYZ", added["playlistScottyEncryptedBlobId"]!!.jsonPrimitive.content)
                        assertEquals("PLAYLIST_IMAGE_TYPE_CUSTOM_THUMBNAIL", added["imageKey"]!!.jsonObject["type"]!!.jsonPrimitive.content)
                    } else {
                        assertEquals("ACTION_REMOVE_CUSTOM_THUMBNAIL", kind)
                        assertEquals("PLAYLIST_IMAGE_TYPE_CUSTOM_THUMBNAIL", action["deletedCustomThumbnail"]!!.jsonObject["type"]!!.jsonPrimitive.content)
                    }
                    response(r, """{"status":"STATUS_SUCCEEDED"}""")
                }
                else -> error("Unexpected ${r.method} ${r.url}")
            }
        }.build()
        val api = InnerTube(http, { "SAPISID=fixture" })
        val catalog = YtmusicPlaylistCatalog(api, api)
        catalog.setCover(link, jpeg)
        catalog.setCover(link, null)
        assertEquals(listOf("START", "UPLOAD", "ACTION_SET_CUSTOM_THUMBNAIL", "ACTION_REMOVE_CUSTOM_THUMBNAIL"), steps)

        val signedOut = InnerTube(OkHttpClient.Builder().addInterceptor { error("must not send") }.build(), { null })
        assertThrows(SignedOut::class.java) {
            runBlocking { YtmusicPlaylistCatalog(signedOut, signedOut).setCover(link, jpeg) }
        }
    }
}
