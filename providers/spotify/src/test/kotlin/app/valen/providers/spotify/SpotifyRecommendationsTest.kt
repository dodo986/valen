/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.spotify

import app.myspoti.api.Album
import app.myspoti.api.Artist
import app.myspoti.api.ArtistRef
import app.myspoti.api.BrowsePage
import app.myspoti.api.Canvas
import app.myspoti.api.Category
import app.myspoti.api.Credits
import app.myspoti.api.FriendActivity
import app.myspoti.api.HistoryEntry
import app.myspoti.api.Home
import app.myspoti.api.HomeFeed
import app.myspoti.api.HomeFilter
import app.myspoti.api.Library
import app.myspoti.api.LibraryFilter
import app.myspoti.api.LibraryItem
import app.myspoti.api.LibrarySort
import app.myspoti.api.Lyrics
import app.myspoti.api.MediaCard
import app.myspoti.api.MediaKind
import app.myspoti.api.Page
import app.myspoti.api.Playlist
import app.myspoti.api.PlaylistAccess
import app.myspoti.api.PlaylistMember
import app.myspoti.api.PlaylistSort
import app.myspoti.api.Playlists
import app.myspoti.api.RowAdder
import app.myspoti.api.SavedTrack
import app.myspoti.api.Shelf
import app.myspoti.api.TimeRange
import app.myspoti.api.TopContent
import app.myspoti.api.Track
import app.myspoti.api.TrackExtras
import app.myspoti.api.UserProfile
import app.myspoti.api.UserRef
import app.myspoti.api.Users
import app.myspoti.api.WhatsNewContent
import app.myspoti.api.WhatsNewItem
import app.valen.core.ProviderId
import app.valen.core.Track as ValenTrack
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SpotifyRecommendationsTest {

    private fun spTrack(id: String, title: String = "Song $id", artist: String = "Artist $id", playable: Boolean = true) = Track(
        uri = "spotify:track:$id",
        name = title,
        durationMs = 200_000L,
        artists = listOf(ArtistRef("spotify:artist:$id", artist)),
        album = null,
        playable = playable,
    )

    @Test
    fun `signed-out SpotifyRecommendations returns empty without waking Web Player`() = runBlocking {
        var woken = false
        val recs = SpotifyRecommendations(
            users = { error("should not touch users") },
            home = { error("should not touch home") },
            playlists = { error("should not touch playlists") },
            extras = { error("should not touch extras") },
            library = { error("should not touch library") },
            isConnected = { false },
            awaitReady = { woken = true; true },
        )
        assertTrue(recs.forYou(20).isEmpty())
        assertTrue(recs.trackRadio(ValenTrack(ProviderId.SPOTIFY, "t1", "T", "A"), 20).isEmpty())
        assertTrue(recs.artistRadio("a1", 20).isEmpty())
        assertEquals(false, woken, "awaitReady must not be called when signed out")
    }

    @Test
    fun `forYou interleaves personalized home playlists and top tracks, and trackRadio excludes seed`() = runBlocking {
        var connected = true
        val recs = SpotifyRecommendations(
            users = {
                object : Users {
                    override suspend fun me() = error("unused")
                    override suspend fun profile(userUri: String) = error("unused")
                    override suspend fun followers(userUri: String) = emptyList<UserRef>()
                    override suspend fun following(userUri: String) = emptyList<UserRef>()
                    override suspend fun top(range: TimeRange, limit: Int) = TopContent(
                        artists = emptyList(),
                        tracks = listOf(spTrack("top1", "Top One", "Top Artist")),
                    )
                    override suspend fun follow(userUris: List<String>) {}
                    override suspend fun unfollow(userUris: List<String>) {}
                    override suspend fun isFollowing(userUris: List<String>) = emptyList<Boolean>()
                    override suspend fun isBlocked(userUri: String) = false
                    override suspend fun blockUser(userUri: String) {}
                    override suspend fun unblockUser(userUri: String) {}
                    override suspend fun friendActivity() = emptyList<FriendActivity>()
                    override suspend fun history() = emptyList<HistoryEntry>()
                    override suspend fun setPrivateSession(on: Boolean) {}
                }
            },
            home = {
                object : Home {
                    override suspend fun feed(filter: HomeFilter, itemsPerShelf: Int) = HomeFeed(
                        greeting = "Hi",
                        filters = emptyList(),
                        shelves = listOf(
                            Shelf(
                                uri = null,
                                title = "Made for you",
                                items = listOf(MediaCard("spotify:playlist:37i9dQZF1E123", MediaKind.PLAYLIST, "Daily Mix 1", null, emptyList())),
                                total = 1,
                            ),
                        ),
                    )
                    override suspend fun categories() = emptyList<Category>()
                    override suspend fun category(uri: String) = BrowsePage(uri, "", emptyList())
                    override suspend fun whatsNew(offset: Int, limit: Int) = Page(emptyList<Album>(), 0, 0, null)
                    override suspend fun whatsNewFeed(offset: Int, limit: Int, content: WhatsNewContent) = Page(emptyList<WhatsNewItem>(), 0, 0, null)
                    override suspend fun markWhatsNewSeen(ids: List<String>) {}
                }
            },
            playlists = {
                object : Playlists {
                    override suspend fun playlist(uri: String) = error("unused")
                    override suspend fun tracks(uri: String, offset: Int, limit: Int): Page<Track> = when (uri) {
                        "spotify:playlist:37i9dQZF1E123" -> Page(listOf(spTrack("mix1", "Mix One", "Mix Artist")), 0, 1, null)
                        "spotify:playlist:radio1" -> Page(
                            listOf(
                                spTrack("seed", "Seed Song", "Seed Artist"),
                                spTrack("rad1", "Radio One", "Radio Artist"),
                            ),
                            0,
                            2,
                            null,
                        )
                        else -> Page(emptyList(), 0, 0, null)
                    }
                    override suspend fun sortedTracks(uri: String, sort: PlaylistSort, descending: Boolean) = emptyList<Track>()
                    override suspend fun mine() = emptyList<Playlist>()
                    override suspend fun editable() = emptyList<Playlist>()
                    override suspend fun create(name: String, folderUri: String?) = ""
                    override suspend fun rename(uri: String, name: String) {}
                    override suspend fun setDescription(uri: String, description: String) {}
                    override suspend fun access(uri: String) = PlaylistAccess.PUBLIC
                    override suspend fun setAccess(uri: String, access: PlaylistAccess) {}
                    override suspend fun published(uri: String) = true
                    override suspend fun setPublished(uri: String, published: Boolean) {}
                    override suspend fun setCover(uri: String, jpeg: ByteArray?) {}
                    override suspend fun delete(uri: String) {}
                    override suspend fun follow(uri: String) {}
                    override suspend fun unfollow(uri: String) {}
                    override suspend fun join(uri: String, invitationToken: String) = PlaylistAccess.PUBLIC
                    override suspend fun collaboratorInvite(uri: String) = ""
                    override suspend fun members(uri: String) = emptyList<PlaylistMember>()
                    override suspend fun leave(uri: String) {}
                    override suspend fun setMemberCollaborator(uri: String, username: String, collaborator: Boolean) {}
                    override suspend fun removeMember(uri: String, username: String) {}
                    override suspend fun stopCollaboration(uri: String) {}
                    override suspend fun addedBy(uri: String) = emptyList<RowAdder>()
                    override suspend fun addTracks(uri: String, trackUris: List<String>) {}
                    override suspend fun removeTracks(uri: String, uids: List<String>) {}
                    override suspend fun moveTracks(uri: String, uids: List<String>, beforeUid: String?) {}
                    override suspend fun recommended(uri: String, limit: Int, skip: List<String>) = emptyList<Track>()
                }
            },
            extras = {
                object : TrackExtras {
                    override suspend fun lyrics(trackUri: String): Lyrics? = null
                    override suspend fun canvas(trackUri: String): Canvas? = null
                    override suspend fun credits(trackUri: String) = Credits(emptyList())
                    override suspend fun radio(seedUri: String): String = "spotify:playlist:radio1"
                    override suspend fun setExcludedFromTaste(trackUri: String, excluded: Boolean) {}
                    override suspend fun isExcludedFromTaste(trackUris: List<String>) = emptyList<Boolean>()
                    override suspend fun setArtistBanned(artistUri: String, banned: Boolean) {}
                    override suspend fun isArtistBanned(artistUris: List<String>) = emptyList<Boolean>()
                }
            },
            library = {
                object : Library {
                    override suspend fun contains(uris: List<String>) = emptyList<Boolean>()
                    override suspend fun add(uris: List<String>) {}
                    override suspend fun remove(uris: List<String>) {}
                    override suspend fun items(filter: LibraryFilter, sort: LibrarySort, folderUri: String?, offset: Int, limit: Int) = Page(emptyList<LibraryItem>(), 0, 0, null)
                    override suspend fun likedTracks(offset: Int, limit: Int) = Page(emptyList<SavedTrack>(), 0, 0, null)
                    override suspend fun pin(uri: String) {}
                    override suspend fun unpin(uri: String) {}
                    override suspend fun createFolder(name: String, parentFolderUri: String?) = ""
                    override suspend fun renameFolder(folderUri: String, name: String) {}
                    override suspend fun deleteFolder(folderUri: String) {}
                    override suspend fun moveToFolder(uri: String, folderUri: String?) {}
                    override val changes = emptyFlow<Unit>()
                }
            },
            isConnected = { connected },
            awaitReady = { true },
        )

        val homeTracks = recs.forYou(10)
        assertTrue(homeTracks.any { it.id == "mix1" }, "should include personalized home mix: $homeTracks")
        assertTrue(homeTracks.any { it.id == "top1" }, "should include top tracks: $homeTracks")

        val radio = recs.trackRadio(ValenTrack(ProviderId.SPOTIFY, "seed", "Seed Song", "Seed Artist"), 10)
        assertEquals(listOf("rad1"), radio.map { it.id }, "trackRadio should return radio tracks excluding seed")

        val artistRadio = recs.artistRadio("artist123", 10)
        assertTrue(artistRadio.any { it.id == "rad1" })
    }
}
