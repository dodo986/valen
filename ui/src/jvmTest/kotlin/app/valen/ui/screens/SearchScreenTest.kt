/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.screens

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import app.valen.core.MusicProvider
import app.valen.core.PlaybackCoordinator
import app.valen.core.PlayerSnapshot
import app.valen.core.PlaylistLibrary
import app.valen.core.PlaylistManager
import app.valen.core.PlaylistStore
import app.valen.core.ProviderEvent
import app.valen.core.ProviderId
import app.valen.core.SessionState
import app.valen.core.SettingsStore
import app.valen.core.Track
import app.valen.ui.ValenApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

@OptIn(ExperimentalTestApi::class)
class SearchScreenTest {

    private class FakeProvider(override val id: ProviderId) : MusicProvider {
        override val session = MutableStateFlow<SessionState>(SessionState.SignedOut)
        override val player = MutableStateFlow<PlayerSnapshot?>(null)
        override val events = MutableSharedFlow<ProviderEvent>()
        override suspend fun connect() { session.value = SessionState.Connected("tester") }
        override suspend fun disconnect() { session.value = SessionState.SignedOut }
        override suspend fun search(query: String, limit: Int): List<Track> = List(3) { n ->
            Track(id, "$query-$n", "${id.short} $query $n", "Test Artist", durationMs = 180_000L)
        }
        override suspend fun play(track: Track, startMs: Long) {
            player.value = PlayerSnapshot(track = track, isPlaying = true, durationMs = track.durationMs)
        }
        override suspend fun pause() {}
        override suspend fun resume() {}
        override suspend fun seek(positionMs: Long) {}
        override suspend fun setVolume(volume: Float) {}
        override suspend fun close() {}
    }

    private fun testHarness(): Triple<CoroutineScope, PlaybackCoordinator, PlaylistManager> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val coordinator = PlaybackCoordinator(
            providers = ProviderId.services.map { FakeProvider(it) },
            scope = scope,
            settingsStore = SettingsStore(read = { """{"onboarded":true}""" }, write = {}),
            version = "1.0.0-test",
        )
        val playlists = PlaylistManager(
            library = PlaylistLibrary(PlaylistStore(read = { null }, write = {})),
            search = { provider, query, _ -> listOf(Track(provider, query, query, "Artist")) },
            playable = { true },
        )
        return Triple(scope, coordinator, playlists)
    }

    @Test
    @Timeout(120)
    fun `wide search renders split browse grid and opens category detail`() = runSkikoComposeUiTest(
        size = Size(1600f, 900f),
    ) {
        val (scope, coordinator, playlists) = testHarness()
        try {
            mainClock.autoAdvance = false
            setContent { ValenApp(coordinator, playlists, startRoute = "search") }
            mainClock.advanceTimeBy(800L)

            onNodeWithText("Moods & moments").assertExists()
            onNodeWithText("Genres").assertExists()
            onNodeWithText("Chill").assertExists()
            onNodeWithText("Focus").assertExists()
            onNodeWithText("Indie").assertExists()
            onNodeWithText("Electronic").assertExists()

            onNodeWithText("Chill").performClick()
            mainClock.advanceTimeBy(700L)

            onNodeWithText("All moods & genres").assertExists()
            onNodeWithText("Play mix").assertExists()

            onNodeWithText("All moods & genres").performClick()
            mainClock.advanceTimeBy(700L)

            onNodeWithText("Moods & moments").assertExists()
        } finally {
            scope.cancel()
        }
    }

    @Test
    @Timeout(120)
    fun `compact search renders single-column moods and genres`() = runSkikoComposeUiTest(
        size = Size(390f, 844f),
    ) {
        val (scope, coordinator, playlists) = testHarness()
        try {
            mainClock.autoAdvance = false
            setContent { ValenApp(coordinator, playlists, startRoute = "search") }
            mainClock.advanceTimeBy(800L)

            onNodeWithText("Moods & moments").assertExists()
            onNodeWithText("Chill").assertExists()
        } finally {
            scope.cancel()
        }
    }

    @Test
    @Timeout(120)
    fun `typing a query switches browse to results without duplicate rows`() = runSkikoComposeUiTest(
        size = Size(1600f, 900f),
    ) {
        val (scope, coordinator, playlists) = testHarness()
        try {
            mainClock.autoAdvance = false
            setContent { ValenApp(coordinator, playlists, startRoute = "search") }
            mainClock.advanceTimeBy(600L)

            onNode(hasSetTextAction()).performTextInput("echo")
            mainClock.advanceTimeBy(1_200L)

            assertEquals(1, onAllNodesWithText("Spotify echo 0").fetchSemanticsNodes().size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    @Timeout(120)
    fun `source chips support liquid multi-select splitting and merging back to All`() = runSkikoComposeUiTest(
        size = Size(1600f, 900f),
    ) {
        val (scope, coordinator, playlists) = testHarness()
        try {
            mainClock.autoAdvance = false
            setContent { ValenApp(coordinator, playlists, startRoute = "search") }
            mainClock.advanceTimeBy(800L)

            fun chip(label: String) = onNode(hasText(label) and hasClickAction())
            chip("Spotify").performClick()
            mainClock.advanceTimeBy(400L)
            chip("YT Music").performClick()
            mainClock.advanceTimeBy(500L)
            chip("SoundCloud").performClick()
            mainClock.advanceTimeBy(500L)
            chip("YT Music").performClick()
            mainClock.advanceTimeBy(500L)
            chip("All").performClick()
            mainClock.advanceTimeBy(600L)

            chip("All").assertExists()
            chip("Spotify").assertExists()
            chip("YT Music").assertExists()
            chip("SoundCloud").assertExists()
        } finally {
            scope.cancel()
        }
    }
}
