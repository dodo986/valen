/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import app.valen.core.SponsorBlockCatalog
import app.valen.core.SponsorCategory
import app.valen.core.SponsorSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.LinkedHashMap
import kotlin.math.roundToLong

/**
 * SponsorBlock client querying `/api/skipSegments` for YouTube / YouTube Music tracks.
 * Caches up to [MAX_CACHE_ENTRIES] video IDs in memory and degrades gracefully on 404 or network errors.
 */
class SponsorBlockClient(
    private val http: OkHttpClient,
    private val baseUrl: String = DEFAULT_BASE_URL,
) : SponsorBlockCatalog {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val cacheLock = Any()

    private data class CachedVideo(
        val categories: Set<SponsorCategory>,
        val segments: List<SponsorSegment>,
    )

    private val cache = object : LinkedHashMap<String, CachedVideo>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedVideo>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    fun clearCache() = synchronized(cacheLock) { cache.clear() }

    override suspend fun segmentsFor(
        videoId: String,
        categories: Set<SponsorCategory>,
    ): List<SponsorSegment> = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (cleanId.isEmpty() || categories.isEmpty()) return@withContext emptyList()

        synchronized(cacheLock) {
            cache[cleanId]?.let { cached ->
                if (categories.all { it in cached.categories }) {
                    return@withContext cached.segments.filter { it.category in categories }
                }
            }
        }

        val base = baseUrl.trim().trimEnd('/').toHttpUrlOrNull() ?: return@withContext emptyList()
        val categoriesJson = json.encodeToString(categories.map { it.apiName }.sorted())
        val url = base.newBuilder()
            .addPathSegments("api/skipSegments")
            .addQueryParameter("videoID", cleanId)
            .addQueryParameter("categories", categoriesJson)
            .build()

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .get()
            .build()

        runCatching {
            http.newCall(request).execute().use { res ->
                when (res.code) {
                    404 -> {
                        synchronized(cacheLock) {
                            cache[cleanId] = CachedVideo(categories.toSet(), emptyList())
                        }
                        emptyList()
                    }
                    in 200..299 -> {
                        val body = res.body?.string().orEmpty()
                        val parsed = parseSegments(body)
                        synchronized(cacheLock) {
                            cache[cleanId] = CachedVideo(categories.toSet(), parsed)
                        }
                        parsed.filter { it.category in categories }
                    }
                    else -> emptyList()
                }
            }
        }.getOrElse { emptyList() }
    }

    internal fun parseSegments(body: String): List<SponsorSegment> {
        if (body.isBlank()) return emptyList()
        val arr = runCatching { json.parseToJsonElement(body).jsonArray }.getOrNull() ?: return emptyList()
        val out = ArrayList<SponsorSegment>(arr.size)
        for (el in arr) {
            val obj = el as? JsonObject ?: continue
            val catRaw = obj["category"]?.jsonPrimitive?.contentOrNull ?: continue
            val category = SponsorCategory.fromApi(catRaw) ?: continue
            val seg = obj["segment"] as? JsonArray ?: continue
            if (seg.size < 2) continue
            val startSec = seg[0].jsonPrimitive.doubleOrNull ?: continue
            val endSec = seg[1].jsonPrimitive.doubleOrNull ?: continue
            val startMs = (startSec * 1000.0).roundToLong().coerceAtLeast(0L)
            val endMs = (endSec * 1000.0).roundToLong()
            if (endMs <= startMs) continue
            val uuid = obj["UUID"]?.jsonPrimitive?.contentOrNull
                ?: obj["uuid"]?.jsonPrimitive?.contentOrNull
                ?: "$catRaw-$startMs-$endMs"
            out += SponsorSegment(
                uuid = uuid,
                category = category,
                startMs = startMs,
                endMs = endMs,
            )
        }
        return out.sortedBy { it.startMs }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://sponsor.ajay.app"
        private const val MAX_CACHE_ENTRIES = 128
        private const val USER_AGENT = "Valen/1.0 (https://github.com/dodo986/valen)"
    }
}
