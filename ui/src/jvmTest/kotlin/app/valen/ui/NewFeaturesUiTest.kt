/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import app.valen.core.AudioSignalInfo
import app.valen.core.EditableTags
import app.valen.core.FolderFilterPrefs
import app.valen.core.FolderListing
import app.valen.core.FolderSummary
import app.valen.core.ListeningStats
import app.valen.core.ListeningStore
import app.valen.core.LocalFolderCatalog
import app.valen.core.MusicProvider
import app.valen.core.NowPlayingStyle
import app.valen.core.PlaybackCoordinator
import app.valen.core.PlayerSnapshot
import app.valen.core.PlaylistLibrary
import app.valen.core.PlaylistManager
import app.valen.core.PlaylistStore
import app.valen.core.ProviderEvent
import app.valen.core.ProviderId
import app.valen.core.RadioCatalog
import app.valen.core.RadioStation
import app.valen.core.SessionState
import app.valen.core.SignalSourceType
import app.valen.core.SoundEffects
import app.valen.core.SponsorBlockCatalog
import app.valen.core.SponsorCategory
import app.valen.core.SponsorSegment
import app.valen.core.TagEditorController
import app.valen.core.TagMatchCandidate
import app.valen.core.Track
import app.valen.core.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class NewFeaturesUiTest {

    private class StubProvider(override val id: ProviderId) : MusicProvider {
        override val session = MutableStateFlow<SessionState>(SessionState.Connected("tester"))
        override val player = MutableStateFlow<PlayerSnapshot?>(null)
        override val events = MutableSharedFlow<ProviderEvent>(extraBufferCapacity = 8)
        override val effectSupport = app.valen.core.EffectSupport.Full
        override suspend fun connect() {}
        override suspend fun disconnect() {}
        override suspend fun search(query: String, limit: Int) = listOf(
            Track(id, "t1", "Instant Crush", "Daft Punk", "Random Access Memories", durationMs = 337_000L),
            Track(id, "t2", "Digital Love", "Daft Punk", "Discovery", durationMs = 301_000L),
        )
        override suspend fun play(track: Track, startMs: Long) {
            player.value = PlayerSnapshot(
                track = track,
                isPlaying = true,
                positionMs = startMs,
                durationMs = track.durationMs,
                signal = AudioSignalInfo(
                    codec = "FLAC",
                    container = "FLAC",
                    bitrateKbps = 1042,
                    sampleRateHz = 96_000,
                    bitDepth = 24,
                    channels = 2,
                    lossless = true,
                    sourceType = SignalSourceType.LOCAL_FILE,
                    outputSink = "ffplay · SDL audio",
                ),
            )
        }
        override suspend fun pause() { player.value = player.value?.copy(isPlaying = false) }
        override suspend fun resume() { player.value = player.value?.copy(isPlaying = true) }
        override suspend fun seek(positionMs: Long) { player.value = player.value?.copy(positionMs = positionMs) }
        override suspend fun setVolume(volume: Float) {}
        override suspend fun close() {}
    }

    private fun testCoordinator(scope: CoroutineScope): Pair<PlaybackCoordinator, PlaylistManager> {
        val radio = object : RadioCatalog {
            private val sample = listOf(
                RadioStation("r1", "FIP Radio", "https://example.test/fip.aac", country = "France", tags = listOf("jazz", "eclectic"), codec = "AAC", bitrateKbps = 192),
                RadioStation("r2", "SomaFM Groove Salad", "https://example.test/gs.mp3", country = "USA", tags = listOf("ambient", "chill"), codec = "MP3", bitrateKbps = 128),
            )
            override suspend fun topStations(limit: Int) = sample
            override suspend fun search(query: String, tag: String?, country: String?, limit: Int) = sample.filter { query.isBlank() || query.lowercase() in it.name.lowercase() }
            override suspend fun byTag(tag: String, limit: Int) = sample
        }
        val folders = object : LocalFolderCatalog {
            override suspend fun rootFolders(filter: FolderFilterPrefs) = listOf(
                FolderSummary("/music/Daft Punk", "Daft Punk", directTrackCount = 2, subfolderCount = 1, totalTrackCount = 4),
            )
            override suspend fun listFolder(path: String, filter: FolderFilterPrefs) = FolderListing(
                path = path,
                name = path.substringAfterLast('/'),
                parentPath = if (path == "/music/Daft Punk") null else "/music/Daft Punk",
                subfolders = emptyList(),
                tracks = listOf(Track(ProviderId.LOCAL, "$path/track.flac", "Voyager", "Daft Punk", "Discovery", durationMs = 227_000L)),
            )
            override suspend fun collectTracks(path: String, recursive: Boolean, filter: FolderFilterPrefs) =
                listOf(Track(ProviderId.LOCAL, "$path/track.flac", "Voyager", "Daft Punk", "Discovery", durationMs = 227_000L))
        }
        val tagEditor = object : TagEditorController {
            override suspend fun readTags(path: String) = Result.success(
                EditableTags(path = path, title = "Voyager", artist = "Daft Punk", album = "Discovery", year = "2001", genre = "Electronic", formatLabel = "FLAC"),
            )
            override suspend fun writeTags(tags: EditableTags) = Result.success(
                Track(ProviderId.LOCAL, tags.path, tags.title, tags.artist, tags.album.ifBlank { null }, durationMs = 227_000L),
            )
            override suspend fun lookupAutoTags(title: String, artist: String, durationMs: Long) = Result.success(
                listOf(TagMatchCandidate("Voyager", "Daft Punk", "Discovery", "Daft Punk", "2001", "10", "1", "Electronic", score = 98)),
            )
            override suspend fun fetchCoverBytes(url: String) = Result.failure<ByteArray>(IllegalStateException("offline"))
        }
        val sb = object : SponsorBlockCatalog {
            override suspend fun segmentsFor(videoId: String, categories: Set<SponsorCategory>) = listOf(
                SponsorSegment("seg1", SponsorCategory.INTRO, 0L, 12_000L),
            )
        }
        val providers = listOf(StubProvider(ProviderId.YOUTUBE_MUSIC), StubProvider(ProviderId.LOCAL))
        val coordinator = PlaybackCoordinator(
            providers = providers,
            scope = scope,
            settingsStore = SettingsStore(read = { """{"onboarded":true,"normalizeVolume":false}""" }, write = {}),
            stats = ListeningStats(ListeningStore.None),
            sponsorBlock = sb,
            radio = radio,
            folders = folders,
            tagEditor = tagEditor,
        )
        val playlists = PlaylistManager(
            library = PlaylistLibrary(PlaylistStore(read = { null }, write = {})),
            search = { _, _, _ -> emptyList() },
            playable = { true },
        )
        return coordinator to playlists
    }

    @Test
    fun `signal path inspector, extended player modes, radio, folders, and rules compose cleanly`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val (coordinator, playlists) = testCoordinator(scope)
            runBlocking {
                val t = Track(ProviderId.YOUTUBE_MUSIC, "t1", "Instant Crush", "Daft Punk", "Random Access Memories", durationMs = 337_000L)
                coordinator.play(t, listOf(t))
            }
            // 1. Deck mode + Song Menu cleanup (no Sound row, Romanize inside Translate, Signal path opens)
            coordinator.setNowPlayingStyle(NowPlayingStyle.DECK)
            runSkikoComposeUiTest(size = Size(1600f, 900f)) {
                mainClock.autoAdvance = false
                setContent { ValenApp(coordinator, playlists, "now-playing") }
                mainClock.advanceTimeBy(800L)
                onNodeWithText("Instant Crush").assertExists()
                onNodeWithContentDescription("Playback source YouTube Music. Tap to switch").assertExists()
                onNodeWithContentDescription("Lyric poster").assertExists()
                onNodeWithContentDescription("More").performClick()
                mainClock.advanceTimeBy(600L)
                onNodeWithText("Sound").assertDoesNotExist()
                onNodeWithText("Romanize lyrics").assertDoesNotExist()
                onNodeWithText("Translate lyrics").performClick()
                mainClock.advanceTimeBy(500L)
                onNodeWithText("Romanize lyrics").assertExists()
                onNodeWithContentDescription("Back").performClick()
                mainClock.advanceTimeBy(500L)
                onNodeWithText("Signal path").performClick()
                mainClock.advanceTimeBy(1200L)
                onNodeWithText("Signal path").assertExists()
                onNodeWithText("Bit-perfect").assertExists()
            }

            // 1b. Immersive stage 3D Spray Can + Loop Tape + Podcast menu page
            coordinator.setNowPlayingStyle(NowPlayingStyle.IMMERSIVE)
            runSkikoComposeUiTest(size = Size(1600f, 900f)) {
                mainClock.autoAdvance = false
                setContent { ValenApp(coordinator, playlists, "now-playing") }
                mainClock.advanceTimeBy(800L)
                onNodeWithContentDescription("Audio quality FLAC, 96 kHz · 24b, Bit-perfect. Inspect signal path").performClick()
                mainClock.advanceTimeBy(1400L)
                onNodeWithText("Signal path").assertExists()
                onNodeWithContentDescription("Close signal path").performClick()
                mainClock.advanceTimeBy(600L)
                // Open A–B Loop Tape from Song Menu
                onNodeWithContentDescription("More").performClick()
                mainClock.advanceTimeBy(600L)
                onNodeWithText("A–B loop").performClick()
                mainClock.advanceTimeBy(600L)
                onNodeWithText("Set A").assertExists()
                onNodeWithText("Set B").assertExists()
                onNodeWithContentDescription("Close A–B loop").performClick()
                mainClock.advanceTimeBy(500L)
                // Open Podcast sub-page with Ruler speed tape & bookmark action
                onNodeWithContentDescription("More").performClick()
                mainClock.advanceTimeBy(600L)
                onNodeWithText("Podcast").performClick()
                mainClock.advanceTimeBy(600L)
                onNodeWithText("Podcast mode").assertExists()
                onNodeWithText("Voice boost").assertExists()
                onNodeWithText("Trim silence").assertExists()
            }

            // 2. Bedside mode (giant odometer clock + 96dp draining sleep ring)
            coordinator.setNowPlayingStyle(NowPlayingStyle.BEDSIDE)
            runSkikoComposeUiTest(size = Size(1600f, 900f)) {
                mainClock.autoAdvance = false
                setContent { ValenApp(coordinator, playlists, "now-playing") }
                mainClock.advanceTimeBy(1200L)
                onNodeWithText("Instant Crush").assertExists()
                onNodeWithContentDescription("Playback source YouTube Music. Tap to switch").assertExists()
                onNodeWithContentDescription("Queue").assertExists()
                onNodeWithContentDescription("Sleep timer off. Tap to set").assertExists()
            }

            // 3. Drive mode
            coordinator.setNowPlayingStyle(NowPlayingStyle.DRIVE)
            runSkikoComposeUiTest(size = Size(390f, 844f)) {
                mainClock.autoAdvance = false
                setContent { ValenApp(coordinator, playlists, "now-playing") }
                mainClock.advanceTimeBy(800L)
                onAllNodesWithText("Instant Crush").onFirst().assertExists()
                onNodeWithContentDescription("Playback source YouTube Music. Tap to switch").assertExists()
                onNodeWithContentDescription("Drive tools").assertExists()
                onNodeWithText("Queue").assertExists()
            }

            // 4. Radio screen + unified ChipRow genre switching + LinkField stream input
            runSkikoComposeUiTest(size = Size(1600f, 900f)) {
                mainClock.autoAdvance = false
                setContent { ValenApp(coordinator, playlists, "radio") }
                mainClock.advanceTimeBy(800L)
                onNodeWithText("Radio").assertExists()
                onNodeWithText("FIP Radio").assertExists()
                onNodeWithText("Add stream").performClick()
                mainClock.advanceTimeBy(500L)
                onNodeWithText("Paste a stream link").assertExists()
                onNodeWithText("Electronic").performClick()
                mainClock.advanceTimeBy(600L)
                onNodeWithText("Electronic stations").assertExists()
            }

            // 5. Folders screen (fanned sleeves + Scanned toggle with marker strike)
            runSkikoComposeUiTest(size = Size(1600f, 900f)) {
                mainClock.autoAdvance = false
                setContent { ValenApp(coordinator, playlists, "folders") }
                mainClock.advanceTimeBy(800L)
                onNodeWithText("Folders").assertExists()
                onNodeWithText("Daft Punk").assertExists()
                onNodeWithContentDescription("Scanned Daft Punk").assertExists()
            }

            // 6. Smart Rules plain sentences + Odometer match count
            runSkikoComposeUiTest(size = Size(1600f, 900f)) {
                mainClock.autoAdvance = false
                setContent { ValenApp(coordinator, playlists, "mix") }
                mainClock.advanceTimeBy(800L)
                onNodeWithText("By rules").performClick()
                mainClock.advanceTimeBy(600L)
                onNodeWithText("Songs where").assertExists()
                onNodeWithText("Add rule").performClick()
                mainClock.advanceTimeBy(600L)
                onNodeWithText("and").assertExists()
            }
        } finally {
            scope.cancel()
        }
    }
}
