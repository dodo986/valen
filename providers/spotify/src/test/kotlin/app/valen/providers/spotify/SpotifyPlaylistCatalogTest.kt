/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.spotify

import app.myspoti.api.AlbumRef
import app.myspoti.api.ArtistRef
import app.myspoti.api.Image
import app.myspoti.api.Library
import app.myspoti.api.LibraryFilter
import app.myspoti.api.LibraryItem
import app.myspoti.api.LibrarySort
import app.myspoti.api.Page
import app.myspoti.api.Playlist as SpotifyPlaylist
import app.myspoti.api.PlaylistAccess
import app.myspoti.api.PlaylistMember
import app.myspoti.api.PlaylistSort
import app.myspoti.api.Playlists
import app.myspoti.api.RowAdder
import app.myspoti.api.SavedTrack
import app.myspoti.api.Track as SpotifyTrack
import app.valen.core.PlaylistLink
import app.valen.core.ProviderId
import app.valen.core.SPOTIFY_LIKED_SONGS_ID
import app.valen.core.SPOTIFY_LIKED_SONGS_URL
import app.valen.core.Track
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class SpotifyPlaylistCatalogTest {

    @Test
    fun `playlists puts Liked Songs first when the account has liked tracks`() = runBlocking {
        val playlistsApi = FakePlaylists(
            mine = listOf(
                SpotifyPlaylist(
                    uri = "spotify:playlist:pl1",
                    name = "Road Trip",
                    description = null,
                    images = listOf(Image("https://i.scdn.co/image/pl1", 300, 300)),
                    trackCount = 12,
                    owner = "dodo",
                ),
            ),
        )
        val library = FakeLibrary(
            liked = listOf(
                SavedTrack(spotifyTrack("t1", "One More Time", "Daft Punk"), addedAt = null),
                SavedTrack(spotifyTrack("t2", "Digital Love", "Daft Punk"), addedAt = null),
            ),
        )
        val catalog = SpotifyPlaylistCatalog(playlistsApi, library, OkHttpClient()) { true }

        val refs = catalog.playlists()
        assertEquals(2, refs.size)
        assertEquals("Liked Songs", refs[0].name)
        assertEquals(2, refs[0].trackCount)
        assertEquals(SPOTIFY_LIKED_SONGS_ID, refs[0].link.playlistId)
        assertEquals(SPOTIFY_LIKED_SONGS_URL, refs[0].link.url)
        assertEquals("Road Trip", refs[1].name)
    }

    @Test
    fun `playlists omits Liked Songs when empty or when likedTracks fails`() = runBlocking {
        val playlistsApi = FakePlaylists(
            mine = listOf(
                SpotifyPlaylist(
                    uri = "spotify:playlist:pl1",
                    name = "Chill",
                    description = null,
                    owner = null,
                    images = listOf(Image("https://i.scdn.co/image/pl1", 300, 300)),
                    trackCount = 5,
                ),
            ),
        )

        val emptyCatalog = SpotifyPlaylistCatalog(playlistsApi, FakeLibrary(emptyList()), OkHttpClient()) { true }
        assertEquals(listOf("Chill"), emptyCatalog.playlists().map { it.name })

        val failingCatalog = SpotifyPlaylistCatalog(playlistsApi, FakeLibrary(emptyList(), failLiked = true), OkHttpClient()) { true }
        assertEquals(listOf("Chill"), failingCatalog.playlists().map { it.name })
    }

    @Test
    fun `read paginates through all Liked Songs`() = runBlocking {
        val saved = (1..75).map { idx ->
            SavedTrack(spotifyTrack("t$idx", "Track $idx", "Artist $idx"), addedAt = null)
        }
        val library = FakeLibrary(liked = saved)
        val catalog = SpotifyPlaylistCatalog(FakePlaylists(), library, OkHttpClient()) { true }

        val read = catalog.read(PlaylistLink(ProviderId.SPOTIFY, SPOTIFY_LIKED_SONGS_ID, SPOTIFY_LIKED_SONGS_URL))
        assertEquals("Liked Songs", read.name)
        assertEquals(75, read.tracks.size)
        assertEquals("t1", read.tracks.first().id)
        assertEquals("t75", read.tracks.last().id)
        assertEquals(SPOTIFY_LIKED_SONGS_ID, read.link?.playlistId)
    }

    @Test
    fun `addTrack and removeTrack on Liked Songs mutate the Spotify library`() = runBlocking {
        val library = FakeLibrary(emptyList())
        val catalog = SpotifyPlaylistCatalog(FakePlaylists(), library, OkHttpClient()) { true }
        val link = PlaylistLink(ProviderId.SPOTIFY, SPOTIFY_LIKED_SONGS_ID, SPOTIFY_LIKED_SONGS_URL)
        val track = Track(ProviderId.SPOTIFY, "abc123", "Get Lucky", "Daft Punk")

        catalog.addTrack(link, track)
        assertEquals(listOf("spotify:track:abc123"), library.added)

        catalog.removeTrack(link, track)
        assertEquals(listOf("spotify:track:abc123"), library.removed)
    }

    @Test
    fun `renamePlaylist and setCover on Liked Songs are refused`() {
        val catalog = SpotifyPlaylistCatalog(FakePlaylists(), FakeLibrary(emptyList()), OkHttpClient()) { true }
        val link = PlaylistLink(ProviderId.SPOTIFY, SPOTIFY_LIKED_SONGS_ID, SPOTIFY_LIKED_SONGS_URL)

        assertThrows(UnsupportedOperationException::class.java) {
            runBlocking { catalog.renamePlaylist(link, "My Likes") }
        }
        assertThrows(UnsupportedOperationException::class.java) {
            runBlocking { catalog.setCover(link, byteArrayOf(1, 2, 3)) }
        }
    }

    private fun spotifyTrack(id: String, name: String, artist: String) = SpotifyTrack(
        uri = "spotify:track:$id",
        name = name,
        artists = listOf(ArtistRef("spotify:artist:$id", artist)),
        album = AlbumRef("spotify:album:$id", "Album $id", listOf(Image("https://i.scdn.co/image/$id", 300, 300))),
        durationMs = 180_000L,
    )

    private class FakeLibrary(
        private val liked: List<SavedTrack>,
        private val failLiked: Boolean = false,
    ) : Library {
        val added = mutableListOf<String>()
        val removed = mutableListOf<String>()

        override val changes = emptyFlow<Unit>()
        override suspend fun contains(uris: List<String>): List<Boolean> = uris.map { false }
        override suspend fun add(uris: List<String>) { added += uris }
        override suspend fun remove(uris: List<String>) { removed += uris }
        override suspend fun items(filter: LibraryFilter, sort: LibrarySort, folderUri: String?, offset: Int, limit: Int): Page<LibraryItem> =
            Page(emptyList(), offset, 0, null)

        override suspend fun likedTracks(offset: Int, limit: Int): Page<SavedTrack> {
            if (failLiked) error("fetchLibraryTracks failed")
            val slice = liked.drop(offset).take(limit)
            val next = (offset + slice.size).takeIf { slice.isNotEmpty() && it < liked.size }
            return Page(slice, offset, liked.size, next)
        }

        override suspend fun pin(uri: String) {}
        override suspend fun unpin(uri: String) {}
        override suspend fun createFolder(name: String, parentFolderUri: String?): String = ""
        override suspend fun renameFolder(folderUri: String, name: String) {}
        override suspend fun deleteFolder(folderUri: String) {}
        override suspend fun moveToFolder(uri: String, folderUri: String?) {}
    }

    private class FakePlaylists(
        private val mine: List<SpotifyPlaylist> = emptyList(),
    ) : Playlists {
        override suspend fun playlist(uri: String): SpotifyPlaylist = error("unused")
        override suspend fun tracks(uri: String, offset: Int, limit: Int): Page<SpotifyTrack> = Page(emptyList(), offset, 0, null)
        override suspend fun sortedTracks(uri: String, sort: PlaylistSort, descending: Boolean): List<SpotifyTrack> = emptyList()
        override suspend fun mine(): List<SpotifyPlaylist> = mine
        override suspend fun editable(): List<SpotifyPlaylist> = mine
        override suspend fun create(name: String, folderUri: String?): String = "spotify:playlist:created"
        override suspend fun rename(uri: String, name: String) {}
        override suspend fun setDescription(uri: String, description: String) {}
        override suspend fun access(uri: String): PlaylistAccess = PlaylistAccess.PRIVATE
        override suspend fun setAccess(uri: String, access: PlaylistAccess) {}
        override suspend fun published(uri: String): Boolean = false
        override suspend fun setPublished(uri: String, published: Boolean) {}
        override suspend fun setCover(uri: String, jpeg: ByteArray?) {}
        override suspend fun delete(uri: String) {}
        override suspend fun follow(uri: String) {}
        override suspend fun unfollow(uri: String) {}
        override suspend fun join(uri: String, invitationToken: String): PlaylistAccess = PlaylistAccess.COLLABORATIVE
        override suspend fun collaboratorInvite(uri: String): String = ""
        override suspend fun members(uri: String): List<PlaylistMember> = emptyList()
        override suspend fun leave(uri: String) {}
        override suspend fun setMemberCollaborator(uri: String, username: String, collaborator: Boolean) {}
        override suspend fun removeMember(uri: String, username: String) {}
        override suspend fun stopCollaboration(uri: String) {}
        override suspend fun addedBy(uri: String): List<RowAdder> = emptyList()
        override suspend fun addTracks(uri: String, trackUris: List<String>) {}
        override suspend fun removeTracks(uri: String, uids: List<String>) {}
        override suspend fun moveTracks(uri: String, uids: List<String>, beforeUid: String?) {}
        override suspend fun recommended(uri: String, limit: Int, skip: List<String>): List<SpotifyTrack> = emptyList()
    }
}
