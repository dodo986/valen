/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.spotify

import app.myspoti.api.Home
import app.myspoti.api.HomeFilter
import app.myspoti.api.Library
import app.myspoti.api.MediaKind
import app.myspoti.api.Playlists
import app.myspoti.api.TimeRange
import app.myspoti.api.TrackExtras
import app.myspoti.api.Users
import app.myspoti.spotify.SpotifyApi
import app.valen.core.ProviderId
import app.valen.core.Track
import app.valen.core.recordingKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Personalized recommendations and track/artist radio from the signed-in Spotify account.
 * Never wakes or loads the Web Player when signed out.
 */
internal class SpotifyRecommendations internal constructor(
    private val users: () -> Users,
    private val home: () -> Home,
    private val playlists: () -> Playlists,
    private val extras: () -> TrackExtras,
    private val library: () -> Library,
    private val isConnected: () -> Boolean,
    private val awaitReady: suspend () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    constructor(
        api: () -> SpotifyApi,
        isConnected: () -> Boolean,
        awaitReady: suspend () -> Boolean,
        clock: () -> Long = System::currentTimeMillis,
    ) : this(
        users = { api().users },
        home = { api().home },
        playlists = { api().playlists },
        extras = { api().extras },
        library = { api().library },
        isConnected = isConnected,
        awaitReady = awaitReady,
        clock = clock,
    )

    private val cacheLock = Mutex()
    private var cachedForYou: Pair<List<Track>, Long>? = null

    fun clearCache() {
        cachedForYou = null
    }

    suspend fun forYou(limit: Int): List<Track> {
        if (limit <= 0 || !isConnected() || !awaitReady()) return emptyList()
        cachedForYou?.let { (tracks, at) ->
            if (clock() - at < CACHE_TTL_MS && tracks.isNotEmpty()) return tracks.take(limit)
        }
        return cacheLock.withLock {
            cachedForYou?.let { (tracks, at) ->
                if (clock() - at < CACHE_TTL_MS && tracks.isNotEmpty()) return@withLock tracks.take(limit)
            }
            if (!isConnected()) return@withLock emptyList()

            val (topTracks, homePlaylists) = coroutineScope {
                val topDeferred = async {
                    quietly {
                        users().top(TimeRange.SHORT_TERM, limit = 20).tracks
                            .filter { it.playable }
                            .mapNotNull { it.toValenTrack() }
                    }.orEmpty()
                }
                val homeDeferred = async {
                    quietly {
                        val feed = home().feed(HomeFilter.MUSIC, itemsPerShelf = 10)
                        val rankedUris = feed.shelves.flatMap { shelf ->
                            val title = shelf.title?.lowercase().orEmpty()
                            val shelfBoost = PERSONALIZED_SHELF_KEYWORDS.any { it in title }
                            shelf.items.asSequence()
                                .filter { it.kind == MediaKind.PLAYLIST && it.uri.startsWith("spotify:playlist:") }
                                .map { card ->
                                    val madeForYou = card.uri.startsWith("spotify:playlist:37i9dQZF1E")
                                    val score = (if (madeForYou) 2 else 0) + (if (shelfBoost) 1 else 0)
                                    card.uri to score
                                }
                        }
                            .distinctBy { it.first }
                            .sortedByDescending { it.second }
                            .take(3)
                            .map { it.first }
                        rankedUris.map { uri ->
                            async {
                                quietly {
                                    playlists().tracks(uri, 0, 20).items
                                        .filter { it.playable }
                                        .mapNotNull { it.toValenTrack() }
                                }.orEmpty()
                            }
                        }.awaitAll()
                    }.orEmpty()
                }
                topDeferred.await() to homeDeferred.await()
            }

            val radioTracks = if (homePlaylists.sumOf { it.size } + topTracks.size < limit && topTracks.isNotEmpty()) {
                val seedUri = topTracks.first().uri ?: "spotify:track:${topTracks.first().id}"
                readRadio(seedUri, 25)
            } else {
                emptyList()
            }

            val fallbackTracks = if (homePlaylists.all { it.isEmpty() } && topTracks.isEmpty() && radioTracks.isEmpty()) {
                val liked = quietly {
                    library().likedTracks(0, 25).items
                        .map { it.track }
                        .filter { it.playable }
                        .mapNotNull { it.toValenTrack() }
                }.orEmpty()
                val likedRadio = if (liked.isNotEmpty()) {
                    val seedUri = liked.first().uri ?: "spotify:track:${liked.first().id}"
                    readRadio(seedUri, 25)
                } else {
                    emptyList()
                }
                listOf(likedRadio, liked)
            } else {
                emptyList()
            }

            val buckets = buildList {
                addAll(homePlaylists.filter { it.isNotEmpty() })
                if (radioTracks.isNotEmpty()) add(radioTracks)
                if (topTracks.isNotEmpty()) add(topTracks)
                addAll(fallbackTracks.filter { it.isNotEmpty() })
            }
            val merged = interleaveUnique(buckets, limit)
            if (merged.isNotEmpty()) {
                cachedForYou = merged to clock()
            }
            merged
        }
    }

    suspend fun trackRadio(track: Track, limit: Int): List<Track> {
        if (limit <= 0 || !isConnected() || track.provider != ProviderId.SPOTIFY || !awaitReady()) return emptyList()
        val seedUri = track.uri?.takeIf { it.startsWith("spotify:track:") } ?: "spotify:track:${track.id}"
        val seedRec = recordingKey(track.title, track.artist)
        return readRadio(seedUri, (limit + 5).coerceAtMost(50))
            .filter { it.id != track.id && recordingKey(it.title, it.artist) != seedRec }
            .distinctBy { recordingKey(it.title, it.artist) }
            .take(limit)
    }

    suspend fun artistRadio(artistId: String, limit: Int): List<Track> {
        if (limit <= 0 || artistId.isBlank() || !isConnected() || !awaitReady()) return emptyList()
        val seedUri = if (artistId.startsWith("spotify:artist:")) artistId else "spotify:artist:$artistId"
        return readRadio(seedUri, limit.coerceAtMost(50))
            .distinctBy { recordingKey(it.title, it.artist) }
            .take(limit)
    }

    private suspend fun readRadio(seedUri: String, limit: Int): List<Track> = quietly {
        val radioUri = extras().radio(seedUri) ?: return@quietly emptyList()
        playlists().tracks(radioUri, 0, limit).items
            .filter { it.playable }
            .mapNotNull { it.toValenTrack() }
    }.orEmpty()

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
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val CACHE_TTL_MS = 10 * 60_000L
        val PERSONALIZED_SHELF_KEYWORDS = listOf(
            "made for", "mix", "discover", "recommend", "radio", "jump back", "for you",
        )
    }
}
