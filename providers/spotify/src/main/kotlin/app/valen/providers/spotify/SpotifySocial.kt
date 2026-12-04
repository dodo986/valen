/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.spotify

import app.myspoti.api.Account
import app.myspoti.api.Library
import app.myspoti.api.LibraryFilter
import app.myspoti.api.LibrarySort
import app.myspoti.api.UserProfile
import app.myspoti.api.UserRef
import app.myspoti.api.Users
import app.myspoti.api.best
import app.valen.core.PlaylistLink
import app.valen.core.ProviderId
import app.valen.core.SocialAccountKind
import app.valen.core.SocialPerson
import app.valen.core.SocialPlaylist
import app.valen.core.SocialProfile
import app.valen.core.SocialProfileCatalog
import app.valen.core.Taste
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Turns Spotify's `spotify:image:` and `spotify:mosaic:` URIs into HTTPS image addresses, matching
 * Revera's `SpotifyImages.spotifyImageUrl` rule so profile avatars and public playlists load cleanly.
 */
internal fun spotifyImageUrl(url: String?): String? = when {
    url.isNullOrBlank() -> null
    url.startsWith("spotify:image:") -> "https://i.scdn.co/image/" + url.removePrefix("spotify:image:")
    url.startsWith("spotify:mosaic:") -> "https://mosaic.scdn.co/640/" + url.removePrefix("spotify:mosaic:").split(':').joinToString("")
    else -> url
}

/**
 * Spotify public profiles, followers, and following lists via Revera's `user-profile-view/v3`
 * integration in [Users].
 */
internal class SpotifySocial(
    private val users: Users,
    private val library: Library,
    private val ensureReady: suspend () -> Boolean,
) : SocialProfileCatalog {

    override val provider: ProviderId = ProviderId.SPOTIFY

    private val accountLock = Mutex()
    @Volatile private var cachedAccount: Account? = null

    fun forgetAccount() {
        cachedAccount = null
    }

    private suspend fun ownAccount(): Account {
        cachedAccount?.let { return it }
        return accountLock.withLock {
            cachedAccount?.let { return@withLock it }
            users.me().also { cachedAccount = it }
        }
    }

    private fun userUriOf(userId: String): String =
        if (userId.startsWith("spotify:")) userId else "spotify:user:$userId"

    private suspend fun targetUri(userId: String?): String {
        val cleaned = userId?.trim()?.takeIf { it.isNotEmpty() }
        if (cleaned != null) return userUriOf(cleaned)
        val me = ownAccount()
        return me.uri.takeIf { it.isNotBlank() } ?: userUriOf(me.username)
    }

    private fun UserRef.toSocialPerson(): SocialPerson? {
        val cleanName = name.trim()
        val id = uri.substringAfterLast(':').trim()
        if (cleanName.isEmpty() || id.isEmpty()) return null
        val kind = if (uri.startsWith("spotify:artist:", ignoreCase = true)) {
            SocialAccountKind.ARTIST
        } else {
            SocialAccountKind.USER
        }
        return SocialPerson(
            provider = ProviderId.SPOTIFY,
            id = id,
            name = cleanName,
            imageUrl = spotifyImageUrl(imageUrl),
            kind = kind,
            uri = uri,
        )
    }

    private fun UserProfile.toSocialProfile(
        isSelf: Boolean,
        fallbackName: String? = null,
        fallbackImageUrl: String? = null,
    ): SocialProfile {
        val resolvedId = uri.substringAfterLast(':').ifBlank { fallbackName.orEmpty() }
        val resolvedName = name.takeIf { it.isNotBlank() } ?: fallbackName?.takeIf { it.isNotBlank() } ?: resolvedId
        val image = spotifyImageUrl(images.best(300)?.url) ?: spotifyImageUrl(fallbackImageUrl)
        val playlists = publicPlaylists.mapNotNull { pl ->
            val plId = pl.uri.substringAfterLast(':').takeIf { it.isNotBlank() } ?: return@mapNotNull null
            SocialPlaylist(
                provider = ProviderId.SPOTIFY,
                id = plId,
                title = pl.name.ifBlank { "Playlist" },
                owner = pl.owner ?: resolvedName,
                artworkUrl = spotifyImageUrl(pl.images.best(300)?.url),
                link = PlaylistLink(ProviderId.SPOTIFY, plId, "https://open.spotify.com/playlist/$plId"),
            )
        }
        return SocialProfile(
            provider = ProviderId.SPOTIFY,
            id = resolvedId,
            name = resolvedName,
            imageUrl = image,
            followersCount = followers,
            followingCount = following,
            publicPlaylists = playlists,
            isSelf = isSelf,
        )
    }

    override suspend fun myProfile(): SocialProfile? {
        if (!ensureReady()) return null
        val me = ownAccount()
        val meUri = me.uri.takeIf { it.isNotBlank() } ?: userUriOf(me.username)
        val fallbackImg = me.images.best(300)?.url
        return try {
            users.profile(meUri).toSocialProfile(
                isSelf = true,
                fallbackName = me.name.ifBlank { me.username },
                fallbackImageUrl = fallbackImg,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            SocialProfile(
                provider = ProviderId.SPOTIFY,
                id = me.username.ifBlank { meUri.substringAfterLast(':') },
                name = me.name.ifBlank { me.username },
                imageUrl = spotifyImageUrl(fallbackImg),
                isSelf = true,
            )
        }
    }

    override suspend fun userProfile(userId: String): SocialProfile? {
        if (!ensureReady()) return null
        val uri = userUriOf(userId.trim())
        val me = try {
            ownAccount()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val isSelf = me != null && (
            uri == me.uri || uri.substringAfterLast(':') == me.username
        )
        return users.profile(uri).toSocialProfile(isSelf = isSelf)
    }

    override suspend fun followers(userId: String?): List<SocialPerson> {
        if (!ensureReady()) return emptyList()
        val uri = targetUri(userId)
        return users.followers(uri).mapNotNull { it.toSocialPerson() }
    }

    override suspend fun following(userId: String?): List<SocialPerson> {
        if (!ensureReady()) return emptyList()
        val uri = targetUri(userId)
        return users.following(uri).mapNotNull { it.toSocialPerson() }
    }

    override suspend fun isFollowingUser(userId: String): Boolean? {
        if (!ensureReady()) return null
        val uri = userUriOf(userId.trim())
        return try {
            users.isFollowing(listOf(uri)).firstOrNull()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun setFollowingUser(userId: String, follow: Boolean) {
        if (!ensureReady()) error("Spotify is not ready")
        val uri = userUriOf(userId.trim())
        if (follow) users.follow(listOf(uri)) else users.unfollow(listOf(uri))
    }

    /**
     * Artists/accounts followed by the signed-in Spotify account: uses Revera's `users.following`
     * (`user-profile-view/v3/.../following`) first, preferring artist entries and falling back to
     * `library.items(ARTISTS)` if the profile list is empty or unavailable.
     */
    suspend fun followedArtists(): List<String> {
        if (!ensureReady()) return emptyList()
        val viaProfile = try {
            val entries = following(null)
            val artists = entries.filter { it.kind == SocialAccountKind.ARTIST }.map { it.name }
            (if (artists.isNotEmpty()) artists else entries.map { it.name })
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinctBy(Taste::artistKey)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        if (viaProfile.isNotEmpty()) return viaProfile
        return library.items(LibraryFilter.ARTISTS, LibrarySort.RECENTS, null, 0, 50)
            .items
            .map { it.name.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy(Taste::artistKey)
    }
}
