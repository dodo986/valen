/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.lyrics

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
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.LinkedHashMap

/**
 * Keyless lyrics translator using the Google Translate web widget endpoint (`client=gtx`).
 * Uses `\n@@@\n` batch sentinels so lines stay aligned 1-to-1, with line-by-line fallback if a
 * batch mangles the sentinel.
 */
class GoogleLyricsTranslator(private val http: OkHttpClient) : app.valen.core.LyricsTranslator {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, List<String>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String>>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    /** Drops cached translations (used on low-memory trim). */
    fun clearCache() = synchronized(cacheLock) { cache.clear() }

    override suspend fun translate(
        lines: List<String>,
        targetLanguage: String,
        sourceLanguage: String,
        cacheKey: String?,
    ): List<String>? = withContext(Dispatchers.IO) {
        if (lines.isEmpty() || targetLanguage.isBlank()) return@withContext null
        val fullKey = cacheKey?.let { "$it|$targetLanguage" }
        fullKey?.let { synchronized(cacheLock) { cache[it] } }?.takeIf { it.size == lines.size }?.let { return@withContext it }

        val out = ArrayList<String>(lines.size)
        var batch = ArrayList<String>()
        var budget = 0

        suspend fun flush(): Boolean {
            if (batch.isEmpty()) return true
            val translated = translateBatch(batch, targetLanguage, sourceLanguage)
                ?: translateLineByLine(batch, targetLanguage, sourceLanguage)
                ?: return false
            out += translated
            batch = ArrayList()
            budget = 0
            return true
        }

        for (line in lines) {
            if (budget + line.length > BATCH_CHAR_BUDGET && batch.isNotEmpty()) {
                if (!flush()) return@withContext null
            }
            batch.add(line)
            budget += line.length + LINE_MARKER.length
        }
        if (!flush()) return@withContext null

        if (out.size == lines.size) {
            fullKey?.let { synchronized(cacheLock) { cache[it] = out } }
            out
        } else null
    }

    private suspend fun translateLineByLine(
        lines: List<String>,
        targetLanguage: String,
        sourceLanguage: String,
    ): List<String>? = coroutineScope {
        val gate = Semaphore(4)
        val results = lines.map { line ->
            async {
                if (line.isBlank()) line
                else gate.withPermit { translateBatch(listOf(line), targetLanguage, sourceLanguage)?.single() }
            }
        }.awaitAll()
        if (results.any { it != null }) {
            results.mapIndexed { index, translated -> translated ?: lines[index] }
        } else null
    }

    private suspend fun translateBatch(
        lines: List<String>,
        targetLanguage: String,
        sourceLanguage: String,
    ): List<String>? {
        val payload = lines.joinToString(LINE_MARKER)
        val url = "https://translate.googleapis.com/translate_a/single".toHttpUrl().newBuilder()
            .addQueryParameter("client", "gtx")
            .addQueryParameter("sl", sourceLanguage)
            .addQueryParameter("tl", targetLanguage)
            .addQueryParameter("dt", "t")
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
            buildString {
                for (segment in segments) {
                    val piece = (segment as? JsonArray)?.getOrNull(0) as? JsonPrimitive ?: continue
                    append(piece.content)
                }
            }
        }.getOrNull() ?: return null
        val parts = joined.split(MARKER_SPLIT).map { it.trim() }
        return if (parts.size == expectedCount) parts else null
    }

    private companion object {
        const val MAX_CACHE_ENTRIES = 64
        const val LINE_MARKER = "\n@@@\n"
        const val BATCH_CHAR_BUDGET = 1_500
        val MARKER_SPLIT = Regex("\\s*@@@\\s*")
    }
}
