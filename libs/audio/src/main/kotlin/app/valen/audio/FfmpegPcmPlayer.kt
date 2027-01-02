/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import app.valen.core.AudioSignalInfo
import app.valen.core.SoundEffects
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Path
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

/**
 * Desktop native [AudioPlayer] that decodes audio streams via headless `ffmpeg` (`pipe:1` f32le
 * 48 kHz stereo) into Valen's single persistent [ValenAudioServer].
 *
 * Compared to [FfplayPlayer]:
 * - Never opens an `ffplay` OS audio stream (Linux PipeWire/PulseAudio and Windows Volume Mixer
 *   show a single **Valen** entry with Valen's icon).
 * - Volume changes apply instantaneously via smooth per-sample gain (zero process restarts!).
 * - Pause/resume are immediate without `SIGSTOP` or `NtSuspendProcess`.
 * - Every track passes through [ValenAudioServer]'s ITU-R BS.1770-4 `-14 LUFS` [LoudnessLeveler]
 *   and perceptual [app.valen.core.VolumeCurve], unifying levels with Spotify.
 * - Crossfades mix sample-accurately inside the single output stream.
 */
class FfmpegPcmPlayer(
    private val scope: CoroutineScope,
    private val server: ValenAudioServer,
    private val binary: String? = findBinary(),
    private val roomDir: Path = FfmpegEffects.defaultRoomDir(),
    private val loudnessCache: LoudnessCache? = null,
    private val stallAfterMs: Long = 12_000L,
) : AudioPlayer {

    private val _state = MutableStateFlow(AudioState())
    override val state: StateFlow<AudioState> = _state.asStateFlow()
    override val canSeek: Boolean get() = true
    override val takesEffects: Boolean get() = binary != null

    private val ops = Mutex()
    private val lock = Any()

    @Volatile private var process: Process? = null
    @Volatile private var channel: ValenAudioServer.Channel? = null
    @Volatile private var outgoingProcess: Process? = null
    private var stream: ResolvedStream? = null
    private var volume: Float = 1f

    private var basePosMs: Long = 0L
    private var pausedAtMs: Long? = null
    private var mediaDurationMs: Long = 0L

    @Volatile private var filter: String? = null
    @Volatile private var rate: Double = 1.0
    @Volatile private var processRate: Double = 1.0
    @Volatile private var fadeOutAtMs: Long? = null
    @Volatile private var fadeOverlapMs: Int = 0
    @Volatile private var armedFadeOutAtMs: Long? = null
    @Volatile private var armedFadeOverlapMs: Int = 0
    @Volatile private var streamContainer: String? = null
    @Volatile private var streamBitrateKbps: Int? = null
    @Volatile private var streamSignal: AudioSignalInfo? = null
    @Volatile private var processDelayFrames: Long = 0L

    private var ticker: Job? = null
    private var restart: Job? = null
    private var stderrJob: Job? = null
    private var outgoingCleanup: Job? = null
    private val diagnostics = StringBuilder()

    private val shutdownHook = Thread {
        synchronized(lock) { process }?.let { runCatching { it.destroyForcibly() } }
        outgoingProcess?.let { runCatching { it.destroyForcibly() } }
    }

    init {
        Runtime.getRuntime().addShutdownHook(shutdownHook)
    }

    /** Toggles Valen's `-14 LUFS` loudness unification live without restarting the decoder. */
    override fun setLoudnessNormalization(enabled: Boolean) {
        server.setNormalizeLoudness(enabled)
    }

    override suspend fun play(stream: ResolvedStream, startMs: Long) = ops.withLock {
        setDesiredFade(null, 0)
        playLocked(stream, startMs)
    }

    override suspend fun playPlanned(
        stream: ResolvedStream,
        startMs: Long,
        fadeOutAtMs: Long?,
        fadeOverlapMs: Int,
    ) = ops.withLock {
        setDesiredFade(fadeOutAtMs, fadeOverlapMs)
        playLocked(stream, startMs)
    }

    override suspend fun crossfadeTo(stream: ResolvedStream, durationMs: Int) {
        crossfadeToPlanned(stream, durationMs, null, 0, alignToPlan = false)
    }

    override suspend fun crossfadeToPlanned(
        stream: ResolvedStream,
        durationMs: Int,
        fadeOutAtMs: Long?,
        fadeOverlapMs: Int,
        alignToPlan: Boolean,
    ) = ops.withLock {
        crossfadeLocked(stream, durationMs, fadeOutAtMs, fadeOverlapMs, alignToPlan)
    }

    override suspend fun setFadeOutPlan(atMs: Long?, overlapMs: Int) = ops.withLock {
        setDesiredFade(atMs, overlapMs)
        val ch = channel
        if (ch != null) {
            val planAt = fadeOutAtMs
            val planOv = fadeOverlapMs
            if (planAt != null && planOv > 0) {
                val frame = songMsToChannelFrame(planAt)
                val durFrames = ((planOv / 1000.0) / processRate.coerceAtLeast(0.01) * server.sampleRate).roundToLong()
                ch.updatePlannedFadeOut(frame, durFrames)
                armedFadeOutAtMs = planAt
                armedFadeOverlapMs = planOv
            } else {
                ch.updatePlannedFadeOut(-1L, 0L)
                armedFadeOutAtMs = null
                armedFadeOverlapMs = 0
            }
        }
    }

    private fun setDesiredFade(atMs: Long?, overlapMs: Int) {
        if (atMs == null || overlapMs <= 0) {
            fadeOutAtMs = null
            fadeOverlapMs = 0
        } else {
            fadeOutAtMs = atMs.coerceAtLeast(0L)
            fadeOverlapMs = overlapMs.coerceIn(1, 12_000)
        }
    }

    private fun songMsToChannelFrame(songMs: Long): Long {
        val elapsedSongMs = (songMs - basePosMs).coerceAtLeast(0L)
        val outputSec = (elapsedSongMs / 1000.0) / processRate.coerceAtLeast(0.01)
        return processDelayFrames + (outputSec * server.sampleRate).roundToLong()
    }

    private fun currentPositionMs(): Long {
        pausedAtMs?.let { return it }
        val ch = channel ?: return basePosMs
        if (!ch.sounded) return basePosMs
        val rawFrames = (ch.framesConsumed - processDelayFrames).coerceAtLeast(0L)
        val heardFrames = (rawFrames - (server.latencyMs * server.sampleRate / 1000L)).coerceAtLeast(0L)
        val playedMs = ((heardFrames.toDouble() / server.sampleRate) * 1000.0 * processRate).roundToLong()
        val pos = (basePosMs + playedMs).coerceAtLeast(0L)
        return if (mediaDurationMs > 0) pos.coerceAtMost(mediaDurationMs) else pos
    }

    private suspend fun playLocked(stream: ResolvedStream, startMs: Long) {
        restart?.cancel()
        cancelOutgoingLocked()
        stopProcessLocked()
        val bin = binary ?: throw IllegalStateException(MISSING_FFMPEG)
        this.stream = stream
        basePosMs = startMs.coerceAtLeast(0L)
        pausedAtMs = null
        mediaDurationMs = stream.durationMs.coerceAtLeast(0L)
        streamContainer = null
        streamBitrateKbps = null
        streamSignal = null

        _state.value = AudioState(
            hasStream = true,
            positionMs = basePosMs,
            durationMs = stream.durationMs,
            playing = true,
            buffering = true,
            volume = volume,
        )

        val (proc, ch) = try {
            launchDecoder(bin, stream, basePosMs, fadeInMs = 0, fadeInDelayMs = 0)
        } catch (e: Exception) {
            val message = e.message ?: MISSING_FFMPEG
            _state.value = _state.value.copy(playing = false, buffering = false, error = message)
            throw IllegalStateException(message, e)
        }
        attachLocked(proc, ch, startPaused = false)
        tick()
    }

    private suspend fun crossfadeLocked(
        stream: ResolvedStream,
        durationMs: Int,
        incomingFadeAtMs: Long?,
        incomingFadeOverlapMs: Int,
        alignToPlan: Boolean,
    ) {
        val bin = binary ?: throw IllegalStateException(MISSING_FFMPEG)
        val oldProc = process
        val oldCh = channel
        if (oldProc == null || oldCh == null || durationMs <= 0) {
            setDesiredFade(incomingFadeAtMs, incomingFadeOverlapMs)
            playLocked(stream, 0L)
            return
        }
        restart?.cancel()
        cancelOutgoingLocked()

        val overlapMs = durationMs.coerceIn(300, 12_000)
        val oldRate = processRate.coerceAtLeast(0.01)
        val oldPosMs = currentPositionMs()
        val oldArmedAt = armedFadeOutAtMs
        val oldArmedOv = armedFadeOverlapMs
        val useArmed = alignToPlan && oldArmedAt != null && oldArmedOv > 0 &&
            oldArmedAt == fadeOutAtMs && oldArmedOv == fadeOverlapMs

        val incomingDelayMs = if (useArmed) {
            val rem = (oldArmedAt - oldPosMs).coerceAtLeast(0L)
            (rem / oldRate).roundToLong().coerceIn(0L, 12_000L).toInt()
        } else {
            0
        }

        // Hand off old decoder to outgoing cleanup; keep it alive until its fade-out finishes.
        outgoingProcess = oldProc
        synchronized(lock) { process = null }
        channel = null

        setDesiredFade(incomingFadeAtMs, incomingFadeOverlapMs)
        this.stream = stream
        basePosMs = 0L
        pausedAtMs = null
        mediaDurationMs = stream.durationMs.coerceAtLeast(0L)
        streamContainer = null
        streamBitrateKbps = null
        streamSignal = null

        _state.value = AudioState(
            hasStream = true,
            positionMs = 0L,
            durationMs = stream.durationMs,
            playing = true,
            buffering = true,
            volume = volume,
        )

        val (proc, ch) = try {
            launchDecoder(bin, stream, 0L, fadeInMs = overlapMs, fadeInDelayMs = incomingDelayMs)
        } catch (e: Exception) {
            runCatching { oldProc.destroyForcibly() }
            if (outgoingProcess === oldProc) outgoingProcess = null
            val message = e.message ?: MISSING_FFMPEG
            _state.value = _state.value.copy(playing = false, buffering = false, error = message)
            throw IllegalStateException(message, e)
        }

        val fadeOutFrames = ((overlapMs / 1000.0) * server.sampleRate).roundToLong()
        synchronized(lock) { process = proc }
        channel = ch
        server.crossfadeTo(ch, fadeOutFrames = fadeOutFrames, keepPlannedFade = useArmed)
        watchDecoder(proc, ch)
        tick()

        val waitMs = if (useArmed) {
            val rem = ((oldArmedAt - oldPosMs).coerceAtLeast(0L) / oldRate).roundToLong()
            rem + (oldArmedOv / oldRate).roundToLong() + 1_200L
        } else {
            overlapMs.toLong() + 800L
        }
        outgoingCleanup = scope.launch(Dispatchers.IO) {
            try {
                delay(waitMs)
            } finally {
                runCatching { oldProc.destroy() }
                runCatching { oldProc.waitFor(200, TimeUnit.MILLISECONDS) }
                if (oldProc.isAlive) runCatching { oldProc.destroyForcibly() }
                if (outgoingProcess === oldProc) outgoingProcess = null
            }
        }
    }

    override suspend fun pause() = ops.withLock {
        cancelOutgoingLocked()
        if (channel == null || pausedAtMs != null) return@withLock
        val at = currentPositionMs()
        pausedAtMs = at
        server.setPaused(true)
        ticker?.cancel()
        ticker = null
        _state.value = _state.value.copy(playing = false, buffering = false, positionMs = at)
    }

    override suspend fun resume() = ops.withLock {
        val at = pausedAtMs ?: return@withLock
        if (channel == null) return@withLock
        pausedAtMs = null
        server.setPaused(false)
        _state.value = _state.value.copy(playing = true, positionMs = at)
        tick()
    }

    override suspend fun seek(positionMs: Long) = ops.withLock {
        restart?.cancel()
        seekLocked(positionMs)
    }

    private suspend fun seekLocked(positionMs: Long) {
        cancelOutgoingLocked()
        val s = stream ?: return
        val bin = binary ?: return
        val at = positionMs.coerceAtLeast(0L).coerceAtMost(if (mediaDurationMs > 0) mediaDurationMs else Long.MAX_VALUE)
        val wasPlaying = _state.value.playing
        stopProcessLocked()
        basePosMs = at
        pausedAtMs = if (wasPlaying) null else at

        val (proc, ch) = runCatching {
            launchDecoder(bin, s, at, fadeInMs = 0, fadeInDelayMs = 0)
        }.getOrElse {
            val message = it.message ?: MISSING_FFMPEG
            _state.value = _state.value.copy(playing = false, buffering = false, error = message)
            return
        }
        attachLocked(proc, ch, startPaused = !wasPlaying)
        _state.value = _state.value.copy(
            positionMs = at,
            playing = wasPlaying,
            buffering = wasPlaying,
            ended = false,
            error = null,
            started = false,
            stalled = false,
        )
        if (wasPlaying) tick()
    }

    override suspend fun setVolume(volume: Float) = ops.withLock {
        val v = volume.coerceIn(0f, 1f)
        this.volume = v
        // Instant smooth gain inside ValenAudioServer — zero process restarts!
        server.setVolume(v)
        _state.value = _state.value.copy(volume = v)
    }

    override suspend fun setEffects(effects: SoundEffects) {
        val e = effects.effective()
        // EQ/space stay on the server side; restarting ffmpeg per slider drag sucked
        server.setEffects(e)

        val bin = binary ?: return
        val timeOnly = if (e.on) {
            SoundEffects(
                on = true,
                speed = e.speed,
                pitch = e.pitch,
                vinyl = e.vinyl,
                skipSilence = e.skipSilence,
                peakLimiter = false,
            )
        } else {
            SoundEffects.FLAT
        }
        val graph = withContext(Dispatchers.IO) {
            FfmpegEffects.graph(timeOnly, FfmpegEffects.filters(bin)) { FfmpegEffects.room(it, roomDir) }
        }
        val nextRate = FfmpegEffects.rate(e)
        ops.withLock {
            if (graph == filter && nextRate == rate) return@withLock
            filter = graph
            rate = nextRate
            if (stream != null && process != null) scheduleRestart()
        }
    }

    private fun scheduleRestart() {
        restart?.cancel()
        restart = scope.launch {
            delay(RESTART_SETTLE_MS)
            ops.withLock {
                restart = null
                if (process != null) seekLocked(currentPositionMs())
            }
        }
    }

    override suspend fun stop() = ops.withLock { stopLocked() }

    private fun stopLocked() {
        restart?.cancel()
        ticker?.cancel()
        ticker = null
        cancelOutgoingLocked()
        stopProcessLocked()
        stream = null
        basePosMs = 0L
        pausedAtMs = null
        mediaDurationMs = 0L
        armedFadeOutAtMs = null
        armedFadeOverlapMs = 0
        _state.value = AudioState(volume = volume)
    }

    override suspend fun release() {
        ops.withLock {
            stopLocked()
            runCatching { Runtime.getRuntime().removeShutdownHook(shutdownHook) }
        }
    }

    private fun cancelOutgoingLocked() {
        outgoingCleanup?.cancel()
        outgoingCleanup = null
        outgoingProcess?.let { runCatching { it.destroyForcibly() } }
        outgoingProcess = null
    }

    private fun stopProcessLocked() {
        stderrJob?.cancel()
        stderrJob = null
        server.clear()
        channel?.close()
        channel = null
        val old = synchronized(lock) { process.also { process = null } }
        if (old != null) {
            runCatching { old.destroy() }
            runCatching { old.waitFor(150, TimeUnit.MILLISECONDS) }
            if (old.isAlive) runCatching { old.destroyForcibly() }
        }
    }

    private fun launchDecoder(
        bin: String,
        stream: ResolvedStream,
        atMs: Long,
        fadeInMs: Int,
        fadeInDelayMs: Int,
    ): Pair<Process, ValenAudioServer.Channel> {
        val cmd = ArrayList<String>(24)
        cmd += bin
        cmd += listOf("-hide_banner", "-loglevel", "level+info", "-nostdin")
        if (stream.headers.isNotEmpty()) {
            cmd += listOf("-headers", stream.headers.entries.joinToString("") { "${it.key}: ${it.value}\r\n" })
        }
        if (stream.url.startsWith("http://") || stream.url.startsWith("https://")) {
            cmd += listOf(
                "-reconnect", "1",
                "-reconnect_streamed", "1",
                "-reconnect_on_network_error", "1",
                "-reconnect_delay_max", "5",
            )
        }
        if (atMs > 0) {
            cmd += listOf("-ss", String.format(Locale.ROOT, "%.3f", atMs / 1000.0))
        }
        cmd += listOf("-i", stream.url)
        val activeFilter = filter
        if (!activeFilter.isNullOrBlank()) {
            // FfmpegEffects produces `[in]...[out]` for ffplay; ffmpeg `-af` expects plain chain or filter_complex.
            val cleanGraph = activeFilter.removePrefix("[in]").removeSuffix("[out]")
            if (';' in cleanGraph) {
                cmd += listOf("-filter_complex", "[0:a]$cleanGraph[valen_out]", "-map", "[valen_out]")
            } else {
                cmd += listOf("-af", cleanGraph)
            }
        }
        cmd += listOf(
            "-vn",
            "-f", "f32le",
            "-ar", server.sampleRate.toString(),
            "-ac", server.channels.toString(),
            "pipe:1",
        )

        synchronized(diagnostics) { diagnostics.setLength(0) }
        val speed = rate.coerceAtLeast(0.01)
        processRate = speed
        val delayFrames = if (fadeInMs > 0 && fadeInDelayMs > 0) {
            (fadeInDelayMs.toDouble() / 1000.0 * server.sampleRate).roundToLong()
        } else 0L
        processDelayFrames = delayFrames

        val fadeInFrames = if (fadeInMs > 0) {
            ((fadeInMs / 1000.0) / speed * server.sampleRate).roundToLong()
        } else 0L

        val planAt = fadeOutAtMs
        val planOv = fadeOverlapMs
        val fadeOutFrame: Long
        val fadeOutDurFrames: Long
        if (planAt != null && planOv > 0) {
            val elapsedMs = (planAt - atMs).coerceAtLeast(0L)
            fadeOutFrame = delayFrames + ((elapsedMs / 1000.0) / speed * server.sampleRate).roundToLong()
            fadeOutDurFrames = ((planOv / 1000.0) / speed * server.sampleRate).roundToLong()
            armedFadeOutAtMs = planAt
            armedFadeOverlapMs = planOv
        } else {
            fadeOutFrame = -1L
            fadeOutDurFrames = 0L
            armedFadeOutAtMs = null
            armedFadeOverlapMs = 0
        }

        val proc = ProcessBuilder(cmd).start()
        val key = stream.cacheKey ?: stream.url.takeIf { !it.startsWith("http") }
        val knownDb = stream.loudnessDb ?: loudnessCache?.get(key)

        var chRef: ValenAudioServer.Channel? = null
        val ch = ValenAudioServer.Channel(
            input = proc.inputStream,
            cacheKey = key,
            knownLoudnessDb = knownDb,
            sampleRate = server.sampleRate,
            channels = server.channels,
            fadeInFrames = fadeInFrames,
            fadeInDelayFrames = delayFrames,
            fadeOutAtFrame = fadeOutFrame,
            fadeOutFrames = fadeOutDurFrames,
            onFirstAudio = {
                if (channel === chRef) {
                    _state.value = _state.value.copy(
                        started = true,
                        buffering = false,
                        error = null,
                        stalled = false,
                    )
                }
            },
        )
        chRef = ch
        return proc to ch
    }

    private fun attachLocked(proc: Process, ch: ValenAudioServer.Channel, startPaused: Boolean) {
        synchronized(lock) { process = proc }
        channel = ch
        server.setVolume(volume)
        server.setPrimary(ch, startPaused = startPaused)
        watchDecoder(proc, ch)
    }

    private fun watchDecoder(proc: Process, ch: ValenAudioServer.Channel) {
        stderrJob?.cancel()
        stderrJob = scope.launch(Dispatchers.IO) {
            runCatching {
                proc.errorStream.bufferedReader().forEachLine { raw ->
                    if (process !== proc) return@forEachLine
                    if (raw.isBlank()) return@forEachLine
                    val (level, line) = FfplayPlayer.splitLevel(raw)
                    if (line.isBlank()) return@forEachLine
                    if (level == "info" || level == "verbose" || level == "debug") {
                        FfplayPlayer.parseInputContainer(line)?.let { streamContainer = it }
                        FfplayPlayer.parseDurationBitrateKbps(line)?.let { streamBitrateKbps = it }
                        FfplayPlayer.parseAudioStreamSignal(line, streamContainer, streamBitrateKbps)?.let { sig ->
                            val enriched = sig.copy(outputSink = server.sinkName)
                            streamSignal = enriched
                            _state.value = _state.value.copy(signal = enriched)
                        }
                        if ((stream?.durationMs ?: 0L) <= 0L) {
                            FfplayPlayer.durationOf(line)?.let { mediaDurationMs = it }
                        }
                        return@forEachLine
                    }
                    synchronized(diagnostics) {
                        diagnostics.append(line).append('\n')
                        if (diagnostics.length > 2000) diagnostics.delete(0, diagnostics.length - 2000)
                    }
                }
            }
        }
        scope.launch(Dispatchers.IO) {
            val code = runCatching { proc.waitFor() }.getOrDefault(-1)
            // Wait briefly for the audio server to drain remaining bytes from the pipe.
            val drainBy = System.currentTimeMillis() + 1_200L
            while (!ch.eof && !ch.closed && System.currentTimeMillis() < drainBy) {
                delay(20L)
            }
            ops.withLock {
                if (process !== proc) return@withLock
                synchronized(lock) { process = null }
                val sounded = ch.sounded
                val endedCleanly = code == 0 && sounded
                val err = if (endedCleanly) null else {
                    val diag = synchronized(diagnostics) {
                        diagnostics.toString().lineSequence().map(String::trim).filter(String::isNotEmpty).lastOrNull()
                    }
                    diag ?: "Audio decoder stopped (exit $code)"
                }
                ticker?.cancel()
                ticker = null
                _state.value = _state.value.copy(
                    playing = false,
                    buffering = false,
                    ended = endedCleanly,
                    error = err,
                    positionMs = if (endedCleanly && mediaDurationMs > 0) mediaDurationMs else currentPositionMs(),
                )
            }
        }
    }

    private fun tick() {
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                delay(TICK_MS)
                val ch = channel ?: break
                if (pausedAtMs != null) break
                val pos = currentPositionMs()
                val now = System.nanoTime()
                val stalled = ch.sounded && !ch.eof &&
                    ((now - ch.lastAudioNanos) / 1_000_000L) >= stallAfterMs
                val sig = streamSignal
                val cur = _state.value
                _state.value = cur.copy(
                    positionMs = pos,
                    durationMs = if (mediaDurationMs > 0) mediaDurationMs else cur.durationMs,
                    stalled = stalled,
                    signal = sig ?: cur.signal,
                )
            }
        }
    }

    companion object {
        private const val TICK_MS = 120L
        private const val RESTART_SETTLE_MS = 250L
        private const val MISSING_FFMPEG =
            "Valen needs FFmpeg (ffmpeg) to play this song. Install ffmpeg and try again."

        fun findBinary(): String? {
            System.getenv("VALEN_FFMPEG_BIN")?.takeIf { it.isNotBlank() && File(it).canExecute() }?.let { return it }
            BundledTools.find("ffmpeg")?.let { return it }
            val name = if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) "ffmpeg.exe" else "ffmpeg"
            return System.getenv("PATH").orEmpty().split(File.pathSeparator)
                .filter { it.isNotBlank() }
                .map { File(it, name) }
                .firstOrNull { it.canExecute() }
                ?.absolutePath
        }
    }
}
