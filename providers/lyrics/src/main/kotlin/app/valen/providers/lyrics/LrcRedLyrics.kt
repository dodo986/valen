/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.lyrics

import app.valen.core.Lyrics
import app.valen.core.LyricsFormats
import app.valen.core.LyricsQuery
import app.valen.core.LyricsSource
import app.valen.core.LyricsUnavailable
import app.valen.core.TrackMatcher
import app.valen.core.artistsIn
import app.valen.core.recordingKey
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * lrc.red: primary lyrics source delivering word/syllable-timed TTML (and LRC fallback) keyed by
 * ISRC. Skips `/s/{ISRC}.json` and goes straight from `/search.json` to `/s/{ISRC}.ttml` for speed.
 */
class LrcRedLyrics(
    private val http: OkHttpClient,
    private val base: HttpUrl = "https://lrc.red/".toHttpUrl(),
    private val clock: () -> Long = { System.currentTimeMillis() },
) : LyricsSource {
    override val name = "lrc.red"
    private val json = Json { ignoreUnknownKeys = true }
    @Volatile private var retryAt = 0L

    override suspend fun find(query: LyricsQuery): Lyrics? {
        if (clock() < retryAt) throw LyricsUnavailable("it is unavailable; try again later")
        if (query.title.isBlank()) return null

        val primaryArtist = artistsIn(query.artist).firstOrNull()?.takeIf { it.isNotBlank() } ?: query.artist
        val primaryQuery = "${query.title} $primaryArtist".trim()
        var candidates = searchAndRank(primaryQuery, query)
        val titleOnly = query.title.trim()
        if (candidates.isEmpty() && query.artist.isNotBlank() && primaryQuery != titleOnly) {
            candidates = searchAndRank(titleOnly, query)
        }
        if (candidates.isEmpty()) return null

        for (hit in candidates.take(MAX_CANDIDATES)) {
            fetchLyrics(hit.isrc, query)?.let { return it }
        }
        return null
    }

    private suspend fun searchAndRank(q: String, query: LyricsQuery): List<Hit> {
        val url = base.newBuilder()
            .addPathSegment("search.json")
            .addQueryParameter("q", q)
            .build()
        val body = get(url, "application/json") ?: return emptyList()
        val response = runCatching { json.decodeFromString<SearchResponse>(body) }.getOrNull()
            ?: throw LyricsUnavailable("its answer could not be read")

        val wantedTitleNorm = TrackMatcher.normalizeTitle(query.title)
        val wantedTextNorm = " ${TrackMatcher.normalizeText(query.title)} "
        val wantedTitleRec = recordingKey(query.title, "")
        val wantedAlbumNorm = query.album?.takeIf { it.isNotBlank() }?.let { TrackMatcher.normalizeText(it) }
        val wantedMs = query.durationMs?.takeIf { it > 0 }

        data class Ranked(val hit: Hit, val exactTitle: Boolean, val albumMatch: Boolean, val durationDiff: Long, val index: Int)

        return response.hits.mapIndexedNotNull { index, hit ->
            if (!ISRC_PATTERN.matches(hit.isrc)) return@mapIndexedNotNull null
            if (query.artist.isNotBlank() && !LyricsFormats.artistsMatch(query.artist, hit.artist)) return@mapIndexedNotNull null

            val hitTextNorm = " ${TrackMatcher.normalizeText(hit.title)} "
            val versionMismatch = VERSION_WORDS.any { word ->
                hitTextNorm.contains(" $word ") != wantedTextNorm.contains(" $word ")
            }
            if (versionMismatch) return@mapIndexedNotNull null

            val exactTitle = wantedTitleRec == recordingKey(hit.title, "")
            if (!exactTitle) {
                val sim = TrackMatcher.similarity(wantedTitleNorm, TrackMatcher.normalizeTitle(hit.title))
                if (sim < MIN_TITLE_SIMILARITY) return@mapIndexedNotNull null
            }

            val hitMs = hit.duration?.takeIf { it.isFinite() && it > 0 }?.let { (it * 1000.0).roundToLong() }
            if (wantedMs != null && hitMs != null && abs(hitMs - wantedMs) > LENGTH_SLACK_MS) {
                return@mapIndexedNotNull null
            }

            val hitAlbumNorm = hit.album?.takeIf { it.isNotBlank() }?.let { TrackMatcher.normalizeText(it) }
            val albumMatch = wantedAlbumNorm != null && hitAlbumNorm != null &&
                TrackMatcher.similarity(wantedAlbumNorm, hitAlbumNorm) >= 0.8
            val durationDiff = if (wantedMs != null && hitMs != null) abs(hitMs - wantedMs) else Long.MAX_VALUE

            Ranked(hit, exactTitle, albumMatch, durationDiff, index)
        }.sortedWith(
            compareByDescending<Ranked> { it.exactTitle }
                .thenBy { it.hit.byModel }
                .thenByDescending { it.albumMatch }
                .thenBy { it.durationDiff }
                .thenBy { it.index },
        ).map { it.hit }
    }

    private suspend fun fetchLyrics(isrc: String, query: LyricsQuery): Lyrics? {
        val pageUrl = "https://lrc.red/s/$isrc"
        val ttmlUrl = base.newBuilder().addPathSegment("s").addPathSegment("$isrc.ttml").build()
        val ttmlBody = get(ttmlUrl, "application/ttml+xml, text/xml;q=0.9, */*;q=0.5")
        if (ttmlBody != null) {
            LyricsFormats.parse(ttmlBody, "ttml", name, query.durationMs)?.let { parsed ->
                return LyricsFormats.withoutHeader(parsed, query.title, query.artist).copy(sourceUrl = pageUrl)
            }
        }
        val lrcUrl = base.newBuilder().addPathSegment("s").addPathSegment("$isrc.lrc").build()
        val lrcBody = get(lrcUrl, "text/plain, */*;q=0.5") ?: return null
        val parsed = LyricsFormats.parse(lrcBody, "lrc", name, query.durationMs) ?: return null
        return LyricsFormats.withoutHeader(parsed, query.title, query.artist).copy(sourceUrl = pageUrl)
    }

    private suspend fun get(url: HttpUrl, accept: String): String? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", LRC_RED_USER_AGENT)
            .header("Accept", accept)
            .build()
        val answer = try {
            http.answer(request)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw LyricsUnavailable("it could not be reached", e)
        }
        return when (answer.code) {
            200 -> answer.body
            404 -> null
            429, 503 -> {
                retryAt = retryTime(answer.header("Retry-After"))
                throw LyricsUnavailable("it answered ${answer.code}; try again later")
            }
            else -> throw LyricsUnavailable("it answered ${answer.code}")
        }
    }

    private fun retryTime(header: String?): Long {
        val seconds = header?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
        if (seconds != null) return runCatching { Math.addExact(clock(), Math.multiplyExact(seconds, 1000L)) }.getOrDefault(Long.MAX_VALUE)
        return header?.let { runCatching { ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull() }
            ?.coerceAtLeast(clock()) ?: (clock() + RETRY_MS)
    }

    @Serializable
    private data class SearchResponse(val hits: List<Hit> = emptyList())

    @Serializable
    private data class Hit(
        val isrc: String = "",
        val title: String = "",
        val artist: String = "",
        val album: String? = null,
        val duration: Double? = null,
        val byModel: Boolean = false,
    )

    private companion object {
        val ISRC_PATTERN = Regex("^[A-Za-z0-9]{12}$")
        val VERSION_WORDS = listOf(
            "remix", "live", "instrumental", "inst", "acoustic", "karaoke", "cover",
            "sped up", "slowed", "nightcore", "reverb", "8d", "extended",
        )
        const val MIN_TITLE_SIMILARITY = 0.72
        const val LENGTH_SLACK_MS = 4_000L
        const val MAX_CANDIDATES = 2
        const val RETRY_MS = 60_000L
    }
}
