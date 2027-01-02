/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.lyrics

import app.valen.core.LyricsRomanizer
import app.valen.core.Romanizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.LinkedHashMap

/**
 * Hybrid lyrics romanizer:
 * - Pure Latin / ASCII lines -> `null` (no romanization needed)
 * - Pure Hangul, Hiragana/Katakana, Cyrillic, or Greek -> instant offline [Romanizer.romanizeOffline]
 * - CJK Kanji/Hanzi, Thai, Arabic, Devanagari, Hebrew -> batched Google Translate `dt=rm`
 *   transliteration with `@@@` sentinels, LRU caching (64 entries), and automatic fallback to
 *   [Romanizer.romanizeOffline] when offline or on network failure.
 */
class HybridLyricsRomanizer(
    private val http: OkHttpClient,
    private val endpointUrl: String = DEFAULT_ENDPOINT_URL,
) : LyricsRomanizer {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, List<String?>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String?>>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    fun clearCache() = synchronized(cacheLock) { cache.clear() }

    override suspend fun romanize(lines: List<String>, cacheKey: String?): List<String?> = withContext(Dispatchers.IO) {
        if (lines.isEmpty()) return@withContext emptyList()
        cacheKey?.let { key ->
            synchronized(cacheLock) { cache[key] }?.takeIf { it.size == lines.size }?.let { return@withContext it }
        }

        val out = arrayOfNulls<String?>(lines.size)
        val networkIndices = ArrayList<Int>()

        for (i in lines.indices) {
            val line = lines[i]
            when {
                line.isBlank() || !Romanizer.needsRomanization(line) -> out[i] = null
                !Romanizer.needsNetworkRomanization(line) -> out[i] = Romanizer.romanizeOffline(line)
                else -> networkIndices += i
            }
        }

        var networkSucceeded = true
        if (networkIndices.isNotEmpty()) {
            var batchIndices = ArrayList<Int>()
            var batchLines = ArrayList<String>()
            var budget = 0

            suspend fun flush() {
                if (batchLines.isEmpty()) return
                val transliterated = romanizeBatch(batchLines) ?: romanizeLineByLine(batchLines)
                if (transliterated != null && transliterated.size == batchLines.size) {
                    for (k in batchIndices.indices) {
                        val candidate = transliterated[k]?.trim()?.ifEmpty { null }
                        out[batchIndices[k]] = candidate ?: Romanizer.romanizeOffline(batchLines[k])
                    }
                } else {
                    networkSucceeded = false
                    for (k in batchIndices.indices) {
                        out[batchIndices[k]] = Romanizer.romanizeOffline(batchLines[k])
                    }
                }
                batchIndices = ArrayList()
                batchLines = ArrayList()
                budget = 0
            }

            for (idx in networkIndices) {
                val line = lines[idx]
                if (budget + line.length > BATCH_CHAR_BUDGET && batchLines.isNotEmpty()) {
                    flush()
                }
                batchIndices += idx
                batchLines += line
                budget += line.length + LINE_MARKER.length
            }
            flush()
        }

        val result = out.toList()
        if (cacheKey != null && networkSucceeded) {
            synchronized(cacheLock) { cache[cacheKey] = result }
        }
        result
    }

    private suspend fun romanizeLineByLine(lines: List<String>): List<String?>? = coroutineScope {
        val gate = Semaphore(4)
        val results = lines.map { line ->
            async {
                if (line.isBlank()) null
                else gate.withPermit { romanizeBatch(listOf(line))?.singleOrNull() }
            }
        }.awaitAll()
        if (results.any { !it.isNullOrBlank() }) results else null
    }

    private suspend fun romanizeBatch(lines: List<String>): List<String?>? {
        val base = endpointUrl.trim().toHttpUrlOrNull() ?: return null
        val payload = lines.joinToString(LINE_MARKER)
        val url = base.newBuilder()
            .addQueryParameter("client", "gtx")
            .addQueryParameter("sl", "auto")
            .addQueryParameter("tl", "en")
            .addQueryParameter("dt", "rm")
            .addQueryParameter("q", payload)
            .build()
        val body = runCatching {
            val res = http.answer(Request.Builder().url(url).header("User-Agent", USER_AGENT).build())
            if (res.code == 200) res.body else null
        }.getOrNull() ?: return null

        return parseResponse(body, lines.size)
    }

    internal fun parseResponse(body: String, expectedCount: Int): List<String>? {
        val joined = runCatching {
            val root = json.parseToJsonElement(body).jsonArray
            val segments = root.getOrNull(0) as? JsonArray ?: return null
            val fromIndex3 = buildString {
                for (segment in segments) {
                    val arr = segment as? JsonArray ?: continue
                    val piece = arr.getOrNull(3) as? JsonPrimitive ?: continue
                    if (piece.isString && piece.content.isNotEmpty()) append(piece.content)
                }
            }
            if (fromIndex3.isNotBlank()) {
                fromIndex3
            } else {
                // Fallback: some endpoints place transliteration on the final segment's [3] or [2].
                val last = segments.lastOrNull() as? JsonArray ?: return null
                val p3 = (last.getOrNull(3) as? JsonPrimitive)?.takeIf { it.isString }?.content
                val p2 = (last.getOrNull(2) as? JsonPrimitive)?.takeIf { it.isString }?.content
                p3?.ifBlank { null } ?: p2?.ifBlank { null } ?: return null
            }
        }.getOrNull() ?: return null

        val parts = joined.split(MARKER_SPLIT).map { it.trim() }
        return if (parts.size == expectedCount) parts else null
    }

    companion object {
        const val DEFAULT_ENDPOINT_URL = "https://translate.googleapis.com/translate_a/single"
        private const val MAX_CACHE_ENTRIES = 64
        private const val LINE_MARKER = "\n@@@\n"
        private const val BATCH_CHAR_BUDGET = 1_500
        private val MARKER_SPLIT = Regex("\\s*@@@\\s*")
    }
}
