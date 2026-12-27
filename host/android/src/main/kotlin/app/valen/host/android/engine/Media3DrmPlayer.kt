/* SPDX-License-Identifier: GPL-3.0-only */
// Adapted from Orpheon (https://github.com/kota-zo/Orpheon), base/engine-android, `Media3DrmPlayer.kt`.
// See NOTICE.
package app.valen.host.android.engine

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.DrmInitData
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.DrmSession
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.drm.DummyExoMediaDrm
import androidx.media3.exoplayer.drm.ExoMediaDrm
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.drm.MediaDrmCallback
import androidx.media3.exoplayer.drm.MediaDrmCallbackException
import androidx.media3.exoplayer.drm.UnsupportedDrmException
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.text.SubtitleParser
import app.myspoti.engine.DrmPlayer
import app.myspoti.engine.Http
import app.myspoti.engine.HttpRequest
import app.myspoti.engine.LicenceChannel
import app.myspoti.engine.PlayableMedia
import app.myspoti.engine.PlaybackMetrics
import app.myspoti.engine.PlayerEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

private val MUSIC: AudioAttributes = AudioAttributes.Builder()
    .setUsage(C.USAGE_MEDIA)
    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
    .build()

/**
 * [DrmPlayer] backed by Media3 ExoPlayer + Widevine CDM + [SegmentDataSource].
 */
@OptIn(UnstableApi::class)
internal class Media3DrmPlayer(
    context: Context,
    private val http: Http,
    private val log: (String) -> Unit = {},
    private val privacyMode: Boolean = true,
    private val forceL3: Boolean = false,
    looper: Looper? = null,
) : DrmPlayer {
    var onPlayerPause: ((reason: String) -> Unit)? = null

    @Volatile private var wantsPlay = false
    @Volatile private var released = false

    private val app = context.applicationContext
    private val thread = if (looper == null) HandlerThread("valen-engine-player").apply { start() } else null
    private val handler = Handler(looper ?: thread!!.looper)
    private val appDispatcher = handler.asCoroutineDispatcher()
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, err ->
            log("player scope error: ${err.message}")
        },
    )
    private val commands = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    @Volatile private var listener: (PlayerEvent) -> Unit = {}
    @Volatile private var licence: LicenceChannel? = null
    @Volatile private var certificate: ByteArray? = null
    private val items = ConcurrentHashMap<String, CdnItem>()

    private lateinit var exo: ExoPlayer
    private lateinit var drm: DefaultDrmSessionManager
    private lateinit var sources: ProgressiveMediaSource.Factory
    private var drmHeld = false
    private val preloads = HashMap<String, DrmSession>()
    @Volatile private var current: CdnItem? = null
    private var loadedSent = false
    private var endedSent = false
    private var status: Status? = null
    private var seekPending = false
    private var loadAtMs = 0L
    private var volume = 1f

    @Volatile private var initialBufferingMs = 0L
    @Volatile private var stallStartMs = 0L
    @Volatile private var stalls = 0
    @Volatile private var stalledMs = 0L
    @Volatile private var maxStalledMs = 0L
    @Volatile private var seekStartMs = 0L
    @Volatile private var seekRebufferingMs = 0L

    private enum class Status { PLAYING, PAUSED, BUFFERING }

    init {
        handler.post { build() }
        scope.launch {
            for (c in commands) {
                if (released) break
                runCatching { c() }.onFailure { log("player: ${it.message}") }
            }
        }
    }

    private fun build() {
        val provider = ExoMediaDrm.Provider { uuid ->
            try {
                FrameworkMediaDrm.newInstance(uuid).also { d ->
                    if (forceL3) {
                        runCatching { d.setPropertyString("securityLevel", "L3") }
                            .onSuccess { log("widevine: L3 forced") }
                            .onFailure { log("widevine: L3 refused: ${it.message}") }
                    }
                    if (privacyMode) {
                        certificate?.let { c ->
                            runCatching { d.setPropertyByteArray("serviceCertificate", c) }
                                .onSuccess { log("widevine: privacy mode on (${c.size} B certificate)") }
                                .onFailure { log("widevine: certificate refused: ${it.message}") }
                        }
                    }
                }
            } catch (e: UnsupportedDrmException) {
                log("widevine: unsupported (${e.reason})")
                DummyExoMediaDrm()
            }
        }
        drm = DefaultDrmSessionManager.Builder()
            .setUuidAndExoMediaDrmProvider(C.WIDEVINE_UUID, provider)
            .setMultiSession(true)
            .build(LicenceCallback())
        sources = ProgressiveMediaSource.Factory(
            SegmentDataSource.Factory { items[it.toString()] },
            ExtractorsFactory { arrayOf(FragmentedMp4Extractor(SubtitleParser.Factory.UNSUPPORTED, 0)) },
        )
            .setDrmSessionManagerProvider(DrmSessionManagerProvider { drm })
            .setContinueLoadingCheckIntervalBytes(128 * 1024)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 25_000, 1_000, 2_000)
            .setTargetBufferBytes(4 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        val audioOnlyRenderers = RenderersFactory { h, _, audio, _, _ ->
            val sink = DefaultAudioSink.Builder(app).setEnableAudioTrackPlaybackParams(true).build()
            arrayOf(MediaCodecAudioRenderer(app, MediaCodecSelector.DEFAULT, true, h, audio, sink))
        }
        exo = ExoPlayer.Builder(app, audioOnlyRenderers)
            .setLooper(handler.looper)
            .setAudioAttributes(MUSIC, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setLoadControl(loadControl)
            .build()
        exo.addListener(Events())
    }

    private suspend fun holdDrm() {
        if (drmHeld || released || !::exo.isInitialized || !::drm.isInitialized) return
        drmHeld = true
        val playbackLooper = runCatching { exo.playbackLooper }.getOrNull() ?: return
        if (!playbackLooper.thread.isAlive) return
        withContext(Handler(playbackLooper).asCoroutineDispatcher()) {
            if (released || !::drm.isInitialized) return@withContext
            drm.setPlayer(playbackLooper, PlayerId.UNSET)
            drm.prepare()
        }
    }

    private suspend fun ensureCertificate(channel: LicenceChannel) {
        if (!privacyMode || certificate != null) return
        runCatching { certificate = channel.serviceCertificate() }
            .onFailure { log("widevine: application certificate unavailable: ${it.message}") }
    }

    private fun enqueue(block: suspend () -> Unit) {
        if (!released) commands.trySend(block)
    }

    private fun onPlayer(block: () -> Unit) = enqueue {
        withContext(appDispatcher) { if (!released) block() }
    }

    private val loadsPending = AtomicInteger(0)
    private fun emit(e: PlayerEvent) {
        if (e is PlayerEvent.Error || loadsPending.get() == 0) listener(e)
    }

    private fun position() = exo.currentPosition.coerceAtLeast(0)

    override fun setListener(listener: (PlayerEvent) -> Unit) {
        this.listener = listener
    }

    override fun load(media: PlayableMedia, positionMs: Long, playWhenReady: Boolean, licence: LicenceChannel) {
        loadsPending.incrementAndGet()
        enqueue {
            try {
                if (!released) loadNow(media, positionMs, playWhenReady, licence)
            } finally {
                loadsPending.decrementAndGet()
            }
        }
    }

    private suspend fun loadNow(media: PlayableMedia, positionMs: Long, playWhenReady: Boolean, licence: LicenceChannel) {
        this.licence = licence
        ensureCertificate(licence)
        if (released) return
        withContext(appDispatcher) { holdDrm() }
        withContext(appDispatcher) {
            if (released) return@withContext
            val item = items.getOrPut(uriOf(media)) { CdnItem(media, http, log) }
            val preloaded = preloads.containsKey(media.fileId)
            val keep = setOf(item.uri.toString()) + preloads.keys.mapNotNull { id ->
                items.values.firstOrNull { it.media.fileId == id }?.uri?.toString()
            }
            items.entries.removeAll { (k, v) ->
                val drop = k !in keep
                if (drop) v.cancel()
                drop
            }
            current = item
            loadedSent = false
            endedSent = false
            status = null
            seekPending = false
            initialBufferingMs = 0
            stallStartMs = 0
            stalls = 0
            stalledMs = 0
            maxStalledMs = 0
            seekStartMs = 0
            seekRebufferingMs = 0
            loadAtMs = System.currentTimeMillis()
            item.loadedAtMs = loadAtMs
            exo.setMediaSource(
                sources.createMediaSource(MediaItem.Builder().setUri(item.uri).setMediaId(media.fileId).build()),
                positionMs,
            )
            exo.volume = volume
            wantsPlay = playWhenReady
            exo.playWhenReady = playWhenReady
            exo.prepare()
            log("load ${media.trackUri} @$positionMs play=$playWhenReady${if (preloaded) " (preloaded)" else ""}")
            preloads.remove(media.fileId)?.let { s -> releaseOnPlayback(s) }
        }
    }

    override fun preload(media: PlayableMedia, licence: LicenceChannel) {
        if (released) return
        this.licence = licence
        scope.launch {
            runCatching {
                val item = items.getOrPut(uriOf(media)) { CdnItem(media, http, log) }
                val job = async { item.prefetch() }
                item.prefetchJob = job
                runCatching { job.await() }.onFailure { log("preload ${media.trackUri}: CDN failed: ${it.message}") }
                if (released) return@runCatching
                ensureCertificate(licence)
                withContext(appDispatcher) { holdDrm() }
                if (released) return@runCatching
                val pssh = item.peekInit()?.let(::widevinePssh) ?: media.widevinePssh ?: return@runCatching
                val format = Format.Builder()
                    .setSampleMimeType(MimeTypes.AUDIO_AAC)
                    .setDrmInitData(DrmInitData(DrmInitData.SchemeData(C.WIDEVINE_UUID, MimeTypes.VIDEO_MP4, pssh)))
                    .build()
                withContext(appDispatcher) {
                    if (released || !::exo.isInitialized || !::drm.isInitialized || preloads.containsKey(media.fileId)) return@withContext
                    val playbackLooper = runCatching { exo.playbackLooper }.getOrNull() ?: return@withContext
                    if (!playbackLooper.thread.isAlive) return@withContext
                    val session = withContext(Handler(playbackLooper).asCoroutineDispatcher()) {
                        if (released || !::drm.isInitialized) null else drm.acquireSession(null, format)
                    }
                    if (session != null) {
                        if (released || !::exo.isInitialized) {
                            runCatching {
                                if (playbackLooper.thread.isAlive) {
                                    Handler(playbackLooper).post { runCatching { session.release(null) } }
                                }
                            }
                        } else {
                            preloads[media.fileId] = session
                        }
                    }
                }
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) throw err
                log("preload ${media.trackUri} failed: ${err.message}")
            }
        }
    }

    private fun releaseOnPlayback(s: DrmSession) {
        if (!::exo.isInitialized) return
        runCatching { Handler(exo.playbackLooper).post { runCatching { s.release(null) } } }
    }

    override fun pause() = onPlayer {
        wantsPlay = false
        if (!exo.playWhenReady) {
            status = Status.PAUSED
            emit(PlayerEvent.Paused(position()))
        } else {
            exo.pause()
        }
    }

    override fun resume() = onPlayer {
        wantsPlay = true
        if (exo.isPlaying) {
            status = Status.PLAYING
            emit(PlayerEvent.Playing(position()))
        } else {
            exo.play()
        }
    }

    override fun seekTo(positionMs: Long) = onPlayer {
        seekPending = true
        seekStartMs = System.currentTimeMillis()
        endedSent = false
        exo.seekTo(positionMs)
    }

    override fun stop() = onPlayer {
        handler.removeCallbacks(ticker)
        exo.stop()
        exo.clearMediaItems()
        current = null
        status = null
        preloads.values.forEach(::releaseOnPlayback)
        preloads.clear()
        items.values.forEach { it.cancel() }
        items.clear()
    }

    override fun setVolume(volume: Int) = onPlayer {
        this.volume = volume.coerceIn(0, 65535) / 65535f
        exo.volume = this.volume
    }

    override fun metrics(): PlaybackMetrics {
        val item = current ?: return PlaybackMetrics()
        val ongoing = stallStartMs.takeIf { it > 0 }?.let { System.currentTimeMillis() - it } ?: 0
        return PlaybackMetrics(
            totalBytes = item.totalBytes.get(),
            firstBytesLatencyMs = item.firstBytesLatencyMs,
            initialBufferingMs = initialBufferingMs,
            stalls = stalls,
            stalledMs = stalledMs + ongoing,
            maxStalledMs = maxOf(maxStalledMs, ongoing),
            seekRebufferingMs = seekRebufferingMs,
            bandwidthAvgBps = item.bandwidthBps(),
            segmentsFetched = item.segmentsFetched.get(),
        )
    }

    fun release() {
        if (released) return
        released = true
        handler.post {
            handler.removeCallbacks(ticker)
            if (::exo.isInitialized) {
                val playbackLooper = runCatching { exo.playbackLooper }.getOrNull()?.takeIf { it.thread.isAlive }
                preloads.values.forEach { s ->
                    if (playbackLooper != null) runCatching { Handler(playbackLooper).post { runCatching { s.release(null) } } }
                }
                preloads.clear()
                items.values.forEach { runCatching { it.cancel() } }
                items.clear()
                if (drmHeld && ::drm.isInitialized && playbackLooper != null) {
                    runCatching { Handler(playbackLooper).post { runCatching { drm.release() } } }
                }
                runCatching { exo.release() }
            } else {
                preloads.clear()
                items.values.forEach { runCatching { it.cancel() } }
                items.clear()
            }
            runCatching { thread?.quitSafely() }
        }
        commands.close()
        scope.cancel()
    }

    private fun uriOf(media: PlayableMedia) = "valen-cdn://audio/${media.fileId}"

    private val ticker = object : Runnable {
        override fun run() {
            if (!released && current != null && exo.isPlaying) {
                emit(PlayerEvent.Position(position()))
                handler.postDelayed(this, 250)
            }
        }
    }

    private fun seeked() {
        if (!seekPending) return
        seekPending = false
        if (seekStartMs > 0) seekRebufferingMs += System.currentTimeMillis() - seekStartMs
        seekStartMs = 0
        emit(PlayerEvent.Seeked(position()))
    }

    private fun evaluate() {
        if (current == null || exo.playbackState == Player.STATE_IDLE || exo.playbackState == Player.STATE_ENDED) return
        val s = when {
            exo.isPlaying -> Status.PLAYING
            !exo.playWhenReady || exo.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE -> Status.PAUSED
            else -> Status.BUFFERING
        }
        if (s == status) return
        status = s
        val pos = position()
        when (s) {
            Status.PLAYING -> {
                if (loadAtMs > 0) {
                    log("first audio ${System.currentTimeMillis() - loadAtMs} ms after load, at $pos ms")
                    loadAtMs = 0
                }
                emit(PlayerEvent.Playing(pos))
                handler.removeCallbacks(ticker)
                handler.postDelayed(ticker, 250)
            }
            Status.PAUSED -> emit(PlayerEvent.Paused(pos))
            Status.BUFFERING -> emit(PlayerEvent.Buffering(pos))
        }
    }

    private inner class Events : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            if (current == null) return
            val now = System.currentTimeMillis()
            when (state) {
                Player.STATE_READY -> {
                    if (!loadedSent) {
                        loadedSent = true
                        current?.loadedAtMs?.let { initialBufferingMs = now - it }
                        emit(PlayerEvent.Loaded(exo.duration.takeIf { it != C.TIME_UNSET } ?: current!!.media.durationMs))
                    }
                    if (stallStartMs > 0) {
                        val d = now - stallStartMs
                        stalledMs += d
                        maxStalledMs = maxOf(maxStalledMs, d)
                        stallStartMs = 0
                    }
                    seeked()
                }
                Player.STATE_BUFFERING -> if (loadedSent && !seekPending && exo.playWhenReady) {
                    stalls++
                    stallStartMs = now
                }
                Player.STATE_ENDED -> if (!endedSent) {
                    endedSent = true
                    handler.removeCallbacks(ticker)
                    status = null
                    val end = exo.duration.takeIf { it != C.TIME_UNSET } ?: position()
                    emit(PlayerEvent.Ended(end))
                }
            }
            evaluate()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) = evaluate()

        override fun onPlaybackSuppressionReasonChanged(reason: Int) = evaluate()

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady && current != null && wantsPlay) {
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ||
                    reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY
                ) {
                    wantsPlay = false
                }
                when (reason) {
                    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> onPlayerPause?.invoke("audio focus lost")
                    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> onPlayerPause?.invoke("audio becoming noisy")
                }
            }
            evaluate()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK && exo.playbackState == Player.STATE_READY) {
                handler.post { if (!released && exo.playbackState == Player.STATE_READY) seeked() }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val why = generateSequence(error.cause) { it.cause }.mapNotNull { it.message }.firstOrNull() ?: error.message
            log("error ${error.errorCodeName}: $why")
            handler.removeCallbacks(ticker)
            status = null
            emit(PlayerEvent.Error("${error.errorCodeName}: $why", position()))
        }
    }

    private inner class LicenceCallback : MediaDrmCallback {
        override fun executeKeyRequest(uuid: UUID, request: ExoMediaDrm.KeyRequest): MediaDrmCallback.Response {
            val channel = licence ?: throw failure("no licence channel", null)
            val t0 = System.currentTimeMillis()
            return try {
                val bytes = runBlocking { channel.licence(request.data) }.also {
                    log("licence: ${request.data.size} B -> ${it.size} B in ${System.currentTimeMillis() - t0} ms")
                }
                MediaDrmCallback.Response(bytes)
            } catch (e: Exception) {
                log("licence refused after ${System.currentTimeMillis() - t0} ms: ${e.message}")
                throw failure("licence", e)
            }
        }

        override fun executeProvisionRequest(uuid: UUID, request: ExoMediaDrm.ProvisionRequest): MediaDrmCallback.Response {
            val url = request.defaultUrl + "&signedRequest=" + String(request.data, Charsets.UTF_8)
            log("widevine: provisioning device")
            return try {
                val r = runBlocking { http.request(HttpRequest("POST", url, emptyMap())) }
                if (r.status !in 200..299) throw IOException("HTTP ${r.status}")
                MediaDrmCallback.Response(r.body)
            } catch (e: Exception) {
                log("widevine: provisioning failed: ${e.message}")
                throw failure("provisioning", e)
            }
        }

        private fun failure(what: String, cause: Throwable?) =
            MediaDrmCallbackException(DataSpec(Uri.EMPTY), Uri.EMPTY, emptyMap(), 0, cause ?: IOException(what))
    }
}
