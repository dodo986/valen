/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.spotify

import app.myspoti.spotify.bridge.BridgeHost
import app.valen.core.ProviderEvent
import app.valen.core.ProviderSignIn
import app.valen.core.SessionState
import app.valen.core.Track
import app.valen.core.ProviderId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList

class SpotifyProviderPlaybackTest {
    private class FakeBridgeHost : BridgeHost {
        val scripts = CopyOnWriteArrayList<String>()
        override val messages = MutableSharedFlow<String>(extraBufferCapacity = 32)
        override suspend fun evaluate(script: String) {
            scripts += script
        }
        override suspend fun evaluateValue(script: String): String {
            scripts += script
            return "true"
        }
    }

    private class FakeSignIn : ProviderSignIn {
        override val state: StateFlow<SessionState> = MutableStateFlow(SessionState.Connected("tester"))
        override suspend fun connect() {}
        override suspend fun disconnect() {}
    }

    private val track = Track(
        provider = ProviderId.SPOTIFY,
        id = "track123",
        title = "Song",
        artist = "Artist",
        durationMs = 180_000L,
        uri = "spotify:track:track123",
    )

    @Test
    fun `play throws when Web Player never becomes ready`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val host = FakeBridgeHost()
            val provider = SpotifyProvider(host, FakeSignIn(), scope, playWaitMs = 40L)
            assertThrows(IllegalStateException::class.java) {
                runBlocking { provider.play(track, 0L) }
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `play waits for Connect device before calling player play`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val host = FakeBridgeHost()
            val order = CopyOnWriteArrayList<String>()
            val provider = SpotifyProvider(
                host = host,
                signIn = FakeSignIn(),
                scope = scope,
                waitForDevice = {
                    order += "waitForDevice"
                    true
                },
            )
            host.messages.tryEmit("""{"type":"ready","version":1}""")

            // Respond to bridge calls (setVolumeQuickly and player.play) immediately.
            val responder = launch(Dispatchers.Default) {
                var idx = 0
                while (idx < 10) {
                    if (idx < host.scripts.size) {
                        val s = host.scripts[idx++]
                        val m = Regex("""Myspoti\.call\((\d+),\s*"([^"]+)"""").find(s)
                        if (m != null) {
                            val id = m.groupValues[1].toInt()
                            val method = m.groupValues[2]
                            order += method
                            host.messages.emit("""{"type":"result","id":$id,"ok":true,"value":null}""")
                            if (method == "player.play") break
                        }
                    } else {
                        kotlinx.coroutines.delay(5)
                    }
                }
            }

            provider.play(track, 0L)
            responder.join()
            val waitPos = order.indexOf("waitForDevice")
            val playPos = order.indexOf("player.play")
            assertTrue(waitPos >= 0, "expected waitForDevice to be called, order=$order")
            assertTrue(playPos > waitPos, "expected waitForDevice before player.play, order=$order")
            provider.close()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `forwards exhausted refused play and missing DRM as ProviderEvent Failed`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val host = FakeBridgeHost()
            val provider = SpotifyProvider(host, FakeSignIn(), scope)
            val received = CopyOnWriteArrayList<ProviderEvent>()
            val collector = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                provider.events.collect { received += it }
            }
            val responder = launch(Dispatchers.Default) {
                var idx = 0
                while (true) {
                    if (idx < host.scripts.size) {
                        val s = host.scripts[idx++]
                        val m = Regex("""Myspoti\.call\((\d+),\s*"([^"]+)"""").find(s)
                        if (m != null) {
                            val id = m.groupValues[1].toInt()
                            host.messages.emit("""{"type":"result","id":$id,"ok":true,"value":null}""")
                        }
                    } else {
                        kotlinx.coroutines.delay(5)
                    }
                }
            }

            host.messages.tryEmit("""{"type":"ready","version":1}""")
            provider.play(track, 0L)

            // Step 1 skips to step 2 (transfer + 600 ms settle), then step 3 (shuffle), then step 4 emits refused.
            host.messages.tryEmit("""{"type":"refused","status":402,"late":false,"kind":"play"}""")
            kotlinx.coroutines.delay(750)
            host.messages.tryEmit("""{"type":"refused","status":402,"late":false,"kind":"play"}""")
            kotlinx.coroutines.delay(50)
            host.messages.tryEmit("""{"type":"refused","status":402,"late":false,"kind":"play"}""")

            withTimeout(2_000) {
                while (received.isEmpty()) kotlinx.coroutines.delay(10)
            }
            assertEquals(ProviderEvent.Failed("Spotify refused to play this"), received[0])

            host.messages.tryEmit("""{"type":"drm","ok":false,"error":"no EME"}""")
            withTimeout(2_000) {
                while (received.size < 2) kotlinx.coroutines.delay(10)
            }
            val drmEvent = received[1]
            assertTrue(drmEvent is ProviderEvent.Failed && "protected audio" in drmEvent.message)

            responder.cancel()
            collector.cancel()
            provider.close()
        } finally {
            scope.cancel()
        }
    }
}
