/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio.cast

import app.valen.core.CastController
import app.valen.core.CastDevice
import app.valen.core.CastProtocol
import app.valen.core.CastState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient

/**
 * Unified FOSS CastController supporting Chromecast (Cast V2 TLS) and DLNA (UPnP SOAP).
 */
class LanCastController(
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
) : CastController {
    private val discovery = DeviceDiscovery(http)

    private val _devices = MutableStateFlow<List<CastDevice>>(emptyList())
    override val devices: StateFlow<List<CastDevice>> = _devices.asStateFlow()

    private val _state = MutableStateFlow<CastState>(CastState.Idle)
    override val state: StateFlow<CastState> = _state.asStateFlow()

    private var activeDevice: CastDevice? = null
    private var dlna: DlnaRenderer? = null
    private var cast: ChromecastRenderer? = null

    override suspend fun discover(timeoutMs: Long) {
        if (_state.value is CastState.Idle || _state.value is CastState.Failed) {
            _state.value = CastState.Discovering
        }
        val found = runCatching { discovery.discover(timeoutMs) }.getOrDefault(emptyList())
        _devices.value = found
        if (_state.value is CastState.Discovering) {
            _state.value = CastState.Idle
        }
    }

    override suspend fun connect(device: CastDevice) {
        disconnect()
        _state.value = CastState.Connecting(device)
        runCatching {
            when (device.protocol) {
                CastProtocol.DLNA -> {
                    val url = device.controlUrl ?: error("Missing DLNA control URL")
                    dlna = DlnaRenderer(http, url)
                }
                CastProtocol.CHROMECAST -> {
                    val renderer = ChromecastRenderer(device.host, device.port, scope)
                    renderer.connect()
                    cast = renderer
                }
            }
            activeDevice = device
            _state.value = CastState.Connected(device)
        }.onFailure { err ->
            _state.value = CastState.Failed(err.message ?: "Could not connect to ${device.name}")
        }
    }

    override suspend fun castMedia(url: String, title: String, artist: String, artworkUrl: String?, mimeType: String) {
        val dev = activeDevice ?: return
        runCatching {
            dlna?.setMediaAndPlay(url, title, artist, mimeType)
            cast?.loadAndPlay(url, title, artist, artworkUrl, mimeType)
            _state.value = CastState.Connected(dev, isPlaying = true, positionMs = 0L, title = title)
        }.onFailure { err ->
            _state.value = CastState.Failed(err.message ?: "Cast failed")
        }
    }

    override suspend fun play() {
        val dev = activeDevice ?: return
        runCatching {
            dlna?.play()
            cast?.play()
            val cur = _state.value as? CastState.Connected
            _state.value = (cur ?: CastState.Connected(dev)).copy(isPlaying = true)
        }
    }

    override suspend fun pause() {
        val dev = activeDevice ?: return
        runCatching {
            dlna?.pause()
            cast?.pause()
            val cur = _state.value as? CastState.Connected
            _state.value = (cur ?: CastState.Connected(dev)).copy(isPlaying = false)
        }
    }

    override suspend fun seekTo(positionMs: Long) {
        runCatching {
            dlna?.seekTo(positionMs)
            cast?.seekTo(positionMs)
        }
    }

    override suspend fun setVolume(volume: Float) {
        runCatching { cast?.setVolume(volume) }
    }

    override suspend fun disconnect() {
        runCatching { dlna?.stop() }
        dlna = null
        cast?.disconnect()
        cast = null
        activeDevice = null
        _state.value = CastState.Idle
    }
}
