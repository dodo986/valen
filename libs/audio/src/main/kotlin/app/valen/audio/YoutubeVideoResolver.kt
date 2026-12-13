/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import app.valen.core.MusicVideoResolver
import app.valen.core.MusicVideoStream
import app.valen.core.ProviderId
import app.valen.core.Track
import app.valen.core.recordingKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.VideoStream
import java.util.Locale
import kotlin.math.abs

/**
 * Lightweight muted music video resolver using NewPipeExtractor.
 * Scores candidates to reject static Art Tracks, audio-only uploads, lyric videos, reactions,
 * and Shorts, then picks a low-bandwidth progressive MP4 stream (240p..480p, closest to 360p).
 */
class YoutubeVideoResolver(
    private val http: OkHttpClient = YoutubeAudio.defaultHttp(),
    private val language: String = "en",
    private val country: String = "US",
) : MusicVideoResolver {

    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, MusicVideoStream?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MusicVideoStream?>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    override suspend fun resolveVideo(track: Track): MusicVideoStream? = withContext(Dispatchers.IO) {
        val key = "${recordingKey(track.title, track.artist)}|${track.provider.name}:${track.id}"
        synchronized(cacheLock) {
            if (cache.containsKey(key)) return@withContext cache[key]
        }

        var anySearchSucceeded = false
        val resolved = try {
            currentCoroutineContext().ensureActive()
            init()
            val service = ServiceList.YouTube
            if (track.provider == ProviderId.YOUTUBE_MUSIC && track.id.isNotBlank()) {
                val direct = try {
                    StreamInfo.getInfo(service.getStreamExtractor(service.streamLHFactory.fromId(track.id)))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (direct != null && !isArtTrack(direct) && isLikelyOfficialVideoTitle(direct.name)) {
                    pickLightVideo(direct)?.let { return@withContext cacheResult(key, it) }
                }
            }

            val cleanTitle = cleanTitleForSearch(track.title)
            val cleanArtist = primaryArtist(track.artist)
            if (cleanTitle.isBlank()) return@withContext cacheResult(key, null)

            val queries = listOf(
                listOf(cleanArtist, cleanTitle, "official video").filter { it.isNotBlank() }.joinToString(" "),
                listOf(cleanArtist, cleanTitle, "music video").filter { it.isNotBlank() }.joinToString(" "),
            ).distinct()

            var bestScored: List<Pair<StreamInfoItem, Int>> = emptyList()
            for ((idx, query) in queries.withIndex()) {
                currentCoroutineContext().ensureActive()
                val items = try {
                    val search = service.getSearchExtractor(query)
                    search.fetchPage()
                    anySearchSucceeded = true
                    search.initialPage.items
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    continue
                }
                val scored = items
                    .filterIsInstance<StreamInfoItem>()
                    .take(12)
                    .mapNotNull { item ->
                        val score = scoreCandidate(
                            track = track,
                            cleanTitle = cleanTitle,
                            cleanArtist = cleanArtist,
                            candidateTitle = item.name.orEmpty(),
                            uploaderName = item.uploaderName.orEmpty(),
                            durationSec = item.duration,
                            verifiedUploader = item.isUploaderVerified,
                        )
                        if (score >= MIN_ACCEPT_SCORE) item to score else null
                    }
                    .sortedByDescending { it.second }

                if (scored.isNotEmpty()) {
                    bestScored = scored
                    if (idx == 0 && scored.first().second >= 45) break
                }
            }

            var found: MusicVideoStream? = null
            for ((item, _) in bestScored.take(3)) {
                currentCoroutineContext().ensureActive()
                val vidId = item.url?.let { runCatching { service.streamLHFactory.getId(it) }.getOrNull() }
                    ?.takeIf { it.isNotBlank() } ?: continue
                val info = try {
                    StreamInfo.getInfo(service.getStreamExtractor(service.streamLHFactory.fromId(vidId)))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                } ?: continue
                if (isArtTrack(info)) continue
                val stream = pickLightVideo(info)
                if (stream != null) {
                    found = stream
                    break
                }
            }
            found
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

        if (resolved != null || anySearchSucceeded) {
            cacheResult(key, resolved)
        } else {
            null
        }
    }

    private fun cacheResult(key: String, value: MusicVideoStream?): MusicVideoStream? {
        synchronized(cacheLock) {
            cache[key] = value
        }
        return value
    }

    private fun isArtTrack(info: StreamInfo): Boolean {
        val uploader = info.uploaderName.orEmpty()
        if (uploader.endsWith("- Topic", ignoreCase = true) || uploader.contains(" - Topic", ignoreCase = true)) {
            return true
        }
        val desc = info.description?.content.orEmpty()
        if (desc.contains("Provided to YouTube", ignoreCase = true) ||
            desc.contains("Auto-generated by YouTube", ignoreCase = true)
        ) {
            return true
        }
        val titleLower = info.name.orEmpty().lowercase(Locale.ROOT)
        return ART_TITLE_MARKERS.any { it in titleLower }
    }

    private fun pickLightVideo(info: StreamInfo): MusicVideoStream? {
        val progressiveOnly = info.videoOnlyStreams.filter {
            it.isUrl && it.content.isNotBlank() && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP
        }
        val mp4Only = progressiveOnly.filter { it.format == MediaFormat.MPEG_4 }
        val pool = mp4Only.ifEmpty {
            info.videoStreams.filter {
                it.isUrl && it.content.isNotBlank() &&
                    it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP &&
                    it.format == MediaFormat.MPEG_4
            }
        }
        if (pool.isEmpty()) return null
        val preferred = pool.filter { it.height in 240..480 }
            .ifEmpty { pool.filter { it.height in 144..720 } }
            .ifEmpty { pool }
        val chosen: VideoStream = preferred.minWithOrNull(
            compareBy<VideoStream> { abs(it.height - 360) }.thenBy { it.bitrate },
        ) ?: return null
        return MusicVideoStream(
            url = chosen.content,
            width = chosen.width,
            height = chosen.height,
        )
    }

    private fun init() {
        synchronized(INIT_LOCK) {
            if (READY) return
            NewPipe.init(
                object : Downloader() {
                    override fun execute(request: org.schabi.newpipe.extractor.downloader.Request):
                        org.schabi.newpipe.extractor.downloader.Response {
                        val builder = okhttp3.Request.Builder().url(request.url())
                        for ((name, values) in request.headers()) {
                            for (value in values) builder.addHeader(name, value)
                        }
                        val data = request.dataToSend()
                        builder.method(request.httpMethod(), data?.toRequestBody())
                        http.newCall(builder.build()).execute().use { response ->
                            return org.schabi.newpipe.extractor.downloader.Response(
                                response.code,
                                response.message,
                                response.headers.toMultimap(),
                                response.body?.string().orEmpty(),
                                response.request.url.toString(),
                            )
                        }
                    }
                },
                org.schabi.newpipe.extractor.localization.Localization(language, country),
                org.schabi.newpipe.extractor.localization.ContentCountry(country),
            )
            READY = true
        }
    }

    companion object {
        private const val MAX_CACHE_ENTRIES = 64
        internal const val MIN_ACCEPT_SCORE = 40
        private val INIT_LOCK = Any()

        @Volatile private var READY = false

        private val EDITION_SUFFIX = Regex(
            """\s*[\(\[](?:deluxe|explicit|clean|remaster(?:ed)?(?:\s+\d{4})?|bonus\s+track|anniversary|expanded|special\s+edition|feat\.?[^)\]]*|ft\.?[^)\]]*)[\)\]]""",
            RegexOption.IGNORE_CASE,
        )
        private val FEAT_TAIL = Regex("""\s+(?:feat\.?|ft\.?)\s+.*$""", RegexOption.IGNORE_CASE)
        private val NON_ALNUM = Regex("[^\\p{L}\\p{Nd}\\s]")

        private val FORBIDDEN_KEYWORDS = listOf(
            "official audio",
            "(audio)",
            "[audio]",
            "audio only",
            "lyric video",
            "lyrics",
            "karaoke",
            "instrumental",
            "sped up",
            "slowed",
            "reverb",
            "nightcore",
            "8d audio",
            "reaction",
            "tutorial",
            "type beat",
            "cover",
            "remix",
        )

        private val ART_TITLE_MARKERS = listOf(
            "official audio",
            "(audio)",
            "[audio]",
            "audio only",
            "lyric video",
            "lyrics",
        )

        internal fun cleanTitleForSearch(title: String): String =
            title.replace(EDITION_SUFFIX, "")
                .replace(FEAT_TAIL, "")
                .trim()
                .ifBlank { title.trim() }

        internal fun primaryArtist(artist: String): String =
            artist.split(",", "&", "·", "feat.", "ft.")
                .firstOrNull { it.isNotBlank() }
                ?.trim()
                .orEmpty()

        internal fun isLikelyOfficialVideoTitle(title: String): Boolean {
            val lower = title.lowercase(Locale.ROOT)
            return "official music video" in lower ||
                "official video" in lower ||
                "(mv)" in lower ||
                "[mv]" in lower ||
                "m/v" in lower ||
                "music video" in lower ||
                "official visualizer" in lower
        }

        internal fun isArtTrackDescription(uploader: String, description: String, title: String): Boolean {
            if (uploader.endsWith("- Topic", ignoreCase = true) || uploader.contains(" - Topic", ignoreCase = true)) {
                return true
            }
            if (description.contains("Provided to YouTube", ignoreCase = true) ||
                description.contains("Auto-generated by YouTube", ignoreCase = true)
            ) {
                return true
            }
            val lower = title.lowercase(Locale.ROOT)
            return ART_TITLE_MARKERS.any { it in lower }
        }

        internal fun scoreCandidate(
            track: Track,
            cleanTitle: String,
            cleanArtist: String,
            candidateTitle: String,
            uploaderName: String,
            durationSec: Long,
            verifiedUploader: Boolean = false,
        ): Int {
            if (uploaderName.endsWith("- Topic", ignoreCase = true) ||
                uploaderName.contains(" - Topic", ignoreCase = true)
            ) {
                return Int.MIN_VALUE
            }
            if (durationSec in 1L..44L || durationSec > 900L) {
                return Int.MIN_VALUE
            }

            val origLower = track.title.lowercase(Locale.ROOT)
            val candLower = candidateTitle.lowercase(Locale.ROOT)
            for (kw in FORBIDDEN_KEYWORDS) {
                if (kw in candLower && kw !in origLower) {
                    return Int.MIN_VALUE
                }
            }

            val titleTokens = tokenize(cleanTitle)
            val candTokens = tokenize(candidateTitle)
            if (titleTokens.isNotEmpty()) {
                val matchedCount = titleTokens.count { it in candTokens }
                if (matchedCount.toFloat() / titleTokens.size.toFloat() < 0.6f) {
                    return Int.MIN_VALUE
                }
            }

            var score = 0
            if ("official music video" in candLower ||
                "official video" in candLower ||
                "(mv)" in candLower ||
                "[mv]" in candLower ||
                "m/v" in candLower
            ) {
                score += 65
            } else if ("music video" in candLower ||
                "official visualizer" in candLower ||
                "visualizer" in candLower
            ) {
                score += 40
            }

            val normArtist = normalize(cleanArtist)
            val normUploader = normalize(uploaderName)
            val normCandTitle = normalize(candidateTitle)
            if (normArtist.isNotBlank()) {
                if (normArtist in normUploader || normUploader in normArtist) score += 30
                if (normArtist in normCandTitle) score += 25
            }
            if (verifiedUploader || uploaderName.endsWith("VEVO", ignoreCase = true)) {
                score += 15
            }

            if (track.durationMs > 0L && durationSec > 0L) {
                val deltaMs = abs(durationSec * 1000L - track.durationMs)
                score += when {
                    deltaMs <= 25_000L -> 20
                    deltaMs <= 60_000L -> 10
                    deltaMs > 120_000L -> -40
                    else -> 0
                }
            }
            return score
        }

        private fun normalize(text: String): String =
            text.lowercase(Locale.ROOT).replace(NON_ALNUM, " ").replace(Regex("\\s+"), " ").trim()

        private fun tokenize(text: String): Set<String> =
            normalize(text).split(' ').filter { it.length >= 2 }.toSet()
    }
}
