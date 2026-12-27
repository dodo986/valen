/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.native

import app.myspoti.api.account.SignedOut
import app.myspoti.ytmusic.InnerTube
import app.myspoti.ytmusic.Ytm
import app.myspoti.ytmusic.YtmParse
import app.valen.core.ProviderId
import app.valen.core.Track
import app.valen.core.recordingKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.random.Random

/**
 * Personalized recommendations and watch-next radio from YouTube Music.
 * [forYou] requires a signed-in account; [trackRadio] and [artistRadio] also work anonymously
 * via [publicApi] when supplied (never waking a browser).
 */
internal class YtmusicRecommendations(
    private val accountApi: () -> InnerTube?,
    private val isConnected: () -> Boolean,
    private val publicApi: InnerTube? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: Random = Random.Default,
) {
    private val cacheLock = Mutex()
    @Volatile
    private var cachedForYou: Pair<List<Track>, Long>? = null

    fun clearCache() {
        cachedForYou = null
    }

    private suspend fun <T> withRadioApi(call: suspend (InnerTube) -> T): T? {
        val active = accountApi()?.takeIf { isConnected() }
        if (active != null) {
            try {
                return call(active)
            } catch (refused: SignedOut) {
                val fallback = publicApi ?: throw refused
                return call(fallback)
            }
        }
        val anon = publicApi ?: return null
        return call(anon)
    }

    suspend fun forYou(limit: Int): List<Track> {
        if (limit <= 0 || !isConnected()) return emptyList()
        val session = accountApi() ?: return emptyList()
        cachedForYou?.let { (tracks, at) ->
            if (clock() - at < CACHE_TTL_MS && tracks.isNotEmpty()) return tracks.take(limit)
        }
        return cacheLock.withLock {
            cachedForYou?.let { (tracks, at) ->
                if (clock() - at < CACHE_TTL_MS && tracks.isNotEmpty()) return@withLock tracks.take(limit)
            }
            if (!isConnected()) return@withLock emptyList()

            val home = quietly { session.browse(HOME_BROWSE_ID) }
            val homeItems = if (home != null) YtmParse.rows(home) + YtmParse.cards(home) else emptyList()
            val directSongs = homeItems
                .filterIsInstance<YtmParse.Item.Song>()
                .map { it.track }
                .filter { it.playable }
                .mapNotNull { it.toValenTrack() }

            val mixSongs = if (homeItems.isNotEmpty()) {
                val allPlaylists = homeItems
                    .filterIsInstance<YtmParse.Item.PlaylistItem>()
                    .mapNotNull { item ->
                        val id = item.playlist.uri.removePrefix("${Ytm.PROVIDER}:playlist:").takeIf { it.isNotBlank() && it != item.playlist.uri }
                            ?: return@mapNotNull null
                        val personalized = PERSONALIZED_PREFIXES.any { id.startsWith(it) }
                        id to personalized
                    }
                    .distinctBy { it.first }
                val prioritized = allPlaylists.filter { it.second }.shuffled(random) +
                    allPlaylists.filterNot { it.second }.shuffled(random)
                val playlists = prioritized.take(3).map { it.first }
                coroutineScope {
                    playlists.map { id ->
                        async {
                            quietly {
                                YtmParse.rows(session.browse("VL$id"))
                                    .filterIsInstance<YtmParse.Item.Song>()
                                    .map { it.track }
                                    .filter { it.playable }
                                    .mapNotNull { it.toValenTrack() }
                            }.orEmpty()
                        }
                    }.awaitAll().flatten()
                }
            } else {
                emptyList()
            }

            // Use history ONLY as a seed source for watch-next radio if home had no direct songs;
            // never dump already-heard history straight back into For You.
            val radioSeedCandidates = if (directSongs.isNotEmpty()) {
                directSongs.filter { Ytm.isVideoId(it.id) }.shuffled(random).take(2)
            } else {
                quietly {
                    YtmParse.rows(session.browse(HISTORY_BROWSE_ID))
                        .filterIsInstance<YtmParse.Item.Song>()
                        .map { it.track }
                        .filter { it.playable }
                        .mapNotNull { it.toValenTrack() }
                }.orEmpty().filter { Ytm.isVideoId(it.id) }.shuffled(random).take(2)
            }
            val seedRecs = radioSeedCandidates.mapTo(HashSet()) { recordingKey(it.title, it.artist) }
            val radioSongs = if (radioSeedCandidates.isNotEmpty()) {
                coroutineScope {
                    radioSeedCandidates.map { seed ->
                        async {
                            quietly {
                                YtmParse.watchNextTracks(session.next(seed.id, playlistId = "RDAMVM${seed.id}"))
                                    .filter { it.playable }
                                    .mapNotNull { it.toValenTrack() }
                                    .filter { it.id != seed.id && recordingKey(it.title, it.artist) !in seedRecs }
                            }.orEmpty()
                        }
                    }.awaitAll().flatten()
                }
            } else {
                emptyList()
            }

            val merged = interleaveUnique(
                listOf(mixSongs, radioSongs, directSongs).filter { it.isNotEmpty() },
                limit,
            )
            if (merged.isNotEmpty()) {
                cachedForYou = merged to clock()
            }
            merged
        }
    }

    suspend fun trackRadio(track: Track, limit: Int): List<Track> {
        if (limit <= 0 || track.provider != ProviderId.YOUTUBE_MUSIC || !Ytm.isVideoId(track.id)) {
            return emptyList()
        }
        val seedRec = recordingKey(track.title, track.artist)
        val parsed = withRadioApi { client ->
            var list = YtmParse.watchNextTracks(client.next(track.id, playlistId = "RDAMVM${track.id}"))
            if (list.isEmpty()) {
                list = YtmParse.watchNextTracks(client.next(track.id))
            }
            list
        } ?: return emptyList()
        // Anonymous watch-next radio degrades into regional trending after ~12 songs; keep it tight.
        val effectiveLimit = if (isConnected()) limit else limit.coerceAtMost(ANON_RADIO_CAP)
        return parsed
            .filter { it.playable }
            .mapNotNull { it.toValenTrack() }
            .filter { it.id != track.id && recordingKey(it.title, it.artist) != seedRec }
            .distinctBy { recordingKey(it.title, it.artist) }
            .take(effectiveLimit)
    }

    suspend fun artistRadio(artistId: String, limit: Int): List<Track> {
        if (limit <= 0 || artistId.isBlank()) return emptyList()
        val effectiveLimit = if (isConnected()) limit else limit.coerceAtMost(ANON_RADIO_CAP)
        val parsed = withRadioApi { client ->
            val page = YtmParse.artist(artistId, client.browse(artistId))
            val playable = page.songs.filter { it.playable }.mapNotNull { it.toValenTrack() }.filter { Ytm.isVideoId(it.id) }
            if (playable.isEmpty()) return@withRadioApi emptyList()
            val seeds = playable.take(6).shuffled(random).take(2)
            val buckets = coroutineScope {
                seeds.map { seed ->
                    async {
                        quietly {
                            YtmParse.watchNextTracks(client.next(seed.id, playlistId = "RDAMVM${seed.id}"))
                                .filter { it.playable }
                                .mapNotNull { it.toValenTrack() }
                                .take(effectiveLimit)
                        }.orEmpty()
                    }
                }.awaitAll()
            }
            interleaveUnique(buckets.filter { it.isNotEmpty() }, effectiveLimit)
        } ?: return emptyList()
        return parsed.take(effectiveLimit)
    }

    private fun interleaveUnique(lists: List<List<Track>>, limit: Int): List<Track> {
        if (lists.isEmpty()) return emptyList()
        val out = ArrayList<Track>(limit)
        val seen = HashSet<String>()
        val longest = lists.maxOf { it.size }
        for (i in 0 until longest) {
            for (list in lists) {
                val track = list.getOrNull(i) ?: continue
                val rec = recordingKey(track.title, track.artist)
                if (rec.isEmpty() || !seen.add(rec)) continue
                out += track
                if (out.size >= limit) return out
            }
        }
        return out
    }

    private suspend fun <T> quietly(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: SignedOut) {
        throw e
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val CACHE_TTL_MS = 5 * 60_000L
        const val ANON_RADIO_CAP = 12
        const val HOME_BROWSE_ID = "FEmusic_home"
        const val HISTORY_BROWSE_ID = "FEmusic_history"
        val PERSONALIZED_PREFIXES = listOf("RDCLAK", "RDTMAK", "RDAMPL")
    }
}
