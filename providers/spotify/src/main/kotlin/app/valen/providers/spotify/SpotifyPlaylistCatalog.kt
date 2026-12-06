/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.spotify

import app.myspoti.api.LibraryFilter
import app.myspoti.api.LibrarySort
import app.myspoti.api.MediaKind
import app.myspoti.api.Playlist as SpotifyPlaylist
import app.myspoti.api.PlaylistSort
import app.myspoti.api.best
import app.myspoti.spotify.SpotifyApi
import app.valen.core.PlaylistCatalog
import app.valen.core.PlaylistLink
import app.valen.core.PlaylistRef
import app.valen.core.ProviderId
import app.valen.core.ReadPlaylist
import app.valen.core.Track
import app.valen.core.parsePlaylistLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Spotify playlists, read on the signed-in Web Player session (the vendored API's GraphQL reads).
 * The account's lists are the library's own; a pasted link is read whether or not it is in the
 * library, and a short `spotify.link` address is followed to the playlist it names.
 */
class SpotifyPlaylistCatalog(
    private val api: SpotifyApi,
    private val http: OkHttpClient,
    /** Waits for the Web Player (waking it first where it loads late); true once it is ready. */
    private val awaitReady: suspend () -> Boolean = {
        if (!api.ready.value) withTimeoutOrNull(8_000) { api.ready.first { it } }
        api.ready.value
    },
) : PlaylistCatalog {

    override val provider: ProviderId = ProviderId.SPOTIFY

    override suspend fun playlists(): List<PlaylistRef> {
        ready()
        val mine = api.playlists.mine()
        val covers = if (mine.any { resolveSpotifyImageUrl(it.images.best(300)?.url) == null }) {
            runCatching { libraryPlaylistCovers() }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }
        return mine.map { it.toRef(covers[it.uri]) }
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
                val page = api.library.items(LibraryFilter.PLAYLISTS, LibrarySort.RECENTS, folderUri, offset, COVER_PAGE_SIZE)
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
        val id = link.playlistId?.takeIf { it.isNotBlank() }
            ?: parsePlaylistLink(link.url)?.playlistId
            ?: resolveShortLink(link.url)
        val uri = "spotify:playlist:$id"
        val playlist = api.playlists.playlist(uri)
        val rows = api.playlists.sortedTracks(uri, PlaylistSort.CUSTOM)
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

    override suspend fun addTrack(link: PlaylistLink, track: Track) {
        require(link.provider == provider && track.provider == provider)
        ready()
        val id = link.playlistId?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("This Spotify playlist has no id")
        api.playlists.addTracks("spotify:playlist:$id", listOf("spotify:track:${track.id}"))
    }

    override suspend fun removeTrack(link: PlaylistLink, track: Track) {
        require(link.provider == provider && track.provider == provider)
        ready()
        val id = link.playlistId?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("This Spotify playlist has no id")
        val uri = "spotify:playlist:$id"
        val targetUri = "spotify:track:${track.id}"
        val uids = api.playlists.sortedTracks(uri, PlaylistSort.CUSTOM)
            .filter { it.uri == targetUri }
            .mapNotNull { it.uid?.takeIf(String::isNotBlank) }
        if (uids.isNotEmpty()) api.playlists.removeTracks(uri, uids)
    }

    override suspend fun renamePlaylist(link: PlaylistLink, name: String) {
        require(link.provider == provider && name.isNotBlank())
        ready()
        val id = link.playlistId?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("This Spotify playlist has no id")
        api.playlists.rename("spotify:playlist:$id", name.trim())
    }

    override suspend fun setCover(link: PlaylistLink, jpeg: ByteArray?) {
        require(link.provider == provider)
        ready()
        val id = link.playlistId?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("This Spotify playlist has no id")
        api.playlists.setCover("spotify:playlist:$id", jpeg)
    }

    override suspend fun createPlaylist(name: String): PlaylistLink {
        require(name.isNotBlank())
        ready()
        val uri = api.playlists.create(name.trim())
        val id = uri.substringAfterLast(':').takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Spotify did not return a playlist id")
        return PlaylistLink(provider, id, "https://open.spotify.com/playlist/$id")
    }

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
