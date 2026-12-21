/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class NowPlayingStyleTest {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    @Test
    fun roomStyleRoundTripsInAppSettings() {
        val original = AppSettings(nowPlayingStyle = NowPlayingStyle.ROOM)
        val encoded = json.encodeToString(original)
        val decoded = json.decodeFromString<AppSettings>(encoded)
        assertEquals(NowPlayingStyle.ROOM, decoded.nowPlayingStyle)
    }

    @Test
    fun unknownStyleFallsBackToDefaultImmersive() {
        val decoded = json.decodeFromString<AppSettings>("""{"nowPlayingStyle":"FUTURE_STYLE"}""")
        assertEquals(NowPlayingStyle.IMMERSIVE, decoded.nowPlayingStyle)
    }
}
