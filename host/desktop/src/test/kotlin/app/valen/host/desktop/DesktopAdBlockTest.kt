/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.desktop

import app.myspoti.spotify.AccountPlan
import app.myspoti.spotify.bridge.AdBlock
import app.myspoti.spotify.bridge.AdSchedule
import app.valen.host.cdp.CdpHost
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path

/** Real-Chrome CDP ad-blocker integration test against a local HTTP server (no real Spotify account). */
@EnabledIfEnvironmentVariable(named = "VALEN_TEST_CHROME_BIN", matches = ".+")
@Timeout(90)
class DesktopAdBlockTest {

    @AfterEach
    fun resetAdState() {
        AdBlock.setActive(false)
        AccountPlan.set(null)
        AdSchedule.clear()
    }

    @Test
    fun `real Chrome blocks ad hosts and rewrites track-playback state machines over CDP`() = runBlocking {
        val shape1 = """{"state_machine":{"tracks":[{"content_type":"TRACK","metadata":{"uri":"spotify:track:1"}},{"content_type":"AD","metadata":{"uri":"spotify:ad:1"}},{"content_type":"TRACK","metadata":{"uri":"spotify:track:2"}}],"states":[{"track":0,"transitions":{"advance":{"state_index":1},"skip_next":{"state_index":2}}},{"track":1,"transitions":{}},{"track":2,"transitions":{}}]},"updated_state_ref":{"state_index":0,"paused":false}}"""
        val shape2 = """{"state_machine":{"tracks":[{"content_type":"TRACK","metadata":{"uri":"spotify:track:1"}},{"content_type":"AD","metadata":{"uri":"spotify:ad:1"}},{"content_type":"TRACK","metadata":{"uri":"spotify:track:2"}}],"states":[{"track":0,"transitions":{"advance":{"state_index":1},"skip_next":{"state_index":1},"show_next":{"state_index":2}}},{"track":1,"transitions":{"advance":{"state_index":2}}},{"track":2,"transitions":{}}]},"updated_state_ref":{"state_index":0,"paused":false}}"""

        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/") { ex ->
            val bytes = "<!doctype html><html><body>ok</body></html>".toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.createContext("/track-playback/v1/devices/test/state") { ex ->
            val bytes = shape1.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            // Chunked transfer encoding (0) exercises transfer-encoding stripping on Fetch.fulfillRequest.
            ex.sendResponseHeaders(200, 0)
            ex.responseBody.use { it.write(bytes) }
        }
        server.createContext("/track-playback/v1/devices/test/state2") { ex ->
            val bytes = shape2.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, 0)
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()

        val httpPort = server.address.port
        val baseUrl = "http://127.0.0.1:$httpPort"
        val profile = Files.createTempDirectory("valen-adblock-test")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val chrome = ChromeLauncher(
            port = ServerSocket(0).use { it.localPort },
            profile = profile,
            binary = Path.of(System.getenv("VALEN_TEST_CHROME_BIN")),
            startUrl = "about:blank",
        )
        val hosts = DesktopHosts(scope, chrome)

        try {
            assertTrue(hosts.start(), chrome.lastError)
            hosts.spotifySignIn.stopPolling()
            hosts.ytMusicSignIn.stopPolling()
            hosts.soundCloudSignIn.stopPolling()

            val page = CdpHost.connect(
                cdpUrl = chrome.cdpUrl,
                startUrl = "about:blank",
                trackPlaybackUrlPattern = "$baseUrl/track-playback/*",
            )
            try {
                page.navigate("$baseUrl/")
                page.awaitLoad()
                AdBlock.setActive(true)

                // 1. Request-stage blocking via CDP Fetch.failRequest (BlockedByClient).
                val blockedUrls = listOf(
                    "https://adstudio-assets.scdn.co/mp3/ad.mp3",
                    "https://s0.2mdn.net/ads/x.mp4",
                    "https://audio-ak.scdn.co/mp3-ad/abc",
                    "https://open.spotifycdn.com/cdn/js/retargeting-pixels.abc.js",
                )
                for (blockedUrl in blockedUrls) {
                    val result = page.evaluateValue(
                        """fetch("$blockedUrl").then(() => "ok", e => e.name)""",
                    )
                    assertEquals("\"TypeError\"", result, "expected BlockedByClient rejection for $blockedUrl")
                }

                // 2. Response-stage Shape 1 rewriting: advance is rewritten from 1 (AD) to 2 (Track2).
                val shape1Next = page.evaluateValue(
                    """fetch("$baseUrl/track-playback/v1/devices/test/state", { method: "PUT" }).then(r => r.json()).then(j => j.state_machine.states[0].transitions.advance.state_index)""",
                )
                assertEquals("2", shape1Next)
                assertNull(AdSchedule.due.value)

                // 3. Response-stage Shape 2 tracking: advance stays 1, AdSchedule.due captures song + nextUri.
                val shape2Next = page.evaluateValue(
                    """fetch("$baseUrl/track-playback/v1/devices/test/state2", { method: "PUT" }).then(r => r.json()).then(j => j.state_machine.states[0].transitions.advance.state_index)""",
                )
                assertEquals("1", shape2Next)
                assertEquals("spotify:track:1", AdSchedule.due.value?.songUri)
                assertEquals("spotify:track:2", AdSchedule.due.value?.nextUri)

                // 4. Premium opt-out: Shape 1 is returned unmodified.
                AccountPlan.set(true)
                val premiumNext = page.evaluateValue(
                    """fetch("$baseUrl/track-playback/v1/devices/test/state", { method: "PUT" }).then(r => r.json()).then(j => j.state_machine.states[0].transitions.advance.state_index)""",
                )
                assertEquals("1", premiumNext)
            } finally {
                page.close()
            }
        } finally {
            hosts.close()
            scope.cancel()
            server.stop(0)
            profile.toFile().deleteRecursively()
        }
    }
}
