/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import app.valen.core.ExternalPlaylistHost
import app.valen.core.ExternalPlaylistReader
import app.valen.core.ExternalPlaylistRef
import app.valen.core.PlaylistLink
import app.valen.core.ProviderId
import app.valen.core.ReadPlaylist
import app.valen.core.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Keyless public playlist/album reader for Apple Music (HTML/JSON-LD) and Deezer (public REST API).
 */
class ExternalPlaylistFetcher(
    private val http: OkHttpClient,
) : ExternalPlaylistReader {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun read(ref: ExternalPlaylistRef): ReadPlaylist = withContext(Dispatchers.IO) {
        when (ref.host) {
            ExternalPlaylistHost.DEEZER -> fetchDeezer(ref)
            ExternalPlaylistHost.APPLE_MUSIC -> fetchAppleMusic(ref)
        }
    }

    private fun fetchDeezer(ref: ExternalPlaylistRef): ReadPlaylist {
        val endpoint = if (ref.kind == "album") {
            "https://api.deezer.com/album/${ref.id}"
        } else {
            "https://api.deezer.com/playlist/${ref.id}"
        }
        val body = httpGet(endpoint)
        val obj = json.parseToJsonElement(body).jsonObject
        val title = obj["title"]?.jsonPrimitive?.contentOrNull ?: "Deezer ${ref.kind}"
        val cover = obj["picture_big"]?.jsonPrimitive?.contentOrNull
            ?: obj["cover_big"]?.jsonPrimitive?.contentOrNull
        val albumArtist = obj["artist"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
        val tracksArr = obj["tracks"]?.jsonObject?.get("data")?.jsonArray ?: JsonArray(emptyList())
        val tracks = tracksArr.mapNotNull { el ->
            val t = el.jsonObject
            val id = t["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val tTitle = t["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val artist = t["artist"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
                ?: albumArtist
                ?: "Unknown Artist"
            val album = t["album"]?.jsonObject?.get("title")?.jsonPrimitive?.contentOrNull
                ?: if (ref.kind == "album") title else null
            val durationMs = (t["duration"]?.jsonPrimitive?.longOrNull ?: 0L) * 1000L
            Track(
                provider = ProviderId.LOCAL,
                id = "deezer:$id",
                title = tTitle,
                artist = artist,
                album = album,
                artworkUrl = cover,
                durationMs = durationMs,
            )
        }
        return ReadPlaylist(
            name = title,
            tracks = tracks,
            artworkUrl = cover,
            link = PlaylistLink(ProviderId.LOCAL, ref.id, ref.url),
            blocked = tracks.map { it.key }.toSet(),
        )
    }

    private fun fetchAppleMusic(ref: ExternalPlaylistRef): ReadPlaylist {
        val html = httpGet(ref.url)
        val serializedMatch = Regex(
            """<script[^>]+id="serialized-server-data"[^>]*>(.*?)</script>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        ).find(html)
        if (serializedMatch != null) {
            val parsed = parseAppleSerializedData(serializedMatch.groupValues[1], ref)
            if (parsed != null && parsed.tracks.isNotEmpty()) return parsed
        }
        val ldJsonMatches = Regex(
            """<script[^>]+type="application/ld\+json"[^>]*>(.*?)</script>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        ).findAll(html)
        for (match in ldJsonMatches) {
            val parsed = parseAppleLdJson(match.groupValues[1], ref)
            if (parsed != null && parsed.tracks.isNotEmpty()) return parsed
        }
        throw IOException("Could not read Apple Music ${ref.kind} tracks")
    }

    internal fun parseAppleLdJson(raw: String, ref: ExternalPlaylistRef): ReadPlaylist? {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        val name = root["name"]?.jsonPrimitive?.contentOrNull ?: "Apple Music ${ref.kind}"
        val fallbackArtist = root["byArtist"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
        val trackNodes = root["track"] as? JsonArray ?: return null
        val tracks = trackNodes.mapIndexedNotNull { index, el ->
            val obj = el as? JsonObject ?: return@mapIndexedNotNull null
            val title = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
            val artist = obj["byArtist"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
                ?: fallbackArtist
                ?: "Unknown Artist"
            Track(
                provider = ProviderId.LOCAL,
                id = "apple:${ref.id}:$index",
                title = title,
                artist = artist,
            )
        }
        return ReadPlaylist(
            name = name,
            tracks = tracks,
            link = PlaylistLink(ProviderId.LOCAL, ref.id, ref.url),
            blocked = tracks.map { it.key }.toSet(),
        )
    }

    private fun parseAppleSerializedData(raw: String, ref: ExternalPlaylistRef): ReadPlaylist? {
        val root = runCatching { json.parseToJsonElement(raw) }.getOrNull() ?: return null
        val tracks = ArrayList<Track>()
        var playlistName = "Apple Music ${ref.kind}"
        fun walk(node: kotlinx.serialization.json.JsonElement) {
            when (node) {
                is JsonArray -> node.forEach(::walk)
                is JsonObject -> {
                    val itemKind = node["itemKind"]?.jsonPrimitive?.contentOrNull
                    val title = node["title"]?.jsonPrimitive?.contentOrNull
                    val subtitle = node["subtitle"]?.jsonPrimitive?.contentOrNull
                        ?: node["artistName"]?.jsonPrimitive?.contentOrNull
                    if ((itemKind == "trackLockup" || node.containsKey("durationInMillis")) &&
                        !title.isNullOrBlank() && !subtitle.isNullOrBlank()
                    ) {
                        val id = node["id"]?.jsonPrimitive?.contentOrNull ?: "${tracks.size}"
                        val dur = node["durationInMillis"]?.jsonPrimitive?.longOrNull ?: 0L
                        tracks += Track(
                            provider = ProviderId.LOCAL,
                            id = "apple:$id",
                            title = title,
                            artist = subtitle,
                            durationMs = dur,
                        )
                    } else if (node["sectionHeader"] != null && title != null) {
                        playlistName = title
                    }
                    node.values.forEach(::walk)
                }
                else -> Unit
            }
        }
        walk(root)
        if (tracks.isEmpty()) return null
        val distinct = tracks.distinctBy { "${it.title.lowercase()}|${it.artist.lowercase()}" }
        return ReadPlaylist(
            name = playlistName,
            tracks = distinct,
            link = PlaylistLink(ProviderId.LOCAL, ref.id, ref.url),
            blocked = distinct.map { it.key }.toSet(),
        )
    }

    private fun httpGet(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/126.0.0.0 Safari/537.36")
            .get()
            .build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw IOException("HTTP ${res.code} reading $url")
            return res.body?.string().orEmpty()
        }
    }
}
