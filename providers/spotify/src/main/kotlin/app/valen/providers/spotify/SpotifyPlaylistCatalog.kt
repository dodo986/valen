/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.spotify

import app.myspoti.api.Library
import app.myspoti.api.LibraryFilter
import app.myspoti.api.LibrarySort
import app.myspoti.api.MediaKind
import app.myspoti.api.Playlist as SpotifyPlaylist
import app.myspoti.api.PlaylistSort
import app.myspoti.api.Playlists
import app.myspoti.api.best
import app.myspoti.spotify.SpotifyApi
import app.valen.core.PlaylistCatalog
import app.valen.core.PlaylistLink
import app.valen.core.PlaylistRef
import app.valen.core.ProviderId
import app.valen.core.ReadPlaylist
import app.valen.core.SPOTIFY_LIKED_SONGS_ID
import app.valen.core.SPOTIFY_LIKED_SONGS_URL
import app.valen.core.Track
import app.valen.core.parsePlaylistLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Spotify playlists, read on the signed-in Web Player session (the vendored API's GraphQL reads).
 * The account's lists are the library's own — including Liked Songs — and a pasted link is read
 * whether or not it is in the library; a short `spotify.link` address is followed to the playlist
 * it names.
 */
class SpotifyPlaylistCatalog(
    private val playlistsApi: Playlists,
    private val library: Library,
    private val http: OkHttpClient,
    /** Waits for the Web Player (waking it first where it loads late); true once it is ready. */
    private val awaitReady: suspend () -> Boolean,
) : PlaylistCatalog {

    constructor(
        api: SpotifyApi,
        http: OkHttpClient,
        awaitReady: suspend () -> Boolean = {
            if (!api.ready.value) withTimeoutOrNull(8_000) { api.ready.first { it } }
            api.ready.value
        },
    ) : this(api.playlists, api.library, http, awaitReady)

    override val provider: ProviderId = ProviderId.SPOTIFY

    override suspend fun playlists(): List<PlaylistRef> {
        ready()
        val mine = playlistsApi.mine()
        val covers = if (mine.any { resolveSpotifyImageUrl(it.images.best(300)?.url) == null }) {
            runCatching { libraryPlaylistCovers() }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }
        val liked = likedSongsRef()
        return listOfNotNull(liked) + mine.map { it.toRef(covers[it.uri]) }
    }

    private suspend fun likedSongsRef(): PlaylistRef? {
        val page = try {
            library.likedTracks(offset = 0, limit = 1)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        val count = maxOf(page.total, page.items.size)
        if (count <= 0) return null
        return PlaylistRef(
            name = LIKED_SONGS_NAME,
            trackCount = count,
            artworkUrl = LIKED_SONGS_ARTWORK,
            owner = null,
            link = LIKED_SONGS_LINK,
        )
    }

    /**
     * `RootlistAPI.getContents` leaves `images` empty on most user-created playlists; `libraryV3`
     * returns the real CDN cover (custom upload or generated 4-track mosaic) for every playlist.
     */
    private suspend fun libraryPlaylistCovers(): Map<String, String> {
        val covers = HashMap<String, String>()
        val folders = ArrayDeque<String?>()
        folders.add(null)
        var pages = 0
        while (folders.isNotEmpty() && pages < MAX_COVER_PAGES) {
            val folderUri = folders.removeFirst()
            var offset = 0
            while (pages < MAX_COVER_PAGES) {
                pages++
                val page = library.items(LibraryFilter.PLAYLISTS, LibrarySort.RECENTS, folderUri, offset, COVER_PAGE_SIZE)
                for (item in page.items) {
                    if (item.kind == MediaKind.FOLDER) {
                        folders.add(item.uri)
                    } else {
                        val url = resolveSpotifyImageUrl(item.images.best(300)?.url)
                        if (url != null) covers[item.uri] = url
                    }
                }
                val next = page.nextOffset ?: break
                if (next <= offset) break
                offset = next
            }
        }
        return covers
    }

    override suspend fun read(link: PlaylistLink): ReadPlaylist {
        ready()
        if (isLikedSongs(link)) return readLikedSongs()
        val id = link.playlistId?.takeIf { it.isNotBlank() }
            ?: parsePlaylistLink(link.url)?.playlistId
            ?: resolveShortLink(link.url)
        if (id == SPOTIFY_LIKED_SONGS_ID) return readLikedSongs()
        val uri = "spotify:playlist:$id"
        val playlist = playlistsApi.playlist(uri)
        val rows = playlistsApi.sortedTracks(uri, PlaylistSort.CUSTOM)
        val tracks = ArrayList<Track>(rows.size)
        var skipped = 0
        for (row in rows) {
            val track = row.toValenTrack()
            if (track != null) tracks += track else skipped++
        }
        return ReadPlaylist(
            name = playlist.name,
            tracks = tracks,
            artworkUrl = resolveSpotifyImageUrl(playlist.images.best(300)?.url),
            note = when (skipped) {
                0 -> null
                1 -> "1 podcast episode in this playlist was skipped"
                else -> "$skipped podcast episodes in this playlist were skipped"
            },
            link = PlaylistLink(provider, id, "https://open.spotify.com/playlist/$id"),
        )
    }

    private suspend fun readLikedSongs(): ReadPlaylist {
        val tracks = ArrayList<Track>()
        var offset = 0
        var pages = 0
        while (pages < MAX_LIKED_PAGES) {
            pages++
            val page = library.likedTracks(offset = offset, limit = LIKED_PAGE_SIZE)
            for (saved in page.items) {
                val track = saved.track.toValenTrack()
                if (track != null) tracks += track
            }
            val next = page.nextOffset ?: break
            if (next <= offset) break
            offset = next
        }
        return ReadPlaylist(
            name = LIKED_SONGS_NAME,
            tracks = tracks,
            artworkUrl = LIKED_SONGS_ARTWORK,
            link = LIKED_SONGS_LINK,
        )
    }

    override suspend fun addTrack(link: PlaylistLink, track: Track) {
        require(link.provider == provider && track.provider == provider)
        ready()
        if (isLikedSongs(link)) {
            library.add(listOf("spotify:track:${track.id}"))
            return
        }
        val id = link.playlistId?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("This Spotify playlist has no id")
        playlistsApi.addTracks("spotify:playlist:$id", listOf("spotify:track:${track.id}"))
    }

    override suspend fun removeTrack(link: PlaylistLink, track: Track) {
        require(link.provider == provider && track.provider == provider)
        ready()
        if (isLikedSongs(link)) {
            library.remove(listOf("spotify:track:${track.id}"))
            return
        }
        val id = link.playlistId?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("This Spotify playlist has no id")
        val uri = "spotify:playlist:$id"
        val targetUri = "spotify:track:${track.id}"
        val uids = playlistsApi.sortedTracks(uri, PlaylistSort.CUSTOM)
            .filter { it.uri == targetUri }
            .mapNotNull { it.uid?.takeIf(String::isNotBlank) }
        if (uids.isNotEmpty()) playlistsApi.removeTracks(uri, uids)
    }

    override suspend fun renamePlaylist(link: PlaylistLink, name: String) {
        require(link.provider == provider && name.isNotBlank())
        ready()
        if (isLikedSongs(link)) {
            throw UnsupportedOperationException("Liked Songs on Spotify cannot be renamed")
        }
        val id = link.playlistId?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("This Spotify playlist has no id")
        playlistsApi.rename("spotify:playlist:$id", name.trim())
    }

    override suspend fun setCover(link: PlaylistLink, jpeg: ByteArray?) {
        require(link.provider == provider)
        ready()
        if (isLikedSongs(link)) {
            throw UnsupportedOperationException("Liked Songs on Spotify has a fixed cover")
        }
        val id = link.playlistId?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("This Spotify playlist has no id")
        playlistsApi.setCover("spotify:playlist:$id", jpeg)
    }

    override suspend fun createPlaylist(name: String): PlaylistLink {
        require(name.isNotBlank())
        ready()
        val uri = playlistsApi.create(name.trim())
        val id = uri.substringAfterLast(':').takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Spotify did not return a playlist id")
        return PlaylistLink(provider, id, "https://open.spotify.com/playlist/$id")
    }

    private fun isLikedSongs(link: PlaylistLink): Boolean =
        link.playlistId == SPOTIFY_LIKED_SONGS_ID ||
            parsePlaylistLink(link.url)?.playlistId == SPOTIFY_LIKED_SONGS_ID

    /** The same wait a search does: a search at startup often beats the Web Player's own start. */
    private suspend fun ready() {
        if (!awaitReady()) throw IllegalStateException("Spotify is still starting; try again in a moment")
    }

    /**
     * `spotify.link/…` answers with a redirect to the playlist's own page. The request is a plain
     * GET whose body is never read: only the address it lands on matters.
     */
    private suspend fun resolveShortLink(url: String): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("User-Agent", BROWSER_USER_AGENT).build()
        val final = http.newCall(request).execute().use { it.request.url.toString() }
        parsePlaylistLink(final)?.playlistId
            ?: throw IllegalStateException("That link does not lead to a Spotify playlist")
    }

    private fun SpotifyPlaylist.toRef(fallbackArtworkUrl: String? = null): PlaylistRef {
        val id = uri.substringAfterLast(':')
        return PlaylistRef(
            name = name,
            trackCount = trackCount,
            artworkUrl = resolveSpotifyImageUrl(images.best(300)?.url) ?: fallbackArtworkUrl,
            owner = owner,
            link = PlaylistLink(provider, id, "https://open.spotify.com/playlist/$id"),
        )
    }

    private companion object {
        /** A plain desktop browser, so the short-link service answers with its redirect. */
        const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36"
        const val COVER_PAGE_SIZE = 100
        const val MAX_COVER_PAGES = 10
        const val LIKED_SONGS_NAME = "Liked Songs"
        const val LIKED_SONGS_ARTWORK = "https://misc.scdn.co/liked-songs/liked-songs-300.png"
        val LIKED_SONGS_LINK = PlaylistLink(ProviderId.SPOTIFY, SPOTIFY_LIKED_SONGS_ID, SPOTIFY_LIKED_SONGS_URL)
        const val LIKED_PAGE_SIZE = 50
        const val MAX_LIKED_PAGES = 200
    }
}

/**
 * Turns Spotify's internal `spotify:image:` and `spotify:mosaic:` URIs into HTTPS CDN URLs that
 * Coil can fetch directly; passes normal `http(s)://` URLs through unchanged.
 */
internal fun resolveSpotifyImageUrl(raw: String?): String? {
    val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return when {
        value.startsWith("https://") || value.startsWith("http://") -> value
        value.startsWith("spotify:image:") -> {
            val id = value.removePrefix("spotify:image:").trim()
            id.takeIf { it.isNotEmpty() }?.let { "https://i.scdn.co/image/$it" }
        }
        value.startsWith("spotify:mosaic:") -> {
            val parts = value.removePrefix("spotify:mosaic:").split(':').filter { it.isNotBlank() }
            if (parts.isEmpty()) null else "https://mosaic.scdn.co/300/${parts.joinToString("")}"
        }
        else -> null
    }
}
