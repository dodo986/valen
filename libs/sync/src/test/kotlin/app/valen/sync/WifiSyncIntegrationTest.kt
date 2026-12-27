/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.sync

import app.valen.core.AppSettings
import app.valen.core.AudioQuality
import app.valen.core.ColorPreset
import app.valen.core.LIKED_PLAYLIST_ID
import app.valen.core.ListeningStats
import app.valen.core.ListeningStore
import app.valen.core.MusicProvider
import app.valen.core.PlaybackCoordinator
import app.valen.core.PlayerSnapshot
import app.valen.core.PlaylistLibrary
import app.valen.core.PlaylistStore
import app.valen.core.ProviderEvent
import app.valen.core.ProviderId
import app.valen.core.RepeatMode
import app.valen.core.RemoteCommand
import app.valen.core.SessionState
import app.valen.core.SettingsStore
import app.valen.core.SyncPlatform
import app.valen.core.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.URI

/**
 * Full end-to-end two-peer integration tests over real encrypted loopback TCP sockets:
 * QR pairing, initial fresh-install onboarding sync (including avatar image bytes), bidirectional
 * playlist/taste/listening convergence, live remote playback controls, playback handoff,
 * auto-pause peer, unpair revocation, and Clear Data safety.
 */
class WifiSyncIntegrationTest {

    private class FakeProvider(
        override val id: ProviderId = ProviderId.YOUTUBE_MUSIC,
        private val catalog: List<Track> = emptyList(),
    ) : MusicProvider {
        override val session = MutableStateFlow<SessionState>(SessionState.Connected("tester"))
        private val _player = MutableStateFlow<PlayerSnapshot?>(null)
        override val player: StateFlow<PlayerSnapshot?> = _player
        override val events: SharedFlow<ProviderEvent> = MutableSharedFlow()
        override val playsSignedOut: Boolean = true

        override suspend fun connect() {}
        override suspend fun disconnect() {}
        override suspend fun search(query: String, limit: Int): List<Track> = catalog.take(limit)

        override suspend fun play(track: Track, startMs: Long) {
            _player.value = PlayerSnapshot(
                track = track,
                isPlaying = true,
                isBuffering = false,
                positionMs = startMs,
                durationMs = track.durationMs.coerceAtLeast(180_000L),
                volume = _player.value?.volume ?: 0.85f,
            )
        }

        override suspend fun pause() {
            _player.value = _player.value?.copy(isPlaying = false, isBuffering = false)
        }

        override suspend fun resume() {
            _player.value = _player.value?.copy(isPlaying = true, isBuffering = false)
        }

        override suspend fun stop() {
            _player.value = null
        }

        override suspend fun seek(positionMs: Long) {
            _player.value = _player.value?.copy(positionMs = positionMs)
        }

        override suspend fun setVolume(volume: Float) {
            _player.value = _player.value?.copy(volume = volume)
        }

        override suspend fun setQuality(quality: AudioQuality) {}
        override suspend fun close() {}
    }

    private suspend fun waitUntil(timeoutMs: Long = 6_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            delay(40L)
        }
        assertTrue(condition(), "Timed out after ${timeoutMs}ms waiting for condition")
    }

    @Test
    fun `full QR pairing, profile and avatar sync, remote controls, handoff, auto-pause, and Clear Data safety`(
        @TempDir root: File,
    ) = runBlocking {
        val desktopDir = File(root, "desktop").apply { mkdirs() }
        val androidDir = File(root, "android").apply { mkdirs() }
        val desktopScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val androidScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        val t1 = Track(ProviderId.YOUTUBE_MUSIC, "t1", "Digital Love", "Daft Punk", "Discovery", durationMs = 298_000L)
        val t2 = Track(ProviderId.YOUTUBE_MUSIC, "t2", "Voyager", "Daft Punk", "Discovery", durationMs = 227_000L)
        val t3 = Track(ProviderId.YOUTUBE_MUSIC, "t3", "Something About Us", "Daft Punk", "Discovery", durationMs = 231_000L)

        // Write a real avatar image file on Desktop
        val desktopProfileDir = File(desktopDir, "profile").apply { mkdirs() }
        val desktopAvatarFile = File(desktopProfileDir, "avatar-1.png").apply {
            writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10))
        }
        val desktopAvatarBytes = desktopAvatarFile.readBytes()

        val desktopProvider = FakeProvider(catalog = listOf(t1, t2, t3))
        val androidProvider = FakeProvider(catalog = listOf(t1, t2, t3))

        val desktopSync = WifiSyncEngine(
            localPlatform = SyncPlatform.DESKTOP,
            storeFile = File(desktopDir, "sync.json"),
            profileDir = desktopProfileDir,
            scope = desktopScope,
            defaultDeviceName = "Desk Linux",
            serverEnabled = true,
            preferredPort = 0,
            discoveryPort = 0,
            hostCandidatesProvider = { listOf("127.0.0.1") },
        )
        val androidSync = WifiSyncEngine(
            localPlatform = SyncPlatform.ANDROID,
            storeFile = File(androidDir, "sync.json"),
            profileDir = File(androidDir, "profile"),
            scope = androidScope,
            defaultDeviceName = "Pixel Test",
            serverEnabled = false,
            preferredPort = 0,
            discoveryPort = 0,
            hostCandidatesProvider = { listOf("127.0.0.1") },
        )

        val desktopSettings = SettingsStore(File(desktopDir, "settings.json"))
        desktopSettings.save(
            AppSettings(
                onboarded = true,
                profileName = "Dodo",
                avatar = desktopAvatarFile.toURI().toString(),
                favouriteArtists = listOf("Daft Punk", "Radiohead"),
                favouriteSongs = listOf(t1),
                dislikedArtists = listOf("NoiseBot"),
                colorPreset = ColorPreset.CYAN,
            ),
        )
        val desktopStats = ListeningStats(ListeningStore(File(desktopDir, "listening.json")))
        desktopStats.count(t1, 120_000L, "Night Drive")
        desktopStats.flush()
        val desktopLibrary = PlaylistLibrary(PlaylistStore(File(desktopDir, "playlists.json")), clock = { System.currentTimeMillis() })
        desktopLibrary.toggleLiked(t1)
        val desktopMix = desktopLibrary.create("Night Drive")
        desktopLibrary.addTracks(desktopMix.id, listOf(t1, t2))

        val desktopCoordinator = PlaybackCoordinator(
            providers = listOf(desktopProvider),
            scope = desktopScope,
            settingsStore = desktopSettings,
            stats = desktopStats,
            sync = desktopSync,
        )

        // Fresh un-onboarded Android install
        val androidSettings = SettingsStore(File(androidDir, "settings.json"))
        val androidStats = ListeningStats(ListeningStore(File(androidDir, "listening.json")))
        val androidLibrary = PlaylistLibrary(PlaylistStore(File(androidDir, "playlists.json")), clock = { System.currentTimeMillis() })
        val androidCoordinator = PlaybackCoordinator(
            providers = listOf(androidProvider),
            scope = androidScope,
            settingsStore = androidSettings,
            stats = androidStats,
            sync = androidSync,
        )

        try {
            desktopSync.attach(desktopCoordinator, desktopLibrary)
            androidSync.attach(androidCoordinator, androidLibrary)
            delay(150)

            // 1. Desktop starts QR pairing offer; Android scans & pairs
            val offer = desktopSync.startPairingOffer()
            assertNotNull(offer)
            val pairResult = androidSync.pairWithCode(offer!!.code)
            assertTrue(pairResult.isSuccess, "Pairing failed: ${pairResult.exceptionOrNull()?.message}")

            // 2. Verify full profile, avatar binary, taste, playlists, and listening synced to Android!
            waitUntil {
                androidCoordinator.settings.value.profileName == "Dodo" &&
                    androidCoordinator.settings.value.avatar != null &&
                    androidLibrary.playlists.value.any { it.name == "Night Drive" } &&
                    androidCoordinator.stats.log.value.totalMs == 120_000L &&
                    androidSync.onboardingSync.value != null
            }
            assertEquals(ColorPreset.CYAN, androidCoordinator.settings.value.colorPreset)
            assertEquals(listOf("Daft Punk", "Radiohead"), androidCoordinator.settings.value.favouriteArtists)
            assertEquals(listOf("NoiseBot"), androidCoordinator.settings.value.dislikedArtists)
            assertTrue(androidLibrary.isLiked(t1))
            val syncedAvatarFile = File(URI(androidCoordinator.settings.value.avatar!!))
            assertTrue(syncedAvatarFile.isFile)
            assertArrayEquals(desktopAvatarBytes, syncedAvatarFile.readBytes())
            assertTrue(androidSync.onboardingSync.value!!.hadPeerProfile)

            // One-time QR offer must be invalidated after pairing!
            assertEquals(null, desktopSync.pairingOffer.value)

            // Android completes onboarding
            androidCoordinator.setOnboarded(true)

            // 3. Bidirectional sync: Android likes t3, adds a playlist, listens 60s -> Desktop gets exact total 180s (no double count!)
            androidLibrary.toggleLiked(t3)
            val phoneList = androidLibrary.create("Commute")
            androidLibrary.addTracks(phoneList.id, listOf(t3))
            androidStats.count(t3, 60_000L, "Commute")
            androidStats.flush()
            androidSync.syncNow()

            waitUntil {
                desktopLibrary.isLiked(t3) &&
                    desktopLibrary.playlists.value.any { it.name == "Commute" } &&
                    desktopCoordinator.stats.log.value.totalMs == 180_000L
            }
            // Repeated syncNow must stay strictly idempotent (still 180_000ms)
            desktopSync.syncNow()
            androidSync.syncNow()
            delay(250)
            assertEquals(180_000L, desktopCoordinator.stats.log.value.totalMs)
            assertEquals(180_000L, androidCoordinator.stats.log.value.totalMs)

            // 4. Live remote playback control: Desktop plays t1 -> Android sees it and pauses/resumes/skips/seeks/adjusts volume!
            desktopCoordinator.play(t1, listOf(t1, t2, t3), from = "Night Drive")
            waitUntil {
                androidSync.activeRemote.value?.track?.key == t1.key &&
                    androidSync.activeRemote.value?.isPlaying == true
            }

            // Pause Desktop from Android
            assertTrue(androidSync.sendCommand(desktopSync.localDeviceId, RemoteCommand.Pause).isSuccess)
            waitUntil { desktopCoordinator.snapshot.value?.isPlaying == false && androidSync.activeRemote.value?.isPlaying == false }

            // Resume + Seek + Volume + Next on Desktop from Android
            assertTrue(androidSync.sendCommand(desktopSync.localDeviceId, RemoteCommand.Play).isSuccess)
            waitUntil { desktopCoordinator.snapshot.value?.isPlaying == true }
            assertTrue(androidSync.sendCommand(desktopSync.localDeviceId, RemoteCommand.Seek(42_000L)).isSuccess)
            waitUntil { (desktopCoordinator.snapshot.value?.positionMs ?: 0L) >= 40_000L }
            assertTrue(androidSync.sendCommand(desktopSync.localDeviceId, RemoteCommand.SetVolume(0.45f)).isSuccess)
            waitUntil { kotlin.math.abs(desktopCoordinator.settings.value.volume - 0.45f) < 0.02f }
            // Android's own local volume MUST NOT have been overwritten!
            assertEquals(0.85f, androidCoordinator.settings.value.volume, 0.02f)

            assertTrue(androidSync.sendCommand(desktopSync.localDeviceId, RemoteCommand.Next).isSuccess)
            waitUntil { desktopCoordinator.nowPlaying.value?.track?.key == t2.key }
            waitUntil { androidSync.activeRemote.value?.track?.key == t2.key }

            // 5. Playback handoff: Android pulls playback from Desktop ("Continue here")
            assertTrue(androidSync.handoffToHere(desktopSync.localDeviceId).isSuccess)
            waitUntil {
                androidCoordinator.snapshot.value?.isPlaying == true &&
                    androidCoordinator.snapshot.value?.track?.key == t2.key &&
                    desktopCoordinator.snapshot.value?.isPlaying == false
            }

            // 6. Auto-pause peer: Desktop starts playing t3 locally -> Android auto-pauses!
            desktopCoordinator.play(t3, listOf(t3))
            waitUntil {
                desktopCoordinator.snapshot.value?.isPlaying == true &&
                    androidCoordinator.snapshot.value?.isPlaying == false
            }

            // 6b. Push handoff: Desktop sends playback back to Android!
            assertTrue(desktopSync.handoffToPeer(androidSync.localDeviceId).isSuccess)
            waitUntil {
                androidCoordinator.snapshot.value?.isPlaying == true &&
                    androidCoordinator.snapshot.value?.track?.key == t3.key &&
                    desktopCoordinator.snapshot.value?.isPlaying == false
            }

            // 6c. Reverse push handoff: Android sends playback BACK to Desktop (both devices queued)!
            assertTrue(androidSync.handoffToPeer(desktopSync.localDeviceId).isSuccess)
            waitUntil {
                desktopCoordinator.snapshot.value?.isPlaying == true &&
                    desktopCoordinator.snapshot.value?.track?.key == t3.key &&
                    androidCoordinator.snapshot.value?.isPlaying == false
            }

            // 6d. Lock / wake foreground cycle keeps the session healthy and connected!
            androidSync.onForegroundChanged(false)
            delay(150)
            androidSync.onForegroundChanged(true)
            delay(300)
            assertTrue(androidSync.peers.value.any { it.connected })
            assertTrue(desktopSync.peers.value.any { it.connected })

            // 6e. Device-local playlists stay local and never pollute the paired device!
            val localOnlyTrack = Track(ProviderId.LOCAL, "/nonexistent/pc/only/demo.mp3", "Secret Demo", "Local Band", durationMs = 120_000L)
            desktopLibrary.add(
                name = "PC Local Folder",
                tracks = listOf(localOnlyTrack),
                source = app.valen.core.PlaylistSource(provider = ProviderId.LOCAL, playlistId = "/nonexistent/pc/only"),
            )
            desktopLibrary.toggleLiked(localOnlyTrack)
            assertTrue(desktopSync.syncNow().isSuccess)
            delay(400)
            assertFalse(androidLibrary.playlists.value.any { it.name == "PC Local Folder" })
            assertFalse(androidLibrary.playlists.value.firstOrNull { it.isLiked }?.tracks?.any { it.provider == ProviderId.LOCAL } == true)
            // Desktop still keeps its own local folder playlist and local liked track intact!
            assertTrue(desktopLibrary.playlists.value.any { it.name == "PC Local Folder" })
            assertTrue(desktopLibrary.playlists.value.firstOrNull { it.isLiked }?.tracks?.any { it.key == localOnlyTrack.key } == true)

            // 7. Clear Data on Android unpairs safely and NEVER wipes Desktop's playlists/profile/history!
            androidCoordinator.clearData()
            waitUntil { androidSync.peers.value.isEmpty() && desktopSync.peers.value.isEmpty() }
            assertEquals("Dodo", desktopCoordinator.settings.value.profileName)
            assertTrue(desktopLibrary.playlists.value.any { it.name == "Night Drive" })
            assertTrue(desktopCoordinator.stats.log.value.totalMs >= 180_000L)
            assertFalse(androidCoordinator.settings.value.onboarded)
        } finally {
            desktopSync.close()
            androidSync.close()
            desktopScope.cancel()
            androidScope.cancel()
        }
    }
}
