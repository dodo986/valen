/* SPDX-License-Identifier: GPL-3.0-only */
// Adapted from Orpheon (https://github.com/kota-zo/Orpheon), base/engine-android, `OkHttpWebSockets.kt`.
// See NOTICE.
package app.valen.host.android.engine

import app.myspoti.engine.WebSocketConnection
import app.myspoti.engine.WebSockets
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Dealer WebSocket over OkHttp (neither Cronet nor HttpEngine exposes WebSockets).
 * No protocol-level pingInterval: [app.myspoti.engine.NativeEngine] sends dealer JSON pings itself.
 */
internal class OkHttpWebSockets(client: OkHttpClient? = null) : WebSockets {
    private val wsClient = (client ?: OkHttpClient()).newBuilder()
        .pingInterval(0, TimeUnit.MILLISECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    override suspend fun connect(url: String, headers: Map<String, String>): WebSocketConnection {
        val builder = Request.Builder().url(url)
            .header("pragma", "no-cache")
            .header("cache-control", "no-cache")
            .header("accept-encoding", "gzip, deflate, br, zstd")
        headers.forEach { (k, v) -> builder.header(k, v) }
        val opened = CompletableDeferred<Unit>()
        val frames = Channel<String>(Channel.UNLIMITED)
        val ws = wsClient.newWebSocket(builder.build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                opened.complete(Unit)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                frames.trySend(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                frames.close()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                frames.close()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val e = IOException(
                    "dealer: ${response?.code?.let { "HTTP $it " } ?: ""}${t.message ?: t.javaClass.simpleName}",
                    t,
                )
                if (!opened.isCompleted) opened.completeExceptionally(e)
                frames.close(e)
            }
        })
        try {
            opened.await()
        } catch (t: Throwable) {
            ws.cancel()
            throw t
        }
        return object : WebSocketConnection {
            override suspend fun receive(): String? = frames.receiveCatching().getOrNull()
            override suspend fun send(text: String) {
                if (!ws.send(text)) throw IOException("dealer closed")
            }

            override fun close() {
                ws.close(1000, null)
                frames.close()
            }
        }
    }
}
