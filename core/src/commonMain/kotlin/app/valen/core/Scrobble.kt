/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

/** Supported scrobbling services (Audioscrobbler 2.0, ListenBrainz, and self-hosted Maloja). */
@Serializable
enum class ScrobbleService(
    val label: String,
    val endpoint: String,
    val signsInWithToken: Boolean,
    val usesDirectToken: Boolean = false,
    val requiresServerUrl: Boolean = false,
) {
    LASTFM("Last.fm", "https://ws.audioscrobbler.com/2.0/", signsInWithToken = false),
    LIBREFM("Libre.fm", "https://libre.fm/2.0/", signsInWithToken = true),
    LISTENBRAINZ(
        "ListenBrainz",
        "https://api.listenbrainz.org",
        signsInWithToken = false,
        usesDirectToken = true,
        requiresServerUrl = false,
    ),
    MALOJA(
        "Maloja",
        "",
        signsInWithToken = false,
        usesDirectToken = true,
        requiresServerUrl = true,
    ),
}

@Serializable
data class ScrobbleAccount(
    val service: ScrobbleService,
    val username: String,
    val sessionKey: String,
    val apiKey: String = "",
    val apiSecret: String = "",
    val serverUrl: String? = null,
)

@Serializable
data class ScrobbleConfig(
    val enabled: Boolean = false,
    val accounts: List<ScrobbleAccount> = emptyList(),
)

data class ScrobbleStatus(
    val queuedCount: Int = 0,
    val lastScrobbled: String? = null,
    val lastError: String? = null,
)

interface ScrobbleController {
    val config: StateFlow<ScrobbleConfig>
    val status: StateFlow<ScrobbleStatus>

    fun setEnabled(enabled: Boolean)
    suspend fun signInWithPassword(
        service: ScrobbleService,
        username: String,
        password: String,
        apiKey: String,
        apiSecret: String,
    ): Result<ScrobbleAccount>

    suspend fun startTokenAuth(
        service: ScrobbleService,
        apiKey: String,
        apiSecret: String,
    ): Result<Pair<String, String>>

    suspend fun finishTokenAuth(
        service: ScrobbleService,
        token: String,
        apiKey: String,
        apiSecret: String,
    ): Result<ScrobbleAccount>

    /** Direct user-token sign-in for ListenBrainz (optional custom server) and self-hosted Maloja. */
    suspend fun signInWithToken(
        service: ScrobbleService,
        token: String,
        serverUrl: String? = null,
    ): Result<ScrobbleAccount> = Result.failure(UnsupportedOperationException("Direct token auth not supported"))

    fun signOut(service: ScrobbleService)
    fun onTrackStarted(track: Track)
    fun onPlaybackState(track: Track?, isPlaying: Boolean, positionMs: Long, privateMode: Boolean)
    fun flushQueue()
}
