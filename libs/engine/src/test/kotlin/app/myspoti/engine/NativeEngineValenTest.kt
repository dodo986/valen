/* SPDX-License-Identifier: GPL-3.0-only */
package app.myspoti.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList

class NativeEngineValenTest {

    private class FakeHttp(
        var stateMachineJson: String,
        var melodyStatus: Int = 200,
    ) : Http {
        val requests = CopyOnWriteArrayList<HttpRequest>()

        override suspend fun request(request: HttpRequest): HttpResponse {
            requests += request
            val url = request.url
            if ("/melody/" in url && melodyStatus != 200) {
                return HttpResponse(melodyStatus, emptyMap(), """{"error":"bad_request"}""".encodeToByteArray())
            }
            val body = when {
                "apresolve.spotify.com" in url ->
                    """{"dealer-g2":["dealer.spotify.com:443"],"spclient":["spclient.wg.spotify.com:443"]}"""
                url.endsWith("/track-playback/v1/devices") && request.method == "POST" ->
                    """{"initial_seq_num":1,"file_format_filter":5160}"""
                "/track-playback/v1/devices/" in url && request.method == "PUT" ->
                    """{"state_machine":$stateMachineJson,"updated_state_ref":{"state_index":0,"paused":false}}"""
                "/connect-state/v1/devices/" in url && request.method == "PUT" ->
                    "{}"
                "/connect-state/v1/player/command/" in url ->
                    """{"ack_id":"ack1"}"""
                "/storage-resolve/" in url ->
                    """{"result":"CDN","cdnurl":["https://cdn.example.test/file1"],"fileid":"file1"}"""
                "seektables.spotifycdn.com" in url ->
                    """{"offset":100,"timescale":44100,"segments":[{"size":500,"duration":441000}]}"""
                "/melody/" in url ->
                    "{}"
                else -> "{}"
            }
            return HttpResponse(200, emptyMap(), body.encodeToByteArray())
        }
    }

    private class FakeTokens : TokenSource {
        override suspend fun accessToken(forceRefresh: Boolean) = AccessToken("tok", Long.MAX_VALUE, "cid")
        override suspend fun clientToken() = ClientToken("ctok", "dev1")
    }

    private class FakeWebSockets : WebSockets {
        val incoming = Channel<String>(Channel.UNLIMITED)
        override suspend fun connect(url: String, headers: Map<String, String>): WebSocketConnection {
            incoming.trySend("""{"type":"message","headers":{"Spotify-Connection-Id":"conn-1"}}""")
            return object : WebSocketConnection {
                override suspend fun receive(): String? = incoming.receiveCatching().getOrNull()
                override suspend fun send(text: String) {}
                override fun close() { incoming.close() }
            }
        }
    }

    private class FakeDrmPlayer : DrmPlayer {
        private var listener: (PlayerEvent) -> Unit = {}
        val loaded = CopyOnWriteArrayList<String>()
        var stopped = 0
        var lastVolume = -1

        override fun setListener(listener: (PlayerEvent) -> Unit) {
            this.listener = listener
        }

        override fun load(media: PlayableMedia, positionMs: Long, playWhenReady: Boolean, licence: LicenceChannel) {
            loaded += media.trackUri
            listener(PlayerEvent.Loaded(media.durationMs))
            if (playWhenReady) listener(PlayerEvent.Playing(positionMs))
        }

        override fun preload(media: PlayableMedia, licence: LicenceChannel) {}
        override fun pause() {}
        override fun resume() {}
        override fun seekTo(positionMs: Long) {}
        override fun stop() { stopped++ }
        override fun setVolume(volume: Int) { lastVolume = volume }
        fun emitEnded(pos: Long) = listener(PlayerEvent.Ended(pos))
    }

    private class FakeEnv : Environment {
        private var t = 1_000_000L
        override fun nowMs(): Long = t++
        override fun randomHex(chars: Int): String = "a".repeat(chars)
    }

    @Test
    fun `autoAdvance false stops cleanly on natural end without loading advance track`() {
        runBlocking {
            withTimeout(5_000) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                try {
                    val smJson = """
                        {
                          "state_machine_id": "sm1",
                          "tracks": [
                            {
                              "content_type": "TRACK",
                              "metadata": { "uri": "spotify:track:t1", "name": "Song 1", "duration": 180000, "context_uri": "spotify:track:t1" },
                              "manifest": { "file_ids_mp4": [{ "file_id": "file1", "bitrate": 128000, "format": "10" }] }
                            },
                            {
                              "content_type": "TRACK",
                              "metadata": { "uri": "spotify:track:t2", "name": "Song 2", "duration": 180000, "context_uri": "spotify:track:t1" },
                              "manifest": { "file_ids_mp4": [{ "file_id": "file2", "bitrate": 128000, "format": "10" }] }
                            }
                          ],
                          "states": [
                            { "state_id": "s1", "track": 0, "transitions": { "advance": { "state_index": 1, "paused": false } } },
                            { "state_id": "s2", "track": 1, "transitions": {} }
                          ]
                        }
                    """.trimIndent()
                    val http = FakeHttp(smJson)
                    val ws = FakeWebSockets()
                    val player = FakeDrmPlayer()
                    val engine = NativeEngine(http, FakeTokens(), ws, player, FakeEnv(), EngineConfig(), scope, autoAdvance = false)
                    val events = CopyOnWriteArrayList<EngineEvent>()
                    val collector = scope.launch { engine.events.collect { events += it } }

                    engine.start()
                    engine.play("spotify:track:t1")
                    ws.incoming.trySend(
                        """{"type":"message","uri":"hm://track-playback/v1/command","payloads":[""" +
                            """{"type":"replace_state","state_machine":$smJson,"state_ref":{"state_index":0,"paused":false}}]}""",
                    )
                    kotlinx.coroutines.withTimeoutOrNull(2_000) {
                        while ("spotify:track:t1" !in player.loaded) delay(10)
                    }
                    assertTrue("spotify:track:t1" in player.loaded, "events=$events reqs=${http.requests.map { it.method + " " + it.url }}")

                    engine.setVolume(32768)
                    assertEquals(32768, player.lastVolume)
                    engine.pause()
                    engine.seekTo(12_345L)
                    assertTrue(http.requests.any { "/connect-state/v1/player/command/" in it.url && "\"pause\"" in it.body?.decodeToString().orEmpty() })
                    assertTrue(http.requests.any { "/connect-state/v1/player/command/" in it.url && "\"seek_to\"" in it.body?.decodeToString().orEmpty() })

                    player.emitEnded(180_000L)
                    kotlinx.coroutines.withTimeoutOrNull(2_000) {
                        while (events.none { it is EngineEvent.ContextEnded }) delay(10)
                    }
                    assertTrue(events.any { it is EngineEvent.ContextEnded }, "events=$events requests=${http.requests.map { it.method + " " + it.url }}")

                    assertEquals(listOf("spotify:track:t1"), player.loaded)
                    assertTrue(player.stopped >= 1)
                    assertTrue(http.requests.any {
                        "/track-playback/v1/devices/" in it.url &&
                            it.method == "PUT" &&
                            it.body?.decodeToString()?.contains("track_data_finalized") == true
                    })
                    collector.cancel()
                    engine.close()
                } finally {
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun `ad track in state machine is skipped without calling player load`() {
        runBlocking {
            withTimeout(5_000) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                try {
                    val smJson = """
                        {
                          "state_machine_id": "sm-ad",
                          "tracks": [
                            {
                              "content_type": "AD",
                              "metadata": { "uri": "spotify:ad:ad1", "name": "Ad", "duration": 30000 }
                            }
                          ],
                          "states": [
                            { "state_id": "adstate", "track": 0, "transitions": {} }
                          ]
                        }
                    """.trimIndent()
                    val http = FakeHttp(smJson)
                    val ws = FakeWebSockets()
                    val player = FakeDrmPlayer()
                    val engine = NativeEngine(http, FakeTokens(), ws, player, FakeEnv(), EngineConfig(), scope, autoAdvance = false)
                    val events = CopyOnWriteArrayList<EngineEvent>()
                    val collector = scope.launch { engine.events.collect { events += it } }

                    engine.start()
                    engine.play("spotify:track:t1")
                    ws.incoming.trySend(
                        """{"type":"message","uri":"hm://track-playback/v1/command","payloads":[""" +
                            """{"type":"replace_state","state_machine":$smJson,"state_ref":{"state_index":0,"paused":false}}]}""",
                    )
                    while (events.none { it is EngineEvent.AdBreak }) delay(10)

                    assertTrue(player.loaded.isEmpty())
                    assertFalse(events.any { it is EngineEvent.TrackLoading })
                    collector.cancel()
                    engine.close()
                } finally {
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun `melody HTTP 400 does not crash engine or break track playback and end`() {
        runBlocking {
            withTimeout(5_000) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                try {
                    val smJson = """
                        {
                          "state_machine_id": "sm-melody-400",
                          "tracks": [
                            {
                              "content_type": "TRACK",
                              "metadata": { "uri": "spotify:track:t1", "name": "Song 1", "duration": 180000, "context_uri": "spotify:track:t1" },
                              "manifest": { "file_ids_mp4": [{ "file_id": "file1", "bitrate": 128000, "format": "10" }] }
                            }
                          ],
                          "states": [
                            { "state_id": "s1", "track": 0, "transitions": {} }
                          ]
                        }
                    """.trimIndent()
                    val http = FakeHttp(smJson, melodyStatus = 400)
                    val ws = FakeWebSockets()
                    val player = FakeDrmPlayer()
                    val engine = NativeEngine(http, FakeTokens(), ws, player, FakeEnv(), EngineConfig(), scope, autoAdvance = false)
                    val events = CopyOnWriteArrayList<EngineEvent>()
                    val collector = scope.launch { engine.events.collect { events += it } }

                    engine.start()
                    engine.play("spotify:track:t1")
                    ws.incoming.trySend(
                        """{"type":"message","uri":"hm://track-playback/v1/command","payloads":[""" +
                            """{"type":"replace_state","state_machine":$smJson,"state_ref":{"state_index":0,"paused":false}}]}""",
                    )
                    kotlinx.coroutines.withTimeoutOrNull(2_000) {
                        while ("spotify:track:t1" !in player.loaded) delay(10)
                    }
                    assertTrue("spotify:track:t1" in player.loaded, "Track must still load even when melody returns 400")

                    player.emitEnded(180_000L)
                    kotlinx.coroutines.withTimeoutOrNull(2_000) {
                        while (events.none { it is EngineEvent.ContextEnded }) delay(10)
                    }
                    assertTrue(events.any { it is EngineEvent.ContextEnded }, "Track end must still emit ContextEnded when melody returns 400")
                    collector.cancel()
                    engine.close()
                } finally {
                    scope.cancel()
                }
            }
        }
    }
}
