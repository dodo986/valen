/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.runSkikoComposeUiTest
import app.valen.core.MusicProvider
import app.valen.core.PairedPeer
import app.valen.core.PlaybackCoordinator
import app.valen.core.PlayerSnapshot
import app.valen.core.PlaylistLibrary
import app.valen.core.PlaylistManager
import app.valen.core.PlaylistStore
import app.valen.core.ProviderEvent
import app.valen.core.ProviderId
import app.valen.core.RemoteCommand
import app.valen.core.RemotePlaybackState
import app.valen.core.RepeatMode
import app.valen.core.SessionState
import app.valen.core.SettingsStore
import app.valen.core.SyncConnectionState
import app.valen.core.SyncController
import app.valen.core.SyncOnboardingResult
import app.valen.core.SyncPairingCode
import app.valen.core.SyncPairingOffer
import app.valen.core.SyncPlatform
import app.valen.core.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalTestApi::class)
class SyncUiTest {

    private class StubProvider(override val id: ProviderId) : MusicProvider {
        override val session = MutableStateFlow<SessionState>(SessionState.SignedOut)
        override val player = MutableStateFlow<PlayerSnapshot?>(null)
        override val events = MutableSharedFlow<ProviderEvent>()
        override suspend fun connect() {}
        override suspend fun disconnect() {}
        override suspend fun search(query: String, limit: Int): List<Track> = emptyList()
        override suspend fun play(track: Track, startMs: Long) {}
        override suspend fun pause() {}
        override suspend fun resume() {}
        override suspend fun seek(positionMs: Long) {}
        override suspend fun setVolume(volume: Float) {}
        override suspend fun close() {}
    }

    private class FakeSyncController(
        initialPeers: List<PairedPeer> = emptyList(),
        initialRemote: RemotePlaybackState? = null,
    ) : SyncController {
        val sentCommands = mutableListOf<Pair<String, RemoteCommand>>()
        var offerStarted = 0
        var handoffPulled = false

        private val sampleOffer = SyncPairingOffer(
            code = SyncPairingCode.encode(
                deviceId = "desktoptest123456",
                secretBase64 = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY",
                port = 47821,
                hosts = listOf("192.168.1.42"),
                deviceName = "Studio PC",
            ),
            deviceId = "desktoptest123456",
            deviceName = "Studio PC",
            hosts = listOf("192.168.1.42"),
            port = 47821,
            expiresAtMs = System.currentTimeMillis() + 300_000L,
        )

        override val localDeviceId = "desktoptest123456"
        override val localPlatform = SyncPlatform.DESKTOP
        override val localDeviceName = MutableStateFlow("Studio PC")
        override val peers = MutableStateFlow(initialPeers)
        override val state = MutableStateFlow<SyncConnectionState>(
            if (initialPeers.any { it.connected }) {
                SyncConnectionState.Connected(initialPeers.filter { it.connected }.map { it.name }, System.currentTimeMillis())
            } else {
                SyncConnectionState.Idle
            },
        )
        override val remotePlayback = MutableStateFlow(
            if (initialRemote != null) mapOf(initialRemote.deviceId to initialRemote) else emptyMap(),
        )
        override val activeRemote = MutableStateFlow(initialRemote)
        override val pairingOffer = MutableStateFlow<SyncPairingOffer?>(null)
        override val lastSyncAtMs = MutableStateFlow(if (initialPeers.isNotEmpty()) System.currentTimeMillis() else 0L)
        override val onboardingSync = MutableStateFlow<SyncOnboardingResult?>(null)

        override fun startPairingOffer(): SyncPairingOffer {
            offerStarted++
            pairingOffer.value = sampleOffer
            return sampleOffer
        }

        override fun stopPairingOffer() {
            pairingOffer.value = null
        }

        override suspend fun pairWithCode(rawCode: String): Result<PairedPeer> = Result.failure(IllegalStateException("unused"))
        override suspend fun syncNow(): Result<Unit> = Result.success(Unit)
        override suspend fun sendCommand(peerId: String, command: RemoteCommand): Result<Unit> {
            sentCommands += peerId to command
            return Result.success(Unit)
        }
        override suspend fun handoffToHere(peerId: String): Result<Unit> {
            handoffPulled = true
            return Result.success(Unit)
        }
        override suspend fun handoffToPeer(peerId: String): Result<Unit> = Result.success(Unit)
        override suspend fun unpair(peerId: String) { peers.value = peers.value.filterNot { it.deviceId == peerId } }
        override suspend fun unpairAll() { peers.value = emptyList() }
        override fun clearOnboardingSync() { onboardingSync.value = null }
        override fun onNetworkAvailable() {}
        override fun onForegroundChanged(foreground: Boolean) {}
    }

    private fun SkikoComposeUiTest.step(frames: Int = 8) {
        repeat(frames) {
            mainClock.advanceTimeBy(40L)
            waitForIdle()
        }
    }

    @Test
    @Timeout(45, unit = TimeUnit.SECONDS)
    fun `first welcome page offers Wi-Fi Sync pairing and completes onboarding cleanly after sync`() {
        val sync = FakeSyncController()
        val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        val coordinator = PlaybackCoordinator(
            providers = ProviderId.services.map { StubProvider(it) },
            settingsStore = SettingsStore(read = { """{"onboarded":false}""" }, write = {}),
            scope = scope,
            sync = sync,
        )
        val library = PlaylistLibrary(PlaylistStore(read = { null }, write = {}))
        val playlists = PlaylistManager(library = library, search = { _, _, _ -> emptyList() }, playable = { true })

        try {
            runSkikoComposeUiTest(size = Size(1280f, 800f)) {
                mainClock.autoAdvance = false
                setContent { ValenApp(coordinator = coordinator, playlists = playlists, suppressWhatsNew = true) }
                step()

                // First Welcome page offers Pair with Android alongside Start
                onNodeWithText("Pair with Android").assertExists().performSemanticsAction(SemanticsActions.OnClick)
                step(12)
                assertTrue(sync.offerStarted >= 1, "Opening Welcome sync step must start a QR pairing offer")
                onNodeWithText("Scan from Valen on Android").assertExists()

                // Simulate peer finishing sync -> onboarding confirmation card offers Open Valen
                sync.onboardingSync.value = SyncOnboardingResult(
                    peerName = "Pixel 9",
                    peerPlatform = SyncPlatform.ANDROID,
                    profileName = "Dodo",
                    playlistsCount = 4,
                    artistsCount = 12,
                    songsHeardCount = 95,
                    hadPeerProfile = true,
                )
                step(12)
                onNodeWithText("Welcome back, Dodo").assertExists()
                onNodeWithText("Open Valen").performSemanticsAction(SemanticsActions.OnClick)
                step(10)
                assertTrue(coordinator.settings.value.onboarded)
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    @Timeout(45, unit = TimeUnit.SECONDS)
    fun `Settings Sync and live Remote Control sheet control connected peer playback`() {
        val peer = PairedPeer(
            deviceId = "pixel-1",
            name = "Pixel 9",
            platform = SyncPlatform.ANDROID,
            connected = true,
        )
        val track = Track(ProviderId.YOUTUBE_MUSIC, "s1", "Instant Crush", "Daft Punk", durationMs = 337_000L)
        val remote = RemotePlaybackState(
            deviceId = peer.deviceId,
            deviceName = peer.name,
            platform = SyncPlatform.ANDROID,
            track = track,
            isPlaying = true,
            positionMs = 45_000L,
            durationMs = 337_000L,
            volume = 0.7f,
            shuffle = false,
            repeat = RepeatMode.OFF,
            canSkipPrevious = true,
            canSkipNext = true,
            queue = listOf(track),
            queueIndex = 0,
            receivedAtLocalMs = System.currentTimeMillis(),
        )
        val sync = FakeSyncController(initialPeers = listOf(peer), initialRemote = remote)
        val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        val coordinator = PlaybackCoordinator(
            providers = ProviderId.services.map { StubProvider(it) },
            settingsStore = SettingsStore(read = { """{"onboarded":true}""" }, write = {}),
            scope = scope,
            sync = sync,
        )
        val library = PlaylistLibrary(PlaylistStore(read = { null }, write = {}))
        val playlists = PlaylistManager(library = library, search = { _, _, _ -> emptyList() }, playable = { true })

        try {
            runSkikoComposeUiTest(size = Size(1400f, 900f)) {
                mainClock.autoAdvance = false
                setContent {
                    ValenApp(
                        coordinator = coordinator,
                        playlists = playlists,
                        startRoute = "settings",
                        suppressWhatsNew = true,
                    )
                }
                step(10)

                // Open Sync section in Settings
                onAllNodesWithText("Sync").onFirst().performClick()
                step(12)
                onNodeWithText("Pixel 9").assertExists()

                // Unified bottom dock already mirrors Pixel 9's active playback directly!
                onAllNodesWithText("Instant Crush").onFirst().assertExists()

                // Open Remote control sheet from Sync settings
                onNodeWithText("Remote control").performSemanticsAction(SemanticsActions.OnClick)
                step(12)
                onNodeWithText("Synced devices").assertExists()
                onAllNodesWithText("Instant Crush").onLast().assertExists()

                // Tap Pause on remote player
                onAllNodesWithContentDescription("Pause").onLast().performSemanticsAction(SemanticsActions.OnClick)
                step(6)
                assertEquals(RemoteCommand.Toggle, sync.sentCommands.lastOrNull()?.second)

                // Tap Continue here handoff
                onNodeWithText("Continue here").performSemanticsAction(SemanticsActions.OnClick)
                step(6)
                assertTrue(sync.handoffPulled)
            }
        } finally {
            scope.cancel()
        }
    }
}
