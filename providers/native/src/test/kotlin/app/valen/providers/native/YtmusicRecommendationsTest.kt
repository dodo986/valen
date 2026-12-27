/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.native

import app.myspoti.ytmusic.InnerTube
import app.myspoti.ytmusic.YtmParse
import app.valen.core.ProviderId
import app.valen.core.ProviderSignIn
import app.valen.core.SessionState
import app.valen.core.Track
import app.valen.audio.AudioPlayer
import app.valen.audio.AudioState
import app.valen.audio.NativePlayback
import app.valen.audio.ResolvedStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class YtmusicRecommendationsTest {

    private val watchNextFixture = """
        {
          "contents": {
            "singleColumnMusicWatchNextResultsRenderer": {
              "tabbedRenderer": {
                "watchNextTabbedResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "musicQueueRenderer": {
                          "content": {
                            "playlistPanelRenderer": {
                              "contents": [
                                {
                                  "playlistPanelVideoRenderer": {
                                    "videoId": "dQw4w9WgXcQ",
                                    "title": {"runs": [{"text": "Seed Track"}]},
                                    "longBylineText": {"runs": [{"text": "Seed Artist"}]},
                                    "lengthText": {"runs": [{"text": "3:33"}]}
                                  }
                                },
                                {
                                  "playlistPanelVideoRenderer": {
                                    "videoId": "abcdefghijk",
                                    "title": {"runs": [{"text": "Radio Next"}]},
                                    "longBylineText": {"runs": [{"text": "Radio Artist"}]},
                                    "lengthText": {"runs": [{"text": "4:01"}]}
                                  }
                                }
                              ]
                            }
                          }
                        }
                      }
                    }
                  }]
                }
              }
            }
          }
        }
    """.trimIndent()

    private val homeFixture = """
        {
          "contents": {
            "singleColumnBrowseResultsRenderer": {
              "tabs": [{
                "tabRenderer": {
                  "content": {
                    "sectionListRenderer": {
                      "contents": [{
                        "musicShelfRenderer": {
                          "contents": [{
                            "musicResponsiveListItemRenderer": {
                              "playlistItemData": {"videoId": "home1234567"},
                              "flexColumns": [
                                {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Quick Pick", "navigationEndpoint": {"watchEndpoint": {"videoId": "home1234567"}}}]}}},
                                {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Home Artist"}]}}}
                              ]
                            }
                          }]
                        }
                      }]
                    }
                  }
                }
              }]
            }
          }
        }
    """.trimIndent()

    @Test
    fun `watchNextTracks parses every panel track in order`() {
        val parsed = YtmParse.watchNextTracks(Json.parseToJsonElement(watchNextFixture))
        assertEquals(listOf("ytmusic:track:dQw4w9WgXcQ", "ytmusic:track:abcdefghijk"), parsed.map { it.uri })
        assertEquals(listOf("Seed Track", "Radio Next"), parsed.map { it.name })
    }

    @Test
    fun `signed-out YtmusicRecommendations returns empty, signed-in returns home and RDAMVM radio`() = runBlocking {
        val requestedPlaylistIds = mutableListOf<String?>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val bodyStr = okio.Buffer().also { req.body?.writeTo(it) }.readUtf8()
            val jsonBody = Json.parseToJsonElement(bodyStr).jsonObject
            val resp = when {
                req.url.encodedPath.endsWith("/browse") && jsonBody["browseId"]?.toString()?.contains("FEmusic_home") == true -> homeFixture
                req.url.encodedPath.endsWith("/next") -> {
                    requestedPlaylistIds += jsonBody["playlistId"]?.toString()?.trim('"')
                    watchNextFixture
                }
                else -> "{}"
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(resp.toResponseBody()).build()
        }.build()

        var connected = false
        val accountInnerTube = InnerTube(http, cookies = { "SAPISID=abc" }, nowSeconds = { 1_700_000_000L })
        val recs = YtmusicRecommendations(accountApi = { accountInnerTube }, isConnected = { connected })

        assertTrue(recs.forYou(10).isEmpty(), "signed-out forYou must be empty")
        assertTrue(recs.trackRadio(Track(ProviderId.YOUTUBE_MUSIC, "dQw4w9WgXcQ", "Seed Track", "Seed Artist"), 10).isEmpty())

        connected = true
        val forYou = recs.forYou(10)
        assertTrue(forYou.any { it.id == "home1234567" }, "signed-in forYou should read FEmusic_home: $forYou")

        val radio = recs.trackRadio(Track(ProviderId.YOUTUBE_MUSIC, "dQw4w9WgXcQ", "Seed Track", "Seed Artist"), 10)
        assertEquals(listOf("abcdefghijk"), radio.map { it.id })
        assertTrue("RDAMVMdQw4w9WgXcQ" in requestedPlaylistIds)
    }

    @Test
    fun `YtmusicNativeProvider falls back to signed-out search when account search returns SignedOut`() = runBlocking {
        val paths = mutableListOf<String>()
        val signedOutSearchJson = """
            {
              "contents": {
                "tabbedSearchResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "musicShelfRenderer": {
                              "contents": [{
                                "musicResponsiveListItemRenderer": {
                                  "playlistItemData": {"videoId": "pub12345678"},
                                  "flexColumns": [
                                    {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Public Song", "navigationEndpoint": {"watchEndpoint": {"videoId": "pub12345678"}}}]}}},
                                    {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Public Artist"}]}}}
                                  ]
                                }
                              }]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            paths += req.url.encodedPath + ":" + (req.header("Authorization") != null)
            val hasAuth = req.header("Authorization") != null
            val (code, body) = if (hasAuth) 401 to "{}" else 200 to signedOutSearchJson
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("OK")
                .body(body.toResponseBody()).build()
        }.build()

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val signIn = object : ProviderSignIn {
            override val state = MutableStateFlow<SessionState>(SessionState.Connected("user"))
            override suspend fun connect() {}
            override suspend fun disconnect() {}
        }
        val dummyPlayer = object : AudioPlayer {
            override val state = MutableStateFlow(AudioState())
            override val canSeek = true
            override suspend fun play(stream: ResolvedStream, startMs: Long) {}
            override suspend fun pause() {}
            override suspend fun resume() {}
            override suspend fun seek(positionMs: Long) {}
            override suspend fun setVolume(volume: Float) {}
            override suspend fun stop() {}
            override suspend fun release() {}
        }
        val playback = NativePlayback(dummyPlayer, scope) { _, _ -> ResolvedStream("https://example.com/a.mp3", 180_000) }
        val provider = YtmusicNativeProvider(
            signIn = signIn,
            playback = playback,
            scope = scope,
            api = InnerTube(http, cookies = { null }),
            cookies = { "SAPISID=stale" },
            accountHttp = http,
        )
        val results = provider.search("public song", 10)
        assertEquals(listOf("pub12345678"), results.map { it.id })
        assertTrue(paths.any { it.endsWith(":true") } && paths.any { it.endsWith(":false") })
    }

    @Test
    fun `YtmusicRecommendations serves signed-out trackRadio when publicApi is provided`() = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(watchNextFixture.toResponseBody()).build()
        }.build()
        val publicApi = InnerTube(http, cookies = { null })
        val recs = YtmusicRecommendations(
            accountApi = { null },
            isConnected = { false },
            publicApi = publicApi,
        )
        val radio = recs.trackRadio(Track(ProviderId.YOUTUBE_MUSIC, "dQw4w9WgXcQ", "Seed Track", "Seed Artist"), 10)
        assertEquals(listOf("abcdefghijk"), radio.map { it.id })
    }
}
