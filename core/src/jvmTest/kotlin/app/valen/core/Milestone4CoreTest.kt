/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class Milestone4CoreTest {
    @Test
    fun parseExternalPlaylistLinkRecognizesAppleMusicAndDeezer() {
        val apple = parseExternalPlaylistLink("https://music.apple.com/us/playlist/today-hits/pl.f4d106fed2bd41149aaacabb233eb5eb")
        assertNotNull(apple)
        assertEquals(ExternalPlaylistHost.APPLE_MUSIC, apple!!.host)
        assertEquals("playlist", apple.kind)

        val deezer = parseExternalPlaylistLink("https://www.deezer.com/en/playlist/123456789")
        assertNotNull(deezer)
        assertEquals(ExternalPlaylistHost.DEEZER, deezer!!.host)
        assertEquals("123456789", deezer.id)
    }

    @Test
    fun csvTransferRoundtripPreservesQuotedFields() {
        val playlist = Playlist(
            id = "p1",
            name = "Mix",
            tracks = listOf(
                Track(ProviderId.YOUTUBE_MUSIC, "1", "Hello, \"World\"", "Artist A, B", album = "Album, Vol. 1", durationMs = 215_000L),
            ),
        )
        val csv = CsvTransfer.export(playlist)
        val parsed = CsvTransfer.parse("Mix", csv)
        assertEquals(1, parsed.tracks.size)
        assertEquals("Hello, \"World\"", parsed.tracks[0].title)
        assertEquals("Artist A, B", parsed.tracks[0].artist)
        assertEquals("Album, Vol. 1", parsed.tracks[0].album)
        assertEquals(215_000L, parsed.tracks[0].durationMs)
    }

    @Test
    fun transferArchiveStripsSecretsAndRestoresSafeFiles(@TempDir dir: File) {
        val configDir = File(dir, "config").apply { mkdirs() }
        val dataDir = File(dir, "data").apply { mkdirs() }
        File(dataDir, "playlists.json").writeText("""[{"id":"1","name":"Test"}]""")
        File(configDir, "settings.json").writeText(
            """{"volume":0.8,"accessToken":"SECRET_TOK","apiSecret":"SECRET_SEC","crossfadeMs":4000}""",
        )

        val zip = File(dir, "backup.zip")
        val exported = TransferArchive.exportZip(zip, configDir, dataDir)
        assertEquals(2, exported)

        val restoreConfig = File(dir, "restore-config").apply { mkdirs() }
        val restoreData = File(dir, "restore-data").apply { mkdirs() }
        val restored = TransferArchive.restoreZip(zip, restoreConfig, restoreData)
        assertEquals(2, restored)

        val restoredSettings = File(restoreConfig, "settings.json").readText()
        assertFalse("SECRET_TOK" in restoredSettings)
        assertFalse("SECRET_SEC" in restoredSettings)
        assertTrue("4000" in restoredSettings)
    }

    @Test
    fun crossmixPlannerRespectsGaplessAlbumsAndCalculatesOverlap() {
        val a = Track(ProviderId.YOUTUBE_MUSIC, "1", "Track 1", "Artist", album = "Same Album", durationMs = 200_000L)
        val b = Track(ProviderId.YOUTUBE_MUSIC, "2", "Track 2", "Artist", album = "Same Album", durationMs = 200_000L)
        val c = Track(ProviderId.YOUTUBE_MUSIC, "3", "Track 3", "Other", album = "Different Album", durationMs = 200_000L)

        val sameAlbumPlan = CrossmixPlanner.plan(a, b, crossfadeMs = 4_000, crossmix = true)
        assertEquals(0, sameAlbumPlan.overlapMs)

        val sameAlbumAllowed = CrossmixPlanner.plan(a, b, crossfadeMs = 4_000, crossmix = true, preserveGaplessAlbums = false)
        assertEquals(4_000, sameAlbumAllowed.overlapMs)
        assertEquals(196_000L, sameAlbumAllowed.startFadeOutAtMs)

        val crossPlan = CrossmixPlanner.plan(a, c, crossfadeMs = 4_000, crossmix = true)
        assertEquals(4_000, crossPlan.overlapMs)
        assertEquals(196_000L, crossPlan.startFadeOutAtMs)
    }

    @Test
    fun playbackCoordinatorTriggersCrossfadeBeforeTrackEnd() = kotlinx.coroutines.runBlocking<Unit> {
        val crossfaded = java.util.concurrent.CopyOnWriteArrayList<Pair<String, Int>>()
        val fake = object : MusicProvider {
            override val id = ProviderId.YOUTUBE_MUSIC
            private val _session = kotlinx.coroutines.flow.MutableStateFlow<SessionState>(SessionState.Connected("u"))
            override val session: kotlinx.coroutines.flow.StateFlow<SessionState> = _session
            private val _player = kotlinx.coroutines.flow.MutableStateFlow<PlayerSnapshot?>(null)
            override val player: kotlinx.coroutines.flow.StateFlow<PlayerSnapshot?> = _player
            private val _events = kotlinx.coroutines.flow.MutableSharedFlow<ProviderEvent>(extraBufferCapacity = 4)
            override val events: kotlinx.coroutines.flow.SharedFlow<ProviderEvent> = _events
            override suspend fun connect() {}
            override suspend fun disconnect() {}
            override suspend fun close() {}
            override suspend fun search(query: String, limit: Int): List<Track> = emptyList()
            override suspend fun play(track: Track, startMs: Long) {
                _player.value = PlayerSnapshot(track = track, isPlaying = true, positionMs = 197_000L, durationMs = 200_000L)
            }
            override suspend fun crossfadeTo(track: Track, durationMs: Int) {
                crossfaded += track.id to durationMs
                _player.value = PlayerSnapshot(track = track, isPlaying = true, positionMs = 0L, durationMs = 200_000L)
            }
            override suspend fun pause() {}
            override suspend fun resume() {}
            override suspend fun seek(positionMs: Long) {}
            override suspend fun setVolume(volume: Float) {}
        }
        val t1 = Track(ProviderId.YOUTUBE_MUSIC, "t1", "Song 1", "Artist A", album = "Album 1", durationMs = 200_000L)
        val t2 = Track(ProviderId.YOUTUBE_MUSIC, "t2", "Song 2", "Artist B", album = "Album 2", durationMs = 200_000L)
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        val coord = PlaybackCoordinator(
            providers = listOf(fake),
            scope = scope,
            settingsStore = SettingsStore(read = { """{"crossfadeMs":4000,"crossmix":true}""" }, write = {}),
        )
        coord.play(t1, listOf(t1, t2))
        val deadline = System.currentTimeMillis() + 3_000L
        while (crossfaded.isEmpty() && System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(50L)
        }
        assertEquals(listOf("t2" to 4_000), crossfaded)
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    @Test
    fun switchPlaybackSourcePreservesPositionAndLeavesCurrentPlayingWhenUnmatched() = kotlinx.coroutines.runBlocking<Unit> {
        val played = java.util.concurrent.CopyOnWriteArrayList<Pair<String, Long>>()
        var stoppedSource = false
        val t1 = Track(ProviderId.YOUTUBE_MUSIC, "yt1", "Blue Monday", "New Order", durationMs = 240_000L)
        val scMatch = Track(ProviderId.SOUNDCLOUD, "sc1", "Blue Monday", "New Order", durationMs = 240_000L)

        val ytProvider = object : MusicProvider {
            override val id = ProviderId.YOUTUBE_MUSIC
            private val _session = kotlinx.coroutines.flow.MutableStateFlow<SessionState>(SessionState.Connected("u"))
            override val session: kotlinx.coroutines.flow.StateFlow<SessionState> = _session
            private val _player = kotlinx.coroutines.flow.MutableStateFlow<PlayerSnapshot?>(null)
            override val player: kotlinx.coroutines.flow.StateFlow<PlayerSnapshot?> = _player
            private val _events = kotlinx.coroutines.flow.MutableSharedFlow<ProviderEvent>(extraBufferCapacity = 4)
            override val events: kotlinx.coroutines.flow.SharedFlow<ProviderEvent> = _events
            override suspend fun connect() {}
            override suspend fun disconnect() {}
            override suspend fun close() {}
            override suspend fun search(query: String, limit: Int): List<Track> = emptyList()
            override suspend fun play(track: Track, startMs: Long) {
                played += "${track.provider.name}:${track.id}" to startMs
                _player.value = PlayerSnapshot(track = track, isPlaying = true, positionMs = 42_500L, durationMs = track.durationMs)
            }
            override suspend fun stop() { stoppedSource = true }
            override suspend fun pause() {}
            override suspend fun resume() {}
            override suspend fun seek(positionMs: Long) {}
            override suspend fun setVolume(volume: Float) {}
        }

        var returnMatch = false
        val scProvider = object : MusicProvider {
            override val id = ProviderId.SOUNDCLOUD
            private val _session = kotlinx.coroutines.flow.MutableStateFlow<SessionState>(SessionState.Connected("u"))
            override val session: kotlinx.coroutines.flow.StateFlow<SessionState> = _session
            private val _player = kotlinx.coroutines.flow.MutableStateFlow<PlayerSnapshot?>(null)
            override val player: kotlinx.coroutines.flow.StateFlow<PlayerSnapshot?> = _player
            private val _events = kotlinx.coroutines.flow.MutableSharedFlow<ProviderEvent>(extraBufferCapacity = 4)
            override val events: kotlinx.coroutines.flow.SharedFlow<ProviderEvent> = _events
            override suspend fun connect() {}
            override suspend fun disconnect() {}
            override suspend fun close() {}
            override suspend fun search(query: String, limit: Int): List<Track> =
                if (returnMatch) listOf(scMatch) else emptyList()
            override suspend fun play(track: Track, startMs: Long) {
                played += "${track.provider.name}:${track.id}" to startMs
                _player.value = PlayerSnapshot(track = track, isPlaying = true, positionMs = startMs, durationMs = track.durationMs)
            }
            override suspend fun pause() {}
            override suspend fun resume() {}
            override suspend fun seek(positionMs: Long) {}
            override suspend fun setVolume(volume: Float) {}
        }

        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        val coord = PlaybackCoordinator(
            providers = listOf(ytProvider, scProvider),
            scope = scope,
            settingsStore = SettingsStore(read = { "{}" }, write = {}),
        )
        coord.play(t1, listOf(t1))
        kotlinx.coroutines.delay(350L)

        // When unmatched, current playback must not be stopped or interrupted
        coord.switchPlaybackSource(ProviderId.SOUNDCLOUD)
        assertEquals(false, stoppedSource)
        assertEquals(ProviderId.YOUTUBE_MUSIC, coord.snapshot.value?.track?.provider)

        // When matched, switches cleanly to SoundCloud at the current position
        returnMatch = true
        coord.switchPlaybackSource(ProviderId.SOUNDCLOUD)
        assertEquals(ProviderId.SOUNDCLOUD, coord.snapshot.value?.track?.provider)
        assertEquals(true, played.any { it.first == "SOUNDCLOUD:sc1" && it.second >= 42_500L })
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    @Test
    fun manualNextBlendsWhenCrossfadeEnabledAndHardCutsWhenOff() = kotlinx.coroutines.runBlocking<Unit> {
        val crossfaded = java.util.concurrent.CopyOnWriteArrayList<Pair<String, Int>>()
        val hardPlayed = java.util.concurrent.CopyOnWriteArrayList<String>()
        val fake = object : MusicProvider {
            override val id = ProviderId.YOUTUBE_MUSIC
            private val _session = kotlinx.coroutines.flow.MutableStateFlow<SessionState>(SessionState.Connected("u"))
            override val session: kotlinx.coroutines.flow.StateFlow<SessionState> = _session
            private val _player = kotlinx.coroutines.flow.MutableStateFlow<PlayerSnapshot?>(null)
            override val player: kotlinx.coroutines.flow.StateFlow<PlayerSnapshot?> = _player
            private val _events = kotlinx.coroutines.flow.MutableSharedFlow<ProviderEvent>(extraBufferCapacity = 4)
            override val events: kotlinx.coroutines.flow.SharedFlow<ProviderEvent> = _events
            override suspend fun connect() {}
            override suspend fun disconnect() {}
            override suspend fun close() {}
            override suspend fun search(query: String, limit: Int): List<Track> = emptyList()
            override suspend fun play(track: Track, startMs: Long) {
                hardPlayed += track.id
                _player.value = PlayerSnapshot(track = track, isPlaying = true, positionMs = 15_000L, durationMs = 200_000L)
            }
            override suspend fun crossfadeTo(track: Track, durationMs: Int) {
                crossfaded += track.id to durationMs
                _player.value = PlayerSnapshot(track = track, isPlaying = true, positionMs = 0L, durationMs = 200_000L)
            }
            override suspend fun pause() {}
            override suspend fun resume() {}
            override suspend fun seek(positionMs: Long) {}
            override suspend fun setVolume(volume: Float) {}
        }

        val t1 = Track(ProviderId.YOUTUBE_MUSIC, "t1", "Song 1", "Artist A", durationMs = 200_000L)
        val t2 = Track(ProviderId.YOUTUBE_MUSIC, "t2", "Song 2", "Artist B", durationMs = 200_000L)
        val t3 = Track(ProviderId.YOUTUBE_MUSIC, "t3", "Song 3", "Artist C", durationMs = 200_000L)
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        val coord = PlaybackCoordinator(
            providers = listOf(fake),
            scope = scope,
            settingsStore = SettingsStore(read = { """{"crossfadeMode":"MANUAL","crossfadeMs":5000}""" }, write = {}),
        )
        coord.play(t1, listOf(t1, t2, t3))
        kotlinx.coroutines.delay(350L)

        // With crossfade on and playing, manual next blends up to 3 s
        coord.next()
        assertEquals(listOf("t2" to 3_000), crossfaded)

        // Turning crossfade off makes next() hard-cut via play()
        coord.setCrossfadeMode(CrossfadeMode.OFF)
        coord.next()
        assertEquals(listOf("t1", "t3"), hardPlayed)
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }
}
