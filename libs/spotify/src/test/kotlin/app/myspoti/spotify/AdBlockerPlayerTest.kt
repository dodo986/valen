/* SPDX-License-Identifier: GPL-3.0-only */
package app.myspoti.spotify

import app.myspoti.spotify.bridge.AdBlock
import app.myspoti.spotify.bridge.AdSchedule
import app.myspoti.spotify.bridge.Bridge
import app.myspoti.spotify.bridge.BridgeHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList

class AdBlockerPlayerTest {
    private class FakeHost : BridgeHost {
        override val messages = MutableSharedFlow<String>(extraBufferCapacity = 64)
        val calls = CopyOnWriteArrayList<Pair<String, String>>()
        @Volatile var mediaState =
            """{"paused":false,"muted":false,"volume":1.0,"level":1.0,"own":1.0,"time":10.0,"readyState":4,"networkState":1,"error":null,"keys":1,"keyWaits":0,"ended":false,"playerVolume":1.0,"active":true}"""

        override suspend fun evaluate(script: String) {
            val m = Regex("""Myspoti\.call\((\d+), "([^"]+)", (.*)\)\.catch""", RegexOption.DOT_MATCHES_ALL).find(script) ?: return
            val method = m.groupValues[2]
            calls += method to m.groupValues[3]
            val value = if (method == "media.state") mediaState else "null"
            messages.emit("""{"type":"result","id":${m.groupValues[1]},"ok":true,"value":$value}""")
        }

        suspend fun post(json: String) = messages.emit(json)
    }

    private val time = VirtualTime()
    private lateinit var scope: CoroutineScope
    private lateinit var host: FakeHost
    private lateinit var bridge: Bridge
    private lateinit var player: SpotifyPlayer

    @BeforeEach fun up() {
        AdSchedule.clear()
        AccountPlan.set(null)
        AdBlock.setActive(true)
        scope = time.scope
        host = FakeHost()
        bridge = Bridge(host, scope, time::now)
        player = SpotifyPlayer(bridge, scope)
    }

    @AfterEach fun down() {
        AdBlock.setActive(false)
        AccountPlan.set(null)
        AdSchedule.clear()
        scope.cancel()
    }

    private fun track(name: String, ms: Long = 200_000) =
        """{"kind":"track","uri":"spotify:track:$name","uid":"u$name","name":"$name","durationMs":$ms}"""

    private fun state(item: String, posMs: Long = 0L, ctx: String = "spotify:playlist:C") =
        """{"type":"state","state":{"track":$item,"contextUri":"$ctx","next":null,"isPaused":false,"isBuffering":false,
            |"positionMs":$posMs,"timestamp":${time.now()},"speed":1.0,"restrictions":{}}}""".trimMargin()

    private val ad = """{"kind":"ad","uri":"spotify:ad:1","name":"ad","durationMs":30000}"""

    private fun shape2Reply(song: String, next: String) =
        """{"state_machine":{"tracks":[{"content_type":"TRACK","metadata":{"uri":"$song"}},{"content_type":"AD","metadata":{"uri":"spotify:ad:1"}},{"content_type":"TRACK","metadata":{"uri":"$next"}}],"states":[{"track":0,"transitions":{"advance":{"state_index":1},"skip_next":{"state_index":1},"show_next":{"state_index":2}}},{"track":1,"transitions":{"advance":{"state_index":2}}},{"track":2,"transitions":{}}]},"updated_state_ref":{"state_index":0,"paused":false}}"""

    private suspend fun waitFor(what: String, ms: Long = 6_000, cond: () -> Boolean) = time.waitFor(what, ms, cond)

    @Test fun `pre-end bypass uses live positionAt and invokes onAdDueBypass`() = time.test {
        host.post("""{"type":"ready"}""")
        waitFor("ready") { bridge.ready.value }

        val bypassed = CopyOnWriteArrayList<Pair<String, String?>>()
        player.onAdDueBypass = { songUri, nextUri ->
            bypassed += songUri to nextUri
            true
        }

        // Song started at 175s of 200s (25s left); s.positionMs stays 175s, only positionAt(now) advances.
        host.post(state(track("A", ms = 200_000), posMs = 175_000))
        AdSchedule.record(shape2Reply("spotify:track:A", "spotify:track:B"))

        delay(22_000)
        assertTrue(bypassed.isEmpty(), "too early to bypass at 22s")

        waitFor("pre-end bypass at ~23.5s") { bypassed.isNotEmpty() }
        assertEquals(listOf("spotify:track:A" to "spotify:track:B"), bypassed.toList())
        assertTrue(host.calls.none { it.first == "player.play" }, "host queue handled bypass without page play")
    }

    @Test fun `pre-end bypass falls back to playing nextUri and resets when replaying same song`() = time.test {
        host.post("""{"type":"ready"}""")
        waitFor("ready") { bridge.ready.value }

        host.post(state(track("A", ms = 20_000), posMs = 17_000))
        AdSchedule.record(shape2Reply("spotify:track:A", "spotify:track:B"))

        waitFor("fallback play B") {
            host.calls.any { it.first == "player.play" && "spotify:track:B" in it.second }
        }

        // Replaying A via player.play clears adPreSkippedUri so A can bypass a second time.
        player.play("spotify:track:A")
        host.post(state(track("A", ms = 20_000), posMs = 18_800, ctx = "spotify:track:A"))
        AdSchedule.record(shape2Reply("spotify:track:A", "spotify:track:C"))

        waitFor("second fallback play C") {
            host.calls.any { it.first == "player.play" && "spotify:track:C" in it.second }
        }
    }

    @Test fun `entering and leaving an ad mutes and unmutes media element`() = time.test {
        host.post("""{"type":"ready"}""")
        waitFor("ready") { bridge.ready.value }

        host.post(state(track("A")))
        host.post(state(ad))

        waitFor("media.quiet true") {
            host.calls.any { it.first == "media.quiet" && "\"on\":true" in it.second }
        }

        host.post(state(track("B")))
        waitFor("media.quiet false") {
            host.calls.any { it.first == "media.quiet" && "\"on\":false" in it.second }
        }
    }

    @Test fun `stuck ad triggers reload and recovers single-track context pick`() = time.test {
        var reloads = 0
        player.reloadHost = {
            reloads++
            bridge.pageGone()
            delay(100)
            host.post("""{"type":"ready"}""")
        }

        host.post("""{"type":"ready"}""")
        waitFor("ready") { bridge.ready.value }

        // Simulate Valen playing a single-track context (trackUri == null, contextUri == "spotify:track:A").
        player.play("spotify:track:A")
        host.post(state(ad))
        waitFor("ad playing") { player.adPlaying.value }

        waitFor("stuck ad reload") { reloads == 1 }
        waitFor("pick replayed after reload") {
            host.calls.count { it.first == "player.play" && "\"contextUri\":\"spotify:track:A\"" in it.second } >= 2
        }
        assertFalse(player.adPlaying.value)
    }

    @Test fun `stuck ad triggers reload and invokes onAdStuckRecovered when no pick was pending`() = time.test {
        var reloads = 0
        val recovered = CopyOnWriteArrayList<String?>()
        player.reloadHost = {
            reloads++
            bridge.pageGone()
            delay(100)
            host.post("""{"type":"ready"}""")
        }
        player.onAdStuckRecovered = { uri ->
            recovered += uri
            true
        }

        host.post("""{"type":"ready"}""")
        waitFor("ready") { bridge.ready.value }
        host.post(state(track("A")))
        // Advance past PICK_AD_MS so track A is already established rather than a pending pick.
        delay(10_000)
        host.post(state(ad))
        waitFor("ad playing") { player.adPlaying.value }

        waitFor("stuck ad reload") { reloads == 1 }
        waitFor("onAdStuckRecovered invoked") { recovered.isNotEmpty() }
        assertEquals(listOf("spotify:track:A"), recovered.toList())
    }

    @Test fun `stuck ad reload is rate-limited after max reloads in window`() = time.test {
        var reloads = 0
        player.reloadHost = {
            reloads++
            bridge.pageGone()
            delay(100)
            host.post("""{"type":"ready"}""")
        }

        host.post("""{"type":"ready"}""")
        waitFor("ready") { bridge.ready.value }
        host.post(state(track("A")))

        repeat(4) { idx ->
            host.post(state(ad))
            waitFor("ad #$idx") { player.adPlaying.value }
            delay(3_000)
            if (idx < 3) {
                waitFor("reload #${idx + 1}") { reloads == idx + 1 }
                host.post(state(track("A")))
                delay(SpotifyPlayer.AD_RELOAD_COOLDOWN_MS)
            } else {
                // 4th ad within window must not trigger a 4th reload.
                delay(3_000)
                assertEquals(3, reloads)
            }
        }
    }
}
