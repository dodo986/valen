/* SPDX-License-Identifier: GPL-3.0-only */
// Adapted from Orpheon (https://github.com/kota-zo/Orpheon), base/engine-android, `ChromiumHttp.kt`.
// See NOTICE.
package app.valen.host.android.engine

import android.content.Context
import android.net.http.HttpEngine
import android.net.http.HttpException
import android.net.http.UploadDataProvider
import android.net.http.UploadDataSink
import android.net.http.UrlRequest
import android.net.http.UrlResponseInfo
import android.os.Build
import androidx.annotation.RequiresApi
import app.myspoti.engine.Http
import app.myspoti.engine.HttpRequest
import app.myspoti.engine.HttpResponse
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * [Http] implementation for [app.myspoti.engine.NativeEngine]:
 * - API 34+: Android's platform Chromium stack (`android.net.http.HttpEngine`, HTTP/2 + QUIC + Brotli).
 * - API 29-33: the shared [OkHttpClient] with stripped `accept-encoding` and browser headers.
 */
internal class NativeHttp(
    context: Context,
    private val fallbackOkHttp: OkHttpClient,
    private val timeoutMs: Long = 30_000L,
) : Http {
    private val app = context.applicationContext
    private val executor = Executors.newFixedThreadPool(4) { r ->
        Thread(r, "valen-native-http").apply { isDaemon = true }
    }

    private val okHttpBackend by lazy { OkHttpBackend(fallbackOkHttp) }

    private val backend: Backend by lazy {
        if (Build.VERSION.SDK_INT >= 34) {
            runCatching { PlatformBackend(app) }
                .onSuccess { status = "HttpEngine" }
                .getOrElse {
                    status = "OkHttp (HttpEngine failed: ${it.message})"
                    okHttpBackend
                }
        } else {
            status = "OkHttp"
            okHttpBackend
        }
    }

    @Volatile
    var status: String = if (Build.VERSION.SDK_INT >= 34) "HttpEngine" else "OkHttp"
        private set

    override suspend fun request(request: HttpRequest): HttpResponse = withTimeout(timeoutMs) {
        val b = backend
        suspendCancellableCoroutine { cont ->
            val collector = Collector(
                onDone = { r -> if (cont.isActive) cont.resume(r) },
                onError = { e -> if (cont.isActive) cont.resumeWithException(e) },
            )
            val headers = uploadHeaders(request)
            val cancel = runCatching {
                b.start(request, headers, collector, executor)
            }.getOrElse { firstErr ->
                if (b !== okHttpBackend) {
                    runCatching {
                        okHttpBackend.start(request, headers, collector, executor)
                    }.getOrElse { secondErr ->
                        if (cont.isActive) cont.resumeWithException(IOException("not sent: ${secondErr.message}", secondErr))
                        return@suspendCancellableCoroutine
                    }
                } else {
                    if (cont.isActive) cont.resumeWithException(IOException("not sent: ${firstErr.message}", firstErr))
                    return@suspendCancellableCoroutine
                }
            }
            cont.invokeOnCancellation { cancel() }
        }
    }

    fun close() {
        runCatching { executor.shutdownNow() }
    }

    private fun uploadHeaders(r: HttpRequest): Map<String, String> {
        val h = r.headers.filterKeys { !it.equals("accept-encoding", true) }
        return if (r.body != null && h.keys.none { it.equals("content-type", true) }) {
            h + ("content-type" to "application/octet-stream")
        } else {
            h
        }
    }

    private class Collector(
        val onDone: (HttpResponse) -> Unit,
        val onError: (IOException) -> Unit,
    ) {
        private val out = ByteArrayOutputStream()

        fun chunk(buffer: ByteBuffer) {
            buffer.flip()
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)
            out.write(bytes)
            buffer.clear()
        }

        fun done(status: Int, headers: List<Map.Entry<String, String>>) {
            val h = LinkedHashMap<String, String>()
            headers.forEach { (k, v) ->
                val key = k.lowercase()
                h[key] = h[key]?.let { "$it, $v" } ?: v
            }
            onDone(HttpResponse(status, h, out.toByteArray()))
        }
    }

    private interface Backend {
        fun start(
            r: HttpRequest,
            headers: Map<String, String>,
            c: Collector,
            executor: java.util.concurrent.Executor,
        ): () -> Unit
    }

    @RequiresApi(34)
    private class PlatformBackend(context: Context) : Backend {
        private val engine = HttpEngine.Builder(context)
            .setEnableBrotli(true)
            .setEnableHttp2(true)
            .setEnableQuic(true)
            .build()

        override fun start(
            r: HttpRequest,
            headers: Map<String, String>,
            c: Collector,
            executor: java.util.concurrent.Executor,
        ): () -> Unit {
            val callback = object : UrlRequest.Callback {
                override fun onRedirectReceived(q: UrlRequest, i: UrlResponseInfo, url: String) =
                    q.followRedirect()

                override fun onResponseStarted(q: UrlRequest, i: UrlResponseInfo) =
                    q.read(ByteBuffer.allocateDirect(64 * 1024))

                override fun onReadCompleted(q: UrlRequest, i: UrlResponseInfo, b: ByteBuffer) {
                    c.chunk(b)
                    q.read(b)
                }

                override fun onSucceeded(q: UrlRequest, i: UrlResponseInfo) =
                    c.done(i.httpStatusCode, i.headers.asList)

                override fun onFailed(q: UrlRequest, i: UrlResponseInfo?, e: HttpException) =
                    c.onError(IOException(e.message ?: "failed", e))

                override fun onCanceled(q: UrlRequest, i: UrlResponseInfo?) =
                    c.onError(IOException("canceled"))
            }
            val builder = engine.newUrlRequestBuilder(r.url, executor, callback).setHttpMethod(r.method)
            headers.forEach { (k, v) -> builder.addHeader(k, v) }
            r.body?.let { builder.setUploadDataProvider(BytesUpload(it), executor) }
            val request = builder.build()
            request.start()
            return { request.cancel() }
        }
    }

    @RequiresApi(34)
    private class BytesUpload(private val bytes: ByteArray) : UploadDataProvider() {
        private var at = 0
        override fun getLength(): Long = bytes.size.toLong()
        override fun read(sink: UploadDataSink, buffer: ByteBuffer) {
            val n = minOf(buffer.remaining(), bytes.size - at)
            buffer.put(bytes, at, n)
            at += n
            sink.onReadSucceeded(false)
        }

        override fun rewind(sink: UploadDataSink) {
            at = 0
            sink.onRewindSucceeded()
        }
    }

    private class OkHttpBackend(private val client: OkHttpClient) : Backend {
        override fun start(
            r: HttpRequest,
            headers: Map<String, String>,
            c: Collector,
            executor: java.util.concurrent.Executor,
        ): () -> Unit {
            val reqBuilder = Request.Builder().url(r.url)
            headers.forEach { (k, v) -> reqBuilder.header(k, v) }
            val contentType = headers.entries.firstOrNull { it.key.equals("content-type", true) }?.value?.toMediaTypeOrNull()
            val body = r.body?.toRequestBody(contentType)
                ?: if (r.method == "POST" || r.method == "PUT" || r.method == "PATCH") ByteArray(0).toRequestBody(contentType) else null
            reqBuilder.method(r.method, body)
            val call = client.newCall(reqBuilder.build())
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = c.onError(e)
                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        val respHeaders = LinkedHashMap<String, String>()
                        for (i in 0 until res.headers.size) {
                            val k = res.headers.name(i).lowercase()
                            val v = res.headers.value(i)
                            respHeaders[k] = respHeaders[k]?.let { "$it, $v" } ?: v
                        }
                        val bytes = res.body.bytes()
                        c.onDone(HttpResponse(res.code, respHeaders, bytes))
                    }
                }
            })
            return { call.cancel() }
        }
    }
}
