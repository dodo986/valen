/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio.cast

import app.valen.core.CastDevice
import app.valen.core.CastProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.URI

/**
 * Pure-JVM LAN device discovery for DLNA/UPnP (SSDP 239.255.255.250:1900) and
 * Chromecast (mDNS `_googlecast._tcp.local.` on 224.0.0.251:5353).
 */
class DeviceDiscovery(
    private val http: OkHttpClient,
) {
    suspend fun discover(timeoutMs: Long = 2_500L): List<CastDevice> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, CastDevice>()
        val half = (timeoutMs / 2L).coerceIn(500L, 2_000L)
        discoverSsdp(half).forEach { found[it.id] = it }
        discoverMdnsCast(half).forEach { found[it.id] = it }
        found.values.toList()
    }

    private fun discoverSsdp(timeoutMs: Long): List<CastDevice> {
        val locations = LinkedHashSet<String>()
        val query = buildString {
            append("M-SEARCH * HTTP/1.1\r\n")
            append("HOST: 239.255.255.250:1900\r\n")
            append("MAN: \"ssdp:discover\"\r\n")
            append("MX: 2\r\n")
            append("ST: urn:schemas-upnp-org:service:AVTransport:1\r\n\r\n")
        }.toByteArray(Charsets.US_ASCII)

        DatagramSocket().use { socket ->
            socket.soTimeout = 400
            runCatching {
                val dest = InetAddress.getByName("239.255.255.250")
                socket.send(DatagramPacket(query, query.size, dest, 1900))
            }
            val deadline = System.currentTimeMillis() + timeoutMs
            val buf = ByteArray(4096)
            while (System.currentTimeMillis() < deadline) {
                val pkt = DatagramPacket(buf, buf.size)
                val ok = runCatching { socket.receive(pkt) }.isSuccess
                if (!ok) continue
                val msg = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                val loc = msg.lineSequence()
                    .firstOrNull { it.startsWith("LOCATION:", ignoreCase = true) }
                    ?.substringAfter(':')
                    ?.trim()
                if (!loc.isNullOrBlank()) locations += loc
            }
        }

        return locations.mapNotNull { loc -> fetchDlnaDescription(loc) }
    }

    private fun fetchDlnaDescription(locationUrl: String): CastDevice? = runCatching {
        val req = Request.Builder().url(locationUrl).get().build()
        val xml = http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return null
            res.body?.string().orEmpty()
        }
        val friendlyName = extractXmlTag(xml, "friendlyName") ?: "DLNA Speaker"
        val model = extractXmlTag(xml, "modelName")
        val udn = extractXmlTag(xml, "UDN") ?: locationUrl
        val avTransportBlock = Regex(
            "<service>.*?AVTransport:1.*?</service>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        ).find(xml)?.value ?: return null
        val controlPath = extractXmlTag(avTransportBlock, "controlURL") ?: return null
        val baseUri = URI(locationUrl)
        val controlUri = baseUri.resolve(controlPath)
        CastDevice(
            id = "dlna:$udn",
            name = friendlyName,
            host = controlUri.host ?: baseUri.host,
            port = if (controlUri.port > 0) controlUri.port else 80,
            protocol = CastProtocol.DLNA,
            controlUrl = controlUri.toString(),
            modelName = model,
        )
    }.getOrNull()

    private fun discoverMdnsCast(timeoutMs: Long): List<CastDevice> {
        val out = LinkedHashMap<String, CastDevice>()
        val query = buildMdnsPtrQuery("_googlecast._tcp.local.")
        runCatching {
            MulticastSocket().use { socket ->
                socket.soTimeout = 400
                socket.timeToLive = 255
                val group = InetAddress.getByName("224.0.0.251")
                socket.send(DatagramPacket(query, query.size, group, 5353))
                val deadline = System.currentTimeMillis() + timeoutMs
                val buf = ByteArray(4096)
                while (System.currentTimeMillis() < deadline) {
                    val pkt = DatagramPacket(buf, buf.size)
                    if (runCatching { socket.receive(pkt) }.isFailure) continue
                    val raw = String(pkt.data, 0, pkt.length, Charsets.ISO_8859_1)
                    if ("_googlecast" in raw || "fn=" in raw) {
                        val ip = pkt.address.hostAddress ?: continue
                        val fnMatch = Regex("""fn=([^\x00-\x1F]{1,64})""").find(raw)
                        val mdMatch = Regex("""md=([^\x00-\x1F]{1,48})""").find(raw)
                        val name = fnMatch?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
                            ?: "Chromecast ($ip)"
                        val id = "cast:$ip"
                        out[id] = CastDevice(
                            id = id,
                            name = name,
                            host = ip,
                            port = 8009,
                            protocol = CastProtocol.CHROMECAST,
                            modelName = mdMatch?.groupValues?.getOrNull(1)?.trim(),
                        )
                    }
                }
            }
        }
        return out.values.toList()
    }

    private fun buildMdnsPtrQuery(service: String): ByteArray {
        val out = ByteArrayOutputStream()
        // Header: ID=0, Flags=0, QDCOUNT=1, ANCOUNT=0, NSCOUNT=0, ARCOUNT=0
        out.write(byteArrayOf(0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        service.split('.').filter { it.isNotEmpty() }.forEach { label ->
            val bytes = label.toByteArray(Charsets.UTF_8)
            out.write(bytes.size)
            out.write(bytes)
        }
        out.write(0) // Root terminator
        out.write(byteArrayOf(0, 12)) // QTYPE = PTR (12)
        out.write(byteArrayOf(0, 1)) // QCLASS = IN (1)
        return out.toByteArray()
    }

    private fun extractXmlTag(xml: String, tag: String): String? =
        Regex("<$tag[^>]*>(.*?)</$tag>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            .find(xml)
            ?.groupValues?.getOrNull(1)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
}
