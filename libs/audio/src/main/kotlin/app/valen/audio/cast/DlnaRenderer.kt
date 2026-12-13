/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio.cast

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * UPnP AVTransport SOAP controller for DLNA renderers over OkHttp.
 */
class DlnaRenderer(
    private val http: OkHttpClient,
    private val controlUrl: String,
) {
    suspend fun setMediaAndPlay(url: String, title: String, artist: String, mimeType: String) {
        val didl = """
            <DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/"
                       xmlns:dc="http://purl.org/dc/elements/1.1/"
                       xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">
              <item id="0" parentID="-1" restricted="1">
                <dc:title>${escapeXml(title)}</dc:title>
                <dc:creator>${escapeXml(artist)}</dc:creator>
                <upnp:class>object.item.audioItem.musicTrack</upnp:class>
                <res protocolInfo="http-get:*:${escapeXml(mimeType)}:*">${escapeXml(url)}</res>
              </item>
            </DIDL-Lite>
        """.trimIndent()
        soapAction(
            "SetAVTransportURI",
            """
            <InstanceID>0</InstanceID>
            <CurrentURI>${escapeXml(url)}</CurrentURI>
            <CurrentURIMetaData>${escapeXml(didl)}</CurrentURIMetaData>
            """.trimIndent(),
        )
        play()
    }

    suspend fun play() {
        soapAction("Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")
    }

    suspend fun pause() {
        soapAction("Pause", "<InstanceID>0</InstanceID>")
    }

    suspend fun stop() {
        soapAction("Stop", "<InstanceID>0</InstanceID>")
    }

    suspend fun seekTo(positionMs: Long) {
        val totalSec = (positionMs / 1000L).coerceAtLeast(0L)
        val hh = totalSec / 3600
        val mm = (totalSec % 3600) / 60
        val ss = totalSec % 60
        val target = "%02d:%02d:%02d".format(hh, mm, ss)
        soapAction("Seek", "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>$target</Target>")
    }

    private suspend fun soapAction(action: String, bodyInner: String): String = withContext(Dispatchers.IO) {
        val envelope = """
            <?xml version="1.0" encoding="utf-8"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
              <s:Body>
                <u:$action xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
                  $bodyInner
                </u:$action>
              </s:Body>
            </s:Envelope>
        """.trimIndent()
        val req = Request.Builder()
            .url(controlUrl)
            .header("SOAPACTION", "\"urn:schemas-upnp-org:service:AVTransport:1#$action\"")
            .post(envelope.toRequestBody("text/xml; charset=\"utf-8\"".toMediaType()))
            .build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw IOException("DLNA $action failed (${res.code})")
            res.body?.string().orEmpty()
        }
    }

    private fun escapeXml(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}
