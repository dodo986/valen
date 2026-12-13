/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.spotify

import app.myspoti.api.Uri
import app.myspoti.engine.NativeEngine
import app.myspoti.spotify.AccountAudio
import app.myspoti.spotify.bridge.BridgeHost
import app.myspoti.spotify.gql.ClientTokenStore
import app.valen.core.ProviderEvent
import app.valen.core.ProviderId
import app.valen.core.ProviderSignIn
import app.valen.core.SessionState
import app.valen.core.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList

class SpotifyProviderNativeAudioTest {

    private class FakeBridgeHost : BridgeHost {
        override val messages = MutableSharedFlow<String>(extraBufferCapacity = 32)
        override suspend fun evaluate(script: String) {}
        override suspend fun evaluateValue(script: String): String = "true"
    }

    private class FakeSignIn(initial: SessionState) : ProviderSignIn {
        override val state = MutableStateFlow(initial)
        override suspend fun connect() {}
        override suspend fun disconnect() { state.value = SessionState.SignedOut }
    }

    private class FakeAccountAudio : AccountAudio {
        override var on: Boolean = true
        override val deviceId: String = "native-dev-1"
        override val now = MutableStateFlow<NativeEngine.Now?>(null)
        override val holdsPlayback: Boolean get() = now.value != null
        val played = CopyOnWriteArrayList<String>()
        val volumes = CopyOnWriteArrayList<Double>()

        override suspend fun play(
            contextUri: Uri,
            trackUri: Uri?,
            index: Int?,
            positionMs: Long?,
            order: List<Uri>?,
            shuffle: Boolean?,
        ) {
            played += (trackUri ?: contextUri)
        }

        override suspend fun pause() {}
        override suspend fun resume() {}
        override suspend fun seek(positionMs: Long) {}
        override suspend fun next() {}
        override suspend fun previous() {}
        override fun setVolume(volume: Double) {
            volumes += volume
        }
    }

    @Test
    fun `native AccountAudio handles play, volume, TrackEnded, and suppresses false SessionLost`() {
        runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            var waitedForDevice = false
            val futureExp = System.currentTimeMillis() + 3_600_000L
            val tokenStore = object : ClientTokenStore {
                override fun load(deviceId: String): String? =
                    """{"access":"tok","expiresAtMs":$futureExp,"clientId":"cid","appVersion":"1.0"}"""
                override fun save(deviceId: String, text: String) {}
            }
            val provider = SpotifyProvider(
                host = FakeBridgeHost(),
                signIn = FakeSignIn(SessionState.Connected("user")),
                scope = scope,
                deviceId = "dev1",
                tokenStore = tokenStore,
                waitForDevice = { waitedForDevice = true; true },
            )
            val audio = FakeAccountAudio()
            provider.api.player.audio = audio
            val events = CopyOnWriteArrayList<ProviderEvent>()
            val collector = scope.launch { provider.events.collect { events += it } }

            val track = Track(ProviderId.SPOTIFY, "t1", "Song 1", "Artist 1", durationMs = 180_000L)
            provider.setVolume(0.5f)
            assertEquals(listOf(0.5), audio.volumes)

            provider.play(track, 0L)
            assertFalse(waitedForDevice)
            assertEquals(listOf("spotify:track:t1"), audio.played)

            // Playing -> Paused near track end via NativeEngine.Now emits TrackEnded
            audio.now.value = NativeEngine.Now(
                uri = "spotify:track:t1",
                name = "Song 1",
                artists = "Artist 1",
                album = "Album",
                imageUrl = null,
                durationMs = 180_000L,
                playing = true,
                positionMs = 179_500L,
                atMs = System.currentTimeMillis(),
                contextUri = "spotify:track:t1",
            )
            delay(50)
            audio.now.value = audio.now.value!!.copy(playing = false, positionMs = 180_000L, atMs = System.currentTimeMillis())

            withTimeout(3_000) {
                while (events.none { it is ProviderEvent.TrackEnded }) delay(10)
            }
            assertTrue(events.none { it is ProviderEvent.SessionLost })

            // reportNativeFailure emits ProviderEvent.Failed with matching Valen track key
            provider.reportNativeFailure("Widevine DRM failed", "spotify:track:t1")
            withTimeout(3_000) {
                while (events.none { it is ProviderEvent.Failed }) delay(10)
            }
            val failed = events.filterIsInstance<ProviderEvent.Failed>().last()
            assertEquals("SPOTIFY:t1", failed.key)
            assertEquals("Widevine DRM failed", failed.message)

            // spotifyTrackUri normalizes open.spotify.com URLs and bare ids
            assertEquals(
                "spotify:track:abc123",
                SpotifyProvider.spotifyTrackUri(Track(ProviderId.SPOTIFY, "abc123", "S", "A", uri = "https://open.spotify.com/track/abc123?si=xyz")),
            )
            assertEquals(
                "spotify:track:raw99",
                SpotifyProvider.spotifyTrackUri(Track(ProviderId.SPOTIFY, "raw99", "S", "A", uri = "")),
            )

            collector.cancel()
            provider.close()
        } finally {
            scope.cancel()
        }
        }
    }
}
