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

/**
 * Personalized recommendations and watch-next radio from the signed-in YouTube Music account.
 * Returns empty immediately when signed out.
 */
internal class YtmusicRecommendations(
    private val accountApi: () -> InnerTube?,
    private val isConnected: () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val cacheLock = Mutex()
    private var cachedForYou: Pair<List<Track>, Long>? = null

    fun clearCache() {
        cachedForYou = null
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

            val mixSongs = if (directSongs.size < limit && homeItems.isNotEmpty()) {
                val playlists = homeItems
                    .filterIsInstance<YtmParse.Item.PlaylistItem>()
                    .mapNotNull { item ->
                        val id = item.playlist.uri.removePrefix("${Ytm.PROVIDER}:playlist:").takeIf { it.isNotBlank() && it != item.playlist.uri }
                            ?: return@mapNotNull null
                        val personalized = PERSONALIZED_PREFIXES.any { id.startsWith(it) }
                        id to personalized
                    }
                    .distinctBy { it.first }
                    .sortedByDescending { it.second }
                    .take(2)
                    .map { it.first }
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

            val combinedSoFar = directSongs + mixSongs
            val historySongs = if (combinedSoFar.size < limit) {
                quietly {
                    YtmParse.rows(session.browse(HISTORY_BROWSE_ID))
                        .filterIsInstance<YtmParse.Item.Song>()
                        .map { it.track }
                        .filter { it.playable }
                        .mapNotNull { it.toValenTrack() }
                }.orEmpty()
            } else {
                emptyList()
            }

            val seedTrack = directSongs.firstOrNull() ?: historySongs.firstOrNull()
            val radioSongs = if (combinedSoFar.size + historySongs.size < limit && seedTrack != null && Ytm.isVideoId(seedTrack.id)) {
                quietly {
                    YtmParse.watchNextTracks(session.next(seedTrack.id, playlistId = "RDAMVM${seedTrack.id}"))
                        .filter { it.playable }
                        .mapNotNull { it.toValenTrack() }
                }.orEmpty()
            } else {
                emptyList()
            }

            val merged = (directSongs + mixSongs + radioSongs + historySongs)
                .distinctBy { recordingKey(it.title, it.artist) }
                .take(limit)
            if (merged.isNotEmpty()) {
                cachedForYou = merged to clock()
            }
            merged
        }
    }

    suspend fun trackRadio(track: Track, limit: Int): List<Track> {
        if (limit <= 0 || !isConnected() || track.provider != ProviderId.YOUTUBE_MUSIC || !Ytm.isVideoId(track.id)) {
            return emptyList()
        }
        val session = accountApi() ?: return emptyList()
        val seedRec = recordingKey(track.title, track.artist)
        var parsed = YtmParse.watchNextTracks(session.next(track.id, playlistId = "RDAMVM${track.id}"))
        if (parsed.isEmpty()) {
            parsed = YtmParse.watchNextTracks(session.next(track.id))
        }
        return parsed
            .filter { it.playable }
            .mapNotNull { it.toValenTrack() }
            .filter { it.id != track.id && recordingKey(it.title, it.artist) != seedRec }
            .distinctBy { recordingKey(it.title, it.artist) }
            .take(limit)
    }

    suspend fun artistRadio(artistId: String, limit: Int): List<Track> {
        if (limit <= 0 || artistId.isBlank() || !isConnected()) return emptyList()
        val session = accountApi() ?: return emptyList()
        val page = YtmParse.artist(artistId, session.browse(artistId))
        val seedSong = page.songs.firstOrNull { it.playable }?.toValenTrack() ?: return emptyList()
        if (!Ytm.isVideoId(seedSong.id)) return emptyList()
        return YtmParse.watchNextTracks(session.next(seedSong.id, playlistId = "RDAMVM${seedSong.id}"))
            .filter { it.playable }
            .mapNotNull { it.toValenTrack() }
            .distinctBy { recordingKey(it.title, it.artist) }
            .take(limit)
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
        const val CACHE_TTL_MS = 10 * 60_000L
        const val HOME_BROWSE_ID = "FEmusic_home"
        const val HISTORY_BROWSE_ID = "FEmusic_history"
        val PERSONALIZED_PREFIXES = listOf("RDCLAK", "RDTMAK", "RDAMPL")
    }
}
