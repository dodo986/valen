/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

/** Supported Audioscrobbler 2.0 services. */
@Serializable
enum class ScrobbleService(val label: String, val endpoint: String, val signsInWithToken: Boolean) {
    LASTFM("Last.fm", "https://ws.audioscrobbler.com/2.0/", signsInWithToken = false),
    LIBREFM("Libre.fm", "https://libre.fm/2.0/", signsInWithToken = true),
}

@Serializable
data class ScrobbleAccount(
    val service: ScrobbleService,
    val username: String,
    val sessionKey: String,
    val apiKey: String,
    val apiSecret: String,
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

    fun signOut(service: ScrobbleService)
    fun onTrackStarted(track: Track)
    fun onPlaybackState(track: Track?, isPlaying: Boolean, positionMs: Long, privateMode: Boolean)
    fun flushQueue()
}
