/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.dp
import app.valen.ui.components.HorizontalShelf
import app.valen.ui.theme.Chrome
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalChrome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

@OptIn(ExperimentalTestApi::class)
@Timeout(30)
class HorizontalShelfTest {
    @Test
    fun `desktop overflowing shelf shows right arrow, scrolls on click, and reveals left arrow`() =
        runSkikoComposeUiTest {
            val state = LazyListState()
            val desktopChrome = Chrome(gutter = Layout.desktopGutter, compact = false)
            setContent {
                CompositionLocalProvider(LocalChrome provides desktopChrome) {
                    Box(
                        modifier = Modifier
                            .width(900.dp)
                            .height(220.dp)
                            .padding(horizontal = desktopChrome.gutter),
                    ) {
                        HorizontalShelf(
                            state = state,
                            arrowCenterY = 84.dp,
                            label = "For you",
                        ) {
                            items((1..12).toList(), key = { it }) {
                                Box(Modifier.size(168.dp))
                            }
                        }
                    }
                }
            }

            waitForIdle()
            onNodeWithContentDescription("Scroll For you right").assertIsDisplayed()
            onNodeWithContentDescription("Scroll For you left").assertDoesNotExist()

            onNodeWithContentDescription("Scroll For you right").performClick()
            waitForIdle()

            assertTrue(
                state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 0,
                "expected shelf to scroll forward after clicking right arrow",
            )
            onNodeWithContentDescription("Scroll For you left").assertIsDisplayed()

            onNodeWithContentDescription("Scroll For you left").performClick()
            waitForIdle()

            assertEquals(0, state.firstVisibleItemIndex)
            assertEquals(0, state.firstVisibleItemScrollOffset)
            onNodeWithContentDescription("Scroll For you left").assertDoesNotExist()
        }

    @Test
    fun `desktop non-overflowing shelf hides both arrows`() = runSkikoComposeUiTest {
        val desktopChrome = Chrome(gutter = Layout.desktopGutter, compact = false)
        setContent {
            CompositionLocalProvider(LocalChrome provides desktopChrome) {
                Box(
                    modifier = Modifier
                        .width(900.dp)
                        .height(220.dp)
                        .padding(horizontal = desktopChrome.gutter),
                ) {
                    HorizontalShelf(
                        arrowCenterY = 84.dp,
                        label = "For you",
                    ) {
                        items((1..2).toList(), key = { it }) {
                            Box(Modifier.size(168.dp))
                        }
                    }
                }
            }
        }

        waitForIdle()
        onNodeWithContentDescription("Scroll For you left").assertDoesNotExist()
        onNodeWithContentDescription("Scroll For you right").assertDoesNotExist()
    }

    @Test
    fun `compact phone shelf hides both arrows even when overflowing`() = runSkikoComposeUiTest {
        val compactChrome = Chrome(gutter = Layout.phoneGutter, compact = true)
        setContent {
            CompositionLocalProvider(LocalChrome provides compactChrome) {
                Box(
                    modifier = Modifier
                        .width(390.dp)
                        .height(220.dp)
                        .padding(horizontal = compactChrome.gutter),
                ) {
                    HorizontalShelf(
                        arrowCenterY = 84.dp,
                        label = "For you",
                    ) {
                        items((1..12).toList(), key = { it }) {
                            Box(Modifier.size(168.dp))
                        }
                    }
                }
            }
        }

        waitForIdle()
        onNodeWithContentDescription("Scroll For you left").assertDoesNotExist()
        onNodeWithContentDescription("Scroll For you right").assertDoesNotExist()
    }
}
