/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

/** Whether a followed account on a service is another listener or an artist. */
@kotlinx.serialization.Serializable
enum class SocialAccountKind {
    USER,
    ARTIST,
}

/** One follower or followed account on a connected service. */
@kotlinx.serialization.Serializable
data class SocialPerson(
    val provider: ProviderId,
    val id: String,
    val name: String,
    val imageUrl: String? = null,
    val kind: SocialAccountKind = SocialAccountKind.USER,
    val uri: String? = null,
) {
    val key: String get() = "${provider.name}:$kind:$id"
}

/** A public playlist listed on a user's profile. */
@kotlinx.serialization.Serializable
data class SocialPlaylist(
    val provider: ProviderId,
    val id: String,
    val title: String,
    val owner: String? = null,
    val artworkUrl: String? = null,
    val link: PlaylistLink? = null,
) {
    fun toServicePlaylist(): ServicePlaylist? = link?.let {
        ServicePlaylist(
            provider = provider,
            id = id,
            title = title,
            owner = owner,
            artworkUrl = artworkUrl,
            link = it,
        )
    }
}

/** A service user's public profile, counts, and public playlists. */
@kotlinx.serialization.Serializable
data class SocialProfile(
    val provider: ProviderId,
    val id: String,
    val name: String,
    val imageUrl: String? = null,
    val followersCount: Int? = null,
    val followingCount: Int? = null,
    val publicPlaylists: List<SocialPlaylist> = emptyList(),
    val isSelf: Boolean = false,
)

/**
 * A service whose listeners have public profiles, followers, and following lists.
 *
 * Calls should assume a connected account; signed-out checks happen in [PlaybackCoordinator].
 */
interface SocialProfileCatalog {
    val provider: ProviderId

    /** The signed-in user's own public profile, or null if unavailable. */
    suspend fun myProfile(): SocialProfile?

    /** Public profile of [userId] on this service, or null if not found. */
    suspend fun userProfile(userId: String): SocialProfile?

    /** Followers of [userId], or of the signed-in account when [userId] is null. */
    suspend fun followers(userId: String? = null): List<SocialPerson>

    /** Accounts followed by [userId], or by the signed-in account when [userId] is null. */
    suspend fun following(userId: String? = null): List<SocialPerson>

    /** Whether the signed-in user currently follows [userId]; null when unknown. */
    suspend fun isFollowingUser(userId: String): Boolean? = null

    /** Follows or unfollows [userId] as the signed-in account. */
    suspend fun setFollowingUser(userId: String, follow: Boolean) {}
}
