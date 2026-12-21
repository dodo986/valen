/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NavigationStyleTest {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    @Test
    fun navigationSettingsRoundTripInAppSettings() {
        val original = AppSettings(
            navigationStyle = NavigationStyle.STUDIO_FRAME,
            stageChromeMode = StageChromeMode.PEEK,
            navShowQuickSearch = false,
            navShowPlaylists = true,
        )
        val encoded = json.encodeToString(original)
        val decoded = json.decodeFromString<AppSettings>(encoded)
        assertEquals(NavigationStyle.STUDIO_FRAME, decoded.navigationStyle)
        assertEquals(StageChromeMode.PEEK, decoded.stageChromeMode)
        assertFalse(decoded.navShowQuickSearch)
        assertTrue(decoded.navShowPlaylists)
    }

    @Test
    fun unknownNavigationValuesFallBackToDefaults() {
        val decoded = json.decodeFromString<AppSettings>(
            """{"navigationStyle":"ORBITAL","stageChromeMode":"VANISH"}""",
        )
        assertEquals(NavigationStyle.SIDEBAR, decoded.navigationStyle)
        assertEquals(StageChromeMode.ALWAYS, decoded.stageChromeMode)
        assertTrue(decoded.navShowQuickSearch)
        assertTrue(decoded.navShowPlaylists)
    }
}
