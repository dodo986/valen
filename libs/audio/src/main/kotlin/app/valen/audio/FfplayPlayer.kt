/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * The desktop's audio output: `ffplay` (from FFmpeg), one process per stream.
 *
 * Why a process rather than a decoder in the JVM: Opus and MP4/AAC have no maintained pure-Java
 * decoder, and a bundled native decoder would add tens of megabytes for the same result. FFmpeg is
 * already the media layer of most Linux desktops and plays both services' streams (MP4/AAC, Opus,
 * MP3 and HLS) without a browser.
 *
 * The transport is driven by the process itself: `-ss` starts part-way in, [ProcessPauser] stops
 * and continues it where it is, and the process exiting on its own is the end of the stream. A
 * machine with no way to stop a process (Windows without the injected pauser) closes the stream on
 * Pause and reopens it at the same place on Play. The position is ffplay's own audio
 * clock (its `-stats` line, about thirty a second): anchored where sound really began, and counted
 * from there in the clock's own steps times the playback rate — the clock runs in output time
 * through `atempo`/`rubberband` and in rescaled time through a turntable's `asetrate`, and the step
 * is right for both. The clock standing still is buffering; standing still for long is a stalled
 * stream ([AudioState.stalled]), which the caller opens again. An ffplay without the line falls back
 * to timing from the start of the process.
 *
 * A machine without `ffplay` reports it on the first play instead of failing silently; the message
 * names the package to install.
 */
class FfplayPlayer(
    private val scope: CoroutineScope,
    private val binary: String? = findBinary(),
    /** Where the effects' rooms (impulse responses) are written. */
    private val roomDir: java.nio.file.Path = FfmpegEffects.defaultRoomDir(),
    /** Extra environment for ffplay (tests run it with SDL's silent dummy driver). */
    private val environment: Map<String, String> = emptyMap(),
    /** How long the clock may stand still once sound began before the stream counts as stalled. */
    private val stallAfterMs: Long = 12_000L,
    /** How this machine stops and continues a process (see [ProcessPauser]). */
    private val pauser: ProcessPauser = ProcessPauser.Default,
) : AudioPlayer {

    private val _state = MutableStateFlow(AudioState())
    override val state: StateFlow<AudioState> = _state.asStateFlow()

    override val canSeek: Boolean get() = true

    private val lock = Any()

    @Volatile private var process: Process? = null
    private var stream: ResolvedStream? = null
    private var volume: Float = 1f

    /** Where the current process started, and when: the position is the two together. */
    private var offsetMs: Long = 0L
    private var startedAtNanos: Long = 0L
    private var pausedAtMs: Long? = null
    /** True when the stream was closed to pause it, because no pauser could stop the process. */
    private var pausedByStop = false
    private var stopping: Process? = null

    private var ticker: Job? = null
    private var lastError: String? = null

    // ffplay's clock, per process: where it was when sound began (and the song position then), where
    // it is now, and when it last moved. Written by the process's reader, read by the tick.
    @Volatile private var clockSeen = false
    @Volatile private var clockAnchor = Double.NaN
    @Volatile private var anchorMs = 0L
    @Volatile private var lastClock = Double.NaN
    @Volatile private var movedAtNanos = 0L
    @Volatile private var openedAtNanos = 0L
    /**
     * The stream's own start time (seconds; its "start:" in ffplay's description, 1.4 for an MPEG-TS),
     * which its clock counts from, and how its clock is scaled at the start ([FfmpegEffects.clockScale]:
     * a turntable's resample rescales the timestamps). Together they say where sound really began.
     */
    @Volatile private var streamStartSec = Double.NaN
    @Volatile private var clockScale = 1.0

    /** Clock readings to let pass before anchoring again (the first after a resume can jump). */
    @Volatile private var skipReadings = 0

    /**
     * When ffplay's audio queue ran dry (0 while sound had been coming), and its clock then. Its
     * clock goes on over the silence it plays while it waits, so the song's time stops there.
     */
    @Volatile private var starvedAtNanos = 0L
    @Volatile private var starvedClock = Double.NaN

    /** The effects as an `-af` graph (null: none), and seconds of song per second heard. */
    @Volatile private var filter: String? = null
    @Volatile private var rate: Double = 1.0
    /** The rate actually running; a newly selected rate takes effect only after the restart. */
    @Volatile private var processRate: Double = 1.0
    /** The effects graph and volume the running process was actually launched with. */
    @Volatile private var processFilter: String? = null
    @Volatile private var processVolume: String = "100"
    /** The stream's start time (seconds) once ffplay described it, kept across restarts of it. */
    @Volatile private var knownStreamStartSec = Double.NaN
    /**
     * Whether the running process's filter graph rebased its timestamps to the requested start
     * (so its clock is relative to [processBaseMs]), and that start position.
     */
    @Volatile private var processRebased = false
    @Volatile private var processBaseMs = 0L
    /** Leading silence (seconds of output clock) before a crossfade's fade-in begins. */
    @Volatile private var processDelaySec = 0.0
    /** Planned end fade-out for the current/next stream (null/0 when none). */
    private var fadeOutAtMs: Long? = null
    private var fadeOverlapMs: Int = 0
    /** The end fade-out actually pre-armed in the running process's filter graph. */
    @Volatile private var armedFadeOutAtMs: Long? = null
    @Volatile private var armedFadeOverlapMs: Int = 0
    private var restart: Job? = null
    @Volatile private var fadingProcess: Process? = null
    @Volatile private var fadingOutProcess: Process? = null
    private var fadeCleanupJob: Job? = null
    private var reader: Job? = null
    private var earlyRetries = 0
    @Volatile private var mediaDurationMs = 0L
    @Volatile private var streamContainer: String? = null
    @Volatile private var streamBitrateKbps: Int? = null
    @Volatile private var streamSignal: app.valen.core.AudioSignalInfo? = null

    // A Valen that is killed leaves no FFmpeg behind playing to an empty room.
    private val shutdownHook = Thread {
        synchronized(lock) { process }?.let { proc -> runCatching { proc.destroyForcibly() } }
        fadingProcess?.let { proc -> runCatching { proc.destroyForcibly() } }
        fadingOutProcess?.let { proc -> runCatching { proc.destroyForcibly() } }
    }

    init {
        Runtime.getRuntime().addShutdownHook(shutdownHook)
    }

    /** FFmpeg's own last words: the useful sentence when a stream will not open. */
    private val diagnostics = StringBuilder()

    /**
     * One operation at a time: the delayed restart of an effects change runs beside the caller's own
     * seeks and pauses, and two restarts at once each started a process — one of them orphaned for
     * good, playing on under the other.
     */
    private val ops = Mutex()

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

    /**
     * A song's end fade-out is pre-armed when the process starts (the coordinator's plan is known
     * before most songs start). If the plan changes while the song plays, the running process keeps
     * its old fade and the transition falls back to the exact-trimmed fade-out process; nothing is
     * restarted mid-song and nothing seeks backwards.
     */
    override suspend fun setFadeOutPlan(atMs: Long?, overlapMs: Int) = ops.withLock {
        setDesiredFade(atMs, overlapMs)
        // A running process cannot change its filter graph. If it was launched with an end fade
        // that the plan no longer wants (crossfade turned off, repeat one, sleep, lent, another
        // overlap), reopen it at its exact place without the stale fade so it can never fade to
        // silence on its own. Arming a fade a process lacks is left to the exact-trim fallback.
        val armedAt = armedFadeOutAtMs
        val stale = armedAt != null &&
            (armedAt != fadeOutAtMs || armedFadeOverlapMs != fadeOverlapMs)
        if (stale && process != null) scheduleRestart()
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

    private suspend fun crossfadeLocked(
        stream: ResolvedStream,
        durationMs: Int,
        incomingFadeAtMs: Long?,
        incomingFadeOverlapMs: Int,
        alignToPlan: Boolean,
    ) {
        val bin = binary ?: throw IllegalStateException(MISSING_FFPLAY)
        val outgoing = process
        val outgoingStream = this.stream
        if (outgoing == null || outgoingStream == null || durationMs <= 0) {
            setDesiredFade(incomingFadeAtMs, incomingFadeOverlapMs)
            playLocked(stream, 0L)
            return
        }
        restart?.cancel()
        fadeCleanupJob?.cancel()
        fadingProcess?.let { runCatching { it.destroyForcibly() } }
        fadingOutProcess?.let { runCatching { it.destroyForcibly() } }
        fadingOutProcess = null

        val capturedNanos = System.nanoTime()
        val outgoingBasePosMs = positionOf(capturedNanos)
        val outgoingRate = processRate.coerceAtLeast(0.01)
        val outgoingFilter = processFilter
        val outgoingVol = processVolume
        val outgoingStartSec = knownStreamStartSec
        val outgoingArmedAt = armedFadeOutAtMs
        val outgoingArmedOverlap = armedFadeOverlapMs
        val outgoingDesiredAt = fadeOutAtMs
        val outgoingDesiredOverlap = fadeOverlapMs
        synchronized(lock) { process = null }
        val overlapMs = durationMs.coerceIn(300, 12_000).toLong()

        // An automatic transition uses the outgoing process's pre-armed end fade: it fades itself
        // on the song's own timeline, so there is no seek, no second decoder and no rewind. A manual
        // skip (or a stream that could not be pre-armed) fades the outgoing out from now instead.
        val useArmed = alignToPlan && outgoingArmedAt != null && outgoingArmedOverlap > 0 &&
            outgoingArmedAt == outgoingDesiredAt && outgoingArmedOverlap == outgoingDesiredOverlap
        fadingProcess = outgoing
        setDesiredFade(incomingFadeAtMs, incomingFadeOverlapMs)
        this.stream = stream
        knownStreamStartSec = Double.NaN
        mediaDurationMs = stream.durationMs.coerceAtLeast(0L)
        earlyRetries = 0
        lastError = null
        offsetMs = 0L
        pausedAtMs = null
        pausedByStop = false
        _state.value = AudioState(
            hasStream = true,
            positionMs = 0L,
            durationMs = stream.durationMs,
            playing = true,
            buffering = true,
            volume = volume,
        )
        // With an armed outgoing fade, the outgoing stream fades itself exactly when its song
        // reaches the plan. Keep the incoming stream silent until then, so both fades meet: the
        // process opens during that lead and decodes ahead, its clock running over the silence.
        val incomingDelayMs = if (useArmed) {
            val remainingContent = (outgoingArmedAt - outgoingBasePosMs).coerceAtLeast(0L)
            (remainingContent / outgoingRate).coerceAtLeast(0.0).roundToLong().coerceIn(0L, 12_000L).toInt()
        } else {
            0
        }
        val proc = try {
            start(bin, stream, 0L, fadeInMs = overlapMs.toInt(), fadeInDelayMs = incomingDelayMs)
        } catch (e: Exception) {
            runCatching { outgoing.destroyForcibly() }
            if (fadingProcess === outgoing) fadingProcess = null
            val message = e.message ?: MISSING_FFPLAY
            lastError = message
            _state.value = _state.value.copy(playing = false, buffering = false, error = message)
            throw IllegalStateException(message, e)
        }
        attach(proc)
        tick()

        fadeCleanupJob = scope.launch(Dispatchers.IO) {
            var fadeOutProc: Process? = null
            var fadeOutReader: java.io.BufferedReader? = null
            try {
                if (useArmed) {
                    // Outgoing fades itself on its own timeline and ends; keep it only until that
                    // fade has reached silence (plus a margin for the container's tail).
                    val elapsedWallMs = ((System.nanoTime() - capturedNanos).coerceAtLeast(0L) / 1_000_000.0)
                    val consumedMs = (elapsedWallMs * outgoingRate).roundToLong()
                    val remainingContent = (outgoingArmedAt - (outgoingBasePosMs + consumedMs)).coerceAtLeast(0L)
                    val waitWallMs = (remainingContent / outgoingRate).roundToLong().coerceAtLeast(0L) +
                        (outgoingArmedOverlap / outgoingRate).roundToLong().coerceAtLeast(0L) +
                        OUTGOING_FADE_TAIL_MS
                    delay(waitWallMs)
                } else {
                    // Keep outgoing playing untouched until incoming really makes sound.
                    val waitStart = System.currentTimeMillis()
                    while (isActive && !(clockSeen && !clockAnchor.isNaN()) &&
                        System.currentTimeMillis() - waitStart < 2_500L
                    ) {
                        delay(25L)
                    }
                    val atPause = System.nanoTime()
                    val elapsedContentMs = ((atPause - capturedNanos).coerceAtLeast(0L) / 1_000_000.0 * outgoingRate).roundToLong()
                    val outgoingAtMs = (outgoingBasePosMs + elapsedContentMs).coerceAtLeast(0L)
                    // Freeze outgoing at that exact place while the fade-out process opens there.
                    val pausedOut = runCatching { pauser.supported && pauser.setPaused(outgoing, true) }.getOrDefault(false)
                    if (!pausedOut) runCatching { outgoing.destroy() }
                    val fadeGraph = fadeOutGraph(outgoingFilter, outgoingAtMs, outgoingStartSec, overlapMs, outgoingRate)
                    fadeOutProc = runCatching {
                        val cmd = ArrayList<String>(24)
                        cmd += bin
                        cmd += listOf(
                            "-hide_banner", "-loglevel", "level+info", "-stats", "-nodisp", "-autoexit",
                            "-volume", outgoingVol,
                        )
                        if (outgoingAtMs > 0) {
                            cmd += listOf("-ss", String.format(java.util.Locale.ROOT, "%.3f", outgoingAtMs / 1000.0))
                        }
                        fadeGraph?.let { cmd += listOf("-af", it) }
                        if (outgoingStream.headers.isNotEmpty()) {
                            cmd += listOf("-headers", outgoingStream.headers.entries.joinToString("") { "${it.key}: ${it.value}\r\n" })
                        }
                        if (outgoingStream.url.startsWith("http://") || outgoingStream.url.startsWith("https://")) {
                            cmd += listOf(
                                "-reconnect", "1",
                                "-reconnect_streamed", "1",
                                "-reconnect_on_network_error", "1",
                                "-reconnect_delay_max", "5",
                            )
                        }
                        cmd += outgoingStream.url
                        ProcessBuilder(cmd)
                            .redirectErrorStream(true)
                            .also { pb ->
                                applyDefaultLinuxAudioIdentity(pb.environment())
                                pb.environment().putAll(environment)
                            }
                            .start()
                    }.getOrNull()
                    fadingOutProcess = fadeOutProc

                    if (fadeOutProc != null) {
                        val r = fadeOutProc.inputStream.bufferedReader()
                        fadeOutReader = r
                        // Wait for its first REAL clock line (not ffplay's opening "nan" line),
                        // draining the pipe so it can never block.
                        awaitRealClock(r, 900L)
                        if (pausedOut) runCatching { outgoing.destroyForcibly() }
                        if (fadingProcess === outgoing) fadingProcess = null
                        drainPipe(r, (overlapMs / outgoingRate).roundToLong() + 600L)
                    } else {
                        delay(overlapMs)
                    }
                }
            } finally {
                runCatching { outgoing.destroy() }
                runCatching { outgoing.waitFor(200, TimeUnit.MILLISECONDS) }
                if (outgoing.isAlive) runCatching { outgoing.destroyForcibly() }
                if (fadingProcess === outgoing) fadingProcess = null
                fadeOutReader?.let { runCatching { it.close() } }
                fadeOutProc?.let { p ->
                    runCatching { p.destroy() }
                    runCatching { p.waitFor(200, TimeUnit.MILLISECONDS) }
                    if (p.isAlive) runCatching { p.destroyForcibly() }
                    if (fadingOutProcess === p) fadingOutProcess = null
                }
            }
        }
    }

    private suspend fun awaitRealClock(reader: java.io.BufferedReader, timeoutMs: Long) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (currentCoroutineContext().isActive && System.currentTimeMillis() < deadline) {
            var got = false
            while (reader.ready()) {
                val line = runCatching { reader.readLine() }.getOrNull() ?: return
                got = true
                val (_, clean) = splitLevel(line)
                if (isRealClockLine(clean)) return
            }
            if (!got) delay(15L)
        }
    }

    private suspend fun drainPipe(reader: java.io.BufferedReader, durationMs: Long) {
        val deadline = System.currentTimeMillis() + durationMs
        while (currentCoroutineContext().isActive && System.currentTimeMillis() < deadline) {
            var got = false
            while (reader.ready()) {
                val line = runCatching { reader.readLine() }.getOrNull() ?: return
                got = true
                if (line.isEmpty()) break
            }
            if (!got) delay(20L)
        }
    }

    private fun cancelCrossfadeLocked() {
        fadeCleanupJob?.cancel()
        fadeCleanupJob = null
        fadingProcess?.let { runCatching { it.destroyForcibly() } }
        fadingOutProcess?.let { runCatching { it.destroyForcibly() } }
        fadingProcess = null
        fadingOutProcess = null
    }

    private suspend fun playLocked(stream: ResolvedStream, startMs: Long) {
        restart?.cancel()
        cancelCrossfadeLocked()
        stopProcess()
        val bin = binary ?: throw IllegalStateException(MISSING_FFPLAY)
        this.stream = stream
        knownStreamStartSec = Double.NaN
        mediaDurationMs = stream.durationMs.coerceAtLeast(0L)
        earlyRetries = 0
        lastError = null
        offsetMs = startMs.coerceAtLeast(0L)
        pausedAtMs = null
        _state.value = AudioState(
            hasStream = true,
            positionMs = offsetMs,
            durationMs = stream.durationMs,
            playing = true,
            buffering = true,
            volume = volume,
        )
        val proc = try {
            start(bin, stream, offsetMs)
        } catch (e: Exception) {
            val message = e.message ?: MISSING_FFPLAY
            lastError = message
            _state.value = _state.value.copy(playing = false, buffering = false, error = message)
            throw IllegalStateException(message, e)
        }
        attach(proc)
        tick()
    }

    override suspend fun pause() = ops.withLock { pauseLocked() }

    private suspend fun pauseLocked() {
        cancelCrossfadeLocked()
        val proc = process ?: return
        if (pausedAtMs != null) return
        val at = positionOf(System.nanoTime())
        pausedAtMs = at
        if (pauser.supported && pauser.setPaused(proc, true)) {
            _state.value = _state.value.copy(playing = false, buffering = false, positionMs = at)
            return
        }
        // Nothing here can stop a process where it is: the stream is closed instead, and Play
        // reopens it at this place. Silence, and a position that is where the person left it.
        pausedByStop = true
        stopProcess()
        _state.value = _state.value.copy(playing = false, buffering = false, positionMs = at)
    }

    override suspend fun resume() = ops.withLock { resumeLocked() }

    private suspend fun resumeLocked() {
        val at = pausedAtMs ?: return
        pausedAtMs = null
        if (pausedByStop) {
            // The stream was closed to pause it: open it again where it stopped.
            pausedByStop = false
            val bin = binary ?: return
            val s = stream ?: return
            offsetMs = at
            val reopened = runCatching { start(bin, s, at) }.getOrElse {
                val message = it.message ?: MISSING_FFPLAY
                lastError = message
                pausedAtMs = at
                pausedByStop = true
                _state.value = _state.value.copy(playing = false, buffering = false, error = message)
                return
            }
            attach(reopened)
            _state.value = _state.value.copy(playing = true, buffering = true, positionMs = at, ended = false)
            tick()
            return
        }
        val proc = process ?: return
        // The clock restarts from where the pause happened, so the position stays honest: ffplay's
        // own clock is anchored again once it has caught up with the time it was stopped for.
        offsetMs = at
        startedAtNanos = System.nanoTime()
        anchorMs = at
        clockAnchor = Double.NaN
        skipReadings = 2
        movedAtNanos = System.nanoTime()
        if (pauser.supported) pauser.setPaused(proc, false)
        _state.value = _state.value.copy(playing = true)
        tick()
    }

    override suspend fun seek(positionMs: Long) = ops.withLock {
        restart?.cancel()
        earlyRetries = 0
        seekLocked(positionMs)
    }

    private suspend fun seekLocked(positionMs: Long) {
        cancelCrossfadeLocked()
        val s = stream ?: return
        val bin = binary ?: return
        val at = positionMs.coerceAtLeast(0L).coerceAtMost(if (mediaDurationMs > 0) mediaDurationMs else Long.MAX_VALUE)
        val wasPlaying = _state.value.playing
        stopProcess()
        offsetMs = at
        pausedAtMs = null
        pausedByStop = false
        // Paused on a machine that cannot stop a process: the place is remembered and nothing is
        // fetched. Opening a stream only to kill it would cost a lookup for every drag of the bar.
        if (!wasPlaying && !pauser.supported) {
            pausedAtMs = at
            pausedByStop = true
            _state.value = _state.value.copy(
                positionMs = at,
                playing = false,
                buffering = false,
                ended = false,
                error = null,
                started = false,
                stalled = false,
            )
            return
        }
        val proc = runCatching { start(bin, s, at) }.getOrElse {
            val message = it.message ?: MISSING_FFPLAY
            lastError = message
            _state.value = _state.value.copy(playing = false, buffering = false, error = message)
            return
        }
        attach(proc)
        if (!wasPlaying) {
            pausedAtMs = at
            if (!pauser.supported || !pauser.setPaused(proc, true)) {
                pausedByStop = true
                stopProcess()
            }
        }
        _state.value = _state.value.copy(
            positionMs = at,
            playing = wasPlaying,
            buffering = true,
            ended = false,
            error = null,
            started = false,
            stalled = false,
        )
        tick()
    }

    override suspend fun setVolume(volume: Float) = ops.withLock {
        val v = volume.coerceIn(0f, 1f)
        val changed = kotlin.math.abs(v - this.volume) > 0.005f
        this.volume = v
        _state.value = _state.value.copy(volume = v)
        // Coalesce a slider drag and a simultaneous effects change into one restart.
        if (changed && stream != null && process != null) scheduleRestart()
    }

    override val takesEffects: Boolean get() = binary != null

    /**
     * New effects. FFmpeg takes its filters at start-up only, like the volume, so a playing stream
     * is restarted where it is with them — once a quick run of changes has settled, never per
     * change. The old process's clock keeps its old rate until the new process starts.
     */
    override suspend fun setEffects(effects: app.valen.core.SoundEffects) {
        val bin = binary ?: return
        val graph = withContext(Dispatchers.IO) {
            FfmpegEffects.graph(effects, FfmpegEffects.filters(bin)) { FfmpegEffects.room(it, roomDir) }
        }
        val nextRate = FfmpegEffects.rate(effects)
        ops.withLock { effectsLocked(graph, nextRate) }
    }

    private fun effectsLocked(graph: String?, nextRate: Double) {
        if (graph == filter && nextRate == rate) return
        filter = graph
        rate = nextRate
        if (stream == null || process == null) return
        scheduleRestart()
    }

    private fun scheduleRestart() {
        restart?.cancel()
        restart = scope.launch {
            delay(RESTART_SETTLE_MS)
            ops.withLock {
                // Once the restart has begun, a later control change must not cancel it halfway
                // through starting or pausing the replacement process.
                restart = null
                if (process != null) seekLocked(positionOf(System.nanoTime()))
            }
        }
    }

    override suspend fun stop() = ops.withLock { stopLocked() }

    private suspend fun stopLocked() {
        restart?.cancel()
        cancelCrossfadeLocked()
        stopProcess()
        stream = null
        knownStreamStartSec = Double.NaN
        armedFadeOutAtMs = null
        armedFadeOverlapMs = 0
        processRebased = false
        processBaseMs = 0L
        processDelaySec = 0.0
        offsetMs = 0
        pausedAtMs = null
        pausedByStop = false
        _state.value = AudioState(volume = volume)
    }

    override suspend fun release() {
        ops.withLock {
            ticker?.cancel()
            ticker = null
            stopLocked()
            runCatching { Runtime.getRuntime().removeShutdownHook(shutdownHook) }
        }
    }

    // ── The process ──

    private fun start(
        bin: String,
        stream: ResolvedStream,
        atMs: Long,
        fadeInMs: Int = 0,
        fadeInDelayMs: Int = 0,
    ): Process {
        val planAt = fadeOutAtMs
        val planOverlap = fadeOverlapMs
        val planActive = planAt != null && planOverlap > 0
        val exactStart = atMs == 0L || knownStreamStartSec.isFinite()
        // A planned fade or a crossfade fade-in needs a rebased timeline so its filter times are
        // exact song positions. A start or restart part-way through a stream whose container start
        // is known (a seek, an effects or volume restart) is trimmed to the exact place too, so it
        // never lands back on an earlier keyframe. A first play at a position of a stream not yet
        // described keeps ffplay's own clock, which `soundedAt` corrects once it is.
        val wrap = exactStart && (atMs > 0 || fadeInMs > 0 || planActive)
        val speed = rate.coerceAtLeast(0.01)
        val effectiveFilter: String?
        val resultingArmedAt: Long?
        val resultingArmedOverlap: Int
        val delayMs = if (fadeInMs > 0) fadeInDelayMs.coerceAtLeast(0) else 0
        val delaySec = delayMs / 1000.0
        if (wrap) {
            val prefix = mutableListOf<String>()
            if (atMs > 0) {
                prefix += "atrim=start=${sec(atMs / 1000.0 + knownStreamStartSec)}"
            }
            prefix += "asetpts=PTS-STARTPTS"
            val suffix = mutableListOf<String>()
            if (delayMs > 0) {
                // `adelay` keeps decoding during the lead and prepends silence, so the incoming
                // fade-in starts on time instead of muting the first seconds of the song.
                suffix += "adelay=$delayMs:all=1"
            }
            if (fadeInMs > 0) {
                suffix += "afade=t=in:st=${sec(delaySec)}:d=${sec((fadeInMs / 1000.0) / speed)}:curve=qsin"
            }
            if (planAt != null && planActive) {
                val elapsedMs = (planAt - atMs).coerceAtLeast(0L)
                val stSec = delaySec + (elapsedMs / 1000.0) / speed
                val dSec = (planOverlap / 1000.0) / speed
                suffix += "afade=t=out:st=${sec(stSec)}:d=${sec(dSec)}:curve=qsin"
                resultingArmedAt = planAt
                resultingArmedOverlap = planOverlap
            } else {
                resultingArmedAt = null
                resultingArmedOverlap = 0
            }
            effectiveFilter = wrapAudioGraph(filter, prefix, suffix)
        } else {
            effectiveFilter = filter
            resultingArmedAt = null
            resultingArmedOverlap = 0
        }
        val vol = app.valen.core.VolumeCurve.ffplayPercent(volume)
        val command = ArrayList<String>(16)
        command += bin
        command += listOf(
            "-hide_banner", "-loglevel", "level+info", "-stats", "-nodisp", "-autoexit",
            "-volume", vol.toString(),
        )
        if (atMs > 0) command += listOf("-ss", String.format(java.util.Locale.ROOT, "%.3f", atMs / 1000.0))
        effectiveFilter?.let { command += listOf("-af", it) }
        if (stream.headers.isNotEmpty()) {
            command += listOf("-headers", stream.headers.entries.joinToString("") { "${it.key}: ${it.value}\r\n" })
        }
        // A network stream rides out a brief drop on its own instead of making every one a full
        // reopen (a fresh lookup and a wait, heard as a gap). An expired address (a 403) is not
        // retried here — that is a new lookup's work, and `NativePlayback` does it.
        if (stream.url.startsWith("http://") || stream.url.startsWith("https://")) {
            command += listOf(
                "-reconnect", "1",
                "-reconnect_streamed", "1",
                "-reconnect_on_network_error", "1",
                "-reconnect_delay_max", "5",
            )
        }
        command += stream.url
        synchronized(diagnostics) { diagnostics.setLength(0) }
        resetClock()
        processRate = rate
        clockScale = FfmpegEffects.clockScale(filter)
        processFilter = filter
        processVolume = vol.toString()
        processRebased = wrap
        processBaseMs = atMs
        processDelaySec = delaySec
        armedFadeOutAtMs = resultingArmedAt
        armedFadeOverlapMs = resultingArmedOverlap
        anchorMs = atMs
        val proc = ProcessBuilder(command)
            .redirectErrorStream(true)
            .also { pb ->
                applyDefaultLinuxAudioIdentity(pb.environment())
                pb.environment().putAll(environment)
            }
            .start()
        // Its output is its clock (the status line) and, otherwise, the only account of a stream it
        // refuses: the last lines are kept for the UI.
        reader = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            runCatching {
                proc.inputStream.bufferedReader().forEachLine { raw ->
                    if (process !== proc) return@forEachLine
                    if (raw.isBlank()) return@forEachLine
                    // Lines are tagged with their level ("[info] …"): info is the stream's
                    // description and the clock, never something to show a person.
                    val (level, line) = splitLevel(raw)
                    if (line.isBlank()) return@forEachLine
                    val clock = STATUS.find(line)
                    if (clock != null) {
                        reading(proc, clock.groupValues[1].toDoubleOrNull(), QUEUE.find(line)?.groupValues?.get(1)?.toIntOrNull())
                        // An error printed straight after a status line shares its line.
                        val said = TAIL.find(line)?.groupValues?.get(1)?.let { splitLevel(it).second }?.trim().orEmpty()
                        if (said.isNotEmpty()) synchronized(diagnostics) { diagnostics.append(said).append('\n') }
                        return@forEachLine
                    }
                    if (line.contains("M-A:") || line.contains("A-V:")) return@forEachLine
                    if (level == "info" || level == "verbose" || level == "debug") {
                        streamStartOf(line)?.let {
                            streamStartSec = it
                            knownStreamStartSec = it
                        }
                        parseInputContainer(line)?.let { streamContainer = it }
                        parseDurationBitrateKbps(line)?.let { streamBitrateKbps = it }
                        parseAudioStreamSignal(line, streamContainer, streamBitrateKbps)?.let { sig ->
                            streamSignal = sig
                            _state.value = _state.value.copy(signal = sig)
                        }
                        // Cached songs and catalogue entries may have no duration. ffplay has
                        // already read the container: use that information without another lookup.
                        if (stream.durationMs <= 0) {
                            durationOf(line)?.let { mediaDurationMs = it }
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
        return proc
    }

    private fun attach(proc: Process) {
        synchronized(lock) { process = proc }
        startedAtNanos = System.nanoTime()
        val processReader = reader
        processReader?.start()
        scope.launch(Dispatchers.IO) {
            val code = runCatching { proc.waitFor() }.getOrDefault(-1)
            processReader?.join()
            ops.withLock { onExit(proc, code) }
        }
    }

    private suspend fun onExit(proc: Process, code: Int) {
        // A process this player stopped itself says nothing about the stream.
        var sounded = false
        val current = synchronized(lock) {
            if (stopping === proc) {
                stopping = null
                false
            } else if (process === proc) {
                // The clock is this process's: read it before it is let go.
                sounded = clockSeen && !clockAnchor.isNaN()
                process = null
                true
            } else {
                false
            }
        }
        if (!current) return
        if (earlyRetries > 0 && !sounded) {
            val message = "The stream stopped before the song finished. Try playing it again."
            lastError = message
            _state.value = _state.value.copy(playing = false, buffering = false, stalled = false, ended = false, error = message)
            return
        }
        // ffplay exits 0 at the end of a stream — and also when it could not open one at all (a
        // missing file, a refused connection, an expired address). So an exit is an end only when
        // sound came out. No clock at all is also possible when opening the file fails.
        if (code == 0 && sounded) {
            val at = positionOf(System.nanoTime())
            val duration = mediaDurationMs
            // A connection can end cleanly before the media does. Do not tell the queue to advance
            // in that case: reopen at the last heard position, then report an error if it persists.
            if (stream?.checkEarlyEnd == true && sounded && duration > 0 && duration - at > maxOf(EARLY_END_MARGIN_MS, duration / 100)) {
                if (earlyRetries++ < MAX_EARLY_RETRIES) {
                    seekLocked(at)
                } else {
                    val message = "The stream stopped before the song finished. Try playing it again."
                    lastError = message
                    _state.value = _state.value.copy(playing = false, buffering = false, stalled = false, ended = false, positionMs = at, error = message)
                }
                return
            }
            _state.value = _state.value.copy(
                playing = false,
                buffering = false,
                stalled = false,
                ended = true,
                positionMs = at,
            )
        } else {
            val said = synchronized(diagnostics) {
                diagnostics.toString().trim().lineSequence().lastOrNull { it.isNotBlank() }
            }?.let(::plain)?.takeIf { it.isNotBlank() }
            val message = lastError ?: said ?: if (code == 0) "the stream would not open" else "the stream stopped (ffplay exited $code)"
            lastError = message
            _state.value = _state.value.copy(
                playing = false, buffering = false, stalled = false, error = message,
                positionMs = if (sounded) positionOf(System.nanoTime()) else offsetMs,
            )
        }
    }

    private suspend fun stopProcess() {
        val proc = synchronized(lock) {
            val p = process
            process = null
            stopping = p
            p
        } ?: return
        // A paused process is stopped (SIGSTOP) and would hold a polite TERM until it is continued:
        // it goes at once. A playing one gets the chance to close its stream.
        if (pausedAtMs != null) runCatching { proc.destroyForcibly() } else runCatching { proc.destroy() }
        // Wait for it on IO rather than blocking a Default worker thread.
        withContext(Dispatchers.IO) {
            runCatching { proc.waitFor(400, TimeUnit.MILLISECONDS) }
        }
        scope.launch(Dispatchers.IO) {
            if (!proc.waitFor(600, TimeUnit.MILLISECONDS)) runCatching { proc.destroyForcibly() }
        }
    }

    /** The clock the UI reads, refreshed while something is actively playing. */
    private fun tick() {
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                delay(TICK_MS)
                if (stream == null) break
                val playing = _state.value.playing && process != null
                if (!playing) break
                val now = System.nanoTime()
                val started = clockSeen && !clockAnchor.isNaN()
                val buffering: Boolean
                val stalled: Boolean
                if (clockSeen) {
                    // The clock standing still while it should move is buffering; for long, a stall.
                    val still = now - movedAtNanos
                    buffering = !started || still > STILL_NANOS
                    stalled = if (started) still > stallAfterMs * 1_000_000L else now - openedAtNanos > OPEN_NANOS
                } else {
                    buffering = _state.value.buffering && now - startedAtNanos > WARM_UP_NANOS
                    stalled = false
                }
                _state.value = _state.value.copy(
                    positionMs = positionOf(now),
                    durationMs = mediaDurationMs,
                    buffering = buffering,
                    started = _state.value.started || started,
                    stalled = stalled,
                    signal = streamSignal ?: _state.value.signal,
                )
            }
        }
    }

    /** A new process: no clock yet. */
    private fun resetClock() {
        clockSeen = false
        clockAnchor = Double.NaN
        lastClock = Double.NaN
        skipReadings = 0
        streamStartSec = Double.NaN
        starvedAtNanos = 0L
        starvedClock = Double.NaN
        streamContainer = null
        streamBitrateKbps = null
        streamSignal = null
        openedAtNanos = System.nanoTime()
        movedAtNanos = openedAtNanos
    }

    /**
     * One reading from [proc]'s status line: its clock (seconds; null for its "nan" before sound) and
     * how much is queued to play ([queueKb]; 0 is a stream that is not arriving).
     */
    private fun reading(proc: Process, clock: Double?, queueKb: Int?) {
        if (process !== proc) return
        // ffplay prints "nan" on its opening status line before any audio exists. That is not a
        // clock: treating it as one made a new stream look started before it made a sound.
        if (clock == null || clock.isNaN()) return
        clockSeen = true
        if (pausedAtMs != null) return
        if (skipReadings > 0) {
            skipReadings--
            return
        }
        val now = System.nanoTime()
        if (clockAnchor.isNaN()) {
            if (processRebased) {
                // The filter graph rebased the timeline to the requested start (and trimmed to it
                // exactly), so the clock counts directly from that content position. Leading
                // silence before a crossfade fade-in keeps the song at its start until it ends.
                if (clock < processDelaySec) return
                anchorMs = processBaseMs +
                    ((clock - processDelaySec) * 1000.0 * processRate).roundToLong().coerceAtLeast(0L)
            } else {
                // ffplay's -ss lands on the nearest seek point, not the time asked for: a YouTube
                // WebM asked for 37.3 s began at 34.98 s, and every word of the lyrics was shown
                // 2.3 s early until the next seek. Its clock says where the song really is.
                soundedAt(clock, streamStartSec, clockScale, anchorMs)?.let { anchorMs = it }
            }
            clockAnchor = clock
            lastClock = clock
            movedAtNanos = now
            return
        }
        if (queueKb == 0) {
            if (starvedAtNanos == 0L) {
                starvedAtNanos = now
                starvedClock = clock
            }
            // What was already decoded still plays out for a moment; after that the clock is only
            // counting silence, and the song is not moving.
            if (now - starvedAtNanos > STARVED_NANOS) return
        } else if (queueKb != null) {
            starvedAtNanos = 0L
            starvedClock = Double.NaN
        }
        if (clock > lastClock + 0.0005) {
            lastClock = clock
            movedAtNanos = now
        }
    }

    private fun positionOf(nanos: Long): Long {
        pausedAtMs?.let { return it }
        if (clockSeen) {
            // Before sound, the stream is where it was asked to start.
            if (clockAnchor.isNaN()) return anchorMs
            val position = anchorMs + ((lastClock - clockAnchor) * 1000.0 * processRate).toLong()
            val duration = mediaDurationMs
            return if (duration > 0) position.coerceIn(0, duration) else position.coerceAtLeast(0)
        }
        if (startedAtNanos == 0L) return offsetMs
        val played = ((nanos - startedAtNanos) / 1_000_000 * processRate).toLong()
        val position = offsetMs + played
        val duration = mediaDurationMs
        return if (duration > 0) position.coerceAtMost(duration) else position
    }

    companion object {
        /**
         * Where in the song sound began, from ffplay's first clock reading: the clock times its
         * [scale], less the stream's own [startSec]. Null when the start is unknown (an ffplay that
         * did not describe the stream), or when the answer is far from where the stream was [askedMs]
         * to begin (a stream whose timestamps say nothing useful): then the request stands.
         */
        internal fun soundedAt(clock: Double, startSec: Double, scale: Double, askedMs: Long): Long? {
            if (startSec.isNaN() || clock.isNaN()) return null
            val at = ((clock * scale - startSec) * 1000.0).roundToLong()
            return at.takeIf { it >= 0 && abs(it - askedMs) <= MAX_START_SLIP_MS }
        }

        /** A seek point is a few seconds before the time asked for at most; further is not a seek point. */
        private const val MAX_START_SLIP_MS = 20_000L

        /** The level tag of a line written with `-loglevel level+…`, and the line without it. */
        internal fun splitLevel(line: String): Pair<String?, String> {
            val m = LEVEL.find(line) ?: return null to line
            return m.groupValues[1] to line.substring(m.range.last + 1)
        }

        /** The stream's start time from ffplay's description ("Duration: 00:02:59.93, start: 1.400000, …"). */
        internal fun streamStartOf(line: String): Double? = START.find(line)?.groupValues?.get(1)?.toDoubleOrNull()

        internal fun durationOf(line: String): Long? {
            val match = DURATION.find(line) ?: return null
            val hours = match.groupValues[1].toDoubleOrNull() ?: return null
            val minutes = match.groupValues[2].toDoubleOrNull() ?: return null
            val seconds = match.groupValues[3].toDoubleOrNull() ?: return null
            val ms = (hours * 3600 + minutes * 60 + seconds) * 1000
            return ms.takeIf { it.isFinite() && it > 0 && it < Long.MAX_VALUE }?.roundToLong()
        }

        private val LEVEL = Regex("^\\[(quiet|panic|fatal|error|warning|info|verbose|debug|trace)\\] ?")
        private val START = Regex("Duration:.*?start:\\s*(-?\\d+(?:\\.\\d+)?)")
        private val DURATION = Regex("Duration:\\s*(\\d+):(\\d{2}):(\\d{2}(?:\\.\\d+)?)")
        private val INPUT_CONTAINER = Regex("""Input #\d+,\s*([^,]+(?:,[^,]+)*?),\s*from\b""")
        private val DURATION_BITRATE = Regex("""bitrate:\s*(\d+)\s*kb/s""", RegexOption.IGNORE_CASE)
        private val AUDIO_STREAM = Regex("""Stream #\d+:\d+[^:]*:\s*Audio:\s*(.+)""")
        private val SAMPLE_RATE = Regex("""(\d+)\s*Hz""", RegexOption.IGNORE_CASE)
        private val BITRATE_KBPS = Regex("""(\d+)\s*kb/s""", RegexOption.IGNORE_CASE)
        private val EXPLICIT_BIT_DEPTH = Regex("""\((\d+)\s*bit\)""", RegexOption.IGNORE_CASE)
        private val SAMPLE_FMT = Regex("""^(u8|s16|s24|s32|s64|flt|dbl)p?\b""", RegexOption.IGNORE_CASE)
        private val CHANNELS_NUM = Regex("""(\d+)\s*channels?""", RegexOption.IGNORE_CASE)

        internal const val OUTPUT_SINK_LABEL = "ffplay · SDL audio"

        internal fun parseInputContainer(line: String): String? {
            val raw = INPUT_CONTAINER.find(line)?.groupValues?.get(1)?.trim()?.ifEmpty { return null } ?: return null
            val lower = raw.lowercase()
            return when {
                "webm" in lower -> "WebM"
                "matroska" in lower -> "Matroska"
                "mp4" in lower || "m4a" in lower || "mov" in lower -> "MP4"
                "mp3" in lower -> "MP3"
                "flac" in lower -> "FLAC"
                "ogg" in lower -> "Ogg"
                "wav" in lower -> "WAV"
                "aiff" in lower -> "AIFF"
                "hls" in lower || "applehttp" in lower -> "HLS"
                "mpegts" in lower -> "MPEG-TS"
                "aac" in lower || "adts" in lower -> "ADTS"
                else -> raw.substringBefore(',').trim().uppercase()
            }
        }

        internal fun parseDurationBitrateKbps(line: String): Int? =
            DURATION_BITRATE.find(line)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }

        internal fun parseAudioStreamSignal(
            line: String,
            container: String? = null,
            fallbackBitrateKbps: Int? = null,
        ): app.valen.core.AudioSignalInfo? {
            val detail = AUDIO_STREAM.find(line)?.groupValues?.get(1)?.trim()?.ifEmpty { return null } ?: return null
            val parts = splitAudioFields(detail)
            if (parts.isEmpty()) return null
            val rawCodec = parts[0].substringBefore('(').trim().substringBefore(' ').trim()
            val codec = app.valen.core.AudioSignalInfo.normalizeCodecName(rawCodec) ?: return null
            var sampleRateHz: Int? = null
            var channels: Int? = null
            var sampleFormat: String? = null
            var bitDepth: Int? = null
            var bitrateKbps: Int? = null

            for (idx in 1 until parts.size) {
                val field = parts[idx].trim()
                if (field.isEmpty()) continue
                if (sampleRateHz == null) {
                    SAMPLE_RATE.find(field)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }?.let {
                        sampleRateHz = it
                        continue
                    }
                }
                if (bitrateKbps == null) {
                    BITRATE_KBPS.find(field)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }?.let {
                        bitrateKbps = it
                        continue
                    }
                }
                if (channels == null) {
                    parseChannels(field)?.let {
                        channels = it
                        continue
                    }
                }
                if (sampleFormat == null) {
                    val fmtMatch = SAMPLE_FMT.find(field)
                    if (fmtMatch != null) {
                        val fmtToken = fmtMatch.value.lowercase()
                        sampleFormat = fmtToken
                        val explicitBits = EXPLICIT_BIT_DEPTH.find(field)?.groupValues?.get(1)?.toIntOrNull()
                        bitDepth = explicitBits ?: bitDepthFromSampleFormat(fmtToken)
                        continue
                    }
                }
            }
            if (bitDepth == null) {
                bitDepth = bitDepthFromCodec(rawCodec)
            }
            val lossless = app.valen.core.AudioSignalInfo.isLosslessCodec(codec)
            return app.valen.core.AudioSignalInfo(
                codec = codec,
                container = container,
                bitrateKbps = bitrateKbps ?: fallbackBitrateKbps,
                sampleRateHz = sampleRateHz,
                bitDepth = bitDepth,
                channels = channels,
                sampleFormat = sampleFormat,
                lossless = lossless,
                outputSink = OUTPUT_SINK_LABEL,
            )
        }

        internal fun bitDepthFromSampleFormat(sampleFmt: String?): Int? {
            val fmt = sampleFmt?.trim()?.lowercase()?.removeSuffix("p") ?: return null
            return when (fmt) {
                "u8" -> 8
                "s16" -> 16
                "s24" -> 24
                "s32", "flt" -> 32
                "s64", "dbl" -> 64
                else -> null
            }
        }

        private fun bitDepthFromCodec(rawCodec: String): Int? {
            val c = rawCodec.lowercase()
            return when {
                "s16" in c || "u16" in c -> 16
                "s24" in c || "u24" in c -> 24
                "s32" in c || "f32" in c -> 32
                "u8" in c || "s8" in c -> 8
                else -> null
            }
        }

        private fun parseChannels(field: String): Int? {
            val lower = field.lowercase().substringBefore('(').trim()
            return when {
                lower == "mono" -> 1
                lower == "stereo" || lower == "downmix" -> 2
                lower == "2.1" || lower == "3.0" -> 3
                lower == "quad" || lower == "4.0" -> 4
                lower == "5.0" -> 5
                lower.startsWith("5.1") -> 6
                lower.startsWith("6.1") -> 7
                lower.startsWith("7.1") -> 8
                else -> CHANNELS_NUM.find(lower)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
            }
        }

        private fun splitAudioFields(detail: String): List<String> {
            val out = ArrayList<String>(6)
            var depth = 0
            var start = 0
            for (i in detail.indices) {
                when (detail[i]) {
                    '(' -> depth++
                    ')' -> if (depth > 0) depth--
                    ',' -> if (depth == 0) {
                        out += detail.substring(start, i)
                        start = i + 1
                    }
                }
            }
            if (start <= detail.length) out += detail.substring(start)
            return out
        }

        /** How long effects must stay put before a playing stream is restarted with them. */
        private const val RESTART_SETTLE_MS = 220L

        /** How long the outgoing stream's process is kept after its armed fade has ended. */
        private const val OUTGOING_FADE_TAIL_MS = 600L
        private const val EARLY_END_MARGIN_MS = 3_000L
        private const val MAX_EARLY_RETRIES = 2

        private const val TICK_MS = 250L
        private const val WARM_UP_NANOS = 700_000_000L

        /** The clock still this long while playing: buffering. */
        private const val STILL_NANOS = 700_000_000L

        /** Silent this long after opening: a stream that never really opened. */
        private const val OPEN_NANOS = 25_000_000_000L

        /** What follows a status line on the same line: an error ffplay printed straight after it. */
        private val TAIL = Regex("sq=\\s*-?\\d+B\\s*(.*)$")

        /**
         * ffplay's words, fit to show: no stream address (a long signed URL says nothing to a
         * person and should not be shown) and no "[tcp @ 0x…]" source tag.
         */
        internal fun plain(said: String): String = said
            .replace(Regex("^\\[[^\\]]*]\\s*"), "")
            .replace(Regex("(?:https?|tcp|tls)://\\S+?:\\s"), "")
            .replace(Regex("(?:https?|tcp|tls)://\\S+"), "the stream")
            .replace(Regex("^/\\S+?:\\s"), "")
            .trim()

        /** How long an empty queue still plays out (what was decoded) before the stream is starved. */
        private const val STARVED_NANOS = 400_000_000L

        /** The audio queue on a status line, "aq=  416KB". */
        private val QUEUE = Regex("aq=\\s*(\\d+)KB")

        /** ffplay's status line, "  12.34 M-A:  0.000 fd=…": its first number is the clock. */
        private val STATUS = Regex("^\\s*(-?\\d+(?:\\.\\d+)?|nan)\\s+(?:M-A|A-V|M-V)?\\s*:")

        const val MISSING_FFPLAY =
            "native playback needs ffplay from FFmpeg; install ffmpeg (or set VALEN_FFPLAY_BIN)"

        /** `VALEN_FFPLAY_BIN`, else the bundle beside Valen, else `ffplay` from PATH. */
        fun findBinary(): String? {
            System.getenv("VALEN_FFPLAY_BIN")?.takeIf { it.isNotBlank() }?.let { value ->
                val file = File(value)
                if (file.isFile && runnable(file)) return value
            }
            BundledTools.find("ffplay")?.let { return it }
            // Found here rather than through `core.Programs`: this library is also the phone's, and
            // that object lives in core's JVM half, which an APK does not contain.
            val windows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
            val names = if (windows) listOf("ffplay.exe", "ffplay") else listOf("ffplay")
            for (dir in System.getenv("PATH").orEmpty().split(File.pathSeparatorChar)) {
                if (dir.isBlank()) continue
                for (name in names) {
                    val file = File(dir, name)
                    if (file.isFile && runnable(file)) return file.absolutePath
                }
            }
            return null
        }

        /** Windows decides by extension, not by a mode bit. */
        private fun runnable(file: File): Boolean =
            System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true) || file.canExecute()

        /** Seconds as a filter option value. */
        internal fun sec(value: Double): String {
            val text = String.format(java.util.Locale.ROOT, "%.6f", value).trimEnd('0').trimEnd('.')
            return if (text.isEmpty() || text == "-0") "0" else text
        }

        /** Whether an untagged status line carries a real, finite clock (not ffplay's "nan"). */
        internal fun isRealClockLine(clean: String): Boolean {
            val text = STATUS.find(clean)?.groupValues?.get(1) ?: return false
            val value = text.toDoubleOrNull() ?: return false
            return !value.isNaN()
        }

        /**
         * The fallback fade-out process's graph: a seek catches up exactly (trimming to the
         * requested content position, which starts at [streamStartSec] in the container's own
         * timestamps) so it never starts on an earlier keyframe and rewinds the song.
         */
        internal fun fadeOutGraph(
            base: String?,
            startMs: Long,
            streamStartSec: Double,
            overlapMs: Long,
            speed: Double = 1.0,
        ): String? {
            val prefix = mutableListOf<String>()
            if (startMs > 0 && streamStartSec.isFinite()) {
                prefix += "atrim=start=${sec(startMs / 1000.0 + streamStartSec)}"
            }
            prefix += "asetpts=PTS-STARTPTS"
            val rate = speed.coerceAtLeast(0.01)
            val suffix = listOf(
                "afade=t=out:st=0:d=${sec((overlapMs / 1000.0) / rate)}:curve=qsin",
            )
            return wrapAudioGraph(base, prefix, suffix)
        }

        /**
         * Wraps a base FFmpeg `-af` graph ([base], `[in]...[out]` or null) with [prefix] filters
         * before it and [suffix] filters after it, keeping complex graphs valid. When [base] is
         * null the result is a plain filter chain.
         */
        internal fun wrapAudioGraph(base: String?, prefix: List<String>, suffix: List<String>): String? {
            val pre = prefix.filter { it.isNotBlank() }.joinToString(",")
            val post = suffix.filter { it.isNotBlank() }.joinToString(",")
            if (pre.isEmpty() && post.isEmpty()) return base
            val b = base?.trim().orEmpty()
            if (b.isEmpty()) return listOf(pre, post).filter { it.isNotEmpty() }.joinToString(",").ifEmpty { null }
            var graph = b
            if (pre.isNotEmpty()) {
                graph = if (graph.startsWith("[in]")) {
                    "[in]$pre[vpre];[vpre]" + graph.removePrefix("[in]")
                } else {
                    "[in]$pre[vpre];[vpre]$graph"
                }
            }
            if (post.isNotEmpty()) {
                graph = if (graph.endsWith("[out]")) {
                    graph.removeSuffix("[out]") + "[vpost];[vpost]$post[out]"
                } else {
                    graph + "[vpost];[vpost]$post[out]"
                }
            }
            return graph
        }

        /**
         * Appends [extra] to an FFmpeg `-af` filtergraph, injecting it before a trailing `[out]`
         * pad when present so complex `[in]...[out]` graphs remain valid.
         */
        internal fun appendAudioFilter(base: String?, extra: String): String {
            val trimmed = base?.trim().orEmpty()
            if (trimmed.isEmpty()) return extra
            return if (trimmed.endsWith("[out]")) {
                "${trimmed.removeSuffix("[out]")},$extra[out]"
            } else {
                "$trimmed,$extra"
            }
        }

        /** Labels fallback `ffplay` streams as Valen (music role) on PipeWire / PulseAudio Linux. */
        internal fun applyDefaultLinuxAudioIdentity(env: MutableMap<String, String>) {
            if (!System.getProperty("os.name").orEmpty().lowercase().contains("linux")) return
            env.putIfAbsent("SDL_APP_NAME", "Valen")
            env.putIfAbsent("PULSE_PROP_application.name", "Valen")
            env.putIfAbsent("PULSE_PROP_application.id", "app.valen")
            env.putIfAbsent("PULSE_PROP_application.icon_name", "valen")
            env.putIfAbsent("PULSE_PROP_media.role", "music")
            env.putIfAbsent(
                "PIPEWIRE_PROPS",
                "{ application.name = Valen application.icon-name = valen application.id = app.valen media.role = Music }",
            )
        }
    }
}
