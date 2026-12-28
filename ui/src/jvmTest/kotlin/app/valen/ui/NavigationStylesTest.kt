/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import app.valen.core.MusicProvider
import app.valen.core.NavigationStyle
import app.valen.core.PlaybackCoordinator
import app.valen.core.PlayerSnapshot
import app.valen.core.PlaylistLibrary
import app.valen.core.PlaylistManager
import app.valen.core.PlaylistStore
import app.valen.core.ProviderEvent
import app.valen.core.ProviderId
import app.valen.core.SessionState
import app.valen.core.SettingsStore
import app.valen.core.StageChromeMode
import app.valen.core.Track
import app.valen.ui.components.CaptionButton
import app.valen.ui.components.LocalWindowCaption
import app.valen.ui.components.WindowButtons
import app.valen.ui.components.WindowCaption
import app.valen.ui.theme.Layout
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

@OptIn(ExperimentalTestApi::class)
class NavigationStylesTest {

    private class FakeProvider(override val id: ProviderId) : MusicProvider {
        override val session = MutableStateFlow<SessionState>(SessionState.SignedOut)
        override val player = MutableStateFlow<PlayerSnapshot?>(null)
        override val events = MutableSharedFlow<ProviderEvent>()
        override suspend fun connect() { session.value = SessionState.Connected("tester") }
        override suspend fun disconnect() { session.value = SessionState.SignedOut }
        override suspend fun search(query: String, limit: Int): List<Track> = List(3) { n ->
            Track(id, "$query-$n", "Song $n for $query", "Test Artist", durationMs = 180_000L)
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

    private fun makeEnv(): Triple<CoroutineScope, PlaybackCoordinator, PlaylistManager> {
        val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        val coordinator = PlaybackCoordinator(
            providers = ProviderId.services.map { FakeProvider(it) },
            settingsStore = SettingsStore(read = { """{"onboarded":true}""" }, write = {}),
            scope = scope,
        )
        var clock = 1_000L
        val library = PlaylistLibrary(PlaylistStore(read = { null }, write = {}), clock = { clock++ })
        val playlists = PlaylistManager(
            library = library,
            search = { provider, query, _ ->
                listOf(Track(provider = provider, id = query, title = query, artist = "Artist"))
            },
            playable = { coordinator.provider(it.provider) != null },
        )
        runBlocking {
            val sample = Track(ProviderId.SOUNDCLOUD, "t1", "Midnight Signal", "Neon Coast", durationMs = 200_000L)
            library.toggleLiked(sample)
            val created = library.create("Late Drive")
            library.addTracks(created.id, listOf(sample))
        }
        return Triple(scope, coordinator, playlists)
    }

    private fun SkikoComposeUiTest.settle(ms: Long = 700L) {
        mainClock.advanceTimeBy(ms)
    }

    @Test
    fun allFourNavigationStylesRenderAtWideAndRailWidths() {
        val (scope, coordinator, playlists) = makeEnv()
        try {
            for (style in NavigationStyle.entries) {
                coordinator.setNavigationStyle(style)
                for (size in listOf(Size(1600f, 900f), Size(900f, 640f))) {
                    runSkikoComposeUiTest(size = size) {
                        mainClock.autoAdvance = false
                        setContent {
                            ValenApp(
                                coordinator = coordinator,
                                playlists = playlists,
                                suppressWhatsNew = true,
                            )
                        }
                        settle()
                    }
                }
            }
        } finally {
            scope.cancel()
        }
    }

    /** The strip the window is dragged by (Windows) takes every press: nothing else may need one there. */
    @Test
    fun nothingToPressIsUnderTheWindowsOwnButtons() {
        val (scope, coordinator, playlists) = makeEnv()
        val placed = mutableMapOf<CaptionButton, Rect>()
        val pressed = mutableListOf<CaptionButton>()
        val caption = WindowCaption(onPress = { pressed += it }, onPlaced = { button, at -> placed[button] = at })
        val own = setOf("Minimise", "Maximise", "Close")
        val strip = Layout.captionHeight.value
        try {
            runBlocking {
                val song = Track(ProviderId.SOUNDCLOUD, "t1", "Midnight Signal", "Neon Coast", durationMs = 200_000L)
                coordinator.play(song, listOf(song))
            }
            for (style in NavigationStyle.entries) {
                coordinator.setNavigationStyle(style)
                // Every place on a wide window and a narrow one; the other styles where they differ.
                val first = style == NavigationStyle.entries.first()
                val sizes = listOf(Size(1600f, 900f), Size(420f, 844f))
                val routes = listOf("home", "now-playing", "search", "playlists", "queue", "settings", "import")
                for (size in if (first) sizes else sizes.take(1)) {
                    for (route in if (first) routes else routes.take(2)) {
                        placed.clear()
                        runSkikoComposeUiTest(size = size) {
                            mainClock.autoAdvance = false
                            setContent {
                                CompositionLocalProvider(LocalWindowCaption provides caption) {
                                    Box(Modifier.fillMaxSize()) {
                                        ValenApp(
                                            coordinator = coordinator,
                                            playlists = playlists,
                                            startRoute = route,
                                            suppressWhatsNew = true,
                                        )
                                        WindowButtons(caption, Modifier.align(Alignment.TopEnd))
                                    }
                                }
                            }
                            settle()
                            val under = onAllNodes(hasClickAction()).fetchSemanticsNodes().filter { node ->
                                val at = node.boundsInRoot
                                // A big one may reach into the strip while a whole target of it is left below.
                                at.height > 0f && at.top < strip && at.bottom - strip < 44f &&
                                    node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().none { it in own && at.top == 0f }
                            }
                            assertTrue(under.isEmpty()) {
                                "$style $route at $size: " + under.joinToString { "${it.config} ${it.boundsInRoot}" }
                            }
                            assertEquals(CaptionButton.entries.toSet(), placed.keys)
                            assertEquals(size.width, placed.getValue(CaptionButton.Close).right)
                        }
                    }
                }
            }
            runSkikoComposeUiTest(size = Size(400f, 200f)) {
                setContent { WindowButtons(caption) }
                onNodeWithContentDescription("Maximise").performClick()
                caption.maximized = true
                onNodeWithContentDescription("Restore").performClick()
                onNodeWithContentDescription("Close").performClick()
            }
            assertEquals(listOf(CaptionButton.Maximize, CaptionButton.Maximize, CaptionButton.Close), pressed)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun topBarNavigationAndHistoryWork() {
        val (scope, coordinator, playlists) = makeEnv()
        coordinator.setNavigationStyle(NavigationStyle.TOP_BAR)
        try {
            runSkikoComposeUiTest(size = Size(1600f, 1400f)) {
                mainClock.autoAdvance = false
                setContent {
                    ValenApp(
                        coordinator = coordinator,
                        playlists = playlists,
                        suppressWhatsNew = true,
                    )
                }
                settle()

                // Duplicate quick search and fanned crate trigger are removed from Top Bar.
                assertEquals(0, onAllNodesWithText("Search music…").fetchSemanticsNodes().size)
                assertEquals(0, onAllNodesWithContentDescription("Open playlists crate").fetchSemanticsNodes().size)
                // Playlists strip sits right inside the Top Bar (in addition to Home).
                assertTrue(onAllNodesWithText("Late Drive").fetchSemanticsNodes().isNotEmpty())

                // Navigate to Playlists, then test Back / Forward history.
                onNode(
                    androidx.compose.ui.test.SemanticsMatcher.expectValue(
                        androidx.compose.ui.semantics.SemanticsProperties.Role,
                        androidx.compose.ui.semantics.Role.Tab,
                    ).and(androidx.compose.ui.test.hasText("Playlists")),
                ).performClick()
                settle()
                onNodeWithContentDescription("Back").performClick()
                settle()
                onNodeWithContentDescription("Forward").performClick()
                settle()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun unifiedDockCrateAndMinimalStagePillRender() {
        val (scope, coordinator, playlists) = makeEnv()
        coordinator.setNavigationStyle(NavigationStyle.UNIFIED_DOCK)
        coordinator.setStageChromeMode(StageChromeMode.ALWAYS)
        try {
            runSkikoComposeUiTest(size = Size(1600f, 1400f)) {
                mainClock.autoAdvance = false
                setContent {
                    ValenApp(
                        coordinator = coordinator,
                        playlists = playlists,
                        startRoute = "home",
                        suppressWhatsNew = true,
                    )
                }
                settle()
                onNodeWithContentDescription("Open quick lists").performClick()
                settle()
                onNodeWithText("Quick lists").assertExists()
                onNodeWithContentDescription("Filter quick lists").performClick()
                settle()
                onNodeWithText("Filter lists…").assertExists()
                onNodeWithText("Filter lists…").performTextInput("Late")
                settle()
                onNodeWithContentDescription("Close filter").performClick()
                settle()
                onNodeWithContentDescription("Filter quick lists").assertExists()
                onNodeWithContentDescription("Close quick lists").performClick()
                settle()
            }

            // On Now Playing with StageChromeMode.ALWAYS, Unified Dock stays at bottom-center (never teleports up).
            runSkikoComposeUiTest(size = Size(1600f, 1400f)) {
                mainClock.autoAdvance = false
                setContent {
                    ValenApp(
                        coordinator = coordinator,
                        playlists = playlists,
                        startRoute = "now-playing",
                        suppressWhatsNew = true,
                    )
                }
                settle()
                onNodeWithContentDescription("Open quick lists").assertExists()
            }

            // With StageChromeMode.MINIMAL, it tucks into the Minimal V pill.
            coordinator.setStageChromeMode(StageChromeMode.MINIMAL)
            runSkikoComposeUiTest(size = Size(1600f, 1400f)) {
                mainClock.autoAdvance = false
                setContent {
                    ValenApp(
                        coordinator = coordinator,
                        playlists = playlists,
                        startRoute = "now-playing",
                        suppressWhatsNew = true,
                    )
                }
                settle()
                assertEquals(1, onAllNodesWithContentDescription("Open navigation").fetchSemanticsNodes().size)
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun topBarExpandsOnNowPlayingWithCloseButton() {
        val (scope, coordinator, playlists) = makeEnv()
        coordinator.setNavigationStyle(NavigationStyle.TOP_BAR)
        coordinator.setStageChromeMode(StageChromeMode.ALWAYS)
        try {
            val track = Track(ProviderId.SOUNDCLOUD, "np-1", "Signal", "Neon Coast", durationMs = 200_000L)
            runBlocking { coordinator.play(track, listOf(track)) }
            // Animate Home -> Now Playing -> Home frame-by-frame to ensure zero negative-padding crash.
            runSkikoComposeUiTest(size = Size(1600f, 1400f)) {
                mainClock.autoAdvance = false
                setContent {
                    ValenApp(
                        coordinator = coordinator,
                        playlists = playlists,
                        startRoute = "home",
                        suppressWhatsNew = true,
                    )
                }
                settle()
                onNodeWithText("Open player").performClick()
                repeat(60) { mainClock.advanceTimeBy(16L) }
                onNodeWithContentDescription("Close the player").assertExists()
                onNodeWithContentDescription("Close the player").performClick()
                repeat(60) { mainClock.advanceTimeBy(16L) }
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun settingsNavigationCardsSwitchStyle() {
        val (scope, coordinator, playlists) = makeEnv()
        try {
            runSkikoComposeUiTest(size = Size(1600f, 1400f)) {
                mainClock.autoAdvance = false
                setContent {
                    ValenApp(
                        coordinator = coordinator,
                        playlists = playlists,
                        startRoute = "settings",
                        suppressWhatsNew = true,
                    )
                }
                settle()
                onNodeWithText("Customizability").performClick()
                settle()
                onNodeWithText("Navigation").performClick()
                settle()
                onNodeWithText("Top bar").assertExists()
                onNodeWithText("Studio frame").assertExists()
                onNodeWithText("Unified dock").assertExists()
                assertEquals(0, onAllNodesWithText("On Now Playing stage").fetchSemanticsNodes().size)
                onNodeWithText("Top bar").performClick()
                settle()
                assertEquals(NavigationStyle.TOP_BAR, coordinator.settings.value.navigationStyle)
                onNodeWithText("Studio frame").performClick()
                settle()
                assertEquals(NavigationStyle.STUDIO_FRAME, coordinator.settings.value.navigationStyle)
                onNodeWithText("Unified dock").performClick()
                settle()
                assertEquals(NavigationStyle.UNIFIED_DOCK, coordinator.settings.value.navigationStyle)
            }
        } finally {
            scope.cancel()
        }
    }

    private class FakeKillableSpotify : MusicProvider, app.valen.core.KillableProvider {
        override val id = ProviderId.SPOTIFY
        override val session = MutableStateFlow<SessionState>(SessionState.Connected("erdem"))
        override val player = MutableStateFlow<PlayerSnapshot?>(null)
        override val events = MutableSharedFlow<ProviderEvent>()
        override val killed = MutableStateFlow(false)
        override val killing = MutableStateFlow(false)
        override suspend fun connect() { session.value = SessionState.Connected("erdem") }
        override suspend fun disconnect() { session.value = SessionState.SignedOut }
        override suspend fun search(query: String, limit: Int) = emptyList<Track>()
        override suspend fun play(track: Track, startMs: Long) {}
        override suspend fun pause() {}
        override suspend fun resume() {}
        override suspend fun seek(positionMs: Long) {}
        override suspend fun setVolume(volume: Float) {}
        override suspend fun close() {}
        override suspend fun killKeepData() { killed.value = true }
        override suspend fun revive() { killed.value = false }
    }

    @Test
    fun crossfadeDefaultsOnReversedToggleAndNowPlayingPreviewsRender() {
        val (scope, coordinator, playlists) = makeEnv()
        try {
            assertEquals(app.valen.core.CrossfadeMode.CROSSMIX, coordinator.settings.value.crossfadeMode)
            runSkikoComposeUiTest(size = Size(1600f, 1400f)) {
                mainClock.autoAdvance = false
                setContent {
                    ValenApp(
                        coordinator = coordinator,
                        playlists = playlists,
                        startRoute = "settings",
                        suppressWhatsNew = true,
                    )
                }
                settle()
                onNodeWithText("Customizability").performClick()
                settle()
                onNodeWithText("Crossfade").performClick()
                settle()
                // Top toggle turns Crossfade on/off directly (no "Off" title).
                assertEquals(0, onAllNodesWithText("Off").fetchSemanticsNodes().size)
                onNodeWithText("Blend songs smoothly into each other.").performClick()
                settle()
                assertEquals(app.valen.core.CrossfadeMode.OFF, coordinator.settings.value.crossfadeMode)
                onNodeWithText("Play songs back to back with no overlap.").performClick()
                settle()
                assertEquals(app.valen.core.CrossfadeMode.CROSSMIX, coordinator.settings.value.crossfadeMode)

                // Now Playing previews render with real screenshots.
                onNodeWithText("Customizability / Crossfade").performClick()
                settle()
                onNodeWithText("Now Playing").performClick()
                settle()
                onNodeWithText("Immersive").assertExists()
                onNodeWithText("Classic").assertExists()
                onNodeWithText("Room").assertExists()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun spotifyKillButtonOpensVerbatimPopupAndTogglesRevive() {
        val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        val spotify = FakeKillableSpotify()
        val coordinator = PlaybackCoordinator(
            providers = listOf(spotify, FakeProvider(ProviderId.YOUTUBE_MUSIC), FakeProvider(ProviderId.SOUNDCLOUD)),
            settingsStore = SettingsStore(read = { """{"onboarded":true}""" }, write = {}),
            scope = scope,
        )
        val library = PlaylistLibrary(PlaylistStore(read = { null }, write = {}))
        val playlists = PlaylistManager(
            library = library,
            search = { _, _, _ -> emptyList() },
            playable = { coordinator.provider(it.provider) != null },
        )
        try {
            runSkikoComposeUiTest(size = Size(1600f, 1400f)) {
                mainClock.autoAdvance = false
                setContent {
                    ValenApp(
                        coordinator = coordinator,
                        playlists = playlists,
                        startRoute = "settings",
                        suppressWhatsNew = true,
                    )
                }
                settle()
                onNodeWithText("Kill").performClick()
                settle()
                onNodeWithText(
                    "killing spotify will save resources, it wont log you out of your account or do anything destructive. you'll keep your playlists and other data, and you can revive it later. just not the playback so no frii spotify :("
                ).assertExists()
                onNodeWithText("Ew, kill it").performClick()
                settle()
                assertTrue(spotify.killed.value)
                onNodeWithText("Revive").assertExists()
                onNodeWithText("Revive").performClick()
                settle()
                assertEquals(false, spotify.killed.value)
                onNodeWithText("Kill").assertExists()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun welcomeFlowConfiguresAppearanceAndMarksVersionSeen() {
        val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        val coordinator = PlaybackCoordinator(
            providers = ProviderId.services.map { FakeProvider(it) },
            settingsStore = SettingsStore(read = { """{"onboarded":false}""" }, write = {}),
            scope = scope,
            version = "1.0.0-beta.4",
        )
        val library = PlaylistLibrary(PlaylistStore(read = { null }, write = {}))
        val playlists = PlaylistManager(
            library = library,
            search = { _, _, _ -> emptyList() },
            playable = { coordinator.provider(it.provider) != null },
        )
        try {
            runSkikoComposeUiTest(size = Size(1600f, 1400f)) {
                mainClock.autoAdvance = false
                setContent {
                    ValenApp(
                        coordinator = coordinator,
                        playlists = playlists,
                        startRoute = "home",
                    )
                }
                settle()
                onNodeWithText("Start").performClick()
                settle()
                // Skip Name, Artists, Songs; Picture uses Next.
                repeat(3) {
                    onNodeWithText("Skip").performClick()
                    settle()
                }
                onNodeWithText("Next").performClick()
                settle()
                // Step.Look
                onNodeWithText("Shape your Valen").assertExists()
                onNodeWithText("Top bar").performClick()
                settle()
                onNodeWithText("Room").performClick()
                settle()
                assertEquals(NavigationStyle.TOP_BAR, coordinator.settings.value.navigationStyle)
                assertEquals(app.valen.core.NowPlayingStyle.ROOM, coordinator.settings.value.nowPlayingStyle)

                onNodeWithText("Next").performClick()
                settle()
                // Step.Feel
                onNodeWithText("Tune transitions & lyrics").assertExists()
                onNodeWithText("Frequent").performClick()
                settle()
                assertEquals(app.valen.core.PenFrequency.FREQUENT, coordinator.settings.value.lyricsPenFrequency)

                onNodeWithText("Next").performClick()
                settle()
                // Step.Basics -> Done
                onNodeWithText("Next").performClick()
                settle()
                onNodeWithText("Let's go").performClick()
                settle()
                assertTrue(coordinator.settings.value.onboarded)
                assertEquals("1.0.0-beta.4", coordinator.settings.value.lastSeenVersion)
            }
        } finally {
            scope.cancel()
        }
    }
}
