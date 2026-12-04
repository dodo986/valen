/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.spotify

import app.myspoti.api.Account
import app.myspoti.api.FriendActivity
import app.myspoti.api.HistoryEntry
import app.myspoti.api.Image
import app.myspoti.api.Library
import app.myspoti.api.LibraryFilter
import app.myspoti.api.LibraryItem
import app.myspoti.api.LibrarySort
import app.myspoti.api.MediaKind
import app.myspoti.api.Page
import app.myspoti.api.Playlist
import app.myspoti.api.SavedTrack
import app.myspoti.api.TimeRange
import app.myspoti.api.TopContent
import app.myspoti.api.UserProfile
import app.myspoti.api.UserRef
import app.myspoti.api.Users
import app.valen.core.PlaylistLink
import app.valen.core.ProviderId
import app.valen.core.SocialAccountKind
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Unit checks for [SpotifySocial] and [spotifyImageUrl]. All identities and items are invented. */
class SpotifySocialTest {

    @Test
    fun `spotifyImageUrl converts image and mosaic uris cleanly`() {
        assertEquals("https://i.scdn.co/image/abc123", spotifyImageUrl("spotify:image:abc123"))
        assertEquals(
            "https://mosaic.scdn.co/640/a1b2c3d4",
            spotifyImageUrl("spotify:mosaic:a1:b2:c3:d4"),
        )
        assertEquals("https://example.com/pic.jpg", spotifyImageUrl("https://example.com/pic.jpg"))
        assertNull(spotifyImageUrl(null))
        assertNull(spotifyImageUrl("   "))
    }

    @Test
    fun `followedArtists uses Revera following artists first and falls back to library items when empty`() = runBlocking {
        val users = FakeUsers(
            followingByUri = mapOf(
                "spotify:user:dodo" to listOf(
                    UserRef("spotify:artist:a1", "Night Drive", "spotify:image:art1"),
                    UserRef("spotify:artist:a1dup", "night drive", null),
                    UserRef("spotify:user:u2", "Alice", null),
                ),
            ),
        )
        val library = FakeLibrary(listOf(LibraryItem("spotify:artist:lib1", MediaKind.ARTIST, "Library Artist", null, emptyList(), pinned = false, addedAt = null)))
        val social = SpotifySocial(users, library) { true }

        assertEquals(listOf("Night Drive"), social.followedArtists())

        val emptyFollowingUsers = FakeUsers(followingByUri = emptyMap())
        val fallbackSocial = SpotifySocial(emptyFollowingUsers, library) { true }
        assertEquals(listOf("Library Artist"), fallbackSocial.followedArtists())
    }

    @Test
    fun `myProfile userProfile followers following and follow state work through social contract`() = runBlocking {
        val users = FakeUsers(
            profiles = mapOf(
                "spotify:user:dodo" to UserProfile(
                    uri = "spotify:user:dodo",
                    name = "dodo986",
                    images = listOf(Image("spotify:image:me")),
                    followers = 8,
                    following = 111,
                    publicPlaylists = listOf(
                        Playlist(
                            uri = "spotify:playlist:pl1",
                            name = "Public Mix",
                            description = null,
                            owner = "dodo986",
                            images = listOf(Image("spotify:mosaic:11:22:33:44")),
                            trackCount = 12,
                        ),
                    ),
                ),
                "spotify:user:alice" to UserProfile(
                    uri = "spotify:user:alice",
                    name = "Alice",
                    images = listOf(Image("https://example.com/alice.png")),
                    followers = 12,
                    following = 4,
                    publicPlaylists = emptyList(),
                ),
            ),
            followersByUri = mapOf(
                "spotify:user:dodo" to listOf(UserRef("spotify:user:alice", "Alice", "spotify:image:al")),
            ),
            followingByUri = mapOf(
                "spotify:user:dodo" to listOf(
                    UserRef("spotify:artist:nd", "Night Drive", "spotify:image:nd"),
                    UserRef("spotify:user:alice", "Alice", null),
                ),
            ),
        )
        val social = SpotifySocial(users, FakeLibrary(emptyList())) { true }

        val mine = social.myProfile()!!
        assertTrue(mine.isSelf)
        assertEquals("dodo986", mine.name)
        assertEquals("https://i.scdn.co/image/me", mine.imageUrl)
        assertEquals(8, mine.followersCount)
        assertEquals(111, mine.followingCount)
        assertEquals(1, mine.publicPlaylists.size)
        val playlist = mine.publicPlaylists.single()
        assertEquals("https://mosaic.scdn.co/640/11223344", playlist.artworkUrl)
        assertEquals(PlaylistLink(ProviderId.SPOTIFY, "pl1", "https://open.spotify.com/playlist/pl1"), playlist.link)

        val followers = social.followers(null)
        assertEquals(1, followers.size)
        assertEquals(SocialAccountKind.USER, followers.single().kind)
        assertEquals("https://i.scdn.co/image/al", followers.single().imageUrl)

        val following = social.following("dodo")
        assertEquals(listOf(SocialAccountKind.ARTIST, SocialAccountKind.USER), following.map { it.kind })

        val alice = social.userProfile("alice")!!
        assertFalse(alice.isSelf)
        assertEquals("https://example.com/alice.png", alice.imageUrl)

        assertEquals(false, social.isFollowingUser("alice"))
        social.setFollowingUser("alice", follow = true)
        assertEquals(true, social.isFollowingUser("alice"))
        social.setFollowingUser("alice", follow = false)
        assertEquals(false, social.isFollowingUser("alice"))
    }

    private class FakeUsers(
        private val profiles: Map<String, UserProfile> = emptyMap(),
        private val followersByUri: Map<String, List<UserRef>> = emptyMap(),
        private val followingByUri: Map<String, List<UserRef>> = emptyMap(),
    ) : Users {
        private val followed = mutableSetOf<String>()

        override suspend fun me(): Account = Account(
            uri = "spotify:user:dodo",
            username = "dodo",
            name = "dodo986",
            images = emptyList(),
            premium = true,
            country = "US",
        )

        override suspend fun profile(userUri: String): UserProfile =
            profiles[userUri] ?: error("Missing profile $userUri")

        override suspend fun followers(userUri: String): List<UserRef> = followersByUri[userUri].orEmpty()
        override suspend fun following(userUri: String): List<UserRef> = followingByUri[userUri].orEmpty()
        override suspend fun top(range: TimeRange, limit: Int): TopContent = TopContent(emptyList(), emptyList())
        override suspend fun follow(userUris: List<String>) { followed += userUris }
        override suspend fun unfollow(userUris: List<String>) { followed -= userUris.toSet() }
        override suspend fun isFollowing(userUris: List<String>): List<Boolean> = userUris.map { it in followed }
        override suspend fun isBlocked(userUri: String): Boolean = false
        override suspend fun blockUser(userUri: String) {}
        override suspend fun unblockUser(userUri: String) {}
        override suspend fun friendActivity(): List<FriendActivity> = emptyList()
        override suspend fun history(): List<HistoryEntry> = emptyList()
        override suspend fun setPrivateSession(on: Boolean) {}
    }

    private class FakeLibrary(private val artistItems: List<LibraryItem>) : Library {
        override val changes = emptyFlow<Unit>()
        override suspend fun contains(uris: List<String>): List<Boolean> = uris.map { false }
        override suspend fun add(uris: List<String>) {}
        override suspend fun remove(uris: List<String>) {}
        override suspend fun items(filter: LibraryFilter, sort: LibrarySort, folderUri: String?, offset: Int, limit: Int): Page<LibraryItem> =
            if (filter == LibraryFilter.ARTISTS) Page(artistItems, 0, artistItems.size, null) else Page(emptyList(), 0, 0, null)
        override suspend fun likedTracks(offset: Int, limit: Int): Page<SavedTrack> = Page(emptyList(), 0, 0, null)
        override suspend fun pin(uri: String) {}
        override suspend fun unpin(uri: String) {}
        override suspend fun createFolder(name: String, parentFolderUri: String?): String = ""
        override suspend fun renameFolder(folderUri: String, name: String) {}
        override suspend fun deleteFolder(folderUri: String) {}
        override suspend fun moveToFolder(uri: String, folderUri: String?) {}
    }
}
