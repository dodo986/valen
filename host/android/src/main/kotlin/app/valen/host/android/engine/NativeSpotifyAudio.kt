/* SPDX-License-Identifier: GPL-3.0-only */
// Adapted from Orpheon (https://github.com/kota-zo/Orpheon), base/app, `NativeAudio.kt`.
// See NOTICE.
package app.valen.host.android.engine

import android.content.Context
import android.util.Log
import app.myspoti.engine.EngineEvent
import app.myspoti.engine.NativeEngine
import app.myspoti.spotify.AccountAudio
import app.myspoti.spotify.gql.SpotifyHttp
import app.valen.host.android.BrowserIdentity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import kotlin.math.roundToInt

/**
 * Android [AccountAudio] backed by [NativeEngine] + [Media3DrmPlayer] + [NativeHttp].
 *
 * Plays Spotify tracks directly via Widevine + ExoPlayer without keeping a WebView rendering audio.
 * Automatically escalates L1 -> L3 on DRM/player failures, and falls back to the WebView for
 * [ASIDE_MS] if L3 also fails.
 */
class NativeSpotifyAudio(
    context: Context,
    private val spotifyHttp: SpotifyHttp,
    private val identity: BrowserIdentity,
    private val okHttp: OkHttpClient,
    private val onStartForeground: suspend () -> Unit,
    private val scope: CoroutineScope,
) : AccountAudio {
    private val app = context.applicationContext
    private val lock = Mutex()
    private val http = NativeHttp(app, okHttp)

    private var engine: NativeEngine? = null
    private var player: Media3DrmPlayer? = null
    private val _current = MutableStateFlow<NativeEngine?>(null)

    private data class PlayRequest(
        val contextUri: String,
        val trackUri: String?,
        val index: Int?,
        val positionMs: Long?,
        val order: List<String>?,
        val shuffle: Boolean?,
    )

    @Volatile var enabled: Boolean = true
    @Volatile var onFailure: ((message: String, trackUri: String?) -> Unit)? = null
    @Volatile private var lastPlay: PlayRequest? = null
    @Volatile private var asideUntil = 0L
    @Volatile private var forceL3 = false
    @Volatile private var l3Retried = false
    @Volatile private var pendingVolume: Int = 65535

    override val on: Boolean
        get() = enabled && WidevineInfo.available && System.currentTimeMillis() >= asideUntil

    override val deviceId: String?
        get() = engine?.deviceId

    override val holdsPlayback: Boolean
        get() = engine?.now?.value != null

    @OptIn(ExperimentalCoroutinesApi::class)
    override val now: StateFlow<NativeEngine.Now?> by lazy {
        _current.flatMapLatest { it?.now ?: flowOf(null) }
            .stateIn(scope, SharingStarted.Eagerly, null)
    }

    override suspend fun play(
        contextUri: String,
        trackUri: String?,
        index: Int?,
        positionMs: Long?,
        order: List<String>?,
        shuffle: Boolean?,
    ) {
        lastPlay = PlayRequest(contextUri, trackUri, index, positionMs, order, shuffle)
        try {
            playOnce(contextUri, trackUri, index, positionMs, order, shuffle)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            if (!forceL3 && !l3Retried && shouldEscalateToL3(t.message)) {
                log("L1 failed (${t.message}), escalating to Widevine L3")
                forceL3 = true
                l3Retried = true
                stop()
                runCatching { playOnce(contextUri, trackUri, index, positionMs, order, shuffle) }
                    .onFailure { retryErr ->
                        setAside("L3 fallback failed (${retryErr.message})")
                        throw retryErr
                    }
                return
            }
            setAside("native play failed (${t.message})")
            throw t
        }
    }

    private suspend fun playOnce(
        contextUri: String,
        trackUri: String?,
        index: Int?,
        positionMs: Long?,
        order: List<String>?,
        shuffle: Boolean?,
    ) {
        val e = ensureStarted()
        onStartForeground()
        val since = e.clockMs()
        if (trackUri != null && trackUri != contextUri) {
            e.play(contextUri, trackUri, index, order = order?.takeIf { it.isNotEmpty() }, shuffle = shuffle)
        } else {
            e.play(contextUri, shuffle = shuffle)
        }
        val targetUri = trackUri ?: contextUri.takeIf { it.startsWith("spotify:track:") }
        if (positionMs != null && positionMs > 0 && e.awaitLoaded(targetUri, since, LOAD_WAIT_MS)) {
            e.seekTo(positionMs)
        }
    }

    override suspend fun pause() {
        val e = engine ?: return
        // Never send a Spotify Connect pause command when another device owns playback.
        if (e.playsElsewhere.value || !holdsPlayback) return
        e.pause()
    }

    override suspend fun resume() {
        onStartForeground()
        ensureStarted().resume()
    }

    override suspend fun seek(positionMs: Long) {
        engine?.seekTo(positionMs)
    }

    override suspend fun next() {
        ensureStarted().skipNext()
    }

    override suspend fun previous() {
        ensureStarted().previous()
    }

    override fun setVolume(volume: Double) {
        val scaled = (volume.coerceIn(0.0, 1.0) * 65535.0).roundToInt().coerceIn(0, 65535)
        pendingVolume = scaled
        val e = engine ?: return
        scope.launch { runCatching { e.setVolume(scaled) } }
    }

    override suspend fun stop() = lock.withLock {
        stopLocked()
    }

    private suspend fun ensureStarted(): NativeEngine = lock.withLock {
        engine?.let { return it }
        val config = NativeTokens.config(spotifyHttp, identity).copy(initialVolume = pendingVolume)
        val p = Media3DrmPlayer(app, http, log = ::log, forceL3 = forceL3).also { player = it }
        val e = NativeEngine(
            http = http,
            tokens = NativeTokens(spotifyHttp),
            sockets = OkHttpWebSockets(okHttp),
            player = p,
            env = AndroidEnvironment,
            config = config,
            scope = scope,
            autoAdvance = false,
        )
        p.onPlayerPause = { why ->
            if (engine === e) {
                log("player paused itself: $why")
                scope.launch { runCatching { e.pause() } }
            }
        }
        scope.launch {
            e.events.collect { ev ->
                when (ev) {
                    is EngineEvent.Failure -> {
                        log("failure: ${ev.message}")
                        val active = lastPlay
                        val activeUri = active?.let { it.trackUri ?: it.contextUri }
                        if (ev.message.startsWith("player:")) {
                            if (!forceL3 && !l3Retried) {
                                log("player failure on L1 (${ev.message}), scheduling L3")
                                forceL3 = true
                                l3Retried = true
                                scope.launch {
                                    lock.withLock {
                                        if (engine === e) stopLocked()
                                    }
                                    if (active != null) {
                                        runCatching {
                                            playOnce(
                                                active.contextUri,
                                                active.trackUri,
                                                active.index,
                                                active.positionMs,
                                                active.order,
                                                active.shuffle,
                                            )
                                        }.onFailure { retryErr ->
                                            setAside("L3 fallback failed (${retryErr.message})")
                                            onFailure?.invoke(retryErr.message ?: ev.message, activeUri)
                                        }
                                    }
                                }
                            } else {
                                setAside(ev.message)
                                if (active != null) onFailure?.invoke(ev.message, activeUri)
                            }
                        } else if (active != null && isFatalPlaybackFailure(ev.message)) {
                            setAside(ev.message)
                            onFailure?.invoke(ev.message, activeUri)
                        }
                    }
                    is EngineEvent.Unauthorized -> {
                        log("unauthorized: ${ev.url}")
                        val activeUri = lastPlay?.let { it.trackUri ?: it.contextUri }
                        runCatching { spotifyHttp.forgetWebToken() }
                        dropEngine(e)
                        if (lastPlay != null) onFailure?.invoke("Spotify session expired", activeUri)
                    }
                    is EngineEvent.Disconnected -> {
                        log("dealer disconnected")
                        dropEngine(e)
                    }
                    else -> {}
                }
            }
        }
        log("starting (${WidevineInfo.summary}, ${http.status}, forceL3=$forceL3)")
        e.start()
        engine = e
        _current.value = e
        e
    }

    private fun dropEngine(e: NativeEngine) {
        scope.launch {
            lock.withLock {
                if (engine === e) stopLocked()
            }
        }
    }

    private suspend fun stopLocked() {
        lastPlay = null
        engine?.let { runCatching { it.close() } }
        player?.let { runCatching { it.release() } }
        engine = null
        player = null
        _current.value = null
    }

    private fun setAside(why: String) {
        asideUntil = System.currentTimeMillis() + ASIDE_MS
        log("left aside for ${ASIDE_MS / 60_000} min: $why")
        scope.launch { runCatching { stop() } }
    }

    private fun log(msg: String) {
        Log.i(TAG, msg)
    }

    internal companion object {
        private const val TAG = "ValenNativeSpotify"
        private const val LOAD_WAIT_MS = 6_000L
        internal const val ASIDE_MS = 15 * 60_000L

        internal fun shouldEscalateToL3(message: String?): Boolean {
            val m = message?.lowercase() ?: return false
            return "drm" in m || "licence" in m || "license" in m || "widevine" in m || "player:" in m || "mediacodec" in m
        }

        internal fun isFatalPlaybackFailure(message: String?): Boolean {
            val m = message?.lowercase() ?: return false
            // Best-effort Spotify analytics/melody failures (e.g. HTTP 400 on /melody/v1/msg/batch)
            // never interrupt audio playback and must not sideline native playback.
            if (m.startsWith("melody:") || "/melody/" in m) return false
            return m.startsWith("dealer:") ||
                "no playable file" in m ||
                "storage-resolve" in m ||
                "http 4" in m ||
                "malformed" in m
        }
    }
}
