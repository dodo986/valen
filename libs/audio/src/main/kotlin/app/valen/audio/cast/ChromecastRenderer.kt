/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio.cast

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * Pure-JVM FOSS Cast V2 TLS (`8009`) client with minimal protobuf framing.
 * Launches the Default Media Receiver (`CC1AD845`) and sends LOAD/PLAY/PAUSE/SEEK/SET_VOLUME.
 */
class ChromecastRenderer(
    private val host: String,
    private val port: Int = 8009,
    private val scope: CoroutineScope,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val reqId = AtomicInteger(1)
    private var socket: SSLSocket? = null
    private var out: DataOutputStream? = null
    private var readerJob: Job? = null
    private var heartbeatJob: Job? = null

    @Volatile
    private var transportId: String? = null

    @Volatile
    private var mediaSessionId: Int? = null

    suspend fun connect() = withContext(Dispatchers.IO) {
        disconnect()
        // Cast devices present self-signed device certs on the local LAN.
        val trustLanDevice = arrayOf<javax.net.ssl.TrustManager>(
            object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            },
        )
        val sslCtx = SSLContext.getInstance("TLS")
        sslCtx.init(null, trustLanDevice, SecureRandom())
        val sock = sslCtx.socketFactory.createSocket() as SSLSocket
        sock.connect(InetSocketAddress(host, port), 4_000)
        sock.startHandshake()
        socket = sock
        out = DataOutputStream(sock.getOutputStream())

        val input = DataInputStream(sock.getInputStream())
        readerJob = scope.launch(Dispatchers.IO) {
            runCatching {
                while (isActive) {
                    val len = input.readInt()
                    if (len <= 0 || len > 1_048_576) break
                    val buf = ByteArray(len)
                    input.readFully(buf)
                    handleMessage(decodeCastMessage(buf))
                }
            }
        }

        send(NS_CONNECTION, RECEIVER_ID, """{"type":"CONNECT"}""")
        send(
            NS_RECEIVER,
            RECEIVER_ID,
            """{"type":"LAUNCH","appId":"$DEFAULT_MEDIA_RECEIVER","requestId":${reqId.getAndIncrement()}}""",
        )

        heartbeatJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(5_000L)
                runCatching { send(NS_HEARTBEAT, RECEIVER_ID, """{"type":"PING"}""") }
            }
        }
    }

    suspend fun loadAndPlay(url: String, title: String, artist: String, artworkUrl: String?, mimeType: String) {
        val dest = waitForTransport()
        val payload = buildJsonObject {
            put("type", "LOAD")
            put("requestId", reqId.getAndIncrement())
            put("autoplay", true)
            putJsonObject("media") {
                put("contentId", url)
                put("contentType", mimeType)
                put("streamType", "BUFFERED")
                putJsonObject("metadata") {
                    put("metadataType", 3)
                    put("title", title)
                    put("artist", artist)
                    if (!artworkUrl.isNullOrBlank()) {
                        put("images", json.parseToJsonElement("""[{"url":${jsonString(artworkUrl)}}]"""))
                    }
                }
            }
        }.toString()
        send(NS_MEDIA, dest, payload)
    }

    suspend fun play() {
        val dest = transportId ?: return
        val sid = mediaSessionId ?: return
        send(NS_MEDIA, dest, """{"type":"PLAY","mediaSessionId":$sid,"requestId":${reqId.getAndIncrement()}}""")
    }

    suspend fun pause() {
        val dest = transportId ?: return
        val sid = mediaSessionId ?: return
        send(NS_MEDIA, dest, """{"type":"PAUSE","mediaSessionId":$sid,"requestId":${reqId.getAndIncrement()}}""")
    }

    suspend fun seekTo(positionMs: Long) {
        val dest = transportId ?: return
        val sid = mediaSessionId ?: return
        val sec = (positionMs / 1000.0).coerceAtLeast(0.0)
        send(NS_MEDIA, dest, """{"type":"SEEK","mediaSessionId":$sid,"currentTime":$sec,"requestId":${reqId.getAndIncrement()}}""")
    }

    suspend fun setVolume(volume: Float) {
        val level = volume.coerceIn(0f, 1f)
        send(NS_RECEIVER, RECEIVER_ID, """{"type":"SET_VOLUME","volume":{"level":$level,"muted":false},"requestId":${reqId.getAndIncrement()}}""")
    }

    fun disconnect() {
        heartbeatJob?.cancel()
        readerJob?.cancel()
        runCatching { socket?.close() }
        socket = null
        out = null
        transportId = null
        mediaSessionId = null
    }

    private suspend fun waitForTransport(): String {
        repeat(30) {
            transportId?.let { return it }
            delay(100L)
        }
        return RECEIVER_ID
    }

    @Synchronized
    private fun send(namespace: String, destinationId: String, payloadJson: String) {
        val stream = out ?: return
        val frame = encodeCastMessage(
            sourceId = SENDER_ID,
            destinationId = destinationId,
            namespace = namespace,
            payloadUtf8 = payloadJson,
        )
        stream.writeInt(frame.size)
        stream.write(frame)
        stream.flush()
    }

    private fun handleMessage(msg: CastMessage) {
        val payload = msg.payloadUtf8 ?: return
        val obj = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return
        val type = obj["type"]?.jsonPrimitive?.contentOrNull
        when (type) {
            "PING" -> runCatching { send(NS_HEARTBEAT, msg.sourceId, """{"type":"PONG"}""") }
            "RECEIVER_STATUS" -> {
                val apps = obj["status"]?.jsonObject?.get("applications")?.jsonArray
                val tid = apps?.firstOrNull()?.jsonObject?.get("transportId")?.jsonPrimitive?.contentOrNull
                if (!tid.isNullOrBlank() && tid != transportId) {
                    transportId = tid
                    runCatching { send(NS_CONNECTION, tid, """{"type":"CONNECT"}""") }
                }
            }
            "MEDIA_STATUS" -> {
                val sid = obj["status"]?.jsonArray?.firstOrNull()?.jsonObject?.get("mediaSessionId")?.jsonPrimitive?.intOrNull
                if (sid != null) mediaSessionId = sid
            }
        }
    }

    private data class CastMessage(
        val sourceId: String = "",
        val destinationId: String = "",
        val namespace: String = "",
        val payloadUtf8: String? = null,
    )

    private fun encodeCastMessage(
        sourceId: String,
        destinationId: String,
        namespace: String,
        payloadUtf8: String,
    ): ByteArray {
        val buf = ByteArrayOutputStream()
        writeVarintField(buf, 1, 0) // protocol_version = CASTV2_1_0 (0)
        writeStringField(buf, 2, sourceId)
        writeStringField(buf, 3, destinationId)
        writeStringField(buf, 4, namespace)
        writeVarintField(buf, 5, 0) // payload_type = STRING (0)
        writeStringField(buf, 6, payloadUtf8)
        return buf.toByteArray()
    }

    private fun decodeCastMessage(bytes: ByteArray): CastMessage {
        var idx = 0
        var src = ""
        var dst = ""
        var ns = ""
        var text: String? = null
        while (idx < bytes.size) {
            val tag = readVarint(bytes, idx).also { idx = it.second }.first
            val field = tag ushr 3
            val wire = tag and 0x07
            when (wire) {
                0 -> idx = readVarint(bytes, idx).second
                2 -> {
                    val (len, nextIdx) = readVarint(bytes, idx)
                    val end = (nextIdx + len).coerceAtMost(bytes.size)
                    val s = String(bytes, nextIdx, end - nextIdx, Charsets.UTF_8)
                    idx = end
                    when (field) {
                        2 -> src = s
                        3 -> dst = s
                        4 -> ns = s
                        6 -> text = s
                    }
                }
                else -> break
            }
        }
        return CastMessage(src, dst, ns, text)
    }

    private fun writeVarintField(out: ByteArrayOutputStream, field: Int, value: Int) {
        writeVarint(out, field shl 3)
        writeVarint(out, value)
    }

    private fun writeStringField(out: ByteArrayOutputStream, field: Int, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        writeVarint(out, (field shl 3) or 2)
        writeVarint(out, bytes.size)
        out.write(bytes)
    }

    private fun writeVarint(out: ByteArrayOutputStream, v: Int) {
        var x = v
        while ((x and 0x7F.inv()) != 0) {
            out.write((x and 0x7F) or 0x80)
            x = x ushr 7
        }
        out.write(x and 0x7F)
    }

    private fun readVarint(bytes: ByteArray, start: Int): Pair<Int, Int> {
        var res = 0
        var shift = 0
        var i = start
        while (i < bytes.size) {
            val b = bytes[i++].toInt() and 0xFF
            res = res or ((b and 0x7F) shl shift)
            if ((b and 0x80) == 0) break
            shift += 7
        }
        return res to i
    }

    private fun jsonString(s: String): String =
        "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private companion object {
        const val SENDER_ID = "sender-0"
        const val RECEIVER_ID = "receiver-0"
        const val DEFAULT_MEDIA_RECEIVER = "CC1AD845"
        const val NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
        const val NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
        const val NS_RECEIVER = "urn:x-cast:com.google.cast.receiver"
        const val NS_MEDIA = "urn:x-cast:com.google.cast.media"
    }
}
