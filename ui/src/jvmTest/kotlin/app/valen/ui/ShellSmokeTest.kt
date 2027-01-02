/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import app.valen.core.SleepTimer
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import app.valen.core.MusicProvider
import app.valen.core.ArtistCatalog
import app.valen.core.ArtistFollows
import app.valen.core.ArtistProfile
import app.valen.core.PlaylistLink
import app.valen.core.Release
import app.valen.core.ReleaseKind
import app.valen.core.ReleaseTracks
import app.valen.core.ServiceArtist
import app.valen.core.ServicePlaylist
import app.valen.core.SocialAccountKind
import app.valen.core.SocialPerson
import app.valen.core.SocialPlaylist
import app.valen.core.SocialProfile
import app.valen.core.SocialProfileCatalog
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import app.valen.core.EffectSupport
import app.valen.core.PlaybackCoordinator
import app.valen.core.PlaylistLibrary
import app.valen.core.PlaylistManager
import app.valen.core.PlaylistStore
import app.valen.core.PlayerSnapshot
import app.valen.core.ProviderEvent
import app.valen.core.ProviderId
import app.valen.core.SessionState
import app.valen.core.SettingsStore
import app.valen.core.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The shell, driven the way a person drives it, against services that answer instantly and need
 * no network: every screen at every width, then a walk through search, play, queue, stage and
 * settings. What it guards is the class of failure a screenshot cannot show: a screen that throws
 * when it is navigated to or away from.
 */
@OptIn(ExperimentalTestApi::class)
class ShellSmokeTest {

    private class FakeProvider(override val id: ProviderId) : MusicProvider, ArtistCatalog, ArtistFollows, SocialProfileCatalog {
        override val provider: ProviderId get() = id

        private var followingBob = false

        override suspend fun followedArtists(): List<String> = when (id) {
            ProviderId.SPOTIFY -> listOf("Night Drive", "Glass Harbour")
            ProviderId.YOUTUBE_MUSIC -> listOf("Neon Coast")
            ProviderId.SOUNDCLOUD -> listOf("Tape Loop")
            ProviderId.LOCAL -> emptyList()
        }

        override suspend fun myProfile(): SocialProfile? = when (id) {
            ProviderId.SPOTIFY -> SocialProfile(
                provider = ProviderId.SPOTIFY,
                id = "dodo",
                name = "dodo986",
                followersCount = 8,
                followingCount = 111,
                publicPlaylists = listOf(
                    SocialPlaylist(
                        provider = ProviderId.SPOTIFY,
                        id = "pub-1",
                        title = "Our Playlist #19",
                        owner = "dodo986",
                        link = PlaylistLink(ProviderId.SPOTIFY, "pub-1", "https://open.spotify.com/playlist/pub-1"),
                    ),
                ),
                isSelf = true,
            )
            ProviderId.YOUTUBE_MUSIC -> SocialProfile(
                provider = ProviderId.YOUTUBE_MUSIC,
                id = "me",
                name = "YouTube Music",
                followingCount = 1,
                isSelf = true,
            )
            else -> null
        }

        override suspend fun userProfile(userId: String): SocialProfile? = if (id == ProviderId.SPOTIFY && userId == "bob") {
            SocialProfile(
                provider = ProviderId.SPOTIFY,
                id = "bob",
                name = "Bob",
                followersCount = 3,
                followingCount = 9,
                publicPlaylists = listOf(
                    SocialPlaylist(
                        provider = ProviderId.SPOTIFY,
                        id = "bob-1",
                        title = "Bob Mix",
                        owner = "Bob",
                        link = PlaylistLink(ProviderId.SPOTIFY, "bob-1", "https://open.spotify.com/playlist/bob-1"),
                    ),
                ),
                isSelf = false,
            )
        } else {
            myProfile()
        }

        override suspend fun followers(userId: String?): List<SocialPerson> = if (id == ProviderId.SPOTIFY) {
            listOf(SocialPerson(ProviderId.SPOTIFY, "alice", "Alice", kind = SocialAccountKind.USER))
        } else {
            emptyList()
        }

        override suspend fun following(userId: String?): List<SocialPerson> = when (id) {
            ProviderId.SPOTIFY -> listOf(
                SocialPerson(ProviderId.SPOTIFY, "nd", "Night Drive", kind = SocialAccountKind.ARTIST),
                SocialPerson(ProviderId.SPOTIFY, "bob", "Bob", kind = SocialAccountKind.USER),
            )
            ProviderId.YOUTUBE_MUSIC -> listOf(
                SocialPerson(ProviderId.YOUTUBE_MUSIC, "nc", "Neon Coast", kind = SocialAccountKind.ARTIST),
            )
            else -> emptyList()
        }

        override suspend fun isFollowingUser(userId: String): Boolean? =
            if (id == ProviderId.SPOTIFY && userId == "bob") followingBob else null

        override suspend fun setFollowingUser(userId: String, follow: Boolean) {
            if (id == ProviderId.SPOTIFY && userId == "bob") followingBob = follow
        }

        /** Every fake service has the same artist, "Night Drive", with its own songs and releases. */
        private val artist = ServiceArtist(id, "${id.name}-nd", "Night Drive")

        override suspend fun findArtists(query: String, limit: Int): List<ServiceArtist> =
            if (query.contains("night", ignoreCase = true)) listOf(artist) else emptyList()

        override suspend fun artist(id: String): ArtistProfile = ArtistProfile(
            artist = artist,
            about = "Night Drive make music for empty motorways at four in the morning. " +
                "Their records are synths, rain and a voice that sounds like a radio in another car.",
            monthlyListeners = if (this.id == ProviderId.SPOTIFY) 1_234_567L else null,
            followers = 98_000L,
            verified = this.id == ProviderId.SPOTIFY,
            topTracks = List(6) { n -> Track(this.id, "nd-${this.id.short}-$n", "Night song $n", "Night Drive", durationMs = 200_000L) },
            releases = listOf(
                Release(this.id, "alb-1", "Headlights", "Night Drive", ReleaseKind.ALBUM, 2024),
                Release(this.id, "alb-2", "Overpass", "Night Drive", ReleaseKind.ALBUM, 2021),
                Release(this.id, "sgl-1", "Exit 14", "Night Drive", ReleaseKind.SINGLE, 2025),
            ),
            playlists = listOf(ServicePlaylist(this.id, "pl-${this.id.short}", "This is Night Drive (${this.id.short})", owner = this.id.label)),
            related = listOf(ServiceArtist(this.id, "rel-1", "Neon Coast"), ServiceArtist(this.id, "rel-2", "Glass Harbour")),
        )

        /** Every service has the album "Headlights" and a playlist of its own for "night". */
        override suspend fun findReleases(query: String, limit: Int): List<Release> =
            if (query.contains("night", ignoreCase = true)) listOf(Release(this.id, "alb-1", "Headlights", "Night Drive", ReleaseKind.ALBUM, 2024)) else emptyList()

        override suspend fun findPlaylists(query: String, limit: Int): List<ServicePlaylist> =
            if (query.contains("night", ignoreCase = true)) {
                listOf(ServicePlaylist(this.id, "spl-${this.id.short}", "Night roads (${this.id.short})", owner = "Someone"))
            } else {
                emptyList()
            }

        override suspend fun release(id: String): ReleaseTracks = ReleaseTracks(
            Release(this.id, id, if (id == "alb-1") "Headlights" else id, "Night Drive"),
            List(5) { n -> Track(this.id, "$id-$n", "Track $n of $id", "Night Drive", durationMs = 210_000L) },
        )

        override val session = MutableStateFlow<SessionState>(SessionState.SignedOut)
        override val player = MutableStateFlow<PlayerSnapshot?>(null)
        override val events = MutableSharedFlow<ProviderEvent>()

        /** As the real services: Spotify keeps its own sound, the other two take effects. */
        override val effectSupport: EffectSupport =
            if (id == ProviderId.SPOTIFY) EffectSupport.None("Spotify keeps its own sound") else EffectSupport.Full

        override suspend fun connect() { session.value = SessionState.Connected("tester") }
        override suspend fun disconnect() { session.value = SessionState.SignedOut }
        override suspend fun search(query: String, limit: Int): List<Track> = List(4) { n ->
            Track(
                provider = id,
                id = "$query-$n",
                title = "${id.short} song $n",
                artist = "Night Drive",
                durationMs = 180_000L + n * 1_000L,
            )
        }

        override suspend fun play(track: Track, startMs: Long) {
            player.value = PlayerSnapshot(track = track, isPlaying = true, durationMs = track.durationMs)
        }

        override suspend fun pause() { player.value = player.value?.copy(isPlaying = false) }
        override suspend fun resume() { player.value = player.value?.copy(isPlaying = true) }
        override suspend fun seek(positionMs: Long) { player.value = player.value?.copy(positionMs = positionMs) }
        override suspend fun setVolume(volume: Float) {}
        override suspend fun close() {}
    }

    private fun coordinator(
        scope: CoroutineScope,
        lyrics: app.valen.core.LyricsBook = app.valen.core.LyricsBook.None,
        offline: app.valen.core.OfflineShelf? = null,
        presence: app.valen.core.PresenceLink? = null,
        updates: app.valen.core.Updates? = null,
        signInPrompt: MutableStateFlow<app.valen.core.SignInPrompt?> = MutableStateFlow(null),
    ) = PlaybackCoordinator(
        providers = ProviderId.services.map { FakeProvider(it) },
        scope = scope,
        // Past the welcome: these walk the app itself. The welcome has its own test.
        settingsStore = SettingsStore(read = { """{"onboarded":true}""" }, write = {}),
        lyrics = lyrics,
        offline = offline,
        presence = presence,
        version = "1.0.0-alpha.4",
        updates = updates,
        signInPrompt = signInPrompt,
    )

    /**
     * A playlist library with no service catalogues: pasted links are refused for the services
     * that cannot be read here, which is exactly the path a phone or a signed-out desktop takes.
     */
    private fun playlists(coordinator: PlaybackCoordinator): PlaylistManager {
        var clock = 1_000L
        return PlaylistManager(
            library = PlaylistLibrary(PlaylistStore(read = { null }, write = {}), clock = { clock++ }),
            search = { provider, query, _ ->
                listOf(Track(provider = provider, id = query, title = query, artist = "Artist"))
            },
            playable = { coordinator.provider(it.provider) != null },
        )
    }

    /** The app has animations that never end (the playing bars, the drifting wash), so time is stepped by hand. */
    private fun SkikoComposeUiTest.settle(ms: Long = 700L) {
        mainClock.advanceTimeBy(ms)
    }

    /**
     * Waits for what the coordinator publishes on its own 250 ms poll — real time, which the test's
     * virtual clock does not move. Asserting straight after [settle] read `null` on a loaded machine
     * even though the song had started. Steps the clock while it waits, so frames keep drawing.
     */
    private fun SkikoComposeUiTest.settleUntil(timeoutMs: Long = 3_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (!condition() && System.nanoTime() < deadline) {
            mainClock.advanceTimeBy(100)
            Thread.sleep(20)
        }
    }

    private fun tab(label: String) =
        hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    /** A place in the navigation: written on a wide window (and on the chosen tab), spoken otherwise. */
    private fun SkikoComposeUiTest.goTo(label: String) {
        when {
            onAllNodes(tab(label)).fetchSemanticsNodes().isNotEmpty() -> onAllNodes(tab(label)).onFirst().performClick()
            onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() -> onNodeWithText(label).performClick()
            else -> onNodeWithContentDescription(label).performClick()
        }
    }

    private val verticalList =
        hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)

    private fun SkikoComposeUiTest.scrollHomeTop() {
        onAllNodes(verticalList).onFirst().performScrollToIndex(0)
        settle(300)
    }

    private fun SkikoComposeUiTest.scrollHomeTo(text: String, maxIndex: Int = 12) {
        if (runCatching { onNodeWithText(text).assertExists() }.isSuccess) return
        val list = onAllNodes(verticalList).onFirst()
        for (i in 0..maxIndex) {
            runCatching { list.performScrollToIndex(i) }
            settle(150)
            if (runCatching { onNodeWithText(text).assertExists() }.isSuccess) return
        }
    }

    private fun inApp(
        width: Int,
        height: Int,
        lyrics: app.valen.core.LyricsBook = app.valen.core.LyricsBook.None,
        offline: app.valen.core.OfflineShelf? = null,
        presence: app.valen.core.PresenceLink? = null,
        updates: app.valen.core.Updates? = null,
        signInPrompt: MutableStateFlow<app.valen.core.SignInPrompt?> = MutableStateFlow(null),
        block: SkikoComposeUiTest.(PlaybackCoordinator, PlaylistManager) -> Unit,
    ) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            runSkikoComposeUiTest(size = Size(width.toFloat(), height.toFloat())) {
                mainClock.autoAdvance = false
                val coordinator = coordinator(scope, lyrics, offline, presence, updates, signInPrompt)
                block(coordinator, playlists(coordinator))
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    @org.junit.jupiter.api.Timeout(180)
    fun `home with loaded history shows its shelves at phone and desktop widths`() {
        for ((width, height) in listOf(390 to 844, 1600 to 900, 2200 to 1200)) {
            inApp(width, height) { coordinator, playlists ->
                val songs = (1..24).map { n -> Track(ProviderId.YOUTUBE_MUSIC, "home-$n", "Paper $n", "Artist ${n % 6}") }
                songs.forEach { coordinator.stats.count(it, 180_000, null) }
                coordinator.stats.flush()
                setContent { ValenApp(coordinator, playlists) }
                settleUntil(10_000) {
                    scrollHomeTo("Made for you", maxIndex = 6)
                    runCatching { onNodeWithText("Made for you").assertExists() }.isSuccess
                }
                onNodeWithText("Made for you").assertExists()
                settleUntil(10_000) {
                    scrollHomeTo("For you", maxIndex = 8)
                    runCatching { onNodeWithText("For you").assertExists() }.isSuccess
                }
                onNodeWithText("For you").assertExists()
                scrollHomeTo("Mixes for you")
                onNodeWithText("Mixes for you").assertExists()
                scrollHomeTo("Your artists")
                onNodeWithText("Your artists").assertExists()
                scrollHomeTo("On repeat")
                onNodeWithText("On repeat").assertExists()
                scrollHomeTop()
                settle(1_000)
                val out = java.io.File("build/screens").also { it.mkdirs() }
                javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", java.io.File(out, "home-loaded-${width}x$height.png"))
            }
        }
    }

    @Test
    @org.junit.jupiter.api.Timeout(240)
    fun `adding from the song menu writes an account playlist and shows permission failures`() {
        for ((width, height) in listOf(390 to 844, 1600 to 900, 2200 to 1200)) inApp(width, height) { coordinator, base ->
            val link = app.valen.core.PlaylistLink(ProviderId.SPOTIFY, "fixture", "https://open.spotify.com/playlist/fixture")
            var remote = emptyList<Track>()
            var refused = true
            val catalog = object : app.valen.core.PlaylistCatalog {
                override val provider = ProviderId.SPOTIFY
                override suspend fun playlists() = listOf(app.valen.core.PlaylistRef("Cloud fixture", link = link))
                override suspend fun read(link: app.valen.core.PlaylistLink) = app.valen.core.ReadPlaylist("Cloud fixture", remote, link = link)
                override suspend fun addTrack(link: app.valen.core.PlaylistLink, track: Track) {
                    check(!refused) { "Forbidden" }
                    remote = remote + track
                }
            }
            val manager = PlaylistManager(base.library, listOf(catalog), { _, _, _ -> emptyList() }, { true }, connected = { true })
            runBlocking {
                coordinator.connect(ProviderId.SPOTIFY)
                coordinator.play(Track(ProviderId.SPOTIFY, "fixture", "Paper stars", "Night Drive"))
            }
            setContent { ValenApp(coordinator, manager, "now-playing") }
            settle(1_200)
            onAllNodesWithContentDescription("More").onLast().performClick()
            settle()
            onNodeWithText("Add to playlist").performClick()
            settle()
            settleUntil { runCatching { onNodeWithContentDescription("Add to Cloud fixture").assertExists() }.isSuccess }
            val out = java.io.File("build/screens").also { it.mkdirs() }
            javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", java.io.File(out, "playlist-add-${width}x$height.png"))
            onNodeWithContentDescription("Add to Cloud fixture").performClick()
            settleUntil { coordinator.notice.value?.contains("Could not confirm") == true }
            assertTrue(remote.isEmpty())
            assertTrue(base.library.playlists.value.isEmpty())
            coordinator.clearNotice()
            refused = false
            onNodeWithContentDescription("Add to Cloud fixture").performClick()
            settleUntil { remote.size == 1 && base.library.playlists.value.size == 1 }
            assertEquals(remote, base.library.playlists.value.single().tracks)
            assertTrue(coordinator.notice.value!!.contains("on Spotify"))
        }
    }

    @Test
    @org.junit.jupiter.api.Timeout(240)
    fun `an artist's page puts the services together, and its album opens and goes back`() {
        val out = java.io.File("build/screens").also { it.mkdirs() }
        for ((width, height) in listOf(1600 to 1000, 390 to 844)) {
            inApp(width, height) { coordinator, playlists ->
                // A song plays while the pages are browsed: on a phone the mini player stays over them.
                val playing = runBlocking { coordinator.unifiedSearch("warm up").tracks.first().also { coordinator.play(it) } }
                setContent { ValenApp(coordinator, playlists, "artist", startQuery = "Night Drive") }
                settleUntil(5_000) { runCatching { onNodeWithText("Popular").assertExists() }.isSuccess }
                settle(1_500L)
                onAllNodesWithText("Night Drive").onFirst().assertExists()
                if (width < 700) {
                    // The mini player is over the pages, not under them: a real tap on it (a pointer
                    // at its place, which reaches whatever is on top) opens the stage over the artist,
                    // and closing the stage comes back to the artist.
                    onAllNodesWithText(playing.title, useUnmergedTree = true).onFirst().performClick()
                    settle(1_200L)
                    onNodeWithContentDescription("Close the player").performClick()
                    settle(1_200L)
                    onNodeWithText("Popular").assertExists()
                }
                runCatching {
                    javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", java.io.File(out, "artist-${width}x$height.png"))
                }
                // Three services, one artist: the songs of all three, the releases once each.
                onNodeWithText("Night song 0", substring = true, useUnmergedTree = true).assertExists()
                // A phone's page is long: the list is moved to its discography (hero, popular, then it).
                if (height < 900) {
                    onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToIndex(2)
                    settle(800L)
                    runCatching {
                        javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", java.io.File(out, "artist-lower-${width}x$height.png"))
                    }
                }
                onNodeWithText("Discography").assertExists()
                // Below the fold: a semantics click, never a scroll (AGENTS §5).
                onNode(hasText("Headlights") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
                settleUntil(5_000) { runCatching { onNodeWithText("Track 0 of alb-1", useUnmergedTree = true).assertExists() }.isSuccess }
                settle(1_500L)
                runCatching {
                    javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", java.io.File(out, "album-${width}x$height.png"))
                }
                onNodeWithText("Track 0 of alb-1", useUnmergedTree = true).assertExists()
                if (width < 700) onAllNodesWithText(playing.title, useUnmergedTree = true).onFirst().assertExists()
                onAllNodesWithContentDescription("Back").onFirst().performClick()
                settle(3_000L)
                settleUntil(5_000) { runCatching { onNodeWithText("Discography").assertExists() }.isSuccess }
                runCatching {
                    javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", java.io.File(out, "back-${width}x$height.png"))
                }
                if (runCatching { onNodeWithText("Discography").assertExists() }.isFailure) {
                    val tree = onRoot(useUnmergedTree = true).printToString(maxDepth = 60)
                    val at = tree.indexOf("Discography")
                    println("TREE AROUND: " + if (at >= 0) tree.substring(maxOf(0, at - 1500), minOf(tree.length, at + 300)) else "no Discography in tree")
                }
                onNodeWithText("Discography", useUnmergedTree = true).assertExists()
            }
        }
    }

    /** Made-up words, timed word by word, for every song. */
    private val wordsForEverySong = app.valen.core.LyricsBook(
        listOf(
            object : app.valen.core.LyricsSource {
                override val name = "test"
                override suspend fun find(query: app.valen.core.LyricsQuery) = app.valen.core.LyricsFormats.parse(
                    "[00:01.00]<00:01.00>chalk <00:01.40>on <00:01.70>the <00:02.00>wall<00:03.00>\n" +
                        "[00:04.00]<00:04.00>rain <00:04.40>rain <00:04.80>again<00:06.00>\n" +
                        "[00:12.00]<00:12.00>paper <00:12.50>stars<00:14.00>",
                    "lrc", "test",
                )
            },
        ),
    )

    @Test
    @org.junit.jupiter.api.Timeout(180)
    fun `the stage shows the song's words, a line plays from where it is pressed, and they hide again`() {
        val out = java.io.File("build/screens").also { it.mkdirs() }
        for ((width, height) in listOf(1600 to 900, 2200 to 1200, 390 to 844)) {
            inApp(width, height, lyrics = wordsForEverySong) { coordinator, playlists ->
                runBlocking {
                    val songs = coordinator.unifiedSearch("warm up").tracks
                    coordinator.play(songs[0], songs)
                }
                setContent { ValenApp(coordinator, playlists, "now-playing") }
                settle()
                onNodeWithContentDescription("Show lyrics").performClick()
                settleUntil(5_000) { runCatching { onNodeWithText("chalk on the wall").assertExists() }.isSuccess }
                settle(1_200L)
                onNodeWithText("rain rain again").assertExists()
                onNodeWithText("Lyrics from test").assertExists()
                runCatching {
                    javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", java.io.File(out, "lyrics-${width}x$height.png"))
                }
                // A line plays from its start.
                onNodeWithText("paper stars").performSemanticsAction(SemanticsActions.OnClick)
                // The song plays on from there, so the time is read as a range.
                settleUntil { (coordinator.snapshot.value?.positionMs ?: 0L) >= 12_000L }
                val at = coordinator.snapshot.value?.positionMs ?: 0L
                assertEquals(true, at in 12_000L..40_000L, "played from $at")
                assertEquals(true, coordinator.settings.value.lyrics)
                // Moving words off keeps the stage moving, softer: the words still fill and still stand.
                runBlocking { coordinator.setLyricsMotion(false) }
                settle(600)
                onNodeWithText("paper stars").assertExists()
                runBlocking { coordinator.setLyricsMotion(true) }
                settle()
                onNodeWithContentDescription("Hide lyrics").performClick()
                settle(1_200L)
                onNodeWithText("chalk on the wall").assertDoesNotExist()
                assertEquals(false, coordinator.settings.value.lyrics)
            }
        }
        // No source has the words: one sentence says so.
        inApp(1600, 900) { coordinator, playlists ->
            runBlocking {
                val songs = coordinator.unifiedSearch("warm up").tracks
                coordinator.play(songs[0], songs)
            }
            setContent { ValenApp(coordinator, playlists, "now-playing") }
            settle()
            onNodeWithContentDescription("Show lyrics").performClick()
            settleUntil(5_000) { runCatching { onNodeWithText("No lyrics for this song").assertExists() }.isSuccess }
            onNodeWithText("No lyrics for this song").assertExists()
        }
    }

    @Test
    @org.junit.jupiter.api.Timeout(180)
    fun `line timed lyrics animate across the phrase and still seek from its start`() {
        val book = app.valen.core.LyricsBook(listOf(object : app.valen.core.LyricsSource {
            override val name = "line test"
            override suspend fun find(query: app.valen.core.LyricsQuery) = app.valen.core.LyricsFormats.parse(
                "[00:01.00]lanterns shimmer softly\n[00:14.00]paper moons drift home\n[00:23.00]chalk stars glow", "lrc", name)
        }))
        val out = java.io.File("build/screens").also { it.mkdirs() }
        for ((width, height) in listOf(1600 to 900, 2200 to 1200, 390 to 844)) {
            inApp(width, height, lyrics = book) { coordinator, playlists ->
                runBlocking {
                    coordinator.play(coordinator.unifiedSearch("warm up").tracks.first())
                    coordinator.toggle()
                    coordinator.setLyricsShown(true)
                }
                setContent { ValenApp(coordinator, playlists, "now-playing") }
                settleUntil(5_000) { runCatching { onNodeWithText("lanterns shimmer softly").assertExists() }.isSuccess }
                for (at in listOf(3_000L, 10_000L)) {
                    runBlocking { coordinator.seek(at) }
                    settleUntil { coordinator.snapshot.value?.positionMs == at }
                    settle(1_200)
                    javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png",
                        java.io.File(out, "line-lyrics-${width}x$height-$at.png"))
                }
                val source = (book.known(coordinator.snapshot.value!!.track!!) as app.valen.core.LyricsState.Found).lyrics
                assertEquals(app.valen.core.LyricsTiming.Lines, source.timing)
                assertTrue(source.lines.all { it.words.isEmpty() })
                onNodeWithText("paper moons drift home").performSemanticsAction(SemanticsActions.OnClick)
                settleUntil { coordinator.snapshot.value?.positionMs == 14_000L }
                assertEquals(14_000L, coordinator.snapshot.value?.positionMs)
            }
        }
    }

    @Test
    @org.junit.jupiter.api.Timeout(180)
    fun `overlapping line windows finish their word animation before the next phrase`() {
        val source = app.valen.core.Lyrics(listOf(
            app.valen.core.LyricLine(0, 5_000, "lanterns shimmer softly"),
            app.valen.core.LyricLine(2_500, 7_500, "paper moons drift home"),
            app.valen.core.LyricLine(4_000, 9_000, "chalk stars glow"),
        ), app.valen.core.LyricsTiming.Lines, "LiriQo fixture")
        val book = app.valen.core.LyricsBook(listOf(object : app.valen.core.LyricsSource {
            override val name = "LiriQo fixture"
            override suspend fun find(query: app.valen.core.LyricsQuery) = source
        }))
        val out = java.io.File("build/screens").also { it.mkdirs() }
        for ((width, height) in listOf(1600 to 900, 2200 to 1200, 390 to 844)) {
            inApp(width, height, lyrics = book) { coordinator, playlists ->
                runBlocking {
                    coordinator.play(coordinator.unifiedSearch("warm up").tracks.first())
                    coordinator.toggle()
                    coordinator.setLyricsShown(true)
                }
                setContent { ValenApp(coordinator, playlists, "now-playing") }
                settleUntil(5_000) { runCatching { onNodeWithText("lanterns shimmer softly").assertExists() }.isSuccess }
                runBlocking { coordinator.seek(2_400) }
                settleUntil { coordinator.snapshot.value?.positionMs == 2_400L }
                settle(1_200)
                javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png",
                    java.io.File(out, "line-overlap-${width}x$height.png"))
                // Seeking the next phrase still uses the source's original start, then seeking
                // back renders the same estimated window; neither action rewrites the cache.
                onNodeWithText("paper moons drift home").performSemanticsAction(SemanticsActions.OnClick)
                settleUntil { coordinator.snapshot.value?.positionMs == 2_500L }
                assertEquals(2_500L, coordinator.snapshot.value?.positionMs)
                runBlocking { coordinator.seek(1_000) }
                settleUntil { coordinator.snapshot.value?.positionMs == 1_000L }
                assertEquals(5_000L, source.lines.first().endMs)
                assertTrue(source.lines.all { it.words.isEmpty() })
            }
        }
    }

    @Test
    @org.junit.jupiter.api.Timeout(120)
    fun `lyrics follow starts without kicking upcoming rows backwards`() {
        val first = "lanterns shimmer softly while paper moons drift across the chalk sky and silver rivers carry their light home"
        val source = app.valen.core.Lyrics(listOf(
            app.valen.core.LyricLine(0, 2_000, first),
            app.valen.core.LyricLine(2_000, 4_000, "paper stars glow"),
            app.valen.core.LyricLine(4_000, 6_000, "silver rivers shine"),
            app.valen.core.LyricLine(6_000, 8_000, "quiet lanterns drift"),
            app.valen.core.LyricLine(8_000, 10_000, "chalk moons settle"),
        ), app.valen.core.LyricsTiming.Lines, "follow fixture")
        val book = app.valen.core.LyricsBook(listOf(object : app.valen.core.LyricsSource {
            override val name = "follow fixture"
            override suspend fun find(query: app.valen.core.LyricsQuery) = source
        }))
        inApp(1600, 900, lyrics = book) { coordinator, playlists ->
            runBlocking {
                coordinator.play(coordinator.unifiedSearch("warm up").tracks.first())
                coordinator.toggle()
                coordinator.setLyricsShown(true)
            }
            setContent { ValenApp(coordinator, playlists, "now-playing") }
            settleUntil(5_000) { onAllNodesWithText(first).fetchSemanticsNodes().isNotEmpty() }
            runBlocking { coordinator.seek(0) }
            settleUntil { coordinator.snapshot.value?.positionMs == 0L }
            settle(1_500)
            fun rowY() = onNodeWithText("quiet lanterns drift").fetchSemanticsNode().boundsInRoot.top
            val positions = mutableListOf(rowY())
            runBlocking { coordinator.seek(2_000) }
            // Wait for the real player poll without stepping the animation before its first frame.
            waitUntil(timeoutMillis = 3_000) { coordinator.snapshot.value?.positionMs == 2_000L }
            repeat(20) {
                mainClock.advanceTimeByFrame()
                positions += rowY()
            }
            val steps = positions.zipWithNext().map { (a, b) -> b - a }
            assertTrue(steps.maxOrNull()!! < 4f, "upcoming rows must not kick down before following: $steps")
            assertTrue(steps.minOrNull()!! > -25f, "the scroll must not jump upwards: $steps")
            assertTrue(positions.last() < positions.first() - 30f, "the list actually followed the next phrase")
        }
    }

    @Test
    fun `settings turn the lyrics on, and the pen marks and moving words off`() = inApp(1600, 900) { coordinator, playlists ->
        setContent { ValenApp(coordinator, playlists, "settings") }
        settle(1_200L)
        // Settings is an index of parts: the lyrics are under Playback.
        onNode(hasText("Playback") and hasClickAction()).performClick()
        settle(1_200L)
        onNodeWithText("Lyrics").assertExists()
        assertEquals(true, coordinator.settings.value.lyricsMarks)
        assertEquals(true, coordinator.settings.value.lyricsMotion)
        // Below the fold: a semantics click, never a scroll (AGENTS §5).
        onNode(hasText("Pen marks") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        onNode(hasText("Moving words") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        onNode(hasText("Show on the stage") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        settle()
        assertEquals(false, coordinator.settings.value.lyricsMarks)
        assertEquals(false, coordinator.settings.value.lyricsMotion)
        assertEquals(true, coordinator.settings.value.lyrics)
        // The pen's frequency is its own control: Standard is the default, and a level answers at once.
        assertEquals(app.valen.core.PenFrequency.STANDARD, coordinator.settings.value.lyricsPenFrequency)
        onNode(hasText("Sparse") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        settle()
        assertEquals(app.valen.core.PenFrequency.SPARSE, coordinator.settings.value.lyricsPenFrequency)
        onNode(hasText("Frequent") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        settle()
        assertEquals(app.valen.core.PenFrequency.FREQUENT, coordinator.settings.value.lyricsPenFrequency)
    }

    @Test
    @org.junit.jupiter.api.Timeout(120)
    fun `the poster studio offers a video timed to the song where FFmpeg is`() {
        // The video format follows the machine's FFmpeg: the desktop's encoder, or nothing.
        val hasFfmpeg = app.valen.core.Programs.findString("ffmpeg", "VALEN_FFMPEG_BIN") != null
        val out = java.io.File("build/screens").also { it.mkdirs() }
        for ((width, height) in listOf(1600 to 900, 390 to 844)) {
            inApp(width, height, lyrics = wordsForEverySong) { coordinator, _ ->
                val track = runBlocking { coordinator.unifiedSearch("warm up").tracks.first() }
                // The studio on its own: how the song menu reaches it is an older test's, and the
                // glass over the whole playing stage turns every frame of it into a software render.
                // On Valen's black page, as it is there.
                setContent {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(app.valen.ui.theme.ValenColors.Background),
                    ) {
                        app.valen.ui.lyrics.LyricsShareSheet(track, coordinator, onClose = {})
                    }
                }
                settle(700)
                onNodeWithText("Poster").assertExists()
                val videoOn = onAllNodesWithText("Video").fetchSemanticsNodes().isNotEmpty()
                assertEquals(hasFfmpeg, videoOn, "the Video segment follows the machine's FFmpeg")
                if (videoOn) {
                    onNodeWithText("Video").performClick()
                    // The preview runs on the song's clock: a few frames are all the assert needs.
                    repeat(3) { mainClock.advanceTimeByFrame() }
                    onNodeWithText("timed to the song", substring = true).assertExists()
                    onNodeWithText("Save video").assertExists()
                    // Into the window a step at a time (the loop clamps each frame's song time,
                    // and the test clock's frames are sparse), so the shot has words landing.
                    repeat(30) { mainClock.advanceTimeByFrame() }
                    javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png",
                        java.io.File(out, "poster-video-${width}x$height.png"))
                }
                // Back to the image: the plain caption and the plain button.
                onNodeWithText("Image").performClick()
                repeat(3) { mainClock.advanceTimeByFrame() }
                onNodeWithText("Tap any word to mark it").assertExists()
                onNodeWithText("Save PNG").assertExists()
            }
        }
    }

    @Test
    @org.junit.jupiter.api.Timeout(180)
    fun `the poster studio saves a video with the song's own audio`() {
        val ffmpeg = app.valen.core.Programs.findString("ffmpeg", "VALEN_FFMPEG_BIN")
        org.junit.jupiter.api.Assumptions.assumeTrue(ffmpeg != null, "needs FFmpeg")
        val ffprobe = app.valen.core.Programs.findString("ffprobe", "VALEN_FFPROBE_BIN")
        val dir = java.io.File("build/poster-video-export").apply { deleteRecursively(); mkdirs() }
        val home = java.io.File(dir, "home").apply { mkdirs() }
        // The song's kept audio: a short tone as a plain WAV, cut by FFmpeg like any song.
        val audio = java.io.File(dir, "song.wav").also { writeToneWav(it, seconds = 3) }
        val shelf = FakeShelf().apply { keptFile = audio.absolutePath }
        // One short line: a 0 → 2.1 s window (32 frames), so the export is real but quick.
        val shortLyrics = app.valen.core.LyricsBook(
            listOf(
                object : app.valen.core.LyricsSource {
                    override val name = "test"
                    override suspend fun find(query: app.valen.core.LyricsQuery) =
                        app.valen.core.LyricsFormats.parse(
                            "[00:00.20]<00:00.20>chalk <00:00.50>on <00:00.70>wall<00:00.90>",
                            "lrc", "test",
                        )
                },
            ),
        )
        // The save goes to the user's Pictures; point it at a scratch home for the test.
        val oldHome = System.getProperty("user.home")
        System.setProperty("user.home", home.absolutePath)
        try {
            inApp(1600, 900, lyrics = shortLyrics, offline = shelf) { coordinator, _ ->
                val track = runBlocking { coordinator.unifiedSearch("warm up").tracks.first() }
                setContent {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(app.valen.ui.theme.ValenColors.Background),
                    ) {
                        app.valen.ui.lyrics.LyricsShareSheet(track, coordinator, onClose = {})
                    }
                }
                settle(700)
                onNodeWithText("Video").performClick()
                repeat(3) { mainClock.advanceTimeByFrame() }
                onNodeWithText("Save video").performClick()
                val savedDir = java.io.File(home, "Pictures/Valen")
                var saved: java.io.File? = null
                val deadline = System.nanoTime() + 90_000_000_000L
                while (System.nanoTime() < deadline && saved == null) {
                    mainClock.advanceTimeBy(50)
                    Thread.sleep(15)
                    saved = savedDir.listFiles()?.firstOrNull { it.extension == "mp4" && it.length() > 0 }
                }
                assertTrue(saved != null, "the studio did not save a video in 90 s")
                val file = saved!!
                assertTrue(file.length() > 4 * 1024, "the saved video is implausibly small: ${file.length()} bytes")
                if (ffprobe != null) {
                    val probe = ProcessBuilder(
                        ffprobe, "-v", "error",
                        "-show_entries", "format=duration:format_tags=title,artist:stream=codec_type,codec_name",
                        "-of", "default=nw=1", file.absolutePath,
                    ).start()
                    val text = probe.inputStream.bufferedReader().readText()
                    probe.errorStream.bufferedReader().readText()
                    probe.waitFor()
                    assertTrue("codec_name=h264" in text, text)
                    assertTrue("codec_name=aac" in text, text)
                    assertTrue("title=" in text, text)
                    val duration = Regex("duration=([0-9.]+)").find(text)?.groupValues?.get(1)?.toDoubleOrNull()
                    assertTrue(duration != null && duration in 1.8..2.4, "the video ran ${duration}s, wanted ~2.1 s")
                }
            }
        } finally {
            System.setProperty("user.home", oldHome)
        }
    }

    /** A mono 16-bit PCM WAV of a quiet tone, enough for FFmpeg to cut and encode. */
    private fun writeToneWav(file: java.io.File, seconds: Int, rate: Int = 44_100) {
        val samples = rate * seconds
        val pcm = ByteArray(samples * 2)
        for (i in 0 until samples) {
            val v = (Math.sin(2.0 * Math.PI * 330.0 * i / rate) * 8_000).toInt()
            pcm[i * 2] = (v and 0xFF).toByte()
            pcm[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        java.io.DataOutputStream(file.outputStream().buffered()).use { out ->
            fun le32(v: Int) {
                out.write(v and 0xFF); out.write((v shr 8) and 0xFF)
                out.write((v shr 16) and 0xFF); out.write((v shr 24) and 0xFF)
            }
            fun le16(v: Int) {
                out.write(v and 0xFF); out.write((v shr 8) and 0xFF)
            }
            out.writeBytes("RIFF"); le32(36 + pcm.size); out.writeBytes("WAVE")
            out.writeBytes("fmt "); le32(16); le16(1); le16(1); le32(rate)
            le32(rate * 2); le16(2); le16(16)
            out.writeBytes("data"); le32(pcm.size); out.write(pcm)
        }
    }

    @Test
    @org.junit.jupiter.api.Timeout(240)
    fun `your week is put on home from settings, told with its songs, and gives the player back`() {
        val out = java.io.File("build/screens").also { it.mkdirs() }
        for ((width, height) in listOf(1600 to 900, 390 to 844)) {
            inApp(width, height) { coordinator, playlists ->
                val songs = runBlocking { coordinator.unifiedSearch("warm up").tracks }
                // A week of listening, and a song of the person's own playing when the story opens.
                songs.forEachIndexed { i, song -> repeat(i + 2) { coordinator.stats.count(song, 120_000, null); coordinator.stats.count(songs.last(), 1, null) } }
                coordinator.stats.flush()
                runBlocking { coordinator.play(songs[1], songs) }
                settleUntil { coordinator.snapshot.value?.isPlaying == true }
                setContent { ValenApp(coordinator, playlists, "settings") }
                settle(1_200L)
                // Settings → Test puts the card on Home whatever the day.
                onNode(hasText("Test") and hasClickAction()).performClick()
                settle(1_200L)
                onNode(hasText("Your week on Home") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
                settle()
                assertEquals(true, coordinator.settings.value.recapAlways)
                // The card waits on Home (and in the profile), not in Settings.
                goTo("Home")
                settle(1_200L)
                onNode(hasText("Your week") and hasClickAction()).performClick()
                settle(1_500L)
                assertTrue(coordinator.isLent)
                onAllNodesWithText("Your week").onFirst().assertExists()
                // Its first song plays once the story has poured in; it is not the person's.
                settleUntil(5_000) { coordinator.queue.value.size == 1 }
                assertEquals(1, coordinator.queue.value.size)
                runCatching {
                    javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", java.io.File(out, "week-${width}x$height.png"))
                }
                // Paused, it waits; closed, it gives the player back.
                onNodeWithContentDescription("Pause your week").performClick()
                settle()
                onNodeWithContentDescription("Go on with your week").assertExists()
                onNodeWithContentDescription("Close your week").performClick()
                settle(1_200L)
                settleUntil(5_000) { !coordinator.isLent && coordinator.queue.value.size == songs.size }
                // Given back as it was: the person's queue, on their song.
                assertEquals(false, coordinator.isLent)
                assertEquals(songs, coordinator.queue.value)
                assertEquals(songs[1].key, coordinator.queue.value[coordinator.index.value].key)
                // (That nothing the story played is counted is RecapTest's, in core.)
            }
        }
    }

    /** A shelf that only remembers what it was asked to keep. */
    private class FakeShelf : app.valen.core.OfflineShelf {
        val keptLists = mutableListOf<String>()
        /** The file a kept song resolves to, for the tests that need real bytes behind it. */
        var keptFile: String? = null
        override val state = MutableStateFlow(app.valen.core.OfflineState())
        override fun fileFor(track: Track): String? = keptFile
        override fun keep(playlist: app.valen.core.Playlist) {
            keptLists += playlist.id
            state.value = app.valen.core.OfflineState(
                playlists = mapOf(playlist.id to app.valen.core.PlaylistDownload(total = playlist.tracks.size, current = "Waiting")),
            )
        }
        override suspend fun forget(playlistId: String) { keptLists -= playlistId; state.value = app.valen.core.OfflineState() }
        val keptSongs = mutableListOf<String>()
        override fun keepSong(track: Track) {
            keptSongs += track.key
            state.value = state.value.copy(singles = state.value.singles + track.key, waiting = state.value.waiting + track.key)
        }
        override val folder: String = "/home/tester/Music/Valen"
    }

    /** An update that is downloaded and checked, waiting for Install; counts the presses. */
    private class FakeUpdates : app.valen.core.Updates {
        val release = app.valen.core.AppRelease(
            version = "1.0.0-alpha.5",
            code = 10_000_105,
            test = true,
            asset = app.valen.core.ReleaseAsset("linux-appimage", "Valen-1.0.0-alpha.5-x86_64.AppImage", 116_000_000, "0".repeat(64)),
            page = "https://example.invalid/release",
            url = "https://example.invalid/file",
            notes = "## What's Changed\n* The sheet pours in by @someone in https://github.com/dodo986/valen/pull/9",
        )
        var updatePresses = 0
        var pagesOpened = 0
        override val current = "1.0.0-alpha.4"
        override val route = app.valen.core.UpdateRoute.Itself
        override val elsewhere: String? = null
        override val state = MutableStateFlow<app.valen.core.UpdateState>(app.valen.core.UpdateState.Ready(release))
        override fun check() {}
        override fun update() {
            updatePresses++
            state.value = app.valen.core.UpdateState.Installed(release)
        }
        override fun restart() {}
        override fun openPage(release: app.valen.core.AppRelease) { pagesOpened++ }
    }

    @Test
    @org.junit.jupiter.api.Timeout(180)
    fun `a ready update opens its sheet by itself, installs, and Later keeps it away a day`() {
        for ((width, height) in listOf(1600 to 900, 390 to 844)) {
            val updates = FakeUpdates()
            inApp(width, height, updates = updates) { coordinator, playlists ->
                setContent { ValenApp(coordinator, playlists, "home") }
                // It waits a moment after the release is ready, so it never lands on a page mid-pour.
                settle(2_400L)
                onNodeWithText("What changed").assertExists()
                onNodeWithText("The sheet pours in by @someone (#9)").assertExists()
                onNode(hasText("Install") and hasClickAction()).performClick()
                settle(1_200L)
                assertEquals(1, updates.updatePresses)
                onNode(hasText("Restart now") and hasClickAction()).assertExists()
                onNode(hasText("Release page") and hasClickAction()).performClick()
                settle()
                assertEquals(1, updates.pagesOpened)

                onNode(hasText("Later") and hasClickAction()).performClick()
                settle(1_200L)
                assertTrue(runCatching { onNodeWithText("What changed").assertExists() }.isFailure)
                val later = coordinator.settings.value.updates
                assertEquals(updates.release.code, later.laterCode)
                assertTrue(later.laterUntil > System.currentTimeMillis() + app.valen.core.UpdatePrefs.LATER_MS - 60_000)

                if (width > 1000) {
                    // Settings → About: the update's row opens the sheet again.
                    onNodeWithText("Settings").performClick()
                    settle(1_200L)
                    onNode(hasText("Valen 1.0.0-alpha.5 opens next time") and hasClickAction()).performClick()
                    settle(1_200L)
                    onNode(hasText("Valen 1.0.0-alpha.5 is ready") and hasClickAction()).performClick()
                    settle(1_200L)
                    onNodeWithText("What changed").assertExists()
                }
            }
        }
    }

    @Test
    fun `settings link discord and a playlist starts downloading`() {
        val shelf = FakeShelf()
        val link = object : app.valen.core.PresenceLink {
            override val status = MutableStateFlow<app.valen.core.PresenceStatus>(app.valen.core.PresenceStatus.NoDiscord)
        }
        inApp(1600, 900, offline = shelf, presence = link) { coordinator, playlists ->
            runBlocking { playlists.library.add("Night drive", coordinator.unifiedSearch("warm up").tracks.take(3)) }
            setContent { ValenApp(coordinator, playlists, "settings") }
            settle(1_200L)
            onNode(hasText("Downloads") and hasClickAction()).performClick()
            settle(1_200L)
            onNodeWithText("~/Music/Valen").assertExists()
            onNode(hasText("Discord") and hasClickAction()).performClick()
            settle(1_200L)
            // The card ships on: the switch is thrown and the rest of the part is already drawn.
            assertEquals(true, coordinator.settings.value.presence.enabled)
            onNodeWithText("In the member list").assertExists()
            // Nothing to set up: the card is named after Valen's own application, so there is no id
            // field left to type into.
            assertTrue(runCatching { onNodeWithText("Application id").assertExists() }.isFailure)
            onNode(hasText("Show on Discord") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
            settle()
            assertEquals(false, coordinator.settings.value.presence.enabled)
            assertTrue(runCatching { onNodeWithText("In the member list").assertExists() }.isFailure)
            onNode(hasText("Show on Discord") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
            settle()
            assertEquals(true, coordinator.settings.value.presence.enabled)

            onNode(hasText("Second line") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
            settle()
            assertEquals(app.valen.core.PresenceDisplay.SECOND, coordinator.settings.value.presence.display)

            onAllNodes(hasSetTextAction()).onFirst().performTextClearance()
            onAllNodes(hasSetTextAction()).onFirst().performTextInput("{artist} · {album}")
            settle()
            assertEquals("{artist} · {album}", coordinator.settings.value.presence.details)
            onAllNodes(hasText("Artist") and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
            settle()
            assertTrue(coordinator.settings.value.presence.details.contains("{artist}"))

            onAllNodes(hasText("Valen's mark") and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
            settle()
            assertEquals(false, coordinator.settings.value.presence.mark)
            onNode(hasText("Count down") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
            settle()
            assertEquals(app.valen.core.PresenceTime.REMAINING, coordinator.settings.value.presence.time)
            onNode(hasText("Hide now") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
            settle()
            assertEquals(app.valen.core.PresencePause.AT_ONCE, coordinator.settings.value.presence.pause)
            onNode(hasText("The song's page") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
            settle()
            assertEquals(false, coordinator.settings.value.presence.songButton)
            onNode(hasText("Valen's page") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
            settle()
            assertEquals(false, coordinator.settings.value.presence.homeButton)

            onNodeWithText("Playlists").performClick()
            settle()
            onAllNodesWithText("Night drive").onFirst().performClick()
            settle()
            onNode(hasText("Download") and hasClickAction()).performClick()
            settle()
            assertEquals(1, shelf.keptLists.size)
            onNodeWithText("Downloading 1 of 3").assertExists()
            onNode(hasText("Downloading") and hasClickAction()).performClick()
            settle()
            onNode(hasText("Remove download") and hasClickAction()).performClick()
            settle(1_200L)
            assertTrue(shelf.keptLists.isEmpty())

            // One song by itself, from its menu: the row turns into its progress.
            onAllNodesWithContentDescription("More").onFirst().performClick()
            settle()
            onAllNodes(hasText("Download") and hasClickAction()).onLast().performClick()
            settle()
            assertEquals(1, shelf.keptSongs.size)
            onNodeWithText("Waiting").assertExists()
        }
    }

    @Test
    fun `every screen composes at every width, empty and with a queue`() {
        val sizes = listOf(1600 to 900, 2200 to 1200, 860 to 700, 390 to 844)
        for ((width, height) in sizes) {
            for (playing in listOf(false, true)) {
                for (route in Route.entries) {
                    inApp(width, height) { coordinator, playlists ->
                        if (playing) {
                            runBlocking {
                                val songs = coordinator.unifiedSearch("warm up").tracks
                                coordinator.play(songs[1], songs)
                            }
                        }
                        setContent { ValenApp(coordinator, playlists, route.name) }
                        settle()
                        settle()
                    }
                }
            }
        }
    }

    @Test
    fun `search, play, queue, stage and settings on a wide window`() = inApp(1600, 900) { coordinator, playlists ->
        setContent { ValenApp(coordinator, playlists) }
        settle()

        onNodeWithText("Search").performClick()
        settle()
        onNode(hasSetTextAction()).performTextInput("anything")
        settle(1_200L)

        // Three services, four songs each, none shared: one merged list of twelve.
        assertEquals(12, coordinator.unifiedSearchCount("anything"))
        onAllNodesWithText("Spotify song 0")[0].performClick()
        settleUntil { coordinator.snapshot.value?.track?.title == "Spotify song 0" }
        settle()
        assertEquals("Spotify song 0", coordinator.snapshot.value?.track?.title)
        settleUntil(5_000) { coordinator.queue.value.size > 1 }
        assertEquals("Spotify song 0", coordinator.queue.value.first().title)
        val similar = coordinator.queue.value.drop(1)
        assertTrue(similar.isNotEmpty(), "the radio brought songs to follow")
        assertTrue(similar.all { it.title.startsWith("Night song") }, "similar songs, not the other results: ${similar.map { it.title }}")

        // The dock arrived with the song; its transport drives the same coordinator.
        onNodeWithContentDescription("Pause").performClick()
        settleUntil { coordinator.snapshot.value?.isPlaying == false }
        settle()
        assertEquals(false, coordinator.snapshot.value?.isPlaying)
        onNodeWithContentDescription("Next").performClick()
        settleUntil(5_000) { coordinator.index.value == 1 }
        settle()
        assertEquals(1, coordinator.index.value)

        // Shuffle and repeat sit either side of the dock's transport and say what they are.
        val playingNow = coordinator.queue.value[coordinator.index.value].key
        onNodeWithContentDescription("Shuffle off").performClick()
        settle()
        assertEquals(true, coordinator.settings.value.shuffle)
        assertEquals(playingNow, coordinator.queue.value[coordinator.index.value].key)
        onNodeWithContentDescription("Shuffle on").performClick()
        settle()
        assertEquals(1, coordinator.index.value)
        onNodeWithContentDescription("Repeat off").performClick()
        settle()
        onNodeWithContentDescription("Repeat all").performClick()
        settle()
        assertEquals(app.valen.core.RepeatMode.ONE, coordinator.settings.value.repeat)

        onNodeWithContentDescription("Queue").performClick()
        settle()
        onNodeWithText("Up next").assertExists()

        val playingTitle = coordinator.snapshot.value!!.track!!.title
        onAllNodesWithText(playingTitle).onLast().performClick()
        settle()
        onNodeWithContentDescription("Close the player").performClick()
        settle()
        // Closing the stage returns to the place it was opened over.
        onNodeWithText("Up next").assertExists()

        onNodeWithText("Settings").performClick()
        settle()
        onNode(hasText("Playback") and hasClickAction()).performClick()
        settle()
        onNodeWithText("Audio quality").assertExists()

        // The profile, from its chip at the foot of the panel: the set and its two pickers are
        // there, and a name typed onto the page is kept.
        onNodeWithText("Profile").performClick()
        settle()
        onNodeWithText("Change picture").assertExists()
        onNodeWithText("Change banner").assertExists()
        onNode(hasSetTextAction()).performTextInput("dodo")
        settle()
        assertEquals("dodo", coordinator.settings.value.profileName)

        onNodeWithText("Home").performClick()
        settle()
        assertTrue(coordinator.queue.value.isNotEmpty())
    }

    @Test
    @org.junit.jupiter.api.Timeout(240)
    fun `search opens at its best songs, and lists the albums and playlists by that name once each`() = inApp(1600, 900) { coordinator, playlists ->
        setContent { ValenApp(coordinator, playlists, "search", startQuery = "night") }
        settleUntil(5_000) { onAllNodesWithText("Headlights").fetchSemanticsNodes().isNotEmpty() }
        settle()
        // Twelve songs open at six; the rest are a press away.
        onNodeWithText("All 12 songs").assertExists()
        assertEquals(1, onAllNodesWithText("Spotify song 0").fetchSemanticsNodes().size)
        // Three services have "Headlights" by the same artist: one album.
        onNodeWithText("Albums").assertExists()
        assertEquals(1, onAllNodesWithText("Headlights").fetchSemanticsNodes().size)
        // "Playlists" is also the side panel's: the shelf's header is the second.
        assertEquals(2, onAllNodesWithText("Playlists").fetchSemanticsNodes().size)
        onNodeWithText("Night roads (Spotify)", substring = true).assertExists()

        // Both are below the fold: pressed through their click action (AGENTS §5).
        onNodeWithText("All 12 songs").performSemanticsAction(SemanticsActions.OnClick)
        settle()
        onNodeWithText("Fewer songs").assertExists()

        // The album opens its own page, from the preferred service's copy.
        onNodeWithText("Headlights").performSemanticsAction(SemanticsActions.OnClick)
        settleUntil(5_000) { onAllNodesWithText("Track 0 of alb-1").fetchSemanticsNodes().isNotEmpty() }
        onAllNodesWithText("Track 0 of alb-1")[0].assertExists()
    }

    @Test
    @org.junit.jupiter.api.Timeout(240)
    fun `the keyboard plays, seeks, opens places and stands aside while a field has the caret`() = inApp(1600, 900) { coordinator, playlists ->
        var now = 10_000L
        val keys = KeyShortcuts(clock = { now })
        fun press(press: Press): Boolean {
            // Each press a second after the last: never read as a held key repeating.
            now += 1_000
            return keys.press(press)
        }
        runBlocking {
            val songs = coordinator.unifiedSearch("warm up").tracks
            coordinator.play(songs[0], songs)
        }
        setContent { ValenApp(coordinator, playlists, keys = keys) }
        settleUntil { coordinator.snapshot.value?.isPlaying == true }
        settle()

        // Space pauses; held down, it does not flick back.
        assertTrue(press(Press(Key.Spacebar)))
        settleUntil { coordinator.snapshot.value?.isPlaying == false }
        assertEquals(false, coordinator.snapshot.value?.isPlaying)
        now += 50
        assertTrue(keys.press(Press(Key.Spacebar)), "a repeat is taken, and does nothing")
        settle(300)
        assertEquals(false, coordinator.snapshot.value?.isPlaying)

        // The arrows step the song; held, each step goes on from the last.
        val playing = coordinator.provider(coordinator.snapshot.value!!.track!!.provider)!!
        assertTrue(press(Press(Key.DirectionRight)))
        now += 30
        keys.press(Press(Key.DirectionRight))
        settleUntil { playing.player.value?.positionMs == 10_000L }
        assertEquals(10_000L, playing.player.value?.positionMs)

        // Volume, and mute giving it back.
        val before = coordinator.settings.value.volume
        press(Press(Key.DirectionDown, ctrl = true))
        settleUntil { coordinator.settings.value.volume < before }
        val lowered = coordinator.settings.value.volume
        assertTrue(lowered < before, "quieter: $lowered")
        press(Press(Key.M, char = 'm'))
        settleUntil { coordinator.settings.value.volume == 0f }
        assertEquals("Muted", coordinator.notice.value)
        press(Press(Key.M, char = 'm'))
        settleUntil { coordinator.settings.value.volume > 0f }
        assertEquals(lowered, coordinator.settings.value.volume)

        // Shuffle says so, since its button may be nowhere in sight.
        press(Press(Key.S, char = 's'))
        assertEquals(true, coordinator.settings.value.shuffle)
        assertEquals("Shuffle on", coordinator.notice.value)

        // N puts the stage up and takes it down; Esc closes it too.
        press(Press(Key.N, char = 'n'))
        settle()
        onNodeWithContentDescription("Close the player").assertExists()
        press(Press(Key.Escape))
        settle()
        onAllNodesWithContentDescription("Close the player").fetchSemanticsNodes().let { assertTrue(it.isEmpty(), "the stage closed") }

        // Ctrl F opens search with the caret in it: then Space types, and Esc lets go of the field.
        press(Press(Key.F, ctrl = true))
        settle()
        assertTrue(Typing.active, "the search field has the caret")
        assertEquals(false, press(Press(Key.Spacebar)), "a space is typed, not played")
        assertEquals(false, coordinator.snapshot.value?.isPlaying)
        assertTrue(press(Press(Key.Escape)))
        settle()
        assertEquals(false, Typing.active)
        press(Press(Key.Spacebar))
        settleUntil { coordinator.snapshot.value?.isPlaying == true }
        assertEquals(true, coordinator.snapshot.value?.isPlaying)

        // ? puts the keys up on the wall, Esc takes them down.
        press(Press(Key.Slash, char = '?', shift = true))
        settle(1_000)
        onNodeWithText("Keys").assertExists()
        onNodeWithText("Previous or next song").assertExists()
        press(Press(Key.Escape))
        settle(1_000)
        assertTrue(onAllNodesWithText("Previous or next song").fetchSemanticsNodes().isEmpty(), "the keys page came down")
    }

    @Test
    @org.junit.jupiter.api.Timeout(240)
    fun `a long playlist is found in by name and sorted, and plays in the order shown`() = inApp(1600, 900) { coordinator, playlists ->
        val songs = (0 until 12).map { n ->
            Track(ProviderId.YOUTUBE_MUSIC, "pl-$n", listOf("Delta", "alpha", "Charlie", "bravo")[n % 4] + " $n", "Artist ${n % 3}", durationMs = 100_000L + (12 - n) * 1_000L)
        }
        runBlocking { playlists.library.add("Long list", songs, artworkUrl = null) }
        setContent { ValenApp(coordinator, playlists, "playlists") }
        settle()
        onAllNodesWithText("Long list").onFirst().performClick()
        settle()

        onNodeWithText("Playlist order").assertExists()
        onNodeWithText("Title").performClick()
        settle()
        onNodeWithText("Title A–Z").assertExists()
        // Play follows the order on screen: alpha first.
        onNodeWithText("Play").performClick()
        settleUntil { coordinator.snapshot.value?.track != null }
        assertEquals("alpha 1", coordinator.queue.value.first().title)
        assertEquals(songs.map { it.title }.sortedBy { it.lowercase() }, coordinator.queue.value.map { it.title })

        // Finding narrows the rows only; the field is the one that says so.
        onAllNodes(hasSetTextAction())[0].performTextInput("charlie")
        settle(600)
        assertEquals(3, onAllNodesWithText("Charlie", substring = true).fetchSemanticsNodes().size)
        assertTrue(onAllNodesWithText("Delta 0").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `a phone opens the stage and the queue as sheets and closes them again`() = inApp(390, 844) { coordinator, playlists ->
        runBlocking {
            val songs = coordinator.unifiedSearch("warm up").tracks
            coordinator.play(songs[0], songs)
        }
        setContent { ValenApp(coordinator, playlists) }
        settle()

        onNodeWithText("Open player").performClick()
        settle()
        onNodeWithContentDescription("Close the player").assertExists()
        // Home is still composed under the sheet and has an "Up next" of its own; the stage's is the later one.
        onAllNodesWithText("Up next").onLast().performClick()
        settle()
        onNodeWithContentDescription("Close the queue").performClick()
        settle()
        onNodeWithContentDescription("Close the player").performClick()
        settle()
        onNodeWithText("Open player").assertExists()
    }

    @Test
    fun `playlists open, play, and refuse a link no service can read`() = inApp(1600, 900) { coordinator, playlists ->
        runBlocking {
            val found = coordinator.unifiedSearch("warm up").tracks
            playlists.library.add("Night drive", found.take(3), artworkUrl = null)
        }
        setContent { ValenApp(coordinator, playlists) }
        settle()

        // Home leads with what the person keeps, not with setup.
        onAllNodesWithText("Night drive").onFirst().performClick()
        settle()
        // The card plays the list: the three songs become the queue, in the order they were kept.
        assertEquals(3, coordinator.queue.value.size)
        assertEquals(0, coordinator.index.value)
        scrollHomeTo("Your playlists")
        onNodeWithText("Your playlists").assertExists()

        onNode(tab("Playlists")).performClick()
        settle()
        onAllNodesWithText("Night drive").onFirst().performClick()
        settle()
        // Leaving the list and coming back finds it still open, not the shelf again.
        onNodeWithText("Home").performClick()
        settle()
        onNode(tab("Playlists")).performClick()
        settle()
        onNodeWithContentDescription("Back to playlists").performClick()
        settle()

        onNodeWithText("Import").performClick()
        settle()
        // A link this app cannot read is refused by name; no library entry is invented.
        onNode(hasSetTextAction()).performTextInput("https://example.com/not-a-playlist")
        onNodeWithText("Import").performClick()
        settle()
        onNodeWithText("That is not a Spotify, YouTube Music, SoundCloud, Apple Music or Deezer playlist link", substring = true).assertExists()
        assertEquals(1, playlists.library.playlists.value.size)

        // The seeded list is still the three songs the fake services answered with.
        assertEquals(3, playlists.library.playlists.value.single().tracks.size)
    }

    private fun PlaybackCoordinator.unifiedSearchCount(query: String): Int =
        runBlocking { unifiedSearch(query).hits.size }

    @Test
    fun `the welcome walks from hello to home and keeps what was picked`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            runSkikoComposeUiTest(size = Size(1600f, 900f)) {
                mainClock.autoAdvance = false
                val coordinator = PlaybackCoordinator(
                    providers = ProviderId.services.map { FakeProvider(it) },
                    scope = scope,
                    settingsStore = SettingsStore(read = { null }, write = {}),
                )
                setContent { ValenApp(coordinator, playlists(coordinator)) }
                settle()
                onNodeWithText("Start").performClick()
                settle()
                onNode(hasSetTextAction()).performTextInput("dodo")
                settle()
                onNodeWithText("Next").performClick()
                settle()
                onNodeWithText("Daft Punk").performClick()
                settle()
                onNodeWithText("Next").performClick()
                settle()
                onNodeWithText("Skip").performClick() // no songs
                settle()
                onNodeWithText("Next").performClick() // picture
                settle()
                onNodeWithText("Next").performClick() // services and colour
                settle()
                onNodeWithText("Let's go").performClick()
                settle(1_200L)
                assertTrue(coordinator.settings.value.onboarded)
                assertEquals("dodo", coordinator.settings.value.profileName)
                assertEquals(listOf("Daft Punk"), coordinator.settings.value.favouriteArtists)
                onNodeWithText("Search").assertExists()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `a genre mix is made, saved, and keeps its recipe`() = inApp(1600, 900) { coordinator, playlists ->
        setContent { ValenApp(coordinator, playlists, Route.Mix.name) }
        settle()
        onNodeWithText("Genres").performClick()
        settle()
        onNodeWithText("Pop").performClick()
        settle()
        onNodeWithText("Make it").performClick()
        settleUntil { runCatching { onNodeWithText("Save").assertExists() }.isSuccess }
        settle()
        onNodeWithText("Save").performClick()
        settleUntil { playlists.library.playlists.value.isNotEmpty() }
        val saved = playlists.library.playlists.value.single()
        assertTrue(saved.tracks.isNotEmpty())
        assertEquals(listOf("Pop"), saved.smart?.genres)
    }

    @Test
    @org.junit.jupiter.api.Timeout(180)
    fun `about credits both, and clearing data empties everything and opens the welcome`() = inApp(1600, 900) { coordinator, playlists ->
        runBlocking { playlists.library.add("Night drive", coordinator.unifiedSearch("warm up").tracks.take(2)) }
        setContent { ValenApp(coordinator, playlists) }
        settle()
        onNodeWithText("Settings").performClick()
        settle()
        onNode(hasText("your data", substring = true) and hasClickAction()).performClick()
        settle()
        // Below the fold: pressed through its click action, which needs no scrolling.
        onNodeWithText("Who made Valen").performSemanticsAction(SemanticsActions.OnClick)
        settle()
        onNodeWithText("dodo986").assertExists()
        onNodeWithText("Every other shit").assertExists()
        onNodeWithText("Overall best person").assertExists()

        onNodeWithText("Settings").performClick()
        settle()
        // The part chosen last is still open.
        onNodeWithText("Clear data").performSemanticsAction(SemanticsActions.OnClick)
        settle()
        onNodeWithText("Clear everything").performSemanticsAction(SemanticsActions.OnClick)
        settleUntil { !coordinator.settings.value.onboarded && playlists.library.playlists.value.isEmpty() }
        settle()
        assertTrue(playlists.library.playlists.value.isEmpty())
        assertEquals(false, coordinator.settings.value.onboarded)
        onNodeWithText("Start").assertExists()
    }

    @Test
    fun `the song menu plays next, likes, adds to a new list and sets a sleep timer`() = inApp(1600, 900) { coordinator, playlists ->
        setContent { ValenApp(coordinator, playlists) }
        settle()
        onNodeWithText("Search").performClick()
        settle()
        onNode(hasSetTextAction()).performTextInput("anything")
        settle(1_200L)
        onAllNodesWithText("Spotify song 0")[0].performClick()
        settleUntil { coordinator.snapshot.value?.track?.title == "Spotify song 0" }
        settle()
        val playing = coordinator.snapshot.value!!.track!!

        // A row's ⋯ (the rows come before the dock's): "Play next" puts its song straight after.
        val fourth = runBlocking { coordinator.unifiedSearch("anything").tracks[3] }
        onAllNodesWithContentDescription("More")[3].performClick()
        settle()
        onNodeWithText("Play next").performClick()
        settle()
        assertEquals(fourth.key, coordinator.queue.value[coordinator.index.value + 1].key)

        // The dock's ⋯ opens the player's menu: the heart, a new list with the song in it.
        onAllNodesWithContentDescription("More").onLast().performClick()
        settle()
        onNodeWithText("Start radio").assertExists()
        onAllNodesWithContentDescription("Like").onLast().performClick()
        settle()
        assertTrue(playlists.library.isLiked(playing))
        onAllNodesWithContentDescription("Liked").onLast().assertExists()

        onNodeWithText("Add to playlist").performClick()
        settle()
        onNodeWithText("New playlist").performClick()
        settle()
        onNodeWithContentDescription("Playlist name").performTextInput("Road")
        onNodeWithText("Create").performClick()
        settle()
        val road = playlists.library.playlists.value.single { it.name == "Road" }
        assertEquals(listOf(playing.key), road.tracks.map { it.key })
        onNodeWithContentDescription("In Road").assertExists()

        // Back, then the sleep timer: set, and taken off again.
        onNodeWithContentDescription("Back").performClick()
        settle()
        onNodeWithText("Sleep timer").performClick()
        settle()
        onNodeWithText("30 min").performClick()
        settle()
        assertEquals(30, (coordinator.sleep.value as? SleepTimer.At)?.minutes)
        onNodeWithText("Turn off").performClick()
        settle()
        assertEquals(null, coordinator.sleep.value)

        onNodeWithContentDescription("Close menu").performClick()
        settle()
        onNodeWithText("Sleep timer").assertDoesNotExist()
    }

    @Test
    @org.junit.jupiter.api.Timeout(120)
    fun `an opened playlist measures its own cover without playing a song`() {
        val palette = app.valen.ui.artwork.ArtworkPalette
        val out = java.io.File("build/screens/playlist-palette").also { it.mkdirs() }
        val covers = listOf(0x2468CC, 0x26964C, 0xCE9228, 0x28A6A6).mapIndexed { index, rgb ->
            val file = java.io.File(out, "cover-$index.png")
            val image = java.awt.image.BufferedImage(64, 64, java.awt.image.BufferedImage.TYPE_INT_RGB)
            for (y in 0 until 64) for (x in 0 until 64) image.setRGB(x, y, rgb)
            javax.imageio.ImageIO.write(image, "png", file)
            file.toURI().toString()
        }
        try {
            for ((index, dimensions) in listOf(1600 to 900, 2200 to 1200, 390 to 844).withIndex()) {
                palette.clear()
                val (width, height) = dimensions
                inApp(width, height) { coordinator, playlists ->
                    coordinator.setCoverColour(index != 2)
                    val songs = (if (index == 2) covers else covers.take(1)).mapIndexed { n, url ->
                        Track(ProviderId.YOUTUBE_MUSIC, "cover-$n", "Song $n", "Artist", artworkUrl = url)
                    }
                    val ownCover = covers[1].takeIf { index == 1 }
                    val playlist = runBlocking { playlists.library.add("Cover colours", songs, artworkUrl = ownCover) }
                    val expected = ownCover ?: covers.first()
                    setContent { ValenApp(coordinator, playlists, "playlists") }
                    settle()
                    assertTrue(!palette.known(expected), "the shelf must not measure every cover")
                    onAllNodesWithText(playlist.name).onFirst().performClick()
                    settleUntil(5_000) { palette.known(expected) }
                    assertTrue(palette.known(expected), "opening a playlist must measure its header cover")
                    assertTrue(palette.measured(expected)?.accent != palette.Fallback)
                    assertEquals(null, coordinator.nowPlaying.value, "colour needs no playing song")
                    if (index == 2) {
                        assertTrue(covers.drop(1).none(palette::known), "only the mosaic's representative cover is measured")
                    }
                    settle(1_500)
                    javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png",
                        java.io.File(out, "playlist-${width}x$height.png"))
                    coordinator.setCoverColour(false)
                    settle(1_500)
                    assertEquals(palette.Neutral, palette.tones(expected), "global artwork colours remain off")
                    assertEquals(palette.Neutral.bright, app.valen.ui.theme.ValenColors.Primary)
                    val blackAndPink = onRoot().captureToImage().toAwtImage()
                    val background = java.awt.Color(blackAndPink.getRGB((width * 0.75).toInt(), 60))
                    val coverChannel = if (index == 1) background.green else background.blue
                    assertTrue(coverChannel > background.red,
                        "the playlist background must keep its cover colour in black and pink: $background")
                    javax.imageio.ImageIO.write(blackAndPink, "png",
                        java.io.File(out, "playlist-black-pink-${width}x$height.png"))
                }
            }
        } finally {
            palette.clear()
            palette.followCover = false
        }
    }

    @Test
    fun `a playlist is made on the shelf, filled from its own search, renamed, and its menu opens as a sheet on a phone`() {
        inApp(1600, 900) { coordinator, playlists ->
            setContent { ValenApp(coordinator, playlists) }
            settle()
            onNode(tab("Playlists")).performClick()
            settle()
            onAllNodesWithText("New playlist")[0].performClick()
            settle()
            onNodeWithContentDescription("Playlist name").performTextInput("Morning")
            onNodeWithText("Create").performClick()
            settle()
            val morning = playlists.library.playlists.value.single { it.name == "Morning" }
            assertTrue(morning.isOwn)
            // It opens at once, empty, with its own search for songs to add.
            onNodeWithText("No songs yet").assertExists()
            onNode(hasSetTextAction()).performTextInput("warm")
            settle(1_200L)
            settleUntil { onAllNodesWithContentDescription("Add to Morning").fetchSemanticsNodes().size >= 2 }
            onAllNodesWithContentDescription("Add to Morning")[0].performClick()
            settle()
            onAllNodesWithContentDescription("Add to Morning")[0].performClick()
            settle()
            assertEquals(2, playlists.library.get(morning.id)?.tracks?.size)
            onNodeWithText("Shuffle").assertExists()

            onNodeWithContentDescription("Rename").performClick()
            settle()
            onNodeWithContentDescription("Playlist name").performTextClearance()
            onNodeWithContentDescription("Playlist name").performTextInput("Mornings")
            onNodeWithContentDescription("Playlist name").performImeAction()
            settle()
            assertEquals("Mornings", playlists.library.get(morning.id)?.name)
        }

        inApp(390, 844) { coordinator, playlists ->
            runBlocking {
                val songs = coordinator.unifiedSearch("warm up").tracks
                coordinator.play(songs[0], songs)
            }
            setContent { ValenApp(coordinator, playlists) }
            settle()
            // A long press on the mini player (the last thing that takes one) opens the sheet.
            onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)).onLast()
                .performSemanticsAction(SemanticsActions.OnLongClick)
            settle()
            onNodeWithText("Sleep timer").assertExists()
            // Its centre is under the sheet, so the scrim is pressed by its action, not at a point.
            onNodeWithContentDescription("Close menu").performSemanticsAction(SemanticsActions.OnClick)
            settle()
            onNodeWithText("Sleep timer").assertDoesNotExist()

            // Over the stage, which is a sheet of its own: the ⋯ in its corner opens the menu above it.
            onNodeWithText("Open player").performClick()
            settle()
            onAllNodesWithContentDescription("More").onLast().performClick()
            settle()
            onNodeWithText("Start radio").assertExists()
            // Its centre is under the sheet, so the scrim is pressed by its action, not at a point.
            onNodeWithContentDescription("Close menu").performSemanticsAction(SemanticsActions.OnClick)
            settle()
            onNodeWithContentDescription("Close the player").assertExists()
        }
    }

    @Test
    fun `the sound notebook takes a preset, turns its pages, writes its notes and switches off`() {
        inApp(1600, 900) { coordinator, playlists ->
            val songs = runBlocking { coordinator.unifiedSearch("warm up").tracks }
            val spotifySong = songs.first { it.provider == ProviderId.SPOTIFY }
            val ytmSong = songs.first { it.provider == ProviderId.YOUTUBE_MUSIC }
            runBlocking { coordinator.play(spotifySong, songs) }
            setContent { ValenApp(coordinator, playlists) }
            settle()
            onNodeWithText("Open player").performClick()
            settle()
            onNodeWithContentDescription("Sound").performClick()
            settle(900L)
            onNodeWithText("Presets").assertExists()

            // A Spotify song: the notebook is shut under a note that says why, and nothing under it moves.
            onNodeWithText("Spotify plays without effects").assertExists()
            onNodeWithText("Nightcore").performClick()
            settle()
            assertEquals(null, coordinator.sound.value.preset)
            onNodeWithText("Play it with effects").assertExists()

            // A YouTube Music song: the note is gone and the notebook works.
            runBlocking { coordinator.play(ytmSong, songs) }
            settle(900L)
            onNodeWithText("Spotify plays without effects").assertDoesNotExist()

            onNodeWithText("Nightcore").performClick()
            settle(900L)
            assertEquals("nightcore", coordinator.sound.value.preset)
            onNodeWithText("Sped up to 1.25×").assertExists()

            // Tone: the bass slider set three quarters along is +6 dB, and the notebook writes it down.
            onNodeWithText("Tone").performClick()
            settle(900L)
            onNodeWithContentDescription("Bass").performSemanticsAction(SemanticsActions.SetProgress) { it(0.75f) }
            settle(900L)
            assertEquals(6f, coordinator.sound.value.bass)
            assertTrue(coordinator.sound.value.edited)
            onNodeWithText("Bass +6 dB").assertExists()

            onNodeWithContentDescription("Effects").performClick()
            settle(900L)
            assertEquals(false, coordinator.sound.value.on)
            onNodeWithText("Effects off").assertExists()
            onNodeWithContentDescription("Close sound").performClick()
            settle()
        }

        inApp(390, 844) { coordinator, playlists ->
            runBlocking {
                val songs = coordinator.unifiedSearch("warm up").tracks
                coordinator.play(songs[0], songs)
            }
            setContent { ValenApp(coordinator, playlists) }
            settle()
            onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)).onLast()
                .performSemanticsAction(SemanticsActions.OnLongClick)
            settle()
            onNodeWithText("Sound").performSemanticsAction(SemanticsActions.OnClick)
            settle(900L)
            onNodeWithText("Presets").assertExists()
            onNodeWithText("As recorded").assertExists()
            onNodeWithContentDescription("Close sound").performClick()
            settle()
            onNodeWithText("Presets").assertDoesNotExist()
        }
    }

    @Test
    fun `external sign-in sheet opens, accepts pasted cookies, and cancels cleanly`() {
        for ((width, height) in listOf(1600 to 900, 390 to 844)) {
            val promptFlow = MutableStateFlow<app.valen.core.SignInPrompt?>(null)
            var pastedToken: String? = null
            var cancelled = false
            inApp(width, height, signInPrompt = promptFlow) { coordinator, playlists ->
                setContent { ValenApp(coordinator, playlists) }
                settle()

                promptFlow.value = app.valen.core.SignInPrompt(
                    provider = ProviderId.SPOTIFY,
                    loginUrl = "https://accounts.spotify.com/login",
                    status = "Finish signing in in your browser.",
                    hasBrowserProfile = true,
                    cookieHint = "sp_dc",
                    onOpenBrowser = {},
                    onCheckNow = {},
                    onImportFile = {},
                    onPasteCookie = { pasted ->
                        pastedToken = pasted
                        promptFlow.value = null
                    },
                    onCancel = {
                        cancelled = true
                        promptFlow.value = null
                    },
                )
                settle(900L)
                onNodeWithText("Sign in to Spotify").assertExists()
                onNodeWithText("Check browser").assertExists()
                onNodeWithText("Import cookies.txt").assertExists()
                onAllNodes(hasSetTextAction()).onLast().performTextInput("sp_dc=AQ_test")
                onNodeWithText("Use").performClick()
                settle(900L)
                assertEquals("sp_dc=AQ_test", pastedToken)
                onNodeWithText("Sign in to Spotify").assertDoesNotExist()

                // Opening again and cancelling clears the sheet.
                promptFlow.value = app.valen.core.SignInPrompt(
                    provider = ProviderId.YOUTUBE_MUSIC,
                    loginUrl = "https://music.youtube.com/",
                    status = "Waiting",
                    hasBrowserProfile = false,
                    cookieHint = "SAPISID",
                    onOpenBrowser = {},
                    onCheckNow = {},
                    onImportFile = {},
                    onPasteCookie = {},
                    onCancel = {
                        cancelled = true
                        promptFlow.value = null
                    },
                )
                settle(900L)
                onNodeWithText("Sign in to YouTube Music").assertExists()
                onNodeWithText("Cancel").performSemanticsAction(SemanticsActions.OnClick)
                settle(900L)
                assertTrue(cancelled)
                onNodeWithText("Sign in to YouTube Music").assertDoesNotExist()
            }
        }
    }

    @Test
    fun `signed-in account playlists appear directly in library without importing`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            runSkikoComposeUiTest(size = Size(1600f, 900f)) {
                mainClock.autoAdvance = false
                val providers = ProviderId.services.map { FakeProvider(it) }
                runBlocking { providers.first { it.id == ProviderId.SOUNDCLOUD }.connect() }
                val coordinator = PlaybackCoordinator(
                    providers = providers,
                    scope = scope,
                    settingsStore = SettingsStore(read = { """{"onboarded":true}""" }, write = {}),
                )
                val ref = app.valen.core.PlaylistRef(
                    name = "Liked Mixtape",
                    trackCount = 2,
                    link = app.valen.core.PlaylistLink(
                        provider = ProviderId.SOUNDCLOUD,
                        playlistId = "sc-pl-1",
                        url = "https://soundcloud.com/tester/sets/liked-mixtape",
                    ),
                )
                val catalog = object : app.valen.core.PlaylistCatalog {
                    override val provider = ProviderId.SOUNDCLOUD
                    override suspend fun playlists() = listOf(ref)
                    override suspend fun read(link: app.valen.core.PlaylistLink) = app.valen.core.ReadPlaylist(
                        name = "Liked Mixtape",
                        tracks = listOf(
                            Track(ProviderId.SOUNDCLOUD, "sc-t1", "Cloud Song 1", "Tester", durationMs = 190_000L),
                            Track(ProviderId.SOUNDCLOUD, "sc-t2", "Cloud Song 2", "Tester", durationMs = 210_000L),
                        ),
                        link = link,
                    )
                }
                var clock = 1_000L
                val manager = PlaylistManager(
                    library = PlaylistLibrary(PlaylistStore(read = { null }, write = {}), clock = { clock++ }),
                    catalogs = listOf(catalog),
                    search = { _, _, _ -> emptyList() },
                    playable = { coordinator.provider(it.provider) != null },
                )

                setContent { ValenApp(coordinator, manager) }
                settle()

                // Open Playlists: the signed-in SoundCloud account's playlist appears without importing.
                onNode(tab("Playlists")).performClick()
                settle()
                onAllNodesWithText("SoundCloud").onFirst().assertExists()
                onAllNodesWithText("Liked Mixtape").onFirst().assertExists()

                // Opening it reads and displays its songs; playing starts the queue without persisting to library.
                onAllNodesWithText("Liked Mixtape").onFirst().performClick()
                settle()
                onNodeWithText("Cloud Song 1").assertExists()
                onNodeWithText("Play").performClick()
                settle()
                assertEquals(2, coordinator.queue.value.size)
                assertTrue(manager.library.playlists.value.isEmpty())

                // Import screen no longer lists "From your accounts" for playback providers.
                onNodeWithContentDescription("Back to playlists").performClick()
                settle()
                onNodeWithText("Import").performClick()
                settle()
                onNodeWithText("From your accounts").assertDoesNotExist()
                onNodeWithText("From other services").assertDoesNotExist()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `the desktop dock toggles like, sound notebook and lyrics stage`() = inApp(1600, 900, lyrics = wordsForEverySong) { coordinator, playlists ->
        val songs = runBlocking { coordinator.unifiedSearch("warm up").tracks }
        val playing = songs.first { it.provider == ProviderId.YOUTUBE_MUSIC }
        runBlocking { coordinator.play(playing, songs) }
        setContent { ValenApp(coordinator, playlists) }
        settleUntil { coordinator.snapshot.value?.track?.key == playing.key }
        settle()

        onNodeWithContentDescription("Like").performClick()
        settle()
        assertTrue(playlists.library.isLiked(playing))
        onNodeWithContentDescription("Liked").assertExists()

        onNodeWithContentDescription("Sound").performClick()
        settle(900L)
        onNodeWithText("Presets").assertExists()
        onNodeWithContentDescription("Sound").performClick()
        settle(900L)
        onNodeWithText("Presets").assertDoesNotExist()

        onNodeWithContentDescription("Lyrics").performClick()
        settle(900L)
        assertTrue(coordinator.settings.value.lyrics)
        onNodeWithContentDescription("Close the player").assertExists()
    }

    @Test
    fun `the phone bottom island blooms with playback, likes, navigates and opens the stage`() = inApp(390, 844) { coordinator, playlists ->
        setContent { ValenApp(coordinator, playlists) }
        settle()

        onNodeWithText("Home").assertExists()
        onNodeWithContentDescription("Search").assertExists()
        onNodeWithContentDescription("Playlists").assertExists()
        onNodeWithContentDescription("Now Playing").assertExists()
        assertTrue(onAllNodesWithContentDescription("Like").fetchSemanticsNodes().isEmpty())

        val songs = runBlocking { coordinator.unifiedSearch("warm up").tracks }
        runBlocking { coordinator.play(songs[0], songs) }
        settleUntil { coordinator.snapshot.value?.track?.key == songs[0].key }
        settle(1_000L)

        onAllNodesWithText(songs[0].title, useUnmergedTree = true).onFirst().assertExists()
        onNodeWithContentDescription("Like").assertExists()
        onNodeWithContentDescription("Pause").assertExists()
        onNodeWithContentDescription("Next").assertExists()

        onNodeWithContentDescription("Like").performClick()
        settle()
        assertTrue(playlists.library.isLiked(songs[0]))

        onNodeWithContentDescription("Search").performClick()
        settle()
        onNodeWithContentDescription("Liked").assertExists()

        onAllNodesWithText(songs[0].title, useUnmergedTree = true).onFirst().performClick()
        settle()
        onNodeWithContentDescription("Close the player").assertExists()
        onNodeWithContentDescription("Close the player").performClick()
        settle()

        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)).onLast()
            .performSemanticsAction(SemanticsActions.OnLongClick)
        settle()
        onNodeWithText("Sleep timer").assertExists()
    }

    @Test
    fun `the sidebar lists playlists directly, opens them, toggles private mode and omits removed tabs`() = inApp(1600, 900) { coordinator, playlists ->
        val songs = runBlocking { coordinator.unifiedSearch("warm up").tracks }
        runBlocking {
            playlists.library.toggleLiked(songs.first())
            for (i in 1..7) {
                playlists.library.add("Mix $i", songs.take(2), artworkUrl = null)
            }
        }
        setContent { ValenApp(coordinator, playlists) }
        settle()

        onNodeWithText("Home").assertExists()
        onNodeWithText("Search").assertExists()
        onNode(tab("Playlists")).assertExists()
        onNodeWithText("Profile").assertExists()
        onNodeWithText("Settings").assertExists()
        assertTrue(onAllNodesWithText("Now Playing").fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodesWithText("Queue").fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodesWithText("About").fetchSemanticsNodes().isEmpty())

        onAllNodesWithText("Mix 1").onLast().performClick()
        settle()
        onNodeWithContentDescription("Back to playlists").assertExists()

        onNode(tab("Playlists")).performClick()
        settle()
        assertTrue(onAllNodesWithContentDescription("Back to playlists").fetchSemanticsNodes().isEmpty())

        onNodeWithContentDescription("Private mode off").performClick()
        settle()
        assertTrue(coordinator.settings.value.privateMode)
        onNodeWithContentDescription("Private mode on").assertExists()
        onNodeWithContentDescription("Private mode on").performClick()
        settle()
        assertEquals(false, coordinator.settings.value.privateMode)
    }

    @Test
    fun `playlist context menu plays, renames, duplicates and deletes a playlist`() = inApp(1600, 900) { coordinator, playlists ->
        val songs = runBlocking { coordinator.unifiedSearch("warm up").tracks }
        val target = runBlocking { playlists.library.add("Late Night", songs.take(3), artworkUrl = null) }
        val playlistMenu = app.valen.ui.menu.PlaylistMenuState()
        setContent {
            ValenApp(
                coordinator = coordinator,
                playlists = playlists,
                playlistMenu = playlistMenu,
            )
        }
        settle()

        // Right-clicking the sidebar playlist row opens its poured glass menu directly.
        onAllNodesWithText("Late Night").onLast().performMouseInput { rightClick() }
        settle()
        onNodeWithText("Play").assertExists()
        onNodeWithText("Shuffle").assertExists()
        onNodeWithText("Play next").assertExists()
        onNodeWithText("Add to queue").assertExists()
        onNodeWithText("Rename").assertExists()
        onNodeWithText("Duplicate").assertExists()
        onNodeWithText("Delete playlist").assertExists()

        // Rename through the inline sub-page.
        onNodeWithText("Rename").performClick()
        settle()
        onNodeWithText("Rename playlist").assertExists()
        onNodeWithText("Save").assertExists()

        // Duplicate creates an independent copy in the library.
        onNodeWithContentDescription("Back").performClick()
        settle()
        onNodeWithText("Duplicate").performClick()
        settle()
        assertTrue(playlists.library.playlists.value.any { it.name == "Late Night (copy)" })

        // Re-open and delete the duplicate through the confirmation sub-page.
        val copy = playlists.library.playlists.value.first { it.name == "Late Night (copy)" }
        playlistMenu.open(copy)
        settle()
        onNodeWithText("Delete playlist").performClick()
        settle()
        onNodeWithText("Delete").performClick()
        settle()
        assertTrue(playlists.library.playlists.value.none { it.id == copy.id })
    }

    @Test
    @org.junit.jupiter.api.Timeout(120)
    fun `brand-new user home shows alive idle hero, mixes, widgets, and working filter pills`() {
        for ((width, height) in listOf(390 to 844, 1600 to 900)) {
            inApp(width, height) { coordinator, playlists ->
                setContent { ValenApp(coordinator, playlists) }
                settleUntil(5_000) { runCatching { onNodeWithText("Press play on something new").assertExists() }.isSuccess }
                onNodeWithText("Press play on something new").assertExists()
                onNodeWithText("Set the mood").assertExists()
                settleUntil(5_000) { runCatching { onNodeWithText("Daily mix 01").assertExists() }.isSuccess }
                scrollHomeTo("Made for you", maxIndex = 6)
                onNodeWithText("Made for you").assertExists()

                scrollHomeTop()
                onNodeWithText("Mixes").performClick()
                settle(400)
                scrollHomeTo("Mixes for you")
                onNodeWithText("Mixes for you").assertExists()

                scrollHomeTop()
                onNodeWithText("Explore").performClick()
                settle(400)
                onNodeWithText("Tune your taste").assertExists()
                onNodeWithText("Search artists...").assertExists()
                onNodeWithText("Spotify").assertExists()
                onNodeWithText("YT Music").assertExists()
                onNodeWithText("SoundCloud").assertExists()

                onNodeWithText("Spotify").performClick()
                settle(400)
                onNodeWithText("Glass Harbour").assertExists()
                onNodeWithText("Glass Harbour").performClick()
                settle(300)
                onNodeWithText("Spotify").performClick()
                settle(300)
                onNodeWithText("1 selected · mixes updated").assertExists()
                onNodeWithText("Glass Harbour").performClick()
                settle(300)
                onNodeWithText("Pick artists to shape your mixes").assertExists()

                onNode(hasSetTextAction()).performTextInput("night")
                settle(500)
                onNodeWithText("Night Drive").assertExists()
                onNodeWithContentDescription("Clear artist search").performClick()
                settle(200)

                scrollHomeTo("Explore by sound")
                onNodeWithText("Explore by sound").assertExists()

                scrollHomeTop()
                onNodeWithText("All").performClick()
                settle(400)
                scrollHomeTop()
                onNodeWithText("Press play on something new").assertExists()
            }
        }
    }

    @Test
    @org.junit.jupiter.api.Timeout(120)
    fun `profile shows social counts followers and following pages and public user profiles`() {
        for ((width, height) in listOf(390 to 844, 1600 to 900)) {
            inApp(width, height) { coordinator, playlists ->
                runBlocking {
                    coordinator.connect(ProviderId.SPOTIFY)
                    coordinator.connect(ProviderId.YOUTUBE_MUSIC)
                }
                setContent { ValenApp(coordinator, playlists, "profile") }
                settleUntil(5_000) { runCatching { onNodeWithText("8 Followers").assertExists() }.isSuccess }
                onNodeWithText("111 Following").assertExists()
                onNodeWithText("Public playlists").assertExists()

                // Open Followers, inspect Alice, switch services to YT Music Following, then back to Spotify & Bob.
                onNodeWithText("8 Followers").performClick()
                settle(400)
                settleUntil(5_000) { runCatching { onNodeWithText("Alice").assertExists() }.isSuccess }

                onNodeWithText("Following").performClick()
                settle(400)
                onNodeWithText("Night Drive").assertExists()
                onNodeWithText("Bob").assertExists()

                onNodeWithText("YT Music").performClick()
                settle(400)
                settleUntil(5_000) { runCatching { onNodeWithText("Neon Coast").assertExists() }.isSuccess }

                onNodeWithText("Spotify").performClick()
                settle(400)
                onNode(hasSetTextAction()).performTextInput("bob")
                settle(200)
                onNodeWithText("Bob").performClick()
                settle(400)

                // Bob's public profile loads counts, public playlists, and Follow/Following toggle.
                settleUntil(5_000) { runCatching { onNodeWithText("Bob Mix").assertExists() }.isSuccess }
                onNodeWithText("Follow").performClick()
                settle(300)
                onNodeWithText("Following").assertExists()

                // Navigate back through Following -> Profile.
                onNodeWithContentDescription("Back").performClick()
                settle(300)
                onNodeWithContentDescription("Back").performClick()
                settle(300)
                onNodeWithText("8 Followers").assertExists()
            }
        }
    }

    @Test
    @org.junit.jupiter.api.Timeout(60)
    fun `whats new appears after upgrading to beta 6 and saves live choices`() = runSkikoComposeUiTest(
        Size(1280f, 800f),
    ) {
        mainClock.autoAdvance = false
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val coordinator = PlaybackCoordinator(
                providers = ProviderId.services.map { FakeProvider(it) },
                scope = scope,
                settingsStore = SettingsStore(read = { """{"onboarded":true,"lastSeenVersion":"1.0.0-beta.5"}""" }, write = {}),
                version = "1.0.0-beta.6",
            )
            val playlists = playlists(coordinator)
            setContent { ValenApp(coordinator, playlists, "home") }
            settleUntil(5_000) { runCatching { onNodeWithText("What's new in Beta 6").assertExists() }.isSuccess }
            onNodeWithText("Deck").assertExists()
            onNodeWithText("Bedside").assertExists()
            onNodeWithText("Drive").assertExists()

            // Page 1: pick Deck live from What's New
            onNodeWithText("Deck").performClick()
            settle(250)
            assertEquals(app.valen.core.NowPlayingStyle.DECK, coordinator.settings.value.nowPlayingStyle)

            // Page 2: Spray can & Signal path
            onNodeWithText("Next").performClick()
            settle(350)
            onNodeWithText("FLAC").assertExists()

            // Page 3: Loop & skip (live SponsorBlock toggle)
            onNodeWithText("Next").performClick()
            settle(350)
            onNodeWithText("SponsorBlock on YouTube Music").assertExists()
            val sbBefore = coordinator.settings.value.sponsorBlock.enabled
            onNodeWithContentDescription("SponsorBlock").performClick()
            settle(250)
            assertEquals(!sbBefore, coordinator.settings.value.sponsorBlock.enabled)

            // Page 4: Library (live Romanize toggle)
            onNodeWithText("Next").performClick()
            settle(350)
            onNodeWithText("Tag editor & MusicBrainz").assertExists()
            val romBefore = coordinator.settings.value.lyricsRomanize
            onNodeWithContentDescription("Romanize lyrics").performClick()
            settle(250)
            assertEquals(!romBefore, coordinator.settings.value.lyricsRomanize)

            // Page 5: Everywhere -> dismiss & mark Beta 6 seen
            onNodeWithText("Next").performClick()
            settle(350)
            onNodeWithText("Android Auto").assertExists()
            onNodeWithText("Start listening").performClick()
            settle(400)
            assertEquals("1.0.0-beta.6", coordinator.settings.value.lastSeenVersion)
            assertTrue(onAllNodesWithText("What's new in Beta 6").fetchSemanticsNodes().isEmpty())
        } finally {
            scope.cancel()
        }
    }
}
