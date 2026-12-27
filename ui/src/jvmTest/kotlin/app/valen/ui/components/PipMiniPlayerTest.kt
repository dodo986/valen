/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import app.valen.core.ColorPreset
import app.valen.core.LyricLine
import app.valen.core.LyricWord
import app.valen.core.Lyrics
import app.valen.core.LyricsTiming
import app.valen.core.PipBackdrop
import app.valen.core.PipConfig
import app.valen.core.PipLyricsStatus
import app.valen.core.PipState
import app.valen.core.PipStyle
import app.valen.core.ProviderId
import app.valen.core.Track
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class PipMiniPlayerTest {
    @Test
    fun `renders empty, art stage, lyrics stage, and compact strip without crashing`() {
        val track = Track(
            id = "t1",
            provider = ProviderId.YOUTUBE_MUSIC,
            title = "Midnight City",
            artist = "M83",
            durationMs = 240_000L,
        )
        val lyrics = Lyrics(
            lines = listOf(
                LyricLine(
                    startMs = 0L,
                    endMs = 5_000L,
                    text = "Waiting in a car",
                    words = listOf(
                        LyricWord("Waiting", 0L, 1_500L, true),
                        LyricWord("in", 1_500L, 2_000L, true),
                        LyricWord("a", 2_000L, 2_500L, true),
                        LyricWord("car", 2_500L, 5_000L, false),
                    ),
                ),
            ),
            timing = LyricsTiming.Words,
            source = "Test",
        )
        val playing = PipState(
            track = track,
            isPlaying = true,
            positionMs = 1_200L,
            durationMs = 240_000L,
            volume = 0.8f,
            liked = true,
            followCover = false,
            colorPreset = ColorPreset.VALEN_PINK,
            lyricsStatus = PipLyricsStatus.FOUND,
            lyrics = lyrics,
        )

        runSkikoComposeUiTest(androidx.compose.ui.geometry.Size(340f, 360f)) {
            mainClock.autoAdvance = false
            setContent {
                PipMiniPlayerContent(
                    state = PipState(),
                    onToggle = {},
                    onPrevious = {},
                    onNext = {},
                    onSeek = {},
                    onSetVolume = {},
                    onToggleLike = {},
                    onRetryLyrics = {},
                    onRestoreMain = {},
                    onClose = {},
                )
            }
            mainClock.advanceTimeBy(100)
        }

        for (style in PipStyle.entries) {
            runSkikoComposeUiTest(androidx.compose.ui.geometry.Size(340f, 380f)) {
                mainClock.autoAdvance = false
                setContent {
                    PipMiniPlayerContent(
                        state = playing,
                        config = PipConfig(style = style, backdrop = PipBackdrop.AMBIENT),
                        onToggle = {},
                        onPrevious = {},
                        onNext = {},
                        onSeek = {},
                        onSetVolume = {},
                        onToggleLike = {},
                        onRetryLyrics = {},
                        onRestoreMain = {},
                        onClose = {},
                    )
                }
                mainClock.advanceTimeBy(100)
            }
        }

        // Lyrics stage + Studio Customizer overlay
        runSkikoComposeUiTest(androidx.compose.ui.geometry.Size(340f, 380f)) {
            mainClock.autoAdvance = false
            setContent {
                PipMiniPlayerContent(
                    state = playing,
                    config = PipConfig(lyricsMode = true, backdrop = PipBackdrop.CHROMA_GREEN, accentOverride = ColorPreset.CYAN),
                    customizerOpen = true,
                    onToggle = {},
                    onPrevious = {},
                    onNext = {},
                    onSeek = {},
                    onSetVolume = {},
                    onToggleLike = {},
                    onRetryLyrics = {},
                    onRestoreMain = {},
                    onClose = {},
                )
            }
            mainClock.advanceTimeBy(100)
        }

        // Streamer horizontal lower-third banner
        runSkikoComposeUiTest(androidx.compose.ui.geometry.Size(460f, 136f)) {
            mainClock.autoAdvance = false
            setContent {
                PipMiniPlayerContent(
                    state = playing,
                    config = PipConfig(style = PipStyle.VINYL_DECK, backdrop = PipBackdrop.OLED),
                    onToggle = {},
                    onPrevious = {},
                    onNext = {},
                    onSeek = {},
                    onSetVolume = {},
                    onToggleLike = {},
                    onRetryLyrics = {},
                    onRestoreMain = {},
                    onClose = {},
                )
            }
            mainClock.advanceTimeBy(100)
        }
    }

    @Test
    fun `clicking lyrics button in compact lyrics stage does not click through to lyrics`() {
        val track = Track(
            id = "t2",
            provider = ProviderId.SOUNDCLOUD,
            title = "Test Song",
            artist = "Test Artist",
            durationMs = 180_000L,
        )
        // Multiple lines so scrolled-past lines sit right above the active line near y=0
        val lines = List(12) { idx ->
            LyricLine(
                startMs = idx * 4_000L,
                endMs = (idx + 1) * 4_000L,
                text = "Scrolled lyric line number $idx that must stay clipped",
            )
        }
        val state = PipState(
            track = track,
            isPlaying = true,
            positionMs = 25_000L, // line 6 active, lines 0..5 scrolled above viewport
            durationMs = 180_000L,
            lyricsStatus = PipLyricsStatus.FOUND,
            lyrics = Lyrics(lines = lines, timing = LyricsTiming.Lines, source = "Test"),
        )
        var seekCalls = 0
        var lastConfig = PipConfig(lyricsMode = true)

        runSkikoComposeUiTest(androidx.compose.ui.geometry.Size(280f, 220f)) {
            mainClock.autoAdvance = false
            setContent {
                PipMiniPlayerContent(
                    state = state,
                    config = lastConfig,
                    onUpdateConfig = { lastConfig = it },
                    onToggle = {},
                    onPrevious = {},
                    onNext = {},
                    onSeek = { seekCalls++ },
                    onSetVolume = {},
                    onToggleLike = {},
                    onRetryLyrics = {},
                    onRestoreMain = {},
                    onClose = {},
                )
            }
            // Hover window so the top glass pill (including Exit lyrics view button) is visible
            onRoot().performMouseInput { enter(Offset(140f, 30f)) }
            mainClock.advanceTimeBy(200)
            onNodeWithContentDescription("Exit lyrics view (Y)").performClick()
            mainClock.advanceTimeBy(100)
        }

        assertFalse(lastConfig.lyricsMode, "Lyrics button should toggle lyricsMode off")
        assertEquals(0, seekCalls, "Clicking lyrics button must never leak through to seek a scrolled lyric")
    }
}
