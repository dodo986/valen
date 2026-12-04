/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.native

import app.valen.audio.SoundcloudAudio
import app.valen.audio.SoundcloudSession
import app.valen.audio.SoundcloudTrack
import app.valen.core.PlaylistCatalog
import app.valen.core.PlaylistLink
import app.valen.core.PlaylistRef
import app.valen.core.PlaylistSearch
import app.valen.core.ProviderId
import app.valen.core.ReadPlaylist
import app.valen.core.ServicePlaylist
import app.valen.core.SocialAccountKind
import app.valen.core.SocialPerson
import app.valen.core.SocialProfile
import app.valen.core.Track
import kotlinx.coroutines.CancellationException

/** One of SoundCloud's rows as a song the queue can play. */
internal fun SoundcloudTrack.toValenTrack(): Track = Track(
    provider = ProviderId.SOUNDCLOUD,
    id = id,
    title = title,
    artist = artist,
    artworkUrl = artworkUrl,
    durationMs = durationMs,
    uri = "soundcloud:track:$id",
    link = permalink,
)

/**
 * SoundCloud sets: a pasted set is public data read with the runtime client id, while the account's
 * own sets need its session ([session], from the browser's cookies when one is signed in; an
 * expired one is renewed there). Reading never opens a browser: with no session the public sets
 * still import, and the account list says what is missing.
 *
 * Sets are also found by name ([PlaylistSearch]): that search is public data too, so the search
 * screen has SoundCloud's playlists and albums signed out, each with the address [read] opens.
 */
class SoundcloudPlaylistCatalog(
    private val audio: SoundcloudAudio,
    private val session: (suspend () -> SoundcloudSession?)? = null,
) : PlaylistCatalog, PlaylistSearch {

    override val provider: ProviderId = ProviderId.SOUNDCLOUD

    /** SoundCloud's own order; albums come back here too, as it keeps both as one kind of set. */
    override suspend fun findPlaylists(query: String, limit: Int): List<ServicePlaylist> =
        audio.searchPlaylists(query, limit).mapNotNull { set ->
            ServicePlaylist(
                provider = provider,
                id = set.id,
                title = set.name,
                owner = set.owner,
                artworkUrl = set.artworkUrl,
                // Without a page address the set could not be opened: leave it out.
                link = PlaylistLink(provider, set.id, set.permalink ?: return@mapNotNull null),
            )
        }

    /** Accounts followed by the signed-in SoundCloud user; empty if signed out. */
    suspend fun followedArtists(): List<String> {
        val signedIn = sessionOrNull() ?: return emptyList()
        return audio.accountFollowings(signedIn)
    }

    suspend fun myProfile(): SocialProfile? {
        val signedIn = sessionOrNull() ?: return null
        val user = audio.accountMe(signedIn) ?: return null
        return SocialProfile(
            provider = provider,
            id = user.id,
            name = user.name,
            imageUrl = user.avatarUrl,
            followersCount = user.followersCount,
            followingCount = user.followingsCount,
            isSelf = true,
        )
    }

    suspend fun userProfile(userId: String): SocialProfile? {
        val signedIn = sessionOrNull() ?: return null
        val me = audio.accountMe(signedIn)
        val user = audio.accountUser(signedIn, userId) ?: return null
        return SocialProfile(
            provider = provider,
            id = user.id,
            name = user.name,
            imageUrl = user.avatarUrl,
            followersCount = user.followersCount,
            followingCount = user.followingsCount,
            isSelf = me?.id == user.id,
        )
    }

    suspend fun followers(userId: String? = null): List<SocialPerson> {
        val signedIn = sessionOrNull() ?: return emptyList()
        return audio.accountFollowers(signedIn, userId).map { u ->
            SocialPerson(provider, u.id, u.name, u.avatarUrl, SocialAccountKind.USER)
        }
    }

    suspend fun following(userId: String? = null): List<SocialPerson> {
        val signedIn = sessionOrNull() ?: return emptyList()
        return audio.accountFollowingUsers(signedIn, userId).map { u ->
            SocialPerson(provider, u.id, u.name, u.avatarUrl, SocialAccountKind.ARTIST)
        }
    }

    override suspend fun playlists(): List<PlaylistRef> {
        val signedIn = sessionOrNull()
            ?: throw IllegalStateException("Sign in to SoundCloud to see your playlists")
        return audio.accountPlaylists(signedIn).mapNotNull { set ->
            PlaylistRef(
                name = set.name,
                trackCount = set.trackCount,
                artworkUrl = set.artworkUrl,
                link = PlaylistLink(provider, set.id, set.permalink ?: return@mapNotNull null),
            )
        }
    }

    override suspend fun addTrack(link: PlaylistLink, track: Track) {
        require(link.provider == provider && track.provider == provider)
        val signedIn = sessionOrNull() ?: throw IllegalStateException("Sign in to SoundCloud to add songs")
        val id = link.playlistId ?: throw IllegalArgumentException("This SoundCloud playlist has no id")
        audio.addPlaylistTrack(id, track.id, signedIn)
    }

    override suspend fun removeTrack(link: PlaylistLink, track: Track) {
        require(link.provider == provider && track.provider == provider)
        val signedIn = sessionOrNull() ?: throw IllegalStateException("Sign in to SoundCloud to remove songs")
        val id = link.playlistId ?: throw IllegalArgumentException("This SoundCloud playlist has no id")
        audio.removePlaylistTrack(id, track.id, signedIn)
    }

    override suspend fun renamePlaylist(link: PlaylistLink, name: String) {
        require(link.provider == provider && name.isNotBlank())
        val signedIn = sessionOrNull() ?: throw IllegalStateException("Sign in to SoundCloud to rename playlists")
        val id = link.playlistId ?: throw IllegalArgumentException("This SoundCloud playlist has no id")
        audio.renamePlaylist(id, name.trim(), signedIn)
    }

    override suspend fun createPlaylist(name: String): PlaylistLink {
        require(name.isNotBlank())
        val signedIn = sessionOrNull() ?: throw IllegalStateException("Sign in to SoundCloud to create playlists")
        val (id, url) = audio.createPlaylist(name.trim(), signedIn)
        return PlaylistLink(provider, id, url)
    }

    override suspend fun read(link: PlaylistLink): ReadPlaylist {
        val set = audio.playlist(link.url, sessionOrNull())
        if (set.tracks.isEmpty() && set.trackCount > 0) {
            throw IllegalStateException("SoundCloud did not send the songs of that set")
        }
        return ReadPlaylist(
            name = set.name,
            tracks = set.tracks.map { it.toValenTrack() },
            artworkUrl = set.artworkUrl,
            note = if (set.truncated) {
                "Only ${set.tracks.size} of the ${set.trackCount} songs in this set could be read"
            } else {
                null
            },
            link = PlaylistLink(provider, set.id, set.permalink ?: link.url),
        )
    }

    /** A public read works without a session; a session helper that cannot answer is no session. */
    private suspend fun sessionOrNull(): SoundcloudSession? = try {
        session?.invoke()?.takeIf { it.accessToken.isNotBlank() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}
