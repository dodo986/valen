/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.decodeToImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.window.application
import app.valen.core.LyricsState
import app.valen.core.PipClientMessage
import app.valen.core.PipHostMessage
import app.valen.core.PipLyricsStatus
import app.valen.core.PipProtocol
import app.valen.core.PipState
import app.valen.core.PlatformDirs
import app.valen.core.PlaybackCoordinator
import app.valen.core.PlaylistManager
import app.valen.core.Track
import app.valen.core.recordingKey
import app.valen.ui.artwork.configureArtworkLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

internal const val MINI_PLAYER_FLAG = "--mini-player"
internal const val ENV_MINI_MODE = "VALEN_MINI_MODE"
internal const val ENV_MINI_PORT = "VALEN_MINI_PORT"
internal const val ENV_MINI_TOKEN = "VALEN_MINI_TOKEN"

/**
 * Hosts the Picture-in-Picture mini player in a dedicated child OS process, connected to the main
 * Valen process over an authenticated loopback-only TCP stream (`127.0.0.1`).
 *
 * Running the mini player in its own OS process gives each window its own X11/Wayland connection,
 * `awtLock`, AWT EDT, and Skiko `LinuxOpenGLRedrawer` — universally eliminating cross-window
 * compositor frame-callback / DRI3 `glXSwapBuffers` stalls across every Linux Wayland/X11
 * compositor (Niri, Hyprland, Sway, GNOME, KDE, XFCE, i3) and Windows virtual desktops.
 */
internal class MiniPlayerProcessHost(
    private val coordinator: PlaybackCoordinator,
    private val playlists: PlaylistManager,
    private val scope: CoroutineScope,
    private val onRestoreMain: () -> Unit,
    private val onClosed: () -> Unit,
    private val launcher: (port: Int, token: String) -> Process = { port, token ->
        val command = buildMiniPlayerCommand()
        val logFile = PlatformDirs.cache.resolve("mini-player.log").toFile().also { it.parentFile?.mkdirs() }
        val banner = "valen[mini]: launching ${command.joinToString(" ")} (port=$port)\n"
        System.err.print(banner)
        runCatching { logFile.writeText(banner) }
        ProcessBuilder(command).apply {
            environment().remove("_JPACKAGE_LAUNCHER")
            environment()[ENV_MINI_MODE] = "1"
            environment()[ENV_MINI_PORT] = port.toString()
            environment()[ENV_MINI_TOKEN] = token
            redirectErrorStream(true)
            redirectOutput(ProcessBuilder.Redirect.appendTo(logFile))
        }.start()
    },
) : AutoCloseable {
    private val lock = Any()
    private var session: ActiveSession? = null

    val isOpen: Boolean
        get() = synchronized(lock) { session != null }

    fun open(): Boolean = synchronized(lock) {
        if (session != null) return true
        val started = runCatching { startSession() }
            .onFailure { t ->
                val msg = "valen[mini]: could not launch mini player process: ${t.javaClass.simpleName}: ${t.message}\n"
                System.err.print(msg)
                t.printStackTrace(System.err)
                runCatching {
                    val logFile = PlatformDirs.cache.resolve("mini-player.log").toFile()
                    logFile.parentFile?.mkdirs()
                    logFile.appendText(msg + t.stackTraceToString() + "\n")
                }
            }
            .getOrNull() ?: return false
        session = started
        true
    }

    override fun close() {
        val active = synchronized(lock) {
            val s = session
            session = null
            s
        }
        active?.stop(notifyClosed = false)
    }

    fun toggle(): Boolean = synchronized(lock) {
        if (session != null) {
            val s = session
            session = null
            s?.stop(notifyClosed = true)
            false
        } else {
            open()
        }
    }

    private fun startSession(): ActiveSession {
        val token = randomToken()
        val server = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
        val port = server.localPort
        val process = try {
            launcher(port, token)
        } catch (t: Throwable) {
            runCatching { server.close() }
            throw t
        }
        val active = ActiveSession(server, process, token)
        active.start()
        return active
    }

    private inner class ActiveSession(
        private val server: ServerSocket,
        private val process: Process,
        private val token: String,
    ) {
        private val stopped = AtomicBoolean(false)
        private val writeLock = Any()
        @Volatile private var writer: BufferedWriter? = null
        @Volatile private var clientSocket: Socket? = null
        private val jobsLock = Any()
        private val jobs = mutableListOf<Job>()
        private val lyricsRetryNonce = MutableStateFlow(0)
        private val videoCache = MutableStateFlow<Pair<String?, String?>>(null to null)
        private val lyricsCache = MutableStateFlow(LyricsBundle(null, PipLyricsStatus.MISSING, null, null, null))

        fun start() {
            // Monitor OS process exit so WM close (Alt+F4 / Mod+Q) cleanly updates main UI state.
            process.onExit().whenComplete { _, _ ->
                detachAndNotify()
            }

            // Accept authenticated loopback client.
            val acceptJob = scope.launch(Dispatchers.IO) {
                try {
                    server.soTimeout = 15_000
                    val socket = server.accept()
                    socket.tcpNoDelay = true
                    clientSocket = socket
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                    val out = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8))
                    val firstLine = reader.readLine()
                    val auth = firstLine?.let { runCatching { PipProtocol.decodeClient(it) }.getOrNull() }
                    if (auth == null || auth.type != PipProtocol.TYPE_AUTH || auth.token != token) {
                        System.err.println("valen[mini]: invalid IPC auth handshake")
                        runCatching { socket.close() }
                        stop(notifyClosed = true)
                        return@launch
                    }
                    synchronized(writeLock) { writer = out }
                    startStatePublisher()
                    while (!stopped.get()) {
                        val line = reader.readLine() ?: break
                        val msg = runCatching { PipProtocol.decodeClient(line) }.getOrNull() ?: continue
                        handleClientCommand(msg)
                    }
                } catch (t: Throwable) {
                    if (!stopped.get()) {
                        System.err.println("valen[mini]: host IPC loop ended: ${t.javaClass.simpleName}: ${t.message}")
                    }
                } finally {
                    detachAndNotify()
                }
            }
            addJob(acceptJob)
        }

        private fun addJob(job: Job) {
            synchronized(jobsLock) {
                if (stopped.get()) job.cancel() else jobs += job
            }
        }

        private fun startStatePublisher() {
            // Resolve lyrics once per track via coordinator's shared LyricsBook (and translations).
            addJob(scope.launch(Dispatchers.IO) {
                coordinator.nowPlaying
                    .map { it?.track }
                    .distinctUntilChanged { a, b -> a?.key == b?.key }
                    .collectLatest { track ->
                        lyricsRetryNonce.collectLatest { attempt ->
                            if (track == null) {
                                lyricsCache.value = LyricsBundle(null, PipLyricsStatus.MISSING, null, null, null)
                                pushSnapshot()
                                return@collectLatest
                            }
                            val known = if (attempt == 0) coordinator.lyrics.known(track) else null
                            lyricsCache.value = known.toBundle(track.key, null)
                            pushSnapshot()
                            val resolved = coordinator.lyrics.lyricsFor(track, again = attempt > 0)
                            val lang = coordinator.settings.value.lyricsTranslateLang
                            val translator = coordinator.lyricsTranslator
                            val translations = if (resolved is LyricsState.Found && !lang.isNullOrBlank() && translator != null) {
                                runCatching {
                                    translator.translate(resolved.lyrics.lines.map { it.text }, lang, cacheKey = "${track.key}|$lang")
                                }.getOrNull()
                            } else null
                            lyricsCache.value = resolved.toBundle(track.key, translations)
                            pushSnapshot()
                        }
                    }
            })

            // Resolve music video URL once per track when enabled.
            addJob(scope.launch(Dispatchers.IO) {
                coordinator.nowPlaying
                    .map { it?.track }
                    .distinctUntilChanged { a, b -> a?.key == b?.key }
                    .collectLatest { track ->
                        videoCache.value = track?.key to null
                        val resolver = coordinator.videoResolver
                        if (track != null && resolver != null && coordinator.settings.value.nowPlayingMusicVideo) {
                            delay(450L)
                            val stream = runCatching { resolver.resolveVideo(track) }.getOrNull()
                            videoCache.value = track.key to stream?.url
                            pushSnapshot()
                        }
                    }
            })

            // Stream playback snapshots: send lightweight position ticks when only position/playback flags change.
            addJob(scope.launch(Dispatchers.IO) {
                var lastTrackKey: String? = null
                coordinator.snapshot.collect { snap ->
                    val key = snap?.track?.key
                    if (key != lastTrackKey) {
                        lastTrackKey = key
                        pushSnapshot()
                    } else if (snap != null) {
                        sendHost(
                            PipHostMessage(
                                type = PipProtocol.TYPE_POSITION,
                                positionMs = snap.positionMs,
                                durationMs = snap.durationMs,
                                isPlaying = snap.isPlaying,
                                isBuffering = snap.isBuffering,
                            ),
                        )
                    }
                }
            })
            addJob(scope.launch(Dispatchers.IO) {
                coordinator.settings.collect { pushSnapshot() }
            })
            addJob(scope.launch(Dispatchers.IO) {
                playlists.library.playlists.collect { pushSnapshot() }
            })
            addJob(scope.launch(Dispatchers.IO) {
                coordinator.sound.collect { pushSnapshot() }
            })
            pushSnapshot()
        }

        private fun buildState(): PipState {
            val snap = coordinator.snapshot.value
            val track = snap?.track
            val settings = coordinator.settings.value
            val liked = track != null && playlists.library.playlists.value
                .firstOrNull { it.isLiked }?.tracks?.any { it.key == track.key } == true
            val recKey = track?.let { recordingKey(it.title, it.artist) }.orEmpty()
            val offsetMs = if (recKey.isNotEmpty()) settings.lyricsOffsetsMs[recKey] ?: 0L else 0L
            val ly = lyricsCache.value.takeIf { it.trackKey == track?.key }
            val videoUrl = videoCache.value.takeIf { it.first == track?.key }?.second
            return PipState(
                track = track,
                isPlaying = snap?.isPlaying == true,
                isBuffering = snap?.isBuffering == true,
                canSkip = snap?.canSkip != false,
                positionMs = snap?.positionMs ?: 0L,
                durationMs = snap?.durationMs ?: track?.durationMs ?: 0L,
                playbackRate = coordinator.currentRate(),
                volume = settings.volume,
                liked = liked,
                followCover = settings.coverColour,
                colorPreset = settings.colorPreset,
                musicVideoEnabled = settings.nowPlayingMusicVideo,
                videoUrl = videoUrl,
                lyricsStatus = ly?.status ?: if (track == null) PipLyricsStatus.MISSING else PipLyricsStatus.LOOKING,
                lyrics = ly?.lyrics,
                lyricsTranslations = ly?.translations,
                lyricsError = ly?.error,
                lyricsOffsetMs = offsetMs,
                lyricsMarks = settings.lyricsMarks,
                lyricsPenFrequency = settings.lyricsPenFrequency,
                lyricsMotion = settings.lyricsMotion,
            )
        }

        private fun pushSnapshot() {
            if (stopped.get()) return
            sendHost(PipHostMessage(PipProtocol.TYPE_STATE, buildState()))
        }

        private fun sendHost(message: PipHostMessage) {
            val line = PipProtocol.encodeHost(message)
            synchronized(writeLock) {
                val out = writer ?: return
                runCatching {
                    out.write(line)
                    out.newLine()
                    out.flush()
                }
            }
        }

        private fun handleClientCommand(msg: PipClientMessage) {
            when (msg.type) {
                PipProtocol.TYPE_TOGGLE -> scope.launch { coordinator.toggle() }
                PipProtocol.TYPE_PREVIOUS -> scope.launch { coordinator.previous() }
                PipProtocol.TYPE_NEXT -> scope.launch { coordinator.next() }
                PipProtocol.TYPE_SEEK -> msg.positionMs?.let { pos -> scope.launch { coordinator.seek(pos) } }
                PipProtocol.TYPE_VOLUME -> msg.volume?.let { v -> scope.launch { coordinator.setVolume(v.coerceIn(0f, 1f)) } }
                PipProtocol.TYPE_LIKE -> {
                    val track = coordinator.nowPlaying.value?.track ?: return
                    scope.launch { playlists.library.toggleLiked(track) }
                }
                PipProtocol.TYPE_RETRY_LYRICS -> lyricsRetryNonce.value++
                PipProtocol.TYPE_RESTORE -> {
                    onRestoreMain()
                    stop(notifyClosed = true)
                }
                PipProtocol.TYPE_CLOSE -> stop(notifyClosed = true)
            }
        }

        private fun detachAndNotify() {
            val wasActive = synchronized(lock) {
                if (session === this) {
                    session = null
                    true
                } else false
            }
            stop(notifyClosed = wasActive)
        }

        fun stop(notifyClosed: Boolean) {
            if (!stopped.compareAndSet(false, true)) return
            sendHost(PipHostMessage(PipProtocol.TYPE_CLOSE))
            synchronized(jobsLock) {
                jobs.forEach { it.cancel() }
                jobs.clear()
            }
            synchronized(writeLock) {
                runCatching { writer?.close() }
                writer = null
            }
            runCatching { clientSocket?.close() }
            runCatching { server.close() }
            if (process.isAlive) {
                runCatching {
                    if (!process.waitFor(400, TimeUnit.MILLISECONDS)) {
                        process.destroy()
                    }
                }
            }
            if (notifyClosed) onClosed()
        }
    }

    private data class LyricsBundle(
        val trackKey: String?,
        val status: PipLyricsStatus,
        val lyrics: app.valen.core.Lyrics?,
        val translations: List<String>?,
        val error: String?,
    )

    private fun LyricsState?.toBundle(trackKey: String, translations: List<String>?): LyricsBundle = when (this) {
        null, LyricsState.Looking -> LyricsBundle(trackKey, PipLyricsStatus.LOOKING, null, null, null)
        is LyricsState.Found -> LyricsBundle(trackKey, PipLyricsStatus.FOUND, lyrics, translations, null)
        LyricsState.Missing -> LyricsBundle(trackKey, PipLyricsStatus.MISSING, null, null, null)
        is LyricsState.Failed -> LyricsBundle(trackKey, PipLyricsStatus.FAILED, null, null, reason)
    }

    internal companion object {
        private val rng = SecureRandom()

        fun randomToken(): String {
            val bytes = ByteArray(16)
            rng.nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        /**
         * Builds the OS command to spawn the isolated `--mini-player` companion process.
         * Works identically across packaged AppImage / .deb / Windows .exe launchers and
         * development `./gradlew :app-desktop:run` invocations.
         */
        fun buildMiniPlayerCommand(
            currentExecutable: String? = ProcessHandle.current().info().command().orElse(null),
            appDir: String? = System.getenv("APPDIR"),
            appImage: String? = System.getenv("APPIMAGE"),
            jpackageAppPath: String? = System.getProperty("jpackage.app-path"),
            javaHome: String? = System.getProperty("java.home"),
            classPath: String? = System.getProperty("java.class.path"),
            skikoLibraryPath: String? = System.getProperty("skiko.library.path"),
            isWindows: Boolean = PlatformDirs.isWindows,
        ): List<String> {
            // 1. Inside an AppImage, prefer $APPDIR/bin/Valen (reuses the mounted SquashFS directly
            //    without remounting FUSE), else $APPIMAGE itself. Pass zero CLI args: jpackage
            //    re-launchers can misparse `--...` flags as JVM options when spawned from a parent
            //    jpackage process; the child detects mini-player mode via `VALEN_MINI_MODE=1`.
            if (!isWindows) {
                val mountedBin = appDir?.takeIf { it.isNotBlank() }?.let { File(it, "bin/Valen") }
                if (mountedBin != null && mountedBin.isFile && mountedBin.canExecute()) {
                    return listOf(mountedBin.absolutePath)
                }
            }
            // 2. jpackage sets jpackage.app-path to the exact native Valen launcher on Linux & Windows.
            val jpkg = jpackageAppPath?.takeIf { it.isNotBlank() }?.let(::File)
            if (jpkg != null && jpkg.isFile && jpkg.canExecute()) {
                return listOf(jpkg.absolutePath)
            }
            // 3. ProcessHandle executable (when it is a native Valen binary, not java).
            val exe = currentExecutable?.takeIf { it.isNotBlank() }
            val baseName = exe?.substringAfterLast('/')?.substringAfterLast('\\')?.lowercase().orEmpty()
            val isJavaLauncher = baseName == "java" || baseName == "java.exe" || baseName == "javaw" || baseName == "javaw.exe"

            if (exe != null && !isJavaLauncher) {
                return listOf(exe)
            }
            // 4. Fallback to APPIMAGE file directly if /proc/self/exe was unavailable.
            if (!isWindows) {
                val ai = appImage?.takeIf { it.isNotBlank() }?.let(::File)
                if (ai != null && ai.isFile && ai.canExecute()) {
                    return listOf(ai.absolutePath)
                }
            }

            val javaBin = resolveJavaBinary(exe, javaHome, isWindows)
            val cmd = mutableListOf(javaBin)
            if (!isWindows) {
                cmd += "--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED"
            }
            cmd += "-Dsun.awt.noerasebackground=true"
            cmd += "-Dsun.java2d.pmoffscreen=false"
            cmd += "-XX:+UseG1GC"
            cmd += "-Xms16m"
            cmd += "-Xmx128m"
            if (!skikoLibraryPath.isNullOrBlank()) {
                cmd += "-Dskiko.library.path=$skikoLibraryPath"
            }
            if (!classPath.isNullOrBlank()) {
                cmd += "-cp"
                cmd += classPath
            }
            cmd += "app.valen.desktop.MainKt"
            return cmd
        }

        private fun resolveJavaBinary(currentExe: String?, javaHome: String?, isWindows: Boolean): String {
            if (isWindows && currentExe != null && currentExe.endsWith("java.exe", ignoreCase = true)) {
                val javaw = File(File(currentExe).parentFile, "javaw.exe")
                if (javaw.isFile) return javaw.absolutePath
            }
            if (!currentExe.isNullOrBlank()) return currentExe
            val binName = if (isWindows) "javaw.exe" else "java"
            if (!javaHome.isNullOrBlank()) {
                val candidate = File(File(javaHome, "bin"), binName)
                if (candidate.isFile) return candidate.absolutePath
            }
            return binName
        }
    }
}

/**
 * Entry point for the isolated `--mini-player` companion process.
 * Connects back to the main Valen process over loopback IPC and renders [MiniPlayerWindow] in its
 * own AWT/Skiko/OpenGL context. Exits immediately when closed or when the main process disconnects.
 */
internal fun runMiniPlayerProcess() {
    try {
        runMiniPlayerProcessInner()
    } catch (t: Throwable) {
        System.err.println("valen[mini]: fatal error in mini player process: ${t.javaClass.simpleName}: ${t.message}")
        t.printStackTrace(System.err)
        exitProcess(1)
    }
}

private fun runMiniPlayerProcessInner() {
    val port = System.getenv(ENV_MINI_PORT)?.toIntOrNull()
    val token = System.getenv(ENV_MINI_TOKEN)
    if (port == null || port !in 1..65535 || token.isNullOrBlank()) {
        System.err.println("valen: mini player missing IPC connection parameters")
        exitProcess(1)
    }

    X11WindowSizing.prepareBeforeWindow()
    DesktopWindowBackground.installDefaults()
    val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
    configureArtworkLoader(http)

    val socket = try {
        Socket(InetAddress.getLoopbackAddress(), port).apply { tcpNoDelay = true }
    } catch (e: Throwable) {
        System.err.println("valen: mini player could not connect to main process: ${e.message}")
        exitProcess(1)
    }

    val writeLock = Any()
    val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8))
    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))

    fun send(msg: PipClientMessage) {
        val line = PipProtocol.encodeClient(msg)
        synchronized(writeLock) {
            runCatching {
                writer.write(line)
                writer.newLine()
                writer.flush()
            }
        }
    }

    send(PipClientMessage(PipProtocol.TYPE_AUTH, token = token))

    val stateFlow = MutableStateFlow(PipState())
    val beatTap = DesktopAudioBeatTap()
    val closed = AtomicBoolean(false)
    val ipcScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun teardownAndExit() {
        if (!closed.compareAndSet(false, true)) return
        beatTap.dispose()
        ipcScope.cancel()
        runCatching { socket.close() }
        runCatching { http.dispatcher.executorService.shutdown() }
        runCatching { http.connectionPool.evictAll() }
        exitProcess(0)
    }

    application {
        var alive by remember { mutableStateOf(true) }
        val boundsFile = remember { PlatformDirs.config.resolve("mini-player.json").toFile() }
        val windowIcon = remember {
            (Thread.currentThread().contextClassLoader ?: ClassLoader.getSystemClassLoader())
                .getResourceAsStream("valen.png")
                ?.use { it.readBytes().decodeToImageBitmap() }
                ?.let(::BitmapPainter)
        }

        LaunchedEffect(Unit) {
            ipcScope.launch {
                try {
                    while (!closed.get()) {
                        val line = reader.readLine() ?: break
                        val msg = runCatching { PipProtocol.decodeHost(line) }.getOrNull() ?: continue
                        when (msg.type) {
                            PipProtocol.TYPE_STATE -> msg.state?.let { stateFlow.value = it }
                            PipProtocol.TYPE_POSITION -> {
                                val cur = stateFlow.value
                                stateFlow.value = cur.copy(
                                    positionMs = msg.positionMs ?: cur.positionMs,
                                    durationMs = msg.durationMs ?: cur.durationMs,
                                    isPlaying = msg.isPlaying ?: cur.isPlaying,
                                    isBuffering = msg.isBuffering ?: cur.isBuffering,
                                )
                            }
                            PipProtocol.TYPE_CLOSE -> break
                        }
                    }
                } catch (t: Throwable) {
                    if (!closed.get()) {
                        System.err.println("valen[mini]: client IPC loop ended: ${t.javaClass.simpleName}: ${t.message}")
                    }
                } finally {
                    javax.swing.SwingUtilities.invokeLater {
                        alive = false
                        exitApplication()
                    }
                }
            }
        }

        if (alive) {
            androidx.compose.runtime.CompositionLocalProvider(app.valen.ui.components.LocalAudioBeat provides beatTap) {
                MiniPlayerWindow(
                    stateFlow = stateFlow,
                    boundsFile = boundsFile,
                    icon = windowIcon,
                    onToggle = { send(PipClientMessage(PipProtocol.TYPE_TOGGLE)) },
                    onPrevious = { send(PipClientMessage(PipProtocol.TYPE_PREVIOUS)) },
                    onNext = { send(PipClientMessage(PipProtocol.TYPE_NEXT)) },
                    onSeek = { pos -> send(PipClientMessage(PipProtocol.TYPE_SEEK, positionMs = pos)) },
                    onSetVolume = { v -> send(PipClientMessage(PipProtocol.TYPE_VOLUME, volume = v)) },
                    onToggleLike = { send(PipClientMessage(PipProtocol.TYPE_LIKE)) },
                    onRetryLyrics = { send(PipClientMessage(PipProtocol.TYPE_RETRY_LYRICS)) },
                    onRestoreMain = {
                        send(PipClientMessage(PipProtocol.TYPE_RESTORE))
                        alive = false
                        exitApplication()
                    },
                    onClose = {
                        send(PipClientMessage(PipProtocol.TYPE_CLOSE))
                        alive = false
                        exitApplication()
                    },
                )
            }
        }
    }

    teardownAndExit()
}
