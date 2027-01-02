/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.android

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import app.valen.audio.AudioPlayer
import app.valen.audio.AudioState
import app.valen.audio.ResolvedStream
import app.valen.audio.SoundDsp
import app.valen.core.AudioSignalInfo
import app.valen.core.SignalSourceType
import app.valen.core.SoundEffects
import app.valen.core.VolumeCurve
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Android's [AudioPlayer]: ExoPlayer, audio only, playing the stream a resolver found (YouTube
 * Music's and SoundCloud's, as on the desktop), with Valen's effects inside its audio chain
 * ([SoundDsp] ahead of ExoPlayer's own speed and pitch).
 *
 * - The player lives on the main thread; every call goes there.
 * - It takes the audio focus and pauses for a call or when headphones come out, as a music app
 *   must; that pause is reported like any other, so the app shows it.
 * - [play] returns once the stream is open (or after [OPEN_WAIT_MS]) and throws when it will not
 *   open, so an address that expired is resolved again by the caller.
 * - A stream that keeps buffering for [stallAfterMs] while it should play is reported stalled.
 */
@OptIn(UnstableApi::class)
class ExoAudioPlayer(
    context: Context,
    private val scope: CoroutineScope,
    private val http: OkHttpClient,
    /** Songs kept on disk: what is kept is read from it, what streams is kept in it. */
    private val songs: ExoStreamCache? = null,
    private val stallAfterMs: Long = 12_000L,
) : AudioPlayer {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    private val dsp = SoundDsp().apply { setNormalizeLoudness(true) }
    private val processor = DspProcessor(dsp)

    private val _state = MutableStateFlow(AudioState())
    private var rampJob: Job? = null
    private var fadingOut: ExoPlayer? = null
    private var crossfadeJob: Job? = null
    override val state: StateFlow<AudioState> = _state.asStateFlow()
    override val canSeek: Boolean = true
    override val takesEffects: Boolean = true

    /** Live measured audio telemetry extracted from ExoPlayer's selected audio track. */
    @Volatile
    var currentSignal: AudioSignalInfo? = null
        private set

    // Main thread only.
    private var exo: ExoPlayer? = null
    private var stream: ResolvedStream? = null
    private var nextStream: ResolvedStream? = null
    private var error: String? = null
    private var started = false
    private var bufferingSince = 0L
    private var opened: CompletableDeferred<String?>? = null
    private var ticker: Job? = null
    private var volume = 1f
    private var params = PlaybackParameters.DEFAULT
    private var lastEffects = SoundEffects.FLAT
    @Volatile private var foreground = true

    private val streamHeaders = ConcurrentHashMap<String, Map<String, String>>()
    private val defaultDataFactory by lazy {
        val httpFactory = OkHttpDataSource.Factory(http)
        val httpUpstream = DataSource.Factory {
            HeaderRoutingDataSource(httpFactory.createDataSource(), streamHeaders)
        }
        DefaultDataSource.Factory(app, httpUpstream)
    }
    private val directMediaFactory by lazy { DefaultMediaSourceFactory(defaultDataFactory) }
    private val cachedMediaFactory by lazy { songs?.let { DefaultMediaSourceFactory(it.dataSources(defaultDataFactory)) } }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)) {
                android.util.Log.d(TAG, "state ${STATES.getOrElse(player.playbackState) { "?" }} at ${player.currentPosition} ms")
            }
            if (player.playbackState == Player.STATE_READY) { opened?.complete(null); opened = null }
            if (player.isPlaying) started = true
            emit()
            if (stream != null && player.playWhenReady && player.playbackState != Player.STATE_ENDED && error == null) {
                tick()
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                val queued = nextStream ?: return
                nextStream = null
                stream = queued
                error = null
                started = true
                bufferingSince = 0L
                currentSignal = extractSignalInfo(exo?.currentTracks, queued)
                dsp.setTrackLoudness(queued.loudnessDb)
                emit()
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            val p = exo ?: return
            currentSignal = extractSignalInfo(tracks, stream)
            if (p.playbackState == Player.STATE_READY && !tracks.isEmpty && !tracks.isTypeSupported(C.TRACK_TYPE_AUDIO, true)) {
                error = "Unsupported audio format"
                opened?.complete(error)
                opened = null
                emit()
                return
            }
            if (currentSignal != null) {
                emit()
            }
        }

        override fun onPlayerError(e: PlaybackException) {
            val text = describe(e)
            android.util.Log.w(TAG, "stream failed: $text")
            error = text
            opened?.complete(text)
            opened = null
            emit()
        }
    }

    private fun player(): ExoPlayer = exo ?: build().also { exo = it }

    private fun build(): ExoPlayer {
        // Audio only: one renderer, whose sink runs Valen's effects first.
        val renderers = RenderersFactory { handler, _, audio, _, _ ->
            val sink = DefaultAudioSink.Builder(app)
                .setEnableAudioTrackPlaybackParams(true)
                .setAudioProcessors(arrayOf<AudioProcessor>(processor))
                .build()
            arrayOf(
                MediaCodecAudioRenderer(
                    app,
                    MediaCodecSelector.DEFAULT,
                    /* enableDecoderFallback = */ true,
                    handler,
                    audio,
                    sink,
                ),
            )
        }
        val attributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        // Music, not video: sound starts after a second of it, and up to two minutes are kept
        // ahead (2 MB on low-RAM phones, 4 MB otherwise), so a phone passing through a dead spot keeps playing.
        val am = app.getSystemService(android.app.ActivityManager::class.java)
        val memInfo = android.app.ActivityManager.MemoryInfo()
        val lowRam = am?.isLowRamDevice == true ||
            (am != null && runCatching { am.getMemoryInfo(memInfo); memInfo.totalMem <= 3L * 1024 * 1024 * 1024 }.getOrDefault(false))
        val targetBufferBytes = if (lowRam) 2 * 1024 * 1024 else 4 * 1024 * 1024
        val buffering = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, if (lowRam) 25_000 else 35_000, 1_000, 2_000)
            .setTargetBufferBytes(targetBufferBytes)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        return ExoPlayer.Builder(app, renderers)
            .setLoadControl(buffering)
            .setAudioAttributes(attributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .experimentalSetDynamicSchedulingEnabled(true)
            .build()
            .also {
                it.addListener(listener)
                it.volume = playerGain
                it.playbackParameters = params
                applyOffloadPreference(it, !dsp.active)
                it.skipSilenceEnabled = lastEffects.skipSilence
            }
    }

    private fun applyOffloadPreference(p: ExoPlayer, allowOffload: Boolean) {
        val mode = if (allowOffload) {
            TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
        } else {
            TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
        }
        val prefs = TrackSelectionParameters.AudioOffloadPreferences.Builder()
            .setAudioOffloadMode(mode)
            .build()
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setAudioOffloadPreferences(prefs)
            .build()
    }

    private fun emit() {
        val p = exo ?: return
        val s = stream
        if (s == null) {
            _state.value = AudioState(volume = volume)
            return
        }
        val st = p.playbackState
        val want = p.playWhenReady && p.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
        val buffering = error == null && (st == Player.STATE_BUFFERING || st == Player.STATE_IDLE)
        val now = SystemClock.elapsedRealtime()
        if (buffering && want) { if (bufferingSince == 0L) bufferingSince = now } else bufferingSince = 0L
        val duration = p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: s.durationMs
        _state.value = AudioState(
            hasStream = true,
            positionMs = p.currentPosition.coerceAtLeast(0L),
            durationMs = duration,
            playing = want && st != Player.STATE_ENDED && error == null,
            buffering = buffering,
            ended = st == Player.STATE_ENDED,
            error = error,
            volume = volume,
            started = started,
            stalled = bufferingSince != 0L && now - bufferingSince > stallAfterMs,
            signal = currentSignal,
        )
    }

    /** Position and stalls are read while a stream is actively playing or buffering. */
    private fun tick() {
        if (ticker?.isActive == true) return
        ticker = scope.launch(Dispatchers.Main.immediate) {
            while (isActive && stream != null) {
                emit()
                val p = exo
                if (p == null || !p.playWhenReady || p.playbackState == Player.STATE_ENDED || error != null) break
                val step = if (!foreground) BACKGROUND_TICK_MS else TICK_MS
                delay(step)
            }
        }
    }

    override fun setForeground(foreground: Boolean) {
        this.foreground = foreground
    }

    override suspend fun play(stream: ResolvedStream, startMs: Long) {
        val wait = onMain {
            rampJob?.cancel()
            rampJob = null
            releaseFadingOut()
            val p = player()
            p.volume = playerGain
            opened?.complete(null)
            val ready = CompletableDeferred<String?>()
            opened = ready
            this.stream = stream
            this.nextStream = null
            currentSignal = null
            error = null
            started = false
            bufferingSince = 0L
            dsp.setTrackLoudness(stream.loudnessDb)
            android.util.Log.d(TAG, "opening ${Uri.parse(stream.url).host} at $startMs ms" + if (isHls(stream.url)) " (HLS)" else "")
            p.setMediaSource(source(stream), startMs.coerceAtLeast(0L))
            p.playWhenReady = true
            p.prepare()
            emit()
            tick()
            ready
        }
        val failure = withTimeoutOrNull(OPEN_WAIT_MS) { wait.await() }
        if (failure != null) throw IllegalStateException(failure)
    }

    override suspend fun crossfadeTo(stream: ResolvedStream, durationMs: Int) {
        if (durationMs <= 0) {
            play(stream, 0L)
            return
        }
        val wait = onMain {
            val old = exo
            if (old == null || !old.playWhenReady) {
                return@onMain null
            }
            rampJob?.cancel()
            rampJob = null
            releaseFadingOut()

            old.removeListener(listener)
            if (old.mediaItemCount > 1) {
                old.removeMediaItems(1, old.mediaItemCount)
            }
            fadingOut = old
            exo = null

            val nextPlayer = build()
            exo = nextPlayer
            opened?.complete(null)
            val ready = CompletableDeferred<String?>()
            opened = ready
            this.stream = stream
            this.nextStream = null
            currentSignal = null
            error = null
            started = false
            bufferingSince = 0L
            dsp.setTrackLoudness(stream.loudnessDb)
            nextPlayer.volume = 0f
            nextPlayer.setMediaSource(source(stream), 0L)
            nextPlayer.playWhenReady = true
            nextPlayer.prepare()
            emit()
            tick()

            val totalMs = durationMs.coerceIn(200, 12_000).toLong()
            crossfadeJob = scope.launch(Dispatchers.Main) {
                try {
                    val waitCap = minOf(totalMs / 2L, 2_500L)
                    val waitStart = System.currentTimeMillis()
                    while (exo === nextPlayer && nextPlayer.playbackState != Player.STATE_READY &&
                        System.currentTimeMillis() - waitStart < waitCap
                    ) {
                        delay(25L)
                    }
                    val remaining = if (old.duration > 0L) (old.duration - old.currentPosition).coerceAtLeast(250L) else totalMs
                    val effectiveMs = minOf(totalMs, remaining).coerceAtLeast(200L)
                    val startAt = System.currentTimeMillis()
                    while (true) {
                        val elapsed = (System.currentTimeMillis() - startAt).coerceAtLeast(0L)
                        val t = (elapsed.toFloat() / effectiveMs.toFloat()).coerceIn(0f, 1f)
                        val angle = t * (Math.PI / 2.0)
                        val targetVol = playerGain
                        old.volume = (targetVol * kotlin.math.cos(angle)).toFloat()
                        if (exo === nextPlayer) {
                            nextPlayer.volume = (targetVol * kotlin.math.sin(angle)).toFloat()
                        }
                        if (t >= 1f) break
                        delay(40L)
                    }
                } finally {
                    runCatching { old.stop() }
                    runCatching { old.release() }
                    if (fadingOut === old) fadingOut = null
                    if (exo === nextPlayer) nextPlayer.volume = playerGain
                }
            }
            ready
        }
        if (wait == null) {
            play(stream, 0L)
            return
        }
        val failure = withTimeoutOrNull(OPEN_WAIT_MS) { wait.await() }
        if (failure != null) throw IllegalStateException(failure)
    }

    private fun releaseFadingOut() {
        crossfadeJob?.cancel()
        crossfadeJob = null
        fadingOut?.let { old ->
            runCatching { old.stop() }
            runCatching { old.release() }
        }
        fadingOut = null
    }

    override suspend fun prepareNext(stream: ResolvedStream) {
        onMain {
            val p = exo ?: return@onMain
            if (this.stream == null || isHls(stream.url)) return@onMain
            nextStream = stream
            if (p.mediaItemCount > 1) {
                p.removeMediaItems(1, p.mediaItemCount)
            }
            p.addMediaSource(source(stream))
        }
    }

    private fun source(stream: ResolvedStream) = run {
        require(stream.url.isNotBlank()) { "Empty stream URL" }
        val hls = isHls(stream.url)
        val local = isLocalUri(stream.url)
        val uri = if (stream.url.startsWith("/")) Uri.fromFile(java.io.File(stream.url)) else Uri.parse(stream.url)
        if (stream.headers.isNotEmpty()) {
            if (streamHeaders.size > 12) streamHeaders.clear()
            streamHeaders[uri.toString()] = stream.headers
        }
        val key = stream.cacheKey?.takeIf { songs != null && !hls && !local }
        val item = MediaItem.Builder().setUri(uri)
        // SoundCloud's segmented streams are HLS playlists; the factory tells the rest by itself.
        if (hls) item.setMimeType(MimeTypes.APPLICATION_M3U8)
        if (key != null) item.setCustomCacheKey(key)
        // Skip the cache if warmUp() hasn't finished yet so the main thread never blocks on SimpleCache init.
        val cacheReady = songs?.isReady == true
        val factory = if (key != null && cacheReady) (cachedMediaFactory ?: directMediaFactory) else directMediaFactory
        factory.createMediaSource(item.build())
    }

    override suspend fun pause() = onMain {
        releaseFadingOut()
        val p = exo ?: return@onMain
        rampJob?.cancel()
        if (p.playWhenReady && p.volume > 0.02f) {
            val startVol = p.volume
            rampJob = scope.launch(Dispatchers.Main) {
                for (step in 1..6) {
                    delay(20L)
                    if (exo !== p) return@launch
                    runCatching { p.volume = startVol * (1f - step / 6f) }
                }
                if (exo !== p) return@launch
                runCatching {
                    p.playWhenReady = false
                    p.volume = playerGain
                }
                emit()
            }
        } else {
            p.playWhenReady = false
            p.volume = playerGain
            emit()
        }
    }

    override suspend fun resume() = onMain {
        val p = exo ?: return@onMain
        if (stream == null) return@onMain
        rampJob?.cancel()
        // After a failure the player sits idle: it is prepared again where it was.
        if (p.playbackState == Player.STATE_IDLE) { error = null; p.prepare() }
        val target = playerGain
        p.volume = 0f
        p.playWhenReady = true
        emit()
        tick()
        rampJob = scope.launch(Dispatchers.Main) {
            for (step in 1..6) {
                delay(20L)
                if (exo !== p) return@launch
                runCatching { p.volume = target * (step / 6f) }
            }
            if (exo !== p) return@launch
            runCatching { p.volume = playerGain }
        }
    }

    override suspend fun seek(positionMs: Long) = onMain {
        releaseFadingOut()
        val p = exo ?: return@onMain
        if (stream == null) return@onMain
        p.seekTo(positionMs.coerceAtLeast(0L))
        emit()
    }

    private val playerGain: Float get() = VolumeCurve.amplitudeFor(volume)

    override suspend fun setVolume(volume: Float) = onMain {
        this.volume = volume.coerceIn(0f, 1f)
        exo?.volume = playerGain
        emit()
    }

    override fun setLoudnessNormalization(enabled: Boolean) {
        dsp.setNormalizeLoudness(enabled)
        main.post { exo?.let { applyOffloadPreference(it, !dsp.active) } }
    }

    override suspend fun setEffects(effects: SoundEffects) {
        val e = effects.effective()
        lastEffects = e
        dsp.set(e)
        val next = PlaybackParameters(e.speed.coerceIn(0.25f, 4f), e.pitchRatio.coerceIn(0.25f, 4f))
        onMain {
            params = next
            exo?.let { p ->
                p.playbackParameters = next
                p.skipSilenceEnabled = e.skipSilence
                applyOffloadPreference(p, !dsp.active)
            }
        }
    }

    override suspend fun stop() = onMain {
        rampJob?.cancel()
        rampJob = null
        releaseFadingOut()
        opened?.complete(null)
        opened = null
        stream = null
        nextStream = null
        currentSignal = null
        error = null
        started = false
        ticker?.cancel()
        ticker = null
        exo?.let {
            it.stop()
            it.clearMediaItems()
        }
        _state.value = AudioState(volume = volume)
    }

    override suspend fun release() {
        stop()
        onMain {
            exo?.release()
            exo = null
        }
    }

    private suspend fun <T> onMain(block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        val done = CompletableDeferred<T>()
        main.post { runCatching(block).fold(done::complete, done::completeExceptionally) }
        return done.await()
    }

    /**
     * Valen's effects as an ExoPlayer audio processor: 16-bit or float PCM, one or two channels
     * (anything else passes untouched). Flat settings copy the samples as they came.
     */
    private class DspProcessor(private val dsp: SoundDsp) : BaseAudioProcessor() {
        private var work = FloatArray(0)
        private var shortWork = ShortArray(0)

        override fun onConfigure(input: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
            if (input.encoding != C.ENCODING_PCM_16BIT && input.encoding != C.ENCODING_PCM_FLOAT) {
                throw AudioProcessor.UnhandledAudioFormatException(input)
            }
            if (input.channelCount !in 1..2) {
                android.util.Log.i(TAG, "effects off for this stream: ${input.channelCount} channels")
                return AudioProcessor.AudioFormat.NOT_SET
            }
            dsp.configure(input.sampleRate, input.channelCount)
            android.util.Log.i(TAG, "effects chain on: ${input.sampleRate} Hz, ${input.channelCount} ch, " +
                if (input.encoding == C.ENCODING_PCM_FLOAT) "float" else "16-bit")
            return input
        }

        override fun queueInput(inputBuffer: ByteBuffer) {
            val bytes = inputBuffer.remaining()
            if (bytes == 0) return
            val out = replaceOutputBuffer(bytes)
            if (!dsp.active) {
                out.put(inputBuffer)
                out.flip()
                return
            }
            val src = inputBuffer.order(ByteOrder.nativeOrder())
            val outNative = out.order(ByteOrder.nativeOrder())
            val format = inputAudioFormat
            val channels = format.channelCount
            if (format.encoding == C.ENCODING_PCM_16BIT) {
                val n = bytes / 2
                if (work.size < n) work = FloatArray(n)
                if (shortWork.size < n) shortWork = ShortArray(n)
                src.asShortBuffer().get(shortWork, 0, n)
                for (i in 0 until n) work[i] = shortWork[i] / 32768f
                dsp.process(work, n / channels)
                for (i in 0 until n) shortWork[i] = (work[i] * 32768f).roundToInt().coerceIn(-32768, 32767).toShort()
                outNative.asShortBuffer().put(shortWork, 0, n)
                out.position(out.position() + bytes)
            } else {
                val n = bytes / 4
                if (work.size < n) work = FloatArray(n)
                src.asFloatBuffer().get(work, 0, n)
                dsp.process(work, n / channels)
                outNative.asFloatBuffer().put(work, 0, n)
                out.position(out.position() + bytes)
            }
            // A buffer that ended mid-sample (it never does) is not carried over.
            inputBuffer.position(inputBuffer.limit())
            out.flip()
        }

        override fun onFlush() {
            dsp.reset()
        }

        override fun onReset() {
            dsp.reset()
        }
    }

    /**
     * Applies per-stream request headers for HTTP(S) URIs and rejects non-HTTP schemes cleanly
     * before [OkHttpDataSource] can throw `ERROR_CODE_FAILED_RUNTIME_CHECK: Malformed URL`.
     */
    private class HeaderRoutingDataSource(
        private val delegate: OkHttpDataSource,
        private val headersByUri: Map<String, Map<String, String>>,
    ) : DataSource {
        override fun addTransferListener(transferListener: TransferListener) =
            delegate.addTransferListener(transferListener)

        override fun open(dataSpec: DataSpec): Long {
            val scheme = dataSpec.uri.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") {
                throw IOException("cached or unsupported URI: ${dataSpec.uri.scheme}")
            }
            headersByUri[dataSpec.uri.toString()]?.forEach { (k, v) ->
                delegate.setRequestProperty(k, v)
            }
            return delegate.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            delegate.read(buffer, offset, length)

        override fun getUri(): Uri? = delegate.uri

        override fun getResponseHeaders(): Map<String, List<String>> = delegate.responseHeaders

        override fun close() = delegate.close()
    }

    companion object {
        /** How long [play] waits for the stream to open before handing over to the state. */
        const val OPEN_WAIT_MS = 10_000L
        private const val TAG = "ValenAudio"
        private val STATES = listOf("?", "idle", "buffering", "ready", "ended")
        private const val TICK_MS = 250L
        private const val IDLE_TICK_MS = 1_000L
        private const val BACKGROUND_TICK_MS = 2_000L

        fun isLocalUri(url: String): Boolean =
            url.startsWith("/") ||
                url.startsWith("file://", ignoreCase = true) ||
                url.startsWith("content://", ignoreCase = true)

        fun isHls(url: String): Boolean {
            val path = url.substringBefore('?')
            return path.endsWith(".m3u8") || path.contains("/playlist") && url.contains("m3u8")
        }

        /** The failure in words: the HTTP status when there is one, else ExoPlayer's own name. */
        fun describe(e: PlaybackException): String {
            val cause = generateSequence(e.cause) { it.cause }.firstOrNull { it.message != null }?.message
            return listOfNotNull(e.errorCodeName.removePrefix("ERROR_CODE_").lowercase().replace('_', ' '), cause)
                .joinToString(": ")
        }

        /** Extracts real [AudioSignalInfo] from ExoPlayer's currently selected audio [Tracks]. */
        fun extractSignalInfo(tracks: Tracks?, stream: ResolvedStream?): AudioSignalInfo? {
            if (tracks == null || tracks.isEmpty) return null
            var selectedFormat: Format? = null
            var fallbackFormat: Format? = null
            for (group in tracks.groups) {
                if (group.type != C.TRACK_TYPE_AUDIO) continue
                for (i in 0 until group.length) {
                    val fmt = group.getTrackFormat(i)
                    if (group.isTrackSelected(i)) {
                        selectedFormat = fmt
                        break
                    }
                    if (fallbackFormat == null && group.isTrackSupported(i)) {
                        fallbackFormat = fmt
                    }
                }
                if (selectedFormat != null) break
            }
            val fmt = selectedFormat ?: fallbackFormat ?: return null
            return signalFromFormat(
                sampleMimeType = fmt.sampleMimeType,
                containerMimeType = fmt.containerMimeType,
                codecs = fmt.codecs,
                bitrate = fmt.bitrate.takeIf { it > 0 }
                    ?: fmt.averageBitrate.takeIf { it > 0 }
                    ?: fmt.peakBitrate.takeIf { it > 0 },
                sampleRate = fmt.sampleRate.takeIf { it > 0 },
                channelCount = fmt.channelCount.takeIf { it > 0 },
                pcmEncoding = fmt.pcmEncoding,
                streamUrl = stream?.url,
                loudnessDb = stream?.loudnessDb,
            )
        }

        /** Pure format-to-[AudioSignalInfo] mapper (unit-testable without ExoPlayer runtime). */
        internal fun signalFromFormat(
            sampleMimeType: String?,
            containerMimeType: String?,
            codecs: String?,
            bitrate: Int?,
            sampleRate: Int?,
            channelCount: Int?,
            pcmEncoding: Int,
            streamUrl: String? = null,
            loudnessDb: Float? = null,
        ): AudioSignalInfo {
            val codec = resolveCodec(codecs, sampleMimeType)
            val container = resolveContainer(containerMimeType, sampleMimeType, streamUrl)
            val bitrateKbps = bitrate?.takeIf { it > 0 }?.let { ((it + 500) / 1000).coerceAtLeast(1) }
            val bitDepth = resolveBitDepth(pcmEncoding)
            val sampleFormat = resolveSampleFormat(pcmEncoding)
            val lossless = AudioSignalInfo.isLosslessCodec(codec)
            val sourceType = when {
                streamUrl != null && isLocalUri(streamUrl) -> SignalSourceType.LOCAL_FILE
                else -> SignalSourceType.STREAM
            }
            return AudioSignalInfo(
                codec = codec,
                container = container,
                bitrateKbps = bitrateKbps,
                sampleRateHz = sampleRate?.takeIf { it > 0 },
                bitDepth = bitDepth,
                channels = channelCount?.takeIf { it > 0 },
                sampleFormat = sampleFormat,
                lossless = lossless,
                sourceType = sourceType,
                outputSink = OUTPUT_SINK_LABEL,
                loudnessDb = loudnessDb,
            )
        }

        private fun resolveCodec(codecs: String?, sampleMimeType: String?): String? {
            AudioSignalInfo.normalizeCodecName(codecs)?.let { return it }
            return when (sampleMimeType?.lowercase()) {
                MimeTypes.AUDIO_OPUS -> "Opus"
                MimeTypes.AUDIO_AAC -> "AAC"
                MimeTypes.AUDIO_FLAC -> "FLAC"
                MimeTypes.AUDIO_ALAC -> "ALAC"
                MimeTypes.AUDIO_MPEG, MimeTypes.AUDIO_MPEG_L1, MimeTypes.AUDIO_MPEG_L2 -> "MP3"
                MimeTypes.AUDIO_VORBIS -> "Vorbis"
                MimeTypes.AUDIO_RAW -> "PCM"
                MimeTypes.AUDIO_WAV -> "WAV"
                MimeTypes.AUDIO_AC3 -> "AC-3"
                MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "E-AC-3"
                else -> AudioSignalInfo.normalizeCodecName(sampleMimeType?.substringAfter('/'))
            }
        }

        private fun resolveContainer(containerMimeType: String?, sampleMimeType: String?, streamUrl: String?): String? {
            if (streamUrl != null && isHls(streamUrl)) return "HLS"
            val mime = containerMimeType?.lowercase() ?: sampleMimeType?.lowercase() ?: return null
            return when {
                "mp4" in mime || "m4a" in mime -> "MP4"
                "webm" in mime -> "WebM"
                "matroska" in mime || "mkv" in mime -> "MKV"
                "ogg" in mime -> "Ogg"
                "flac" in mime -> "FLAC"
                "mpegurl" in mime || "m3u8" in mime -> "HLS"
                "mpeg" in mime -> "MP3"
                "wav" in mime -> "WAV"
                else -> null
            }
        }

        private fun resolveBitDepth(pcmEncoding: Int): Int? = when (pcmEncoding) {
            C.ENCODING_PCM_8BIT -> 8
            C.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN -> 16
            C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN, C.ENCODING_PCM_FLOAT -> 32
            else -> null
        }

        private fun resolveSampleFormat(pcmEncoding: Int): String? = when (pcmEncoding) {
            C.ENCODING_PCM_8BIT -> "8-bit PCM"
            C.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN -> "16-bit PCM"
            C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> "24-bit PCM"
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN -> "32-bit PCM"
            C.ENCODING_PCM_FLOAT -> "32-bit float"
            else -> null
        }

        const val OUTPUT_SINK_LABEL = "ExoPlayer · AudioTrack"
    }
}
