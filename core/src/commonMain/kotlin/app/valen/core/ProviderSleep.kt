/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

/**
 * Informational account data saved before killing a background-browser provider (e.g. Spotify on
 * desktop) so playlists, profile counts, and followed lists stay visible while the browser sleeps.
 */
@Serializable
data class ProviderDataSnapshot(
    val accountName: String? = null,
    val playlists: List<PlaylistRef> = emptyList(),
    val myProfile: SocialProfile? = null,
    val followers: List<SocialPerson> = emptyList(),
    val following: List<SocialPerson> = emptyList(),
    val followedArtists: List<String> = emptyList(),
    val savedAtMs: Long = 0L,
)

@Serializable
data class PersistedProviderSleep(
    val killed: Boolean = false,
    val snapshot: ProviderDataSnapshot = ProviderDataSnapshot(),
)

/** Platform persistence for a killable provider's sleep state and cached informational snapshot. */
interface ProviderSnapshotStore {
    fun load(): PersistedProviderSleep?
    fun save(state: PersistedProviderSleep)
    fun clear()
}

/**
 * A provider whose background engine can be explicitly killed to save memory/CPU without logging
 * out of the account, then revived later to restore playback and refresh account data.
 */
interface KillableProvider {
    /** True while the provider's background process is intentionally killed. */
    val killed: StateFlow<Boolean>

    /** True while saving snapshot/killing or reviving/re-syncing is in progress. */
    val killing: StateFlow<Boolean>

    /** Saves informational data (playlists, profile, followers, etc.), then kills the engine. */
    suspend fun killKeepData()

    /** Restarts the engine and retrieves fresh informational data back from it. */
    suspend fun revive()
}
