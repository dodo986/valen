/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.sync

import app.valen.core.SyncPlatform
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.Locale

/**
 * Picks real LAN IPv4 addresses on multi-interface machines (avoiding Linux `127.0.1.1`,
 * Docker bridges, WSL virtual adapters, and link-local `169.254.x.x` traps) so the QR code
 * always gives Android reachable addresses on the first try.
 */
object LanAddresses {
    private val VIRTUAL_PREFIXES = listOf(
        "docker", "br-", "veth", "virbr", "vbox", "vmnet", "lxc", "cni", "flannel",
        "kube", "podman", "tailscale", "wg", "tun", "tap", "utun", "wsl", "vethernet", "lo",
    )
    private val PREFERRED_PREFIXES = listOf(
        "wlan", "wlp", "wifi", "wi-fi", "en0", "eth", "enp", "eno", "ens", "ethernet",
    )

    data class RankedAddress(
        val host: String,
        val broadcast: String?,
        val score: Int,
    )

    /** Returns up to [limit] ranked local IPv4 addresses suitable for LAN pairing. */
    fun localIpv4Candidates(limit: Int = 4): List<String> =
        rankedInterfaces()
            .map { it.host }
            .distinct()
            .take(limit)

    /** Returns subnet broadcast addresses across active LAN interfaces (plus 255.255.255.255). */
    fun broadcastTargets(): List<InetAddress> {
        val out = LinkedHashSet<String>()
        rankedInterfaces().forEach { entry ->
            entry.broadcast?.takeIf { it.isNotBlank() && it != "0.0.0.0" }?.let { out += it }
        }
        out += "255.255.255.255"
        return out.mapNotNull { runCatching { InetAddress.getByName(it) }.getOrNull() }
    }

    internal fun rankedInterfaces(): List<RankedAddress> {
        val result = ArrayList<RankedAddress>()
        val ifaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }.getOrDefault(emptyList())
        for (iface in ifaces) {
            val active = runCatching { iface.isUp && !iface.isLoopback }.getOrDefault(false)
            if (!active) continue
            val rawName = (iface.name.orEmpty() + " " + iface.displayName.orEmpty()).lowercase(Locale.ROOT)
            val isVirtual = VIRTUAL_PREFIXES.any { p ->
                iface.name.orEmpty().lowercase(Locale.ROOT).startsWith(p) || rawName.contains("virtual") || rawName.contains("docker") || rawName.contains("wsl")
            }
            val isPreferred = PREFERRED_PREFIXES.any { p ->
                iface.name.orEmpty().lowercase(Locale.ROOT).startsWith(p) || rawName.contains(p)
            }
            val isP2p = runCatching { iface.isPointToPoint }.getOrDefault(false)

            for (ia in iface.interfaceAddresses) {
                val addr = ia.address as? Inet4Address ?: continue
                if (addr.isLoopbackAddress || addr.isLinkLocalAddress || addr.isMulticastAddress || addr.isAnyLocalAddress) continue
                val ip = addr.hostAddress ?: continue
                val score = scoreAddress(ip, isPreferred = isPreferred, isVirtual = isVirtual, isP2p = isP2p)
                result += RankedAddress(
                    host = ip,
                    broadcast = ia.broadcast?.hostAddress,
                    score = score,
                )
            }
        }
        return result.sortedByDescending { it.score }
    }

    internal fun scoreAddress(ip: String, isPreferred: Boolean, isVirtual: Boolean, isP2p: Boolean): Int {
        var score = 0
        when {
            ip.startsWith("192.168.") -> score += 100
            ip.startsWith("10.") -> score += 85
            is172Private(ip) -> score += 75
            else -> score += 20
        }
        if (isPreferred) score += 40
        if (isVirtual) score -= 70
        if (isP2p) score -= 45
        // Docker default bridge subnet 172.17.x.x is rarely a real phone Wi-Fi subnet.
        if (ip.startsWith("172.17.")) score -= 40
        return score
    }

    private fun is172Private(ip: String): Boolean {
        if (!ip.startsWith("172.")) return false
        val second = ip.removePrefix("172.").substringBefore('.').toIntOrNull() ?: return false
        return second in 16..31
    }

    /** Human-friendly default name for this device when the user hasn't set a custom one. */
    fun defaultDeviceName(platform: SyncPlatform): String {
        if (platform == SyncPlatform.ANDROID) return "Android phone"
        val host = runCatching { InetAddress.getLocalHost().hostName }.getOrNull()
            ?.substringBefore('.')
            ?.trim()
            ?.takeIf { it.isNotEmpty() && !it.equals("localhost", ignoreCase = true) }
        return host?.take(24) ?: "Desktop"
    }
}
