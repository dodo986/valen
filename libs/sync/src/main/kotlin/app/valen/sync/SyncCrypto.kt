/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.sync

import app.valen.core.SyncPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Cryptographic primitives and authenticated encrypted framing for Valen Wi-Fi Sync.
 *
 * Uses only standard JCA primitives (`HmacSHA256`, `AES/GCM/NoPadding`, `SHA-256`, `SecureRandom`)
 * available identically on JVM 21 and Android API 26+, requiring zero external crypto libraries and
 * working cleanly under Android's `usesCleartextTraffic="false"` policy.
 */
object SyncCrypto {
    private val rng = SecureRandom()
    private val b64Enc = Base64.getUrlEncoder().withoutPadding()
    private val b64Dec = Base64.getUrlDecoder()

    const val PROTOCOL_VERSION = 1
    const val MAX_HANDSHAKE_BYTES = 16 * 1024
    const val MAX_FRAME_BYTES = 16 * 1024 * 1024
    const val MAX_UNCOMPRESSED_BYTES = 32 * 1024 * 1024
    const val MAX_ASSET_BYTES = 6 * 1024 * 1024

    fun randomBytes(count: Int): ByteArray = ByteArray(count).also { rng.nextBytes(it) }

    fun newDeviceId(): String = encodeB64Url(randomBytes(16))

    fun newSecretBase64(): String = encodeB64Url(randomBytes(32))

    fun encodeB64Url(bytes: ByteArray): String = b64Enc.encodeToString(bytes)

    fun decodeB64Url(text: String): ByteArray = b64Dec.decode(text)

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val out = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            out.append("0123456789abcdef"[v ushr 4])
            out.append("0123456789abcdef"[v and 0x0F])
        }
        return out.toString()
    }

    fun hmacSha256(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        for (part in parts) {
            val len = part.size
            mac.update(
                byteArrayOf(
                    (len ushr 24).toByte(),
                    (len ushr 16).toByte(),
                    (len ushr 8).toByte(),
                    len.toByte(),
                ),
            )
            mac.update(part)
        }
        return mac.doFinal()
    }

    /** RFC 5869 HKDF-SHA256 (extract + expand) for deriving persistent & per-session directional keys. */
    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..(32 * 255))
        val prk = rawHmac(if (salt.isEmpty()) ByteArray(32) else salt, ikm)
        val out = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            mac.update(t)
            mac.update(info)
            mac.update(counter.toByte())
            t = mac.doFinal()
            val take = minOf(t.size, length - offset)
            System.arraycopy(t, 0, out, offset, take)
            offset += take
            counter++
        }
        return out
    }

    private fun rawHmac(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

    internal fun deriveSessionKeys(
        sharedKey: ByteArray,
        clientNonce: ByteArray,
        serverNonce: ByteArray,
        clientId: String,
        serverId: String,
    ): SessionKeyMaterial {
        val salt = clientNonce + serverNonce
        val info = "valen-sync-session-v1|$clientId|$serverId".toByteArray(Charsets.UTF_8)
        // 32B c2sKey + 32B s2cKey + 4B c2sIvPrefix + 4B s2cIvPrefix = 72 bytes
        val material = hkdfSha256(sharedKey, salt, info, 72)
        return SessionKeyMaterial(
            c2sKey = material.copyOfRange(0, 32),
            s2cKey = material.copyOfRange(32, 64),
            c2sIvPrefix = material.copyOfRange(64, 68),
            s2cIvPrefix = material.copyOfRange(68, 72),
        )
    }

    internal fun derivePersistentSharedKey(
        pairSecret: ByteArray,
        clientNonce: ByteArray,
        serverNonce: ByteArray,
        clientId: String,
        serverId: String,
    ): ByteArray {
        val salt = clientNonce + serverNonce
        val info = "valen-sync-pair-key-v1|$clientId|$serverId".toByteArray(Charsets.UTF_8)
        return hkdfSha256(pairSecret, salt, info, 32)
    }

    internal fun computeAuthProof(
        key: ByteArray,
        roleTag: String,
        clientId: String,
        serverId: String,
        clientNonce: ByteArray,
        serverNonce: ByteArray,
    ): ByteArray = hmacSha256(
        key,
        roleTag.toByteArray(Charsets.UTF_8),
        clientId.toByteArray(Charsets.UTF_8),
        serverId.toByteArray(Charsets.UTF_8),
        clientNonce,
        serverNonce,
    )
}

internal data class SessionKeyMaterial(
    val c2sKey: ByteArray,
    val s2cKey: ByteArray,
    val c2sIvPrefix: ByteArray,
    val s2cIvPrefix: ByteArray,
)

/** Outcome of an authenticated handshake on either client or server side. */
data class HandshakeIdentity(
    val peerDeviceId: String,
    val peerName: String,
    val peerPlatform: SyncPlatform,
    val isNewPairing: Boolean,
    val persistentSharedKey: ByteArray,
    val channel: EncryptedChannel,
)

/** Distinguishes revoked/unpaired keys from transient network errors. */
class SyncHandshakeException(
    val code: ErrorCode,
    override val message: String,
) : IOException(message) {
    enum class ErrorCode {
        PROTOCOL_MISMATCH,
        OFFER_EXPIRED,
        AUTH_FAILED,
        PEER_REVOKED,
        MALFORMED,
    }
}

@Serializable
internal data class HandshakeClientHello(
    val v: Int = SyncCrypto.PROTOCOL_VERSION,
    val mode: String, // "pair" or "auth"
    val deviceId: String,
    val deviceName: String,
    val platform: SyncPlatform,
    val nonce: String,
)

@Serializable
internal data class HandshakeServerHello(
    val v: Int = SyncCrypto.PROTOCOL_VERSION,
    val ok: Boolean,
    val error: String? = null,
    val deviceId: String = "",
    val deviceName: String = "",
    val platform: SyncPlatform = SyncPlatform.DESKTOP,
    val nonce: String = "",
    val proof: String = "",
)

@Serializable
internal data class HandshakeClientFinish(
    val proof: String,
)

@Serializable
internal data class HandshakeServerFinish(
    val ok: Boolean,
    val error: String? = null,
)

/**
 * Bidirectional AES-256-GCM authenticated encrypted frame channel over a TCP socket.
 *
 * Every message carries a strictly monotonic 64-bit sequence number encoded into the GCM nonce
 * (`4-byte session prefix || 8-byte seq`) and authenticated as AAD, making replay, truncation,
 * or bit-flipping cryptographically detectable. Payloads above 512 bytes are transparently gzipped.
 */
class EncryptedChannel(
    private val socket: Socket,
    private val input: DataInputStream,
    private val output: DataOutputStream,
    private val sendKey: SecretKeySpec,
    private val sendIvPrefix: ByteArray,
    private val recvKey: SecretKeySpec,
    private val recvIvPrefix: ByteArray,
) : AutoCloseable {
    private val writeMutex = Mutex()
    private val readMutex = Mutex()
    private var sendSeq = 0L
    private var recvSeq = 0L

    @Volatile
    private var closed = false

    val isClosed: Boolean get() = closed || socket.isClosed

    suspend fun sendText(jsonText: String, writeTimeoutMs: Long = DEFAULT_WRITE_TIMEOUT_MS) {
        val raw = jsonText.toByteArray(Charsets.UTF_8)
        sendPayload(raw, writeTimeoutMs)
    }

    suspend fun receiveText(): String {
        val raw = receivePayload()
        return raw.toString(Charsets.UTF_8)
    }

    suspend fun sendPayload(
        plainBytes: ByteArray,
        writeTimeoutMs: Long = DEFAULT_WRITE_TIMEOUT_MS,
    ) = withContext(Dispatchers.IO) {
        writeMutex.withLock {
            if (closed) throw IOException("Channel is closed")
            val compressed = if (plainBytes.size >= 512) gzip(plainBytes) else null
            val useGzip = compressed != null && compressed.size < plainBytes.size
            val body = if (useGzip) compressed else plainBytes
            val framed = ByteArray(1 + body.size)
            framed[0] = if (useGzip) FLAG_GZIP else FLAG_RAW
            System.arraycopy(body, 0, framed, 1, body.size)

            val seq = sendSeq++
            val iv = buildNonce(sendIvPrefix, seq)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, sendKey, GCMParameterSpec(128, iv))
            cipher.updateAAD(seqBytes(seq))
            val ciphertext = cipher.doFinal(framed)
            if (ciphertext.size > SyncCrypto.MAX_FRAME_BYTES) {
                throw IOException("Outgoing sync frame exceeds limit (${ciphertext.size} bytes)")
            }
            // Guard against kernel-stalled half-open TCP writes on Android Wi-Fi drops: closing
            // the socket immediately unblocks output.write() and releases writeMutex.
            val watchdog = if (writeTimeoutMs > 0L) {
                writeWatchdog.schedule({ close() }, writeTimeoutMs, TimeUnit.MILLISECONDS)
            } else {
                null
            }
            try {
                output.writeInt(ciphertext.size)
                output.write(ciphertext)
                output.flush()
            } finally {
                watchdog?.cancel(false)
            }
        }
    }

    suspend fun receivePayload(): ByteArray = withContext(Dispatchers.IO) {
        readMutex.withLock {
            if (closed) throw IOException("Channel is closed")
            val len = input.readInt()
            if (len <= 16 || len > SyncCrypto.MAX_FRAME_BYTES) {
                throw IOException("Invalid encrypted frame length: $len")
            }
            val ciphertext = ByteArray(len)
            input.readFully(ciphertext)
            val seq = recvSeq++
            val iv = buildNonce(recvIvPrefix, seq)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, recvKey, GCMParameterSpec(128, iv))
            cipher.updateAAD(seqBytes(seq))
            val framed = cipher.doFinal(ciphertext)
            if (framed.isEmpty()) throw IOException("Empty decrypted frame")
            val flag = framed[0]
            when (flag) {
                FLAG_RAW -> framed.copyOfRange(1, framed.size)
                FLAG_GZIP -> gunzipCapped(framed, 1, framed.size - 1, SyncCrypto.MAX_UNCOMPRESSED_BYTES)
                else -> throw IOException("Unknown sync frame flag: $flag")
            }
        }
    }

    override fun close() {
        closed = true
        runCatching { socket.close() }
    }

    companion object {
        private const val FLAG_RAW: Byte = 0x00
        private const val FLAG_GZIP: Byte = 0x01
        private const val DEFAULT_WRITE_TIMEOUT_MS = 10_000L

        private val writeWatchdog = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "valen-sync-write-watchdog").apply { isDaemon = true }
        }

        private val handshakeJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        private fun buildNonce(prefix4: ByteArray, seq: Long): ByteArray = ByteArray(12).also { iv ->
            System.arraycopy(prefix4, 0, iv, 0, 4)
            for (i in 0..7) {
                iv[4 + i] = ((seq ushr ((7 - i) * 8)) and 0xFFL).toByte()
            }
        }

        private fun seqBytes(seq: Long): ByteArray = ByteArray(8).also { out ->
            for (i in 0..7) {
                out[i] = ((seq ushr ((7 - i) * 8)) and 0xFFL).toByte()
            }
        }

        private fun gzip(input: ByteArray): ByteArray {
            val out = ByteArrayOutputStream((input.size / 2).coerceAtLeast(256))
            GZIPOutputStream(out).use { it.write(input) }
            return out.toByteArray()
        }

        private fun gunzipCapped(input: ByteArray, offset: Int, length: Int, maxBytes: Int): ByteArray {
            val out = ByteArrayOutputStream((length * 2).coerceAtLeast(256))
            GZIPInputStream(ByteArrayInputStream(input, offset, length)).use { gz ->
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = gz.read(buf)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) throw IOException("Decompressed frame exceeded safety cap")
                    out.write(buf, 0, read)
                }
            }
            return out.toByteArray()
        }

        private fun writeHandshakeLine(output: DataOutputStream, text: String) {
            val bytes = text.toByteArray(Charsets.UTF_8)
            if (bytes.size > SyncCrypto.MAX_HANDSHAKE_BYTES) throw IOException("Handshake packet too large")
            output.writeInt(bytes.size)
            output.write(bytes)
            output.flush()
        }

        private fun readHandshakeLine(input: DataInputStream): String {
            val len = try {
                input.readInt()
            } catch (e: EOFException) {
                throw SyncHandshakeException(SyncHandshakeException.ErrorCode.MALFORMED, "Connection closed during handshake")
            }
            if (len <= 0 || len > SyncCrypto.MAX_HANDSHAKE_BYTES) {
                throw SyncHandshakeException(SyncHandshakeException.ErrorCode.MALFORMED, "Unexpected handshake packet size")
            }
            val buf = ByteArray(len)
            input.readFully(buf)
            return buf.toString(Charsets.UTF_8)
        }

        /**
         * Client-side mutual authentication handshake (either new QR pairing or returning paired peer).
         */
        fun clientHandshake(
            socket: Socket,
            localDeviceId: String,
            localDeviceName: String,
            localPlatform: SyncPlatform,
            expectedServerId: String,
            secretBytes: ByteArray,
            isNewPairing: Boolean,
        ): HandshakeIdentity {
            val input = DataInputStream(socket.getInputStream().buffered())
            val output = DataOutputStream(socket.getOutputStream().buffered())
            val clientNonce = SyncCrypto.randomBytes(32)
            val hello = HandshakeClientHello(
                v = SyncCrypto.PROTOCOL_VERSION,
                mode = if (isNewPairing) "pair" else "auth",
                deviceId = localDeviceId,
                deviceName = localDeviceName,
                platform = localPlatform,
                nonce = SyncCrypto.encodeB64Url(clientNonce),
            )
            writeHandshakeLine(output, handshakeJson.encodeToString(hello))

            val serverHello = runCatching {
                handshakeJson.decodeFromString<HandshakeServerHello>(readHandshakeLine(input))
            }.getOrElse {
                throw SyncHandshakeException(SyncHandshakeException.ErrorCode.MALFORMED, "Invalid handshake reply")
            }

            if (!serverHello.ok) {
                val code = when (serverHello.error) {
                    "protocol" -> SyncHandshakeException.ErrorCode.PROTOCOL_MISMATCH
                    "expired" -> SyncHandshakeException.ErrorCode.OFFER_EXPIRED
                    "revoked" -> SyncHandshakeException.ErrorCode.PEER_REVOKED
                    else -> SyncHandshakeException.ErrorCode.AUTH_FAILED
                }
                val msg = when (code) {
                    SyncHandshakeException.ErrorCode.PROTOCOL_MISMATCH -> "Update Valen on both devices to sync."
                    SyncHandshakeException.ErrorCode.OFFER_EXPIRED -> "That QR code expired. Show a fresh code on desktop and try again."
                    SyncHandshakeException.ErrorCode.PEER_REVOKED -> "This device was unpaired on the other device."
                    else -> "Could not verify pairing code. Show a fresh QR code on desktop."
                }
                throw SyncHandshakeException(code, msg)
            }

            if (serverHello.v != SyncCrypto.PROTOCOL_VERSION) {
                throw SyncHandshakeException(SyncHandshakeException.ErrorCode.PROTOCOL_MISMATCH, "Update Valen on both devices to sync.")
            }
            if (expectedServerId.isNotEmpty() && serverHello.deviceId != expectedServerId) {
                throw SyncHandshakeException(SyncHandshakeException.ErrorCode.AUTH_FAILED, "Another device answered on that address.")
            }
            val serverNonce = runCatching { SyncCrypto.decodeB64Url(serverHello.nonce) }.getOrNull()
                ?.takeIf { it.size == 32 }
                ?: throw SyncHandshakeException(SyncHandshakeException.ErrorCode.MALFORMED, "Invalid server nonce")
            val serverProof = runCatching { SyncCrypto.decodeB64Url(serverHello.proof) }.getOrNull()
                ?: throw SyncHandshakeException(SyncHandshakeException.ErrorCode.MALFORMED, "Invalid server proof")

            val expectedServerProof = SyncCrypto.computeAuthProof(
                key = secretBytes,
                roleTag = if (isNewPairing) "valen-pair-server-v1" else "valen-auth-server-v1",
                clientId = localDeviceId,
                serverId = serverHello.deviceId,
                clientNonce = clientNonce,
                serverNonce = serverNonce,
            )
            if (!SyncCrypto.constantTimeEquals(serverProof, expectedServerProof)) {
                throw SyncHandshakeException(SyncHandshakeException.ErrorCode.AUTH_FAILED, "Security verification failed.")
            }

            val clientProof = SyncCrypto.computeAuthProof(
                key = secretBytes,
                roleTag = if (isNewPairing) "valen-pair-client-v1" else "valen-auth-client-v1",
                clientId = localDeviceId,
                serverId = serverHello.deviceId,
                clientNonce = clientNonce,
                serverNonce = serverNonce,
            )
            writeHandshakeLine(output, handshakeJson.encodeToString(HandshakeClientFinish(SyncCrypto.encodeB64Url(clientProof))))

            val finish = runCatching {
                handshakeJson.decodeFromString<HandshakeServerFinish>(readHandshakeLine(input))
            }.getOrElse {
                throw SyncHandshakeException(SyncHandshakeException.ErrorCode.MALFORMED, "Handshake did not finish")
            }
            if (!finish.ok) {
                throw SyncHandshakeException(
                    SyncHandshakeException.ErrorCode.AUTH_FAILED,
                    finish.error ?: "Pairing was rejected.",
                )
            }

            val persistentKey = if (isNewPairing) {
                SyncCrypto.derivePersistentSharedKey(secretBytes, clientNonce, serverNonce, localDeviceId, serverHello.deviceId)
            } else {
                secretBytes
            }
            val sessionKeys = SyncCrypto.deriveSessionKeys(
                sharedKey = persistentKey,
                clientNonce = clientNonce,
                serverNonce = serverNonce,
                clientId = localDeviceId,
                serverId = serverHello.deviceId,
            )
            val channel = EncryptedChannel(
                socket = socket,
                input = input,
                output = output,
                sendKey = SecretKeySpec(sessionKeys.c2sKey, "AES"),
                sendIvPrefix = sessionKeys.c2sIvPrefix,
                recvKey = SecretKeySpec(sessionKeys.s2cKey, "AES"),
                recvIvPrefix = sessionKeys.s2cIvPrefix,
            )
            return HandshakeIdentity(
                peerDeviceId = serverHello.deviceId,
                peerName = serverHello.deviceName.ifBlank { "Valen" },
                peerPlatform = serverHello.platform,
                isNewPairing = isNewPairing,
                persistentSharedKey = persistentKey,
                channel = channel,
            )
        }

        /**
         * Server-side mutual authentication handshake.
         * [activePairSecret] provides the currently open QR secret (or null if expired/closed).
         * [pairedKeyLookup] resolves the stored long-term key for an already-paired `clientDeviceId`.
         */
        fun serverHandshake(
            socket: Socket,
            localDeviceId: String,
            localDeviceName: String,
            localPlatform: SyncPlatform,
            activePairSecret: () -> ByteArray?,
            pairedKeyLookup: (clientDeviceId: String) -> ByteArray?,
        ): HandshakeIdentity {
            val input = DataInputStream(socket.getInputStream().buffered())
            val output = DataOutputStream(socket.getOutputStream().buffered())

            val clientHello = runCatching {
                handshakeJson.decodeFromString<HandshakeClientHello>(readHandshakeLine(input))
            }.getOrElse {
                throw SyncHandshakeException(SyncHandshakeException.ErrorCode.MALFORMED, "Invalid client hello")
            }

            if (clientHello.v != SyncCrypto.PROTOCOL_VERSION) {
                writeHandshakeLine(output, handshakeJson.encodeToString(HandshakeServerHello(ok = false, error = "protocol")))
                throw SyncHandshakeException(SyncHandshakeException.ErrorCode.PROTOCOL_MISMATCH, "Protocol mismatch")
            }
            val clientNonce = runCatching { SyncCrypto.decodeB64Url(clientHello.nonce) }.getOrNull()
                ?.takeIf { it.size == 32 }
                ?: run {
                    writeHandshakeLine(output, handshakeJson.encodeToString(HandshakeServerHello(ok = false, error = "auth")))
                    throw SyncHandshakeException(SyncHandshakeException.ErrorCode.MALFORMED, "Bad client nonce")
                }

            val isNewPairing = clientHello.mode == "pair"
            val secretBytes = if (isNewPairing) {
                activePairSecret() ?: run {
                    writeHandshakeLine(output, handshakeJson.encodeToString(HandshakeServerHello(ok = false, error = "expired")))
                    throw SyncHandshakeException(SyncHandshakeException.ErrorCode.OFFER_EXPIRED, "No active pairing offer")
                }
            } else {
                pairedKeyLookup(clientHello.deviceId) ?: run {
                    writeHandshakeLine(output, handshakeJson.encodeToString(HandshakeServerHello(ok = false, error = "revoked")))
                    throw SyncHandshakeException(SyncHandshakeException.ErrorCode.PEER_REVOKED, "Unknown or unpaired peer")
                }
            }

            val serverNonce = SyncCrypto.randomBytes(32)
            val serverProof = SyncCrypto.computeAuthProof(
                key = secretBytes,
                roleTag = if (isNewPairing) "valen-pair-server-v1" else "valen-auth-server-v1",
                clientId = clientHello.deviceId,
                serverId = localDeviceId,
                clientNonce = clientNonce,
                serverNonce = serverNonce,
            )
            writeHandshakeLine(
                output,
                handshakeJson.encodeToString(
                    HandshakeServerHello(
                        v = SyncCrypto.PROTOCOL_VERSION,
                        ok = true,
                        deviceId = localDeviceId,
                        deviceName = localDeviceName,
                        platform = localPlatform,
                        nonce = SyncCrypto.encodeB64Url(serverNonce),
                        proof = SyncCrypto.encodeB64Url(serverProof),
                    ),
                ),
            )

            val clientFinish = runCatching {
                handshakeJson.decodeFromString<HandshakeClientFinish>(readHandshakeLine(input))
            }.getOrElse {
                throw SyncHandshakeException(SyncHandshakeException.ErrorCode.MALFORMED, "Missing client proof")
            }
            val clientProof = runCatching { SyncCrypto.decodeB64Url(clientFinish.proof) }.getOrNull()
                ?: run {
                    writeHandshakeLine(output, handshakeJson.encodeToString(HandshakeServerFinish(ok = false, error = "Invalid proof")))
                    throw SyncHandshakeException(SyncHandshakeException.ErrorCode.AUTH_FAILED, "Bad client proof")
                }

            val expectedClientProof = SyncCrypto.computeAuthProof(
                key = secretBytes,
                roleTag = if (isNewPairing) "valen-pair-client-v1" else "valen-auth-client-v1",
                clientId = clientHello.deviceId,
                serverId = localDeviceId,
                clientNonce = clientNonce,
                serverNonce = serverNonce,
            )
            if (!SyncCrypto.constantTimeEquals(clientProof, expectedClientProof)) {
                writeHandshakeLine(output, handshakeJson.encodeToString(HandshakeServerFinish(ok = false, error = "Verification failed")))
                throw SyncHandshakeException(SyncHandshakeException.ErrorCode.AUTH_FAILED, "Client proof mismatch")
            }
            writeHandshakeLine(output, handshakeJson.encodeToString(HandshakeServerFinish(ok = true)))

            val persistentKey = if (isNewPairing) {
                SyncCrypto.derivePersistentSharedKey(secretBytes, clientNonce, serverNonce, clientHello.deviceId, localDeviceId)
            } else {
                secretBytes
            }
            val sessionKeys = SyncCrypto.deriveSessionKeys(
                sharedKey = persistentKey,
                clientNonce = clientNonce,
                serverNonce = serverNonce,
                clientId = clientHello.deviceId,
                serverId = localDeviceId,
            )
            val channel = EncryptedChannel(
                socket = socket,
                input = input,
                output = output,
                sendKey = SecretKeySpec(sessionKeys.s2cKey, "AES"),
                sendIvPrefix = sessionKeys.s2cIvPrefix,
                recvKey = SecretKeySpec(sessionKeys.c2sKey, "AES"),
                recvIvPrefix = sessionKeys.c2sIvPrefix,
            )
            return HandshakeIdentity(
                peerDeviceId = clientHello.deviceId,
                peerName = clientHello.deviceName.ifBlank { "Valen" },
                peerPlatform = clientHello.platform,
                isNewPairing = isNewPairing,
                persistentSharedKey = persistentKey,
                channel = channel,
            )
        }
    }
}
