/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.cdp

import app.myspoti.spotify.AccountPlan
import app.myspoti.spotify.bridge.AdBlock
import app.myspoti.spotify.bridge.AdSchedule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Request
import okhttp3.WebSocket
import okio.ByteString
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * A closed page connection must not leave commands waiting out the 30 s send timeout, and the
 * close has to be atomic with registering a new command: the old code cleared the map and only
 * then dropped the socket, so a `send` that registered in that window waited for an answer that
 * could never come (a Connect that looked hung).
 *
 * The timeout rule matters too: only this call's own `SEND_TIMEOUT_MS` may become a browser
 * failure. A screen that cancels its own command, or a caller's own `withTimeout`, must see its
 * cancellation — turning it into "the browser did not answer" hid the real cause and made a
 * cancelled call look like a broken browser.
 */
class CdpListenerTest {
    @AfterEach
    fun resetAdState() {
        AdBlock.setActive(false)
        AccountPlan.set(null)
        AdSchedule.clear()
    }

    @Test
    fun `account probes include parent-domain cookies without matching other sites`() {
        assertTrue(cookieDomainMatches(".youtube.com", "music.youtube.com"))
        assertTrue(cookieDomainMatches(".spotify.com", "open.spotify.com"))
        assertTrue(cookieDomainMatches(".soundcloud.com", "soundcloud.com"))
        assertTrue(cookieDomainMatches("music.youtube.com", "music.youtube.com"))
        assertFalse(cookieDomainMatches("youtube.com", "music.youtube.com"))
        assertFalse(cookieDomainMatches(".youtube.com", "notyoutube.com"))
        assertFalse(cookieDomainMatches(".youtube.com", "youtube.com.example.org"))
        assertFalse(cookieDomainMatches("accounts.google.com", "music.youtube.com"))
    }

    @Test
    fun `closing a tab invalidates its cached connection`() {
        for (subject in subjects()) {
            assertTrue(subject.isOpen(), subject.name)
            subject.shutdown("the page connection failed")
            assertFalse(subject.isOpen(), subject.name)
        }
    }

    @Test
    fun `a shutdown fails a command that is already waiting`() = runBlocking {
        for (subject in subjects()) {
            val socket = FakeSocket()
            val result = async(Dispatchers.Default) {
                runCatching { subject.send(socket) }.exceptionOrNull()
            }
            socket.sends.await()

            subject.shutdown("the page connection was closed")

            val error = withTimeout(2_000) { result.await() }
            assertTrue(error is IllegalStateException, "${subject.name}: $error")
            assertEquals(
                "the page connection was closed",
                error?.message,
                "${subject.name}: the waiter was failed with the shutdown reason",
            )
        }
    }

    @Test
    fun `a command started after shutdown is refused instead of waiting`() = runBlocking {
        for (subject in subjects()) {
            subject.shutdown("the page connection was closed")

            val error = runCatching { subject.send(FakeSocket()) }.exceptionOrNull()

            assertTrue(error is IllegalStateException, "${subject.name}: $error")
            assertEquals(
                "the page connection was closed",
                error?.message,
                "${subject.name}: refused at once, not after the send timeout",
            )
        }
    }

    /** A refused send means the socket is gone: waiting for a reply cannot help. */
    @Test
    fun `a send the socket refuses fails at once`() = runBlocking {
        for (subject in subjects()) {
            val started = System.currentTimeMillis()
            val error = runCatching { subject.send(FakeSocket(accepts = false)) }.exceptionOrNull()

            assertTrue(error is IllegalStateException, "${subject.name}: $error")
            assertTrue(
                error?.message?.contains("not accepting commands") == true,
                "${subject.name}: ${error?.message}",
            )
            assertTrue(
                System.currentTimeMillis() - started < 2_000,
                "${subject.name}: it did not wait for an answer",
            )
        }
    }

    /**
     * The caller's timeout is the caller's: `withTimeoutOrNull` inside `send` only reports its own
     * expiry, so an outer cancellation is never rewritten as "the browser did not answer".
     */
    @Test
    fun `a caller's own timeout stays a cancellation`() = runBlocking {
        for (subject in subjects()) {
            val error = runCatching {
                withTimeout(120) { subject.send(FakeSocket()) }
            }.exceptionOrNull()

            assertTrue(error is TimeoutCancellationException, "${subject.name}: $error")
        }
    }

    /**
     * A message that arrives while a subscriber is busy must wait for it, not be dropped. The old
     * bridge pump used a 256-slot flow with `tryEmit`, so everything past 256 frames was lost — a
     * lost reply leaves the call that wanted it waiting out the full timeout, and that call can be
     * the play the user just asked for. Both hosts share the pump, so both are checked.
     */
    @Test
    fun `a slow subscriber still gets every message, in order`() = runBlocking {
        val payloads = (1..300).map { "payload-$it" }
        for (subject in subjects()) {
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val slow = ConcurrentLinkedQueue<String>()
            val fast = ConcurrentLinkedQueue<String>()
            val release = CompletableDeferred<Unit>()
            try {
                // Undispatched: each launch registers its collector before returning, so both are
                // subscribed before the first frame is delivered. A subscriber that joined later
                // would miss the earlier frames (the flow keeps no replay) and prove nothing.
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    subject.messages.collect { payload ->
                        slow += payload
                        // One blocked subscriber holds the pump, as a screen computing on a frame
                        // does: the remaining messages must be buffered, not dropped.
                        if (slow.size == 1) release.await()
                    }
                }
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    subject.messages.collect { fast += it }
                }

                payloads.forEach(subject.deliverBinding)
                withTimeout(2_000) {
                    while (slow.size < 1) delay(5)
                }
                release.complete(Unit)

                withTimeout(5_000) {
                    while (slow.size < payloads.size || fast.size < payloads.size) delay(5)
                }
                assertEquals(payloads, slow.toList(), "${subject.name}: the slow subscriber lost or reordered a message")
                assertEquals(payloads, fast.toList(), "${subject.name}: the fast subscriber lost or reordered a message")
            } finally {
                release.complete(Unit)
                subject.shutdown("test done")
                scope.cancel()
            }
        }
    }

    /** The two hosts share the rule, so they are checked together. */
    private fun subjects(): List<Subject> = listOf(
        CdpHost.Listener(CdpHost.BINDING).let { listener ->
            val socket = FakeSocket()
            Subject(
                name = "CdpHost",
                isOpen = { listener.isOpen },
                send = { ws -> listener.send(ws, METHOD, JsonObject(emptyMap())) },
                shutdown = listener::shutdown,
                messages = listener.messages,
                deliverBinding = { payload ->
                    listener.onMessage(socket, bindingFrame(CdpHost.BINDING, payload))
                },
            )
        },
        CdpPageHost.Listener(CdpPageHost.BINDING).let { listener ->
            val socket = FakeSocket()
            Subject(
                name = "CdpPageHost",
                isOpen = { listener.isOpen },
                send = { ws -> listener.send(ws, METHOD, JsonObject(emptyMap())) },
                shutdown = listener::shutdown,
                messages = listener.messages,
                deliverBinding = { payload ->
                    listener.onMessage(socket, bindingFrame(CdpPageHost.BINDING, payload))
                },
            )
        },
    )

    /** A `Runtime.bindingCalled` frame, as the browser sends it to the page host's binding. */
    private fun bindingFrame(binding: String, payload: String): String = buildJsonObject {
        put("method", "Runtime.bindingCalled")
        putJsonObject("params") {
            put("name", binding)
            put("payload", payload)
        }
    }.toString()

    private class Subject(
        val name: String,
        val isOpen: () -> Boolean,
        val send: suspend (WebSocket) -> JsonObject,
        val shutdown: (String) -> Unit,
        val messages: SharedFlow<String>,
        val deliverBinding: (String) -> Unit,
    )

    /**
     * A socket whose frames go nowhere: [sends] completes when the frame was handed over, which is
     * after the command registered its waiter, so a test can close the host at exactly that point.
     */
    private class FakeSocket(
        private val accepts: Boolean = true,
        private val onSend: (String) -> Unit = {},
    ) : WebSocket {
        val sends = CompletableDeferred<String>()
        val frames = ConcurrentLinkedQueue<String>()

        override fun request(): Request = Request.Builder().url("ws://127.0.0.1:1/devtools/page/test").build()
        override fun queueSize(): Long = 0
        override fun send(text: String): Boolean {
            frames += text
            sends.complete(text)
            onSend(text)
            return accepts
        }
        override fun send(bytes: ByteString): Boolean = accepts
        override fun close(code: Int, reason: String?): Boolean = true
        override fun cancel() {}
    }

    @Test
    fun `request stage blocks ad URL and continues song URL`() {
        AdBlock.setActive(true)
        val listener = CdpHost.Listener(CdpHost.BINDING)
        val socket = FakeSocket()

        listener.onMessage(socket, requestPausedFrame("req-ad", "https://adstudio-assets.scdn.co/mp3/a.mp3"))
        listener.onMessage(socket, requestPausedFrame("req-song", "https://audio-fa.scdn.co/audio/s.mp4"))

        val sent = socket.frames.map { Json.parseToJsonElement(it).jsonObject }
        assertEquals(2, sent.size)
        assertEquals("Fetch.failRequest", sent[0]["method"]?.jsonPrimitive?.content)
        assertEquals("BlockedByClient", sent[0]["params"]?.jsonObject?.get("errorReason")?.jsonPrimitive?.content)
        assertEquals("Fetch.continueRequest", sent[1]["method"]?.jsonPrimitive?.content)
        listener.shutdown("done")
    }

    @Test
    fun `response stage rewrites Shape 1 track-playback state machine and strips content-length`() = runBlocking {
        AdBlock.setActive(true)
        val listener = CdpHost.Listener(CdpHost.BINDING)
        val shape1 = """{"state_machine":{"tracks":[{"content_type":"TRACK","metadata":{"uri":"spotify:track:1"}},{"content_type":"AD","metadata":{"uri":"spotify:ad:1"}},{"content_type":"TRACK","metadata":{"uri":"spotify:track:2"}}],"states":[{"track":0,"transitions":{"advance":{"state_index":1},"skip_next":{"state_index":2}}},{"track":1,"transitions":{}},{"track":2,"transitions":{}}]},"updated_state_ref":{"state_index":0,"paused":false}}"""
        lateinit var socket: FakeSocket
        socket = FakeSocket(onSend = { text ->
            val msg = Json.parseToJsonElement(text).jsonObject
            if (msg["method"]?.jsonPrimitive?.content == "Fetch.getResponseBody") {
                val id = msg["id"]!!.jsonPrimitive.int
                val encoded = Base64.getEncoder().encodeToString(shape1.toByteArray(Charsets.UTF_8))
                listener.onMessage(socket, buildJsonObject {
                    put("id", id)
                    putJsonObject("result") {
                        put("body", encoded)
                        put("base64Encoded", true)
                    }
                }.toString())
            }
        })

        listener.onMessage(
            socket,
            requestPausedFrame(
                id = "resp-1",
                url = "https://gew4-spclient.spotify.com/track-playback/v1/devices/d/state",
                method = "PUT",
                statusCode = 200,
                headers = listOf("content-type" to "application/json", "Content-Length" to "999", "content-encoding" to "gzip"),
            ),
        )

        withTimeout(2_000) {
            while (socket.frames.size < 2) delay(10)
        }
        val fulfill = socket.frames.map { Json.parseToJsonElement(it).jsonObject }
            .first { it["method"]?.jsonPrimitive?.content == "Fetch.fulfillRequest" }
        val params = fulfill["params"]!!.jsonObject
        assertEquals(200, params["responseCode"]?.jsonPrimitive?.int)
        val headerNames = params["responseHeaders"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content.lowercase() }
        assertEquals(listOf("content-type"), headerNames)
        val decodedBody = String(Base64.getDecoder().decode(params["body"]!!.jsonPrimitive.content), Charsets.UTF_8)
        assertTrue("\"advance\":{\"state_index\":2}" in decodedBody, decodedBody)
        listener.shutdown("done")
    }

    @Test
    fun `response stage on Shape 2 records AdSchedule due and sends continueResponse`() = runBlocking {
        AdBlock.setActive(true)
        val listener = CdpHost.Listener(CdpHost.BINDING)
        val shape2 = """{"state_machine":{"tracks":[{"content_type":"TRACK","metadata":{"uri":"spotify:track:1"}},{"content_type":"AD","metadata":{"uri":"spotify:ad:1"}},{"content_type":"TRACK","metadata":{"uri":"spotify:track:2"}}],"states":[{"track":0,"transitions":{"advance":{"state_index":1},"skip_next":{"state_index":1},"show_next":{"state_index":2}}},{"track":1,"transitions":{"advance":{"state_index":2}}},{"track":2,"transitions":{}}]},"updated_state_ref":{"state_index":0,"paused":false}}"""
        lateinit var socket: FakeSocket
        socket = FakeSocket(onSend = { text ->
            val msg = Json.parseToJsonElement(text).jsonObject
            if (msg["method"]?.jsonPrimitive?.content == "Fetch.getResponseBody") {
                val id = msg["id"]!!.jsonPrimitive.int
                listener.onMessage(socket, buildJsonObject {
                    put("id", id)
                    putJsonObject("result") {
                        put("body", shape2)
                        put("base64Encoded", false)
                    }
                }.toString())
            }
        })

        listener.onMessage(
            socket,
            requestPausedFrame(
                id = "resp-2",
                url = "https://gew4-spclient.spotify.com/track-playback/v1/devices/d/state",
                method = "PUT",
                statusCode = 200,
            ),
        )

        withTimeout(2_000) {
            while (socket.frames.none { "Fetch.continueResponse" in it }) delay(10)
        }
        assertEquals("spotify:track:1", AdSchedule.due.value?.songUri)
        assertEquals("spotify:track:2", AdSchedule.due.value?.nextUri)
        assertTrue(socket.frames.none { "Fetch.fulfillRequest" in it })
        listener.shutdown("done")
    }

    @Test
    fun `response stage skips body inspection for OPTIONS, 204, 404, or inactive AdBlock`() {
        val listener = CdpHost.Listener(CdpHost.BINDING)
        val socket = FakeSocket()

        // AdBlock inactive -> immediate continueResponse
        listener.onMessage(socket, requestPausedFrame("r1", "https://gew4-spclient.spotify.com/track-playback/v1/devices/d/state", "PUT", 200))
        AdBlock.setActive(true)
        listener.onMessage(socket, requestPausedFrame("r2", "https://gew4-spclient.spotify.com/track-playback/v1/devices/d/state", "OPTIONS", 200))
        listener.onMessage(socket, requestPausedFrame("r3", "https://gew4-spclient.spotify.com/track-playback/v1/devices/d/state", "PUT", 204))
        listener.onMessage(socket, requestPausedFrame("r4", "https://gew4-spclient.spotify.com/track-playback/v1/devices/d/state", "PUT", 404))

        val methods = socket.frames.map { Json.parseToJsonElement(it).jsonObject["method"]!!.jsonPrimitive.content }
        assertEquals(listOf("Fetch.continueResponse", "Fetch.continueResponse", "Fetch.continueResponse", "Fetch.continueResponse"), methods)
        listener.shutdown("done")
    }

    private fun requestPausedFrame(
        id: String,
        url: String,
        method: String = "GET",
        statusCode: Int? = null,
        headers: List<Pair<String, String>> = emptyList(),
    ): String = buildJsonObject {
        put("method", "Fetch.requestPaused")
        putJsonObject("params") {
            put("requestId", id)
            putJsonObject("request") {
                put("url", url)
                put("method", method)
            }
            statusCode?.let { put("responseStatusCode", it) }
            if (headers.isNotEmpty()) {
                put("responseHeaders", buildJsonArray {
                    headers.forEach { (k, v) ->
                        add(buildJsonObject { put("name", k); put("value", v) })
                    }
                })
            }
        }
    }.toString()

    private companion object {
        const val METHOD = "Runtime.evaluate"
    }
}
