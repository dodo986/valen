/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.android

import app.myspoti.spotify.AccountPlan
import app.myspoti.spotify.bridge.AdBlock
import app.myspoti.spotify.bridge.AdSchedule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotifyRelayTest {
    @After
    fun resetAdState() {
        AdBlock.setActive(false)
        AccountPlan.set(null)
        AdSchedule.clear()
    }

    @Test fun `relays playback commands, states, and play reports only`() {
        assertTrue(SpotifyRelay.isRelayed("https://gew4-spclient.spotify.com/connect-state/v1/player/command/from/a/to/b"))
        assertTrue(SpotifyRelay.isRelayed("https://gew4-spclient.spotify.com/connect-state/v1/devices/hobs_123"))
        assertTrue(SpotifyRelay.isRelayed("https://gew4-spclient.spotify.com/track-playback/v1/devices"))
        assertTrue(SpotifyRelay.isRelayed("https://gew4-spclient.spotify.com/track-playback/v1/devices/a/state"))
        assertTrue(SpotifyRelay.isRelayed("https://gew4-spclient.spotify.com/melody/v1/msg/batch"))

        assertFalse(SpotifyRelay.isRelayed("https://gew4-spclient.spotify.com/melody/v1/time"))
        assertFalse(SpotifyRelay.isRelayed("https://gew4-spclient.spotify.com/melody/v1/license_url"))
        assertFalse(SpotifyRelay.isRelayed("https://accounts.spotify.com/melody/v1/msg/batch"))
        assertFalse(SpotifyRelay.isRelayed("https://gew4-spclient.spotify.com/widevine-license/v1/audio/license"))
    }

    @Test fun `builds Chrome headers, strips WebView mark and cookies, preserves custom Accept`() {
        val fallback = BrowserIdentity(major = 142, build = 7444, patch = 171, kernel = "6.8.0")
        val given = mapOf(
            "authorization" to "Bearer tok",
            "client-token" to "ctok",
            "Accept" to "application/json",
            "Cookie" to "sp_dc=secret",
            "X-Requested-With" to "app.valen",
            "User-Agent" to "WrongUA",
        )
        val page = SpotifyRelay.PageIdentity(
            userAgent = "Mozilla/5.0 (X11; Linux x86_64) Chrome/142.0.0.0 Safari/537.36",
            brands = "\"Chromium\";v=\"142\"",
            mobile = "?0",
            platform = "Linux",
            acceptLanguage = "fr-CH,fr;q=0.9",
        )

        val headers = SpotifyRelay.relayHeaders(given, page, fallback, "en-US")
        assertNull(headers["Cookie"])
        assertNull(headers["X-Requested-With"])
        assertEquals(page.userAgent, headers["User-Agent"])
        assertEquals("application/json", headers["Accept"])
        assertEquals("u=1, i", headers["Priority"])
        assertEquals("https://open.spotify.com", headers["Origin"])
        assertEquals("https://open.spotify.com/", headers["Referer"])
        assertEquals("same-site", headers["Sec-Fetch-Site"])
        assertEquals("cors", headers["Sec-Fetch-Mode"])
        assertEquals("empty", headers["Sec-Fetch-Dest"])
        assertEquals("fr-CH,fr;q=0.9", headers["Accept-Language"])
        assertEquals("\"Chromium\";v=\"142\"", headers["sec-ch-ua"])
        assertEquals("?0", headers["sec-ch-ua-mobile"])
        assertEquals("\"Linux\"", headers["sec-ch-ua-platform"])
    }

    @Test fun `uses fallback identity before JS identity arrives`() {
        val fallback = BrowserIdentity(major = 142, build = 7444, patch = 171, kernel = "6.8.0")
        val headers = SpotifyRelay.relayHeaders(emptyMap(), null, fallback, "en-US,en;q=0.9")

        assertEquals("*/*", headers["Accept"])
        assertEquals(fallback.userAgent, headers["User-Agent"])
        assertEquals(fallback.secChUa, headers["sec-ch-ua"])
        assertEquals("en-US,en;q=0.9", headers["Accept-Language"])
        assertEquals("?0", headers["sec-ch-ua-mobile"])
        assertEquals("\"Linux\"", headers["sec-ch-ua-platform"])
    }

    @Test fun `formats acceptLanguage like Chromium`() {
        assertEquals(
            "fr-CH,fr;q=0.9,en;q=0.8",
            SpotifyRelay.acceptLanguage(listOf("fr-CH", "fr", "en")),
        )
    }

    @Test fun `responseHeaders drops spent headers and merges duplicates`() {
        val json = SpotifyRelay.responseHeaders(
            listOf(
                "Content-Type" to "application/json",
                "Content-Encoding" to "gzip",
                "Content-Length" to "123",
                "Set-Cookie" to "a=1",
                "X-Test" to "one",
                "x-test" to "two",
            ),
        )
        assertTrue(json.contains("\"content-type\":\"application/json\""))
        assertTrue(json.contains("\"x-test\":\"one, two\""))
        assertFalse(json.contains("content-encoding"))
        assertFalse(json.contains("content-length"))
        assertFalse(json.contains("set-cookie"))
    }

    @Test fun `sign-in handoff waits during grace on accounts host and closes immediately on player`() {
        assertFalse(SpotifySignInHandoff.readyToClose(false, WebPlayerHost.PLAYER_URL, 5_000L, 0L))
        assertTrue(SpotifySignInHandoff.readyToClose(true, WebPlayerHost.PLAYER_URL, 1_000L, 1_000L))
        assertFalse(SpotifySignInHandoff.readyToClose(true, WebPlayerHost.LOGIN_URL, 2_000L, 1_000L))
        assertTrue(SpotifySignInHandoff.readyToClose(true, WebPlayerHost.LOGIN_URL, 4_000L, 1_000L))
    }

    @Test fun `processRelayBody rewrites Shape 1 track-playback reply and records Shape 2 due ad`() {
        AdBlock.setActive(true)
        val url = "https://gew4-spclient.spotify.com/track-playback/v1/devices/d/state"

        val shape1 = """{"state_machine":{"tracks":[{"content_type":"TRACK","metadata":{"uri":"spotify:track:1"}},{"content_type":"AD","metadata":{"uri":"spotify:ad:1"}},{"content_type":"TRACK","metadata":{"uri":"spotify:track:2"}}],"states":[{"track":0,"transitions":{"advance":{"state_index":1},"skip_next":{"state_index":2}}},{"track":1,"transitions":{}},{"track":2,"transitions":{}}]},"updated_state_ref":{"state_index":0,"paused":false}}"""
        val rewritten = SpotifyRelay.processRelayBody(200, url, shape1)
        assertTrue(rewritten.contains("\"advance\":{\"state_index\":2}"))
        assertNull(AdSchedule.due.value)

        val shape2 = """{"state_machine":{"tracks":[{"content_type":"TRACK","metadata":{"uri":"spotify:track:1"}},{"content_type":"AD","metadata":{"uri":"spotify:ad:1"}},{"content_type":"TRACK","metadata":{"uri":"spotify:track:2"}}],"states":[{"track":0,"transitions":{"advance":{"state_index":1},"skip_next":{"state_index":1},"show_next":{"state_index":2}}},{"track":1,"transitions":{"advance":{"state_index":2}}},{"track":2,"transitions":{}}]},"updated_state_ref":{"state_index":0,"paused":false}}"""
        val kept = SpotifyRelay.processRelayBody(200, url, shape2)
        assertSame(shape2, kept)
        assertEquals("spotify:track:1", AdSchedule.due.value?.songUri)
        assertEquals("spotify:track:2", AdSchedule.due.value?.nextUri)
    }

    @Test fun `processRelayBody leaves non-2xx, non-track-playback, and Premium replies unchanged`() {
        AdBlock.setActive(true)
        val url = "https://gew4-spclient.spotify.com/track-playback/v1/devices/d/state"
        val shape1 = """{"state_machine":{"tracks":[{"content_type":"TRACK","metadata":{"uri":"spotify:track:1"}},{"content_type":"AD","metadata":{"uri":"spotify:ad:1"}},{"content_type":"TRACK","metadata":{"uri":"spotify:track:2"}}],"states":[{"track":0,"transitions":{"advance":{"state_index":1},"skip_next":{"state_index":2}}},{"track":1,"transitions":{}},{"track":2,"transitions":{}}]},"updated_state_ref":{"state_index":0,"paused":false}}"""

        assertSame(shape1, SpotifyRelay.processRelayBody(500, url, shape1))
        assertSame(shape1, SpotifyRelay.processRelayBody(200, "https://gew4-spclient.spotify.com/connect-state/v1/devices/d", shape1))

        AccountPlan.set(true)
        assertSame(shape1, SpotifyRelay.processRelayBody(200, url, shape1))
    }
}
