/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlinx.coroutines.flow.StateFlow

enum class CastProtocol(val label: String) {
    CHROMECAST("Chromecast"),
    DLNA("DLNA"),
}

data class CastDevice(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val protocol: CastProtocol,
    val controlUrl: String? = null,
    val modelName: String? = null,
)

sealed interface CastState {
    data object Idle : CastState
    data object Discovering : CastState
    data class Connecting(val device: CastDevice) : CastState
    data class Connected(
        val device: CastDevice,
        val isPlaying: Boolean = false,
        val positionMs: Long = 0L,
        val title: String? = null,
    ) : CastState
    data class Failed(val message: String) : CastState
}

interface CastController {
    val devices: StateFlow<List<CastDevice>>
    val state: StateFlow<CastState>

    suspend fun discover(timeoutMs: Long = 2_500L)
    suspend fun connect(device: CastDevice)
    suspend fun castMedia(url: String, title: String, artist: String, artworkUrl: String?, mimeType: String = "audio/mpeg")
    suspend fun play()
    suspend fun pause()
    suspend fun seekTo(positionMs: Long)
    suspend fun setVolume(volume: Float)
    suspend fun disconnect()
}
