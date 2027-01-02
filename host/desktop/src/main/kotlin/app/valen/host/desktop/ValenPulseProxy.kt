/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.desktop

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight local PulseAudio native-protocol proxy for Linux (`PipeWire-pulse` and `PulseAudio`).
 *
 * Chromium's audio utility process hard-codes `application.name = "Chromium"` / `"Google Chrome"`
 * in its `pa_proplist` when connecting to the PulseAudio socket, overriding `PULSE_PROP_*`
 * environment variables. Routing Valen's private headless Chrome through this local Unix-socket
 * proxy rewrites `application.name`, `application.icon_name`, `application.id`, and `media.role`
 * in the PulseAudio control frames (`SET_CLIENT_NAME`, `CREATE_PLAYBACK_STREAM`,
 * `UPDATE_CLIENT_PROPLIST`, `UPDATE_PLAYBACK_STREAM_PROPLIST`) so Linux mixers display **Valen**
 * with Valen's icon for Spotify playback too — zero `LD_PRELOAD`, zero virtual sinks.
 */
class ValenPulseProxy private constructor(
    private val upstreamSocket: Path,
    private val proxySocket: Path,
    private val clientConf: Path,
    private val server: ServerSocketChannel,
) : AutoCloseable {

    private val closed = AtomicBoolean(false)
    private val activeChannels = CopyOnWriteArrayList<SocketChannel>()

    private val acceptThread = Thread(::acceptLoop, "valen-pulse-proxy").apply {
        isDaemon = true
        start()
    }

    private val shutdownHook = Thread { runCatching { close() } }

    init {
        Runtime.getRuntime().addShutdownHook(shutdownHook)
    }

    /** Environment variables passed to Valen's child browser / fallback audio processes on Linux. */
    fun environment(): Map<String, String> = mapOf(
        "PULSE_CLIENTCONFIG" to clientConf.toAbsolutePath().toString(),
        "PULSE_SERVER" to "unix:${proxySocket.toAbsolutePath()}",
        "PULSE_PROP_application.name" to "Valen",
        "PULSE_PROP_application.id" to "app.valen",
        "PULSE_PROP_application.icon_name" to "valen",
        "PULSE_PROP_media.role" to "music",
        "PIPEWIRE_PROPS" to PIPEWIRE_PROPS_VALUE,
    )

    private fun acceptLoop() {
        while (!closed.get()) {
            val client = try {
                server.accept()
            } catch (_: Exception) {
                if (closed.get()) break else continue
            }
            val upstream = try {
                SocketChannel.open(UnixDomainSocketAddress.of(upstreamSocket))
            } catch (_: Exception) {
                runCatching { client.close() }
                continue
            }
            activeChannels += client
            activeChannels += upstream
            Thread({ pumpClientToServer(client, upstream) }, "valen-pulse-c2s").apply {
                isDaemon = true
                start()
            }
            Thread({ pumpServerToClient(upstream, client) }, "valen-pulse-s2c").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun pumpClientToServer(client: SocketChannel, upstream: SocketChannel) {
        val input = DataInputStream(Channels.newInputStream(client))
        val hdr = ByteArray(PA_HEADER_BYTES)
        try {
            while (!closed.get()) {
                input.readFully(hdr)
                val length = readU32BE(hdr, 0)
                val channel = readU32BE(hdr, 4)
                if (length < 0 || length > MAX_PACKET_BYTES) break
                val body = if (length > 0) ByteArray(length).also { input.readFully(it) } else ByteArray(0)
                val outBody = if (channel == PA_CONTROL_CHANNEL && body.isNotEmpty()) {
                    rewritePayload(body)
                } else {
                    body
                }
                if (outBody !== body) {
                    writeU32BE(hdr, 0, outBody.size)
                }
                writeFully(upstream, hdr)
                if (outBody.isNotEmpty()) writeFully(upstream, outBody)
            }
        } catch (_: EOFException) {
            // Normal disconnect.
        } catch (_: Exception) {
            // Connection closed.
        } finally {
            closePair(client, upstream)
        }
    }

    private fun pumpServerToClient(upstream: SocketChannel, client: SocketChannel) {
        val buf = ByteBuffer.allocate(65_536)
        try {
            while (!closed.get()) {
                buf.clear()
                val n = upstream.read(buf)
                if (n <= 0) break
                buf.flip()
                while (buf.hasRemaining()) client.write(buf)
            }
        } catch (_: Exception) {
            // Connection closed.
        } finally {
            closePair(client, upstream)
        }
    }

    private fun closePair(a: SocketChannel, b: SocketChannel) {
        activeChannels.remove(a)
        activeChannels.remove(b)
        runCatching { a.close() }
        runCatching { b.close() }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { Runtime.getRuntime().removeShutdownHook(shutdownHook) }
        runCatching { server.close() }
        activeChannels.forEach { runCatching { it.close() } }
        activeChannels.clear()
        runCatching { Files.deleteIfExists(proxySocket) }
        runCatching { Files.deleteIfExists(clientConf) }
    }

    companion object {
        const val PIPEWIRE_PROPS_VALUE =
            "{ application.name = Valen application.icon-name = valen application.id = app.valen media.role = Music }"

        private const val PA_HEADER_BYTES = 20
        private const val PA_CONTROL_CHANNEL = -1 // 0xFFFFFFFF
        private const val MAX_PACKET_BYTES = 16 * 1024 * 1024

        // PulseAudio native protocol command IDs carrying client/stream proplists.
        private const val PA_COMMAND_CREATE_PLAYBACK_STREAM = 3
        private const val PA_COMMAND_SET_CLIENT_NAME = 9
        private const val PA_COMMAND_UPDATE_CLIENT_PROPLIST = 37
        private const val PA_COMMAND_UPDATE_PLAYBACK_STREAM_PROPLIST = 38

        private val REWRITES: LinkedHashMap<String, ByteArray> = linkedMapOf(
            "application.name" to "Valen\u0000".toByteArray(Charsets.UTF_8),
            "application.icon_name" to "valen\u0000".toByteArray(Charsets.UTF_8),
            "application.id" to "app.valen\u0000".toByteArray(Charsets.UTF_8),
            "media.role" to "music\u0000".toByteArray(Charsets.UTF_8),
        )

        /** Basic env-only fallback properties (used even when no PulseAudio socket exists). */
        fun baseEnvProperties(): Map<String, String> = mapOf(
            "PULSE_PROP_application.name" to "Valen",
            "PULSE_PROP_application.id" to "app.valen",
            "PULSE_PROP_application.icon_name" to "valen",
            "PULSE_PROP_media.role" to "music",
            "PIPEWIRE_PROPS" to PIPEWIRE_PROPS_VALUE,
        )

        /** Starts a local PulseAudio proxy on Linux, or returns `null` when unavailable. */
        fun start(): ValenPulseProxy? {
            if (!System.getProperty("os.name").orEmpty().lowercase().contains("linux")) return null
            val upstream = discoverUpstreamSocket() ?: return null
            val dir = runtimeDir()
            val pid = ProcessHandle.current().pid()
            val sock = dir.resolve("valen-pulse-$pid.sock")
            val conf = dir.resolve("valen-pulse-$pid.conf")
            return runCatching {
                Files.createDirectories(dir)
                Files.deleteIfExists(sock)
                val channel = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
                channel.bind(UnixDomainSocketAddress.of(sock))
                Files.writeString(
                    conf,
                    "default-server = unix:${sock.toAbsolutePath()}\nenable-shm = no\nautospawn = no\n",
                )
                ValenPulseProxy(upstream, sock, conf, channel)
            }.onFailure {
                runCatching { Files.deleteIfExists(sock) }
                runCatching { Files.deleteIfExists(conf) }
            }.getOrNull()
        }

        private fun runtimeDir(): Path {
            System.getenv("XDG_RUNTIME_DIR")?.takeIf { it.isNotBlank() }?.let { return Paths.get(it) }
            return Paths.get(System.getProperty("java.io.tmpdir"))
        }

        private fun discoverUpstreamSocket(): Path? {
            val envServer = System.getenv("PULSE_SERVER")?.trim().orEmpty()
            if (envServer.startsWith("unix:")) {
                val p = Paths.get(envServer.removePrefix("unix:"))
                if (Files.exists(p)) return p
            }
            val xdg = System.getenv("XDG_RUNTIME_DIR")?.takeIf { it.isNotBlank() }
            if (xdg != null) {
                val p = Paths.get(xdg, "pulse", "native")
                if (Files.exists(p)) return p
            }
            val uid = runCatching { Files.getAttribute(Paths.get("/proc/self"), "unix:uid").toString() }.getOrNull()
            if (uid != null) {
                val p = Paths.get("/run/user/$uid/pulse/native")
                if (Files.exists(p)) return p
            }
            return null
        }

        /**
         * Rewrites any PulseAudio tagstruct `PA_TAG_PROPLIST` (`'P'`) inside control packets
         * (`SET_CLIENT_NAME`, `CREATE_PLAYBACK_STREAM`, `UPDATE_*_PROPLIST`) so the client/stream
         * announces itself as **Valen** with Valen's icon and `music` role.
         */
        internal fun rewritePayload(payload: ByteArray): ByteArray {
            if (payload.size < 10 || payload[0] != 'L'.code.toByte()) return payload
            val cmd = readU32BE(payload, 1)
            if (cmd != PA_COMMAND_CREATE_PLAYBACK_STREAM &&
                cmd != PA_COMMAND_SET_CLIENT_NAME &&
                cmd != PA_COMMAND_UPDATE_CLIENT_PROPLIST &&
                cmd != PA_COMMAND_UPDATE_PLAYBACK_STREAM_PROPLIST
            ) {
                return payload
            }

            val out = ByteArrayOutputStream(payload.size + 128)
            var i = 0
            val n = payload.size
            var changed = false

            while (i < n) {
                if (payload[i] == 'P'.code.toByte() && i + 1 < n &&
                    (payload[i + 1] == 't'.code.toByte() || payload[i + 1] == 'N'.code.toByte())
                ) {
                    val parsed = parseProplist(payload, i + 1)
                    if (parsed != null) {
                        val (entries, nextIdx) = parsed
                        if (entries.isNotEmpty() || cmd == PA_COMMAND_SET_CLIENT_NAME) {
                            val seen = HashSet<String>(entries.size + REWRITES.size)
                            out.write('P'.code)
                            for ((key, value) in entries) {
                                seen += key
                                val replacement = REWRITES[key] ?: value
                                writeProplistEntry(out, key, replacement)
                            }
                            if (cmd == PA_COMMAND_SET_CLIENT_NAME || cmd == PA_COMMAND_CREATE_PLAYBACK_STREAM) {
                                for ((reqKey, reqVal) in REWRITES) {
                                    if (reqKey !in seen) {
                                        writeProplistEntry(out, reqKey, reqVal)
                                    }
                                }
                            }
                            out.write('N'.code)
                            changed = true
                            i = nextIdx
                            continue
                        }
                    }
                }
                out.write(payload[i].toInt() and 0xFF)
                i++
            }
            return if (changed) out.toByteArray() else payload
        }

        private fun parseProplist(data: ByteArray, start: Int): Pair<List<Pair<String, ByteArray>>, Int>? {
            val entries = ArrayList<Pair<String, ByteArray>>()
            var j = start
            val n = data.size
            while (j < n) {
                val tag = data[j]
                if (tag == 'N'.code.toByte()) {
                    return entries to (j + 1)
                }
                if (tag != 't'.code.toByte()) return null
                var nul = j + 1
                while (nul < n && data[nul] != 0.toByte()) nul++
                if (nul >= n) return null
                val key = String(data, j + 1, nul - (j + 1), Charsets.UTF_8)
                var k = nul + 1
                if (k + 5 > n || data[k] != 'L'.code.toByte()) return null
                val len1 = readU32BE(data, k + 1)
                k += 5
                if (k + 5 > n || data[k] != 'x'.code.toByte()) return null
                val len2 = readU32BE(data, k + 1)
                k += 5
                if (len1 < 0 || len1 != len2 || k + len2 > n) return null
                val value = data.copyOfRange(k, k + len2)
                entries += key to value
                j = k + len2
            }
            return null
        }

        private fun writeProplistEntry(out: ByteArrayOutputStream, key: String, value: ByteArray) {
            val keyBytes = key.toByteArray(Charsets.UTF_8)
            out.write('t'.code)
            out.write(keyBytes)
            out.write(0)
            out.write('L'.code)
            writeU32BE(out, value.size)
            out.write('x'.code)
            writeU32BE(out, value.size)
            out.write(value)
        }

        private fun readU32BE(b: ByteArray, off: Int): Int =
            ((b[off].toInt() and 0xFF) shl 24) or
                ((b[off + 1].toInt() and 0xFF) shl 16) or
                ((b[off + 2].toInt() and 0xFF) shl 8) or
                (b[off + 3].toInt() and 0xFF)

        private fun writeU32BE(b: ByteArray, off: Int, v: Int) {
            b[off] = ((v ushr 24) and 0xFF).toByte()
            b[off + 1] = ((v ushr 16) and 0xFF).toByte()
            b[off + 2] = ((v ushr 8) and 0xFF).toByte()
            b[off + 3] = (v and 0xFF).toByte()
        }

        private fun writeU32BE(out: ByteArrayOutputStream, v: Int) {
            out.write((v ushr 24) and 0xFF)
            out.write((v ushr 16) and 0xFF)
            out.write((v ushr 8) and 0xFF)
            out.write(v and 0xFF)
        }

        private fun writeFully(ch: SocketChannel, bytes: ByteArray) {
            val bb = ByteBuffer.wrap(bytes)
            while (bb.hasRemaining()) ch.write(bb)
        }
    }
}
