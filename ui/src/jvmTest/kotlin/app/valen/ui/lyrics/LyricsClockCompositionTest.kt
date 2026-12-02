/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.lyrics

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LongState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runSkikoComposeUiTest
import app.valen.core.PlaybackCoordinator
import app.valen.core.SettingsStore
import app.valen.ui.theme.LocalReducedMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

@OptIn(ExperimentalTestApi::class)
class LyricsClockCompositionTest {
    @Test
    @Timeout(30)
    fun `reduced motion keeps the sung clock smooth between reports and pause stops it`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            // No provider reports: any progress must come from the display clock itself.
            val coordinator = PlaybackCoordinator(emptyList(), scope, SettingsStore({ null }, {}))
            runSkikoComposeUiTest {
                mainClock.autoAdvance = false
                val playing = mutableStateOf(true)
                lateinit var clock: LongState
                setContent {
                    CompositionLocalProvider(LocalReducedMotion provides true) {
                        clock = rememberLyricsClock(coordinator, playing.value, smooth = true)
                    }
                }
                mainClock.advanceTimeByFrame()
                val before = clock.longValue
                // The lyric clock deliberately uses monotonic audio time, not the test frame time.
                waitUntil(timeoutMillis = 5_000) {
                    mainClock.advanceTimeByFrame()
                    clock.longValue > before + 30
                }
                assertTrue(clock.longValue > before)
                runOnUiThread { playing.value = false }
                mainClock.advanceTimeBy(100)
                val paused = clock.longValue
                Thread.sleep(50)
                mainClock.advanceTimeBy(100)
                assertEquals(paused, clock.longValue)
            }
        } finally {
            scope.cancel()
        }
    }
}
