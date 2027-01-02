/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import app.valen.core.RadioCatalog
import app.valen.core.RadioStation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Live internet radio directory backed by the community Radio Browser API, with automatic
 * mirror fallback across `de1`, `at1`, and `nl1`.
 */
class RadioBrowserClient(
    private val http: OkHttpClient,
    private val baseUrls: List<String> = DEFAULT_MIRRORS,
) : RadioCatalog {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override suspend fun topStations(limit: Int): List<RadioStation> = withContext(Dispatchers.IO) {
        val clamped = limit.coerceIn(1, MAX_LIMIT)
        fetchAcrossMirrors { base ->
            base.newBuilder()
                .addPathSegments("json/stations/topvote/$clamped")
                .addQueryParameter("hidebroken", "true")
                .build()
        }
    }

    override suspend fun search(
        query: String,
        tag: String?,
        country: String?,
        limit: Int,
    ): List<RadioStation> = withContext(Dispatchers.IO) {
        val clamped = limit.coerceIn(1, MAX_LIMIT)
        fetchAcrossMirrors { base ->
            base.newBuilder()
                .addPathSegments("json/stations/search")
                .apply {
                    query.trim().takeIf { it.isNotEmpty() }?.let { addQueryParameter("name", it) }
                    tag?.trim()?.takeIf { it.isNotEmpty() }?.let { addQueryParameter("tag", it) }
                    country?.trim()?.takeIf { it.isNotEmpty() }?.let { addQueryParameter("country", it) }
                }
                .addQueryParameter("limit", clamped.toString())
                .addQueryParameter("hidebroken", "true")
                .addQueryParameter("order", "votes")
                .addQueryParameter("reverse", "true")
                .build()
        }
    }

    override suspend fun byTag(tag: String, limit: Int): List<RadioStation> = withContext(Dispatchers.IO) {
        val cleanTag = tag.trim()
        if (cleanTag.isEmpty()) return@withContext emptyList()
        val clamped = limit.coerceIn(1, MAX_LIMIT)
        fetchAcrossMirrors { base ->
            base.newBuilder()
                .addPathSegments("json/stations/bytag")
                .addPathSegment(cleanTag)
                .addQueryParameter("limit", clamped.toString())
                .addQueryParameter("hidebroken", "true")
                .addQueryParameter("order", "votes")
                .addQueryParameter("reverse", "true")
                .build()
        }
    }

    private fun fetchAcrossMirrors(buildUrl: (HttpUrl) -> HttpUrl): List<RadioStation> {
        for (rawBase in baseUrls) {
            val base = rawBase.trim().trimEnd('/').toHttpUrlOrNull() ?: continue
            val url = buildUrl(base)
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .get()
                .build()
            val result = runCatching {
                http.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) throw IOException("Radio Browser HTTP ${res.code}")
                    parseStations(res.body?.string().orEmpty())
                }
            }
            if (result.isSuccess) return result.getOrDefault(emptyList())
        }
        return emptyList()
    }

    internal fun parseStations(body: String): List<RadioStation> {
        if (body.isBlank()) return emptyList()
        val arr = runCatching { json.parseToJsonElement(body).jsonArray }.getOrNull() ?: return emptyList()
        val seenUrls = HashSet<String>(arr.size)
        val out = ArrayList<RadioStation>(arr.size)
        for (el in arr) {
            val obj = el as? JsonObject ?: continue
            val resolved = obj["url_resolved"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val rawUrl = obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val streamUrl = resolved.ifBlank { rawUrl }
            if (streamUrl.isBlank()) continue
            if (!streamUrl.startsWith("http://", ignoreCase = true) && !streamUrl.startsWith("https://", ignoreCase = true)) {
                continue
            }
            if (!seenUrls.add(streamUrl)) continue

            val id = obj["stationuuid"]?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }
                ?: obj["changeuuid"]?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }
                ?: streamUrl
            val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null } ?: "Internet radio"
            val homepage = obj["homepage"]?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }
            val favicon = obj["favicon"]?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }
            val country = obj["country"]?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }
                ?: obj["countrycode"]?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }
            val tags = obj["tags"]?.jsonPrimitive?.contentOrNull.orEmpty()
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
            val codec = obj["codec"]?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }
            val bitrate = obj["bitrate"]?.jsonPrimitive?.intOrNull?.coerceAtLeast(0) ?: 0
            val votes = obj["votes"]?.jsonPrimitive?.intOrNull?.coerceAtLeast(0) ?: 0

            out += RadioStation(
                id = id,
                name = name,
                streamUrl = streamUrl,
                homepage = homepage,
                favicon = favicon,
                country = country,
                tags = tags,
                codec = codec,
                bitrateKbps = bitrate,
                votes = votes,
                isCustom = false,
            )
        }
        return out
    }

    companion object {
        val DEFAULT_MIRRORS: List<String> = listOf(
            "https://de1.api.radio-browser.info",
            "https://at1.api.radio-browser.info",
            "https://nl1.api.radio-browser.info",
        )
        private const val MAX_LIMIT = 200
        private const val USER_AGENT = "Valen/1.0 (https://github.com/dodo986/valen)"
    }
}
