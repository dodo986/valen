/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.sync

import app.valen.core.SyncPlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.SocketTimeoutException

/**
 * Lightweight zero-secret LAN UDP discovery beacon so paired devices find each other again
 * immediately after DHCP IP changes, router reboots, or desktop restarts.
 *
 * Broadcasts only public device identity + TCP port (never keys, cookies, or profile data).
 * Only paired devices holding the mutual HMAC key can authenticate on the announced TCP port.
 */
class LanDiscovery(
    private val scope: CoroutineScope,
    private val discoveryPort: Int = DEFAULT_DISCOVERY_PORT,
    /** Optional Android `WifiManager.MulticastLock` guard acquired while listening. */
    private val acquireMulticastLock: (() -> AutoCloseable?)? = null,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private var listenJob: Job? = null

    @Volatile
    private var listenSocket: DatagramSocket? = null

    @Serializable
    data class Beacon(
        val v: Int = SyncCrypto.PROTOCOL_VERSION,
        val id: String,
        val n: String,
        val p: SyncPlatform,
        val port: Int,
        /** True when the sender is actively requesting peers to announce back. */
        val probe: Boolean = false,
    )

    data class DiscoveredPeer(
        val deviceId: String,
        val name: String,
        val platform: SyncPlatform,
        val host: String,
        val port: Int,
        val isProbe: Boolean,
    )

    /** Sends a single UDP broadcast + multicast beacon announcing this device or probing for peers. */
    fun sendBeacon(
        deviceId: String,
        deviceName: String,
        platform: SyncPlatform,
        tcpPort: Int,
        probe: Boolean = false,
    ) {
        if (discoveryPort <= 0) return
        val bytes = json.encodeToString(
            Beacon(
                id = deviceId,
                n = deviceName.take(24),
                p = platform,
                port = tcpPort,
                probe = probe,
            ),
        ).toByteArray(Charsets.UTF_8)
        runCatching {
            DatagramSocket().use { sock ->
                sock.broadcast = true
                for (target in LanAddresses.broadcastTargets()) {
                    runCatching {
                        sock.send(DatagramPacket(bytes, bytes.size, target, discoveryPort))
                    }
                }
                runCatching {
                    val mc = InetAddress.getByName(MULTICAST_GROUP)
                    sock.send(DatagramPacket(bytes, bytes.size, mc, discoveryPort))
                }
            }
        }
    }

    /** Starts listening for peer beacons on [discoveryPort]. Safe to call repeatedly. */
    fun startListening(
        localDeviceId: String,
        onDiscovered: (DiscoveredPeer) -> Unit,
    ) {
        if (discoveryPort <= 0 || listenJob?.isActive == true) return
        listenJob = scope.launch(Dispatchers.IO) {
            val multicastGuard = runCatching { acquireMulticastLock?.invoke() }.getOrNull()
            try {
                val socket = openSocket() ?: return@launch
                listenSocket = socket
                val buf = ByteArray(2048)
                try {
                    while (isActive && !socket.isClosed) {
                        val packet = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(packet)
                        } catch (_: SocketTimeoutException) {
                            continue
                        } catch (_: Exception) {
                            if (!isActive || socket.isClosed) break
                            delay(250)
                            continue
                        }
                        val senderIp = packet.address?.hostAddress ?: continue
                        val text = runCatching {
                            String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                        }.getOrNull() ?: continue
                        val beacon = runCatching { json.decodeFromString<Beacon>(text) }.getOrNull() ?: continue
                        if (beacon.v != SyncCrypto.PROTOCOL_VERSION) continue
                        if (beacon.id == localDeviceId) continue
                        if (beacon.port !in 0..65535) continue
                        runCatching {
                            onDiscovered(
                                DiscoveredPeer(
                                    deviceId = beacon.id,
                                    name = beacon.n.ifBlank { "Valen" },
                                    platform = beacon.p,
                                    host = senderIp,
                                    port = beacon.port,
                                    isProbe = beacon.probe,
                                ),
                            )
                        }
                    }
                } finally {
                    runCatching { socket.close() }
                    listenSocket = null
                }
            } finally {
                runCatching { multicastGuard?.close() }
            }
        }
    }

    private fun openSocket(): DatagramSocket? {
        // Try multicast socket first so both subnet broadcasts and 239.255.47.82 multicast packets arrive.
        val mc = runCatching {
            MulticastSocket(null).apply {
                reuseAddress = true
                broadcast = true
                soTimeout = 1_500
                bind(InetSocketAddress(discoveryPort))
                runCatching { joinGroup(InetAddress.getByName(MULTICAST_GROUP)) }
            }
        }.getOrNull()
        if (mc != null) return mc
        return runCatching {
            DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                soTimeout = 1_500
                bind(InetSocketAddress(discoveryPort))
            }
        }.getOrNull()
    }

    fun stop() {
        listenJob?.cancel()
        listenJob = null
        runCatching { listenSocket?.close() }
        listenSocket = null
    }

    companion object {
        const val DEFAULT_DISCOVERY_PORT = 47822
        const val MULTICAST_GROUP = "239.255.47.82"
    }
}
