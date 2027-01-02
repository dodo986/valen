/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.desktop

import app.valen.ui.KeyShortcuts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.decodeToImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.runtime.collectAsState
import app.valen.core.PlaybackCoordinator
import app.valen.core.PlaylistCatalog
import app.valen.core.PlaylistLibrary
import app.valen.core.PlaylistManager
import app.valen.core.PlaylistStore
import app.valen.core.PlatformDirs
import app.valen.core.ProviderId
import app.valen.core.SessionState
import app.valen.core.ListeningStats
import app.valen.core.ListeningStore
import app.valen.core.SettingsStore
import app.valen.core.Track
import app.valen.core.distinctRecordings
import app.valen.host.desktop.ChromeLauncher
import app.valen.host.desktop.DesktopAwake
import app.valen.host.desktop.DesktopHosts
import app.valen.host.desktop.DiscordPresence
import app.valen.host.desktop.MprisService
import app.valen.host.desktop.TrayCommand
import app.valen.host.desktop.WindowsAudioSession
import app.valen.host.desktop.WindowsMediaControls
import app.valen.ui.Route
import app.valen.ui.ValenApp
import app.valen.ui.artwork.configureArtworkLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.system.exitProcess

/**
 * Valen on the desktop: one private Chrome for the three services, the one queue behind
 * `PlaybackCoordinator`, the media keys and the desktop's media widget through MPRIS, and the
 * Compose window that shows `:ui`.
 *
 * The command line is for development and the screenshot pass only (see [Cli]).
 */
fun main(args: Array<String>) {
    if (args.contains(MINI_PLAYER_FLAG) || System.getenv(ENV_MINI_MODE) == "1") {
        runMiniPlayerProcess()
        return
    }
    val cli = try {
        Cli.parse(args)
    } catch (e: IllegalArgumentException) {
        System.err.println("valen: ${e.message}")
        return
    }
    if (cli.help) {
        println(Cli.USAGE)
        return
    }
    if (cli.screenshot != null) {
        screenshotRun(cli)
        return
    }
    // Only one windowed Valen at a time: two copies would share the Chrome profile, the
    // DevTools port and the media session. Re-launching activates the existing window instead.
    // Screenshot runs stay independent.
    if (!SingleInstance.claim(playRaw = cli.play?.raw)) return
    windowRun(cli)
}

/** The packaged app icon (`valen.png`, at the app-desktop resources root). */
private fun appIconStream(): java.io.InputStream? =
    (Thread.currentThread().contextClassLoader ?: ClassLoader.getSystemClassLoader())
        .getResourceAsStream("valen.png")

/** The normal app: a window, the services, MPRIS. */
private fun windowRun(cli: Cli) {
    X11WindowSizing.prepareBeforeWindow()
    DesktopWindowBackground.installDefaults()
    // The dock and overview find Valen's entry and icon in the user's XDG folders when the
    // running copy is an AppImage or app image the desktop never integrated. A .deb installs
    // its own, so nothing is written there.
    runCatching {
        LinuxDesktop.ensureInstalled(icon = appIconStream()?.use { it.readBytes() })
    }.onFailure {
        System.err.println("valen: could not install the desktop entry: ${it.message}")
    }
    PlatformDirs.migrateLegacyWindowsData()
    val settings = settingsStore(async = true)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
    configureArtworkLoader(http)
    val hosts = DesktopHosts(scope, chrome = ChromeLauncher(sharedHttp = http), http = http)
    // Restart after an update closes Valen the usual way; the window's scope fills this in.
    val quit = AtomicReference<() -> Unit> {}
    val updater = desktopUpdater(scope, http) { javax.swing.SwingUtilities.invokeLater { quit.get()() } }
    val shutdownNow = AtomicReference<() -> Unit> {}

    application {
        var boot: Boot? by remember { mutableStateOf(null) }
        var status: String by remember { mutableStateOf("Starting Valen…") }
        val boundsFile = remember { PlatformDirs.config.resolve("window.json").toFile() }
        val savedBounds = remember { loadWindowBounds(boundsFile) }
        val windowState = rememberWindowState(
            size = DpSize(
                (savedBounds?.width ?: cli.width.toFloat()).dp,
                (savedBounds?.height ?: cli.height.toFloat()).dp,
            ),
            position = if (savedBounds?.x != null && savedBounds.y != null) {
                WindowPosition.Absolute(savedBounds.x.dp, savedBounds.y.dp)
            } else {
                WindowPosition.PlatformDefault
            },
        )
        val closed = remember { AtomicBoolean(false) }
        var tray: DesktopTray? by remember { mutableStateOf(null) }
        var visible by remember { mutableStateOf(true) }
        var miniPlayerOpen by remember { mutableStateOf(false) }
        val miniHostRef = remember { AtomicReference<MiniPlayerProcessHost?>(null) }
        val restoreMainWindow = remember { AtomicReference<() -> Unit> {} }
        var pendingPlay by remember { mutableStateOf<String?>(null) }
        // The window and tray carry the same icon the packages install (`valen.png`).
        val windowIcon = remember {
            appIconStream()
                ?.use { it.readBytes().decodeToImageBitmap() }
                ?.let(::BitmapPainter)
        }

        fun shutdown() {
            if (!closed.compareAndSet(false, true)) return
            // Stop accepting IPC activations immediately while keeping the OS lock held until
            // teardown finishes, so a rapid relaunch waits cleanly for this copy to exit.
            SingleInstance.beginShutdown()
            miniHostRef.getAndSet(null)?.close()
            miniPlayerOpen = false
            saveWindowBounds(boundsFile, windowState)
            tray?.close()
            tray = null
            // Stop the 250 ms playback ticker and OfflineList before flushing so nothing writes
            // concurrently as the process exits.
            scope.cancel()
            // The last seconds of listening are on disk before anything closes.
            boot?.coordinator?.stats?.flush()
            // The queue and the place in the song, so the next start picks up there.
            boot?.coordinator?.saveSession()
            boot?.coordinator?.flushSettings()
            boot?.mpris?.close()
            boot?.media?.close()
            boot?.awake?.close()
            boot?.sync?.close()
            boot?.providers?.audioServer?.release()
            hosts.close()
            runCatching { http.dispatcher.executorService.shutdown() }
            runCatching { http.connectionPool.evictAll() }
            SingleInstance.release()
        }
        shutdownNow.set(::shutdown)
        quit.set {
            shutdown()
            exitApplication()
        }

        LaunchedEffect(Unit) {
            // No browser at boot: YouTube Music and SoundCloud resolve and play natively. Chrome
            // is Spotify's alone, and starts in the background from buildProviders.
            status = "Starting the players…"
            hosts.refreshNativeSessions()
            val built = buildProvidersOrNothing(hosts, scope, http)
            status = "Starting the player…"
            val presence = DiscordPresence(scope)
            val sync = app.valen.sync.WifiSyncEngine(
                localPlatform = app.valen.core.SyncPlatform.DESKTOP,
                storeFile = PlatformDirs.data.resolve("sync.json").toFile(),
                profileDir = PlatformDirs.data.resolve("profile").toFile(),
                scope = scope,
            )
            val coordinator = PlaybackCoordinator(
                built.providers, scope, settings,
                stats = ListeningStats(listeningStore(async = true)),
                lyrics = desktopLyrics(built.providers, http),
                offline = built.shelf,
                presence = presence,
                version = ValenBuild.VERSION,
                updates = updater.updates,
                signInPrompt = hosts.signInPrompt,
                trackInfo = app.valen.providers.lyrics.AggregatedTrackInfoCatalog(http),
                lyricsTranslator = app.valen.providers.lyrics.GoogleLyricsTranslator(http),
                autoEq = app.valen.audio.AutoEqRepository(PlatformDirs.cache.resolve("autoeq").toFile(), http),
                scrobble = app.valen.audio.scrobble.ScrobbleTimer(
                    client = app.valen.audio.scrobble.Audioscrobbler(http),
                    configFile = PlatformDirs.config.resolve("scrobble.json").toFile(),
                    queue = app.valen.audio.scrobble.ScrobbleQueue(PlatformDirs.data.resolve("scrobble-queue.json").toFile()),
                    scope = scope,
                ),
                backup = app.valen.core.FileBackupController(
                    configDir = PlatformDirs.config.toFile(),
                    dataDir = PlatformDirs.data.toFile(),
                    defaultArchive = PlatformDirs.downloads.resolve("valen-backup.zip").toFile(),
                ),
                cast = app.valen.audio.cast.LanCastController(http, scope),
                videoResolver = app.valen.audio.YoutubeVideoResolver(http),
                sync = sync,
                lyricsRomanizer = app.valen.providers.lyrics.HybridLyricsRomanizer(http),
                sponsorBlock = app.valen.audio.SponsorBlockClient(http),
                radio = app.valen.audio.RadioBrowserClient(http),
                folders = built.localProvider,
                tagEditor = app.valen.audio.TagEditorService(http),
            )
            // Hibernate headless Spotify Chrome reactively when idle for 3 min or 60 s after another provider starts.
            val spotifyRetrying = built.providers.firstOrNull { it.id == ProviderId.SPOTIFY } as? RetryingProvider
            if (spotifyRetrying != null) {
                scope.launch {
                    var hibernateJob: kotlinx.coroutines.Job? = null
                    coordinator.nowPlaying
                        .map { snap -> (snap?.track?.provider) to (snap?.isPlaying == true) }
                        .distinctUntilChanged()
                        .collect { (active, isPlaying) ->
                            hibernateJob?.cancel()
                            hibernateJob = null
                            if (!(isPlaying && active == ProviderId.SPOTIFY)) {
                                val otherPlaying = isPlaying && active != null && active != ProviderId.SPOTIFY
                                val waitMs = if (otherPlaying) 62_000L else 182_000L
                                hibernateJob = launch {
                                    delay(waitMs)
                                    val cur = coordinator.nowPlaying.value
                                    val curOther = cur?.isPlaying == true && cur.track?.provider != null && cur.track?.provider != ProviderId.SPOTIFY
                                    spotifyRetrying.hibernateIfIdle(otherPlaying = curOther)
                                }
                            } else if (PlatformDirs.isWindows) {
                                // Merge Chrome's Spotify audio session into Valen's single Windows Volume Mixer entry.
                                launch(Dispatchers.IO) {
                                    delay(600L)
                                    WindowsAudioSession.unifySessions(WindowsAudioSession.collectValenPids(hosts.chrome.browserPid))
                                    delay(1_800L)
                                    WindowsAudioSession.unifySessions(WindowsAudioSession.collectValenPids(hosts.chrome.browserPid))
                                }
                            }
                        }
                }
            }
            updater.follow(coordinator)
            val playlists = buildPlaylists(built, coordinator, scope, async = true, http = http)
            sync.attach(coordinator, playlists.library)
            presence.start(coordinator)
            // MPRIS is a Linux bus name: Windows has no session bus, so there the media controls
            // are Windows' own (SMTC), opened on the window once it exists (below).
            val windows = app.valen.core.PlatformDirs.isWindows
            val mpris = if (!windows) MprisService(coordinator, scope) else null
            if (mpris != null && !mpris.start()) {
                System.err.println("valen: MPRIS unavailable: ${mpris.lastError}")
            }
            val media = if (windows) WindowsMediaControls(coordinator, scope) else null
            val awake = DesktopAwake(scope).also { it.start(coordinator) }

            // Spotify is warmed in the background (its browser is headless); its tile reports the
            // outcome, so a placeholder reason is not worth a line at every start.
            built.failures.filterKeys { it != ProviderId.SPOTIFY }
                .forEach { (id, reason) -> System.err.println("valen: ${id.label} unavailable: $reason") }
            boot = Boot(coordinator, playlists, mpris, media, awake, built, sync)
        }

        // Every key nothing in the window took: Valen's shortcuts.
        val keys = remember { KeyShortcuts() }
        val snap by (boot?.coordinator?.snapshot?.collectAsState() ?: remember { mutableStateOf(null) })
        val dynamicTitle = snap?.track?.let { t -> "${t.title} - ${t.artist} · Valen" } ?: "Valen"
        Window(
            onCloseRequest = {
                if (tray?.available == true || miniPlayerOpen) visible = false else quit.get()()
            },
            visible = visible,
            state = windowState,
            title = dynamicTitle,
            icon = windowIcon,
            onKeyEvent = keys::handle,
        ) {
            fun showWindow() {
                visible = true
                windowState.isMinimized = false
                javax.swing.SwingUtilities.invokeLater {
                    val state = window.extendedState
                    if ((state and java.awt.Frame.ICONIFIED) != 0) {
                        window.extendedState = state and java.awt.Frame.ICONIFIED.inv()
                    }
                    window.isVisible = true
                    window.toFront()
                    window.requestFocus()
                    // Briefly toggle always-on-top so Windows & Linux WMs reliably raise from tray/background.
                    if (!window.isAlwaysOnTop) {
                        window.isAlwaysOnTop = true
                        window.toFront()
                        window.isAlwaysOnTop = false
                    }
                }
            }
            DisposableEffect(window) {
                restoreMainWindow.set(::showWindow)
                SingleInstance.onActivate { playRaw ->
                    showWindow()
                    if (!playRaw.isNullOrBlank()) {
                        val b = boot
                        if (b != null) {
                            scope.launch { runCatching { play(b.coordinator, Cli.PlayRequest.parse(playRaw)) } }
                        } else {
                            pendingPlay = playRaw
                        }
                    }
                }
                val detach = X11WindowSizing.attachSyncWatcher(window)
                DesktopWindowBackground.apply(window)
                val detachWake = DesktopDisplayWake.attach(window)
                val target = java.awt.dnd.DropTarget(
                    window,
                    object : java.awt.dnd.DropTargetAdapter() {
                        override fun drop(dtde: java.awt.dnd.DropTargetDropEvent) {
                            dtde.acceptDrop(java.awt.dnd.DnDConstants.ACTION_COPY)
                            val b = boot ?: run { dtde.dropComplete(false); return }
                            val t = dtde.transferable
                            scope.launch {
                                when {
                                    t.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.javaFileListFlavor) -> {
                                        @Suppress("UNCHECKED_CAST")
                                        val files = t.getTransferData(java.awt.datatransfer.DataFlavor.javaFileListFlavor) as? List<java.io.File>
                                        files?.forEach { f ->
                                            val res = b.playlists.importLink(f.absolutePath)
                                            if (res is app.valen.core.ImportResult.Imported) {
                                                b.coordinator.confirm("Imported ${res.playlist.name}")
                                            }
                                        }
                                    }
                                    t.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.stringFlavor) -> {
                                        val text = t.getTransferData(java.awt.datatransfer.DataFlavor.stringFlavor) as? String
                                        if (!text.isNullOrBlank()) {
                                            val res = b.playlists.importLink(text.trim())
                                            if (res is app.valen.core.ImportResult.Imported) {
                                                b.coordinator.confirm("Imported ${res.playlist.name}")
                                            }
                                        }
                                    }
                                }
                            }
                            dtde.dropComplete(true)
                        }
                    },
                )
                onDispose {
                    SingleInstance.onActivate(null)
                    target.isActive = false
                    detachWake()
                    detach()
                }
            }
            val ready = boot
            val miniHost = remember(ready) {
                ready?.let { b ->
                    MiniPlayerProcessHost(
                        coordinator = b.coordinator,
                        playlists = b.playlists,
                        scope = scope,
                        onRestoreMain = {
                            javax.swing.SwingUtilities.invokeLater {
                                miniPlayerOpen = false
                                restoreMainWindow.get()()
                            }
                        },
                        onClosed = {
                            javax.swing.SwingUtilities.invokeLater {
                                miniPlayerOpen = false
                                if (!visible && tray?.available != true) {
                                    restoreMainWindow.get()()
                                }
                            }
                        },
                    ).also { miniHostRef.set(it) }
                }
            }
            LaunchedEffect(ready) {
                val b = ready ?: return@LaunchedEffect
                val image = appIconStream()?.use { javax.imageio.ImageIO.read(it) }
                if (image != null && tray == null) {
                    tray = DesktopTray(image, command = { action ->
                        when (action) {
                            TrayCommand.Show -> showWindow()
                            TrayCommand.MiniPlayer -> miniHostRef.get()?.let { miniPlayerOpen = it.toggle() }
                            TrayCommand.Previous -> scope.launch { b.coordinator.previous() }
                            TrayCommand.Toggle -> scope.launch { b.coordinator.toggle() }
                            TrayCommand.Next -> scope.launch { b.coordinator.next() }
                            TrayCommand.Quit -> quit.get()()
                        }
                    }, onUnavailable = { if (!visible) showWindow() }).also { it.start(scope) }
                }
                // Windows' media controls belong to a window, so they open once this one is up.
                b.media?.let { media ->
                    if (!media.start(window)) System.err.println("valen: Windows media controls unavailable: ${media.lastError}")
                }
                cli.play?.let { play(b.coordinator, it) }
                pendingPlay?.let { raw ->
                    pendingPlay = null
                    runCatching { play(b.coordinator, Cli.PlayRequest.parse(raw)) }
                }
            }
            val caption = rememberWindowsCaption(
                window,
                maximized = windowState.placement == androidx.compose.ui.window.WindowPlacement.Maximized,
            )
            WithCaption(caption) {
                if (ready == null) {
                    Starting(status)
                } else {
                    val beatTap = remember { DesktopAudioBeatTap() }
                    DisposableEffect(beatTap) {
                        onDispose { beatTap.dispose() }
                    }
                    androidx.compose.runtime.CompositionLocalProvider(app.valen.ui.components.LocalAudioBeat provides beatTap) {
                        ValenApp(
                            ready.coordinator,
                            ready.playlists,
                            cli.route.name,
                            cli.query,
                            keys = keys,
                            miniPlayerOpen = miniPlayerOpen,
                            onToggleMiniPlayer = {
                                val host = miniHost ?: miniHostRef.get()
                                if (host != null) {
                                    miniPlayerOpen = host.toggle()
                                }
                            },
                        )
                    }
                }
            }
        }
    }
    // Ensure clean teardown and immediate JVM exit so OkHttp/AWT/D-Bus threads can never linger
    // holding valen.lock after the user quits.
    shutdownNow.get()()
    SingleInstance.release()
    exitProcess(0)
}

/**
 * The `--screenshot` pass: everything a real start does except the window, then one offscreen draw.
 * Exits when the PNG is written.
 */
private fun screenshotRun(cli: Cli) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
    configureArtworkLoader(http)
    val hosts = DesktopHosts(scope, chrome = ChromeLauncher(sharedHttp = http), http = http)
    val path = cli.screenshot ?: return

    val (coordinator, playlists, built) = runBlocking {
        hosts.refreshNativeSessions()
        if (cli.play?.provider == ProviderId.SPOTIFY) {
            val chromeUp = runCatching { withContext(Dispatchers.IO) { hosts.start() } }.getOrDefault(false)
            if (!chromeUp) System.err.println("valen: Spotify's Chrome is not running: ${hosts.startError ?: "unknown reason"}")
        }
        val built = buildProvidersOrNothing(hosts, scope, http)
        built.failures.forEach { (id, reason) -> System.err.println("valen: ${id.label} unavailable: $reason") }
        val coordinator = PlaybackCoordinator(
            built.providers, scope, settingsStore(),
            stats = ListeningStats(listeningStore()),
            lyrics = desktopLyrics(built.providers, http),
            offline = built.shelf,
            presence = DiscordPresence(scope),
            version = ValenBuild.VERSION,
            // A screenshot never looks for updates; VALEN_CAPTURE_UPDATE shows one state of them.
            updates = Capture.updates(),
            signInPrompt = Capture.signInPrompt() ?: hosts.signInPrompt,
            sync = Capture.sync(),
            lyricsRomanizer = app.valen.providers.lyrics.HybridLyricsRomanizer(http),
            sponsorBlock = app.valen.audio.SponsorBlockClient(http),
            radio = app.valen.audio.RadioBrowserClient(http),
            folders = built.localProvider,
            tagEditor = app.valen.audio.TagEditorService(http),
        )
        cli.play?.let { play(coordinator, it) }
        Triple(coordinator, buildPlaylists(built, coordinator, scope, http = http), built)
    }
    if (cli.query != null && cli.route != Route.Search) {
        System.err.println("valen: --query fills the search field; add --route search to open it")
    }

    // A short breath for the last provider work, then Capture draws while real time moves on.
    Thread.sleep(400)
    val ok = Capture.render(coordinator, playlists, cli.route, cli.width, cli.height, path, cli.query)

    built.audioServer?.release()
    hosts.close()
    scope.cancel()
    exitProcess(if (ok) 0 else 1)
}

/** Everything one run of the app holds. */
private class Boot(
    val coordinator: PlaybackCoordinator,
    val playlists: PlaylistManager,
    val mpris: MprisService?,
    val media: WindowsMediaControls?,
    val awake: DesktopAwake,
    val providers: ProviderSet,
    val sync: app.valen.sync.WifiSyncEngine,
)

private suspend fun buildProvidersOrNothing(hosts: DesktopHosts, scope: CoroutineScope, http: OkHttpClient): ProviderSet =
    runCatching { buildProviders(hosts, scope, http) }
        .getOrElse {
            ProviderSet(
                emptyList(),
                ProviderId.entries.associateWith { id -> it.message ?: "${id.label} did not start" },
            )
        }

/** A song asked for with `--play`: the service's own search answers, then the queue starts it. */
private suspend fun play(coordinator: PlaybackCoordinator, request: Cli.PlayRequest) {
    val results: List<Track> = if (request.provider != null) {
        val provider = coordinator.provider(request.provider)
        if (provider == null) {
            System.err.println("valen: ${request.provider.label} is not available")
            return
        }
        runCatching { provider.search(request.id, 25) }
            .onFailure { System.err.println("valen: ${request.provider.label} search failed: ${it.message}") }
            .getOrDefault(emptyList())
            .distinctRecordings()
    } else {
        runCatching { coordinator.unifiedSearch(request.id).tracks }
            .onFailure { System.err.println("valen: search failed: ${it.message}") }
            .getOrDefault(emptyList())
    }
    val track = results.firstOrNull { it.id == request.id } ?: results.firstOrNull()
    if (track == null) {
        System.err.println("valen: no result for ${request.raw}")
        return
    }
    // VALEN_CAPTURE_ALONE=1: the song by itself, a queue at its end (what keeps the music going).
    if (System.getenv("VALEN_CAPTURE_ALONE") != null) coordinator.play(track) else coordinator.play(track, results)
    println("valen: playing ${track.provider.label} · ${track.title} - ${track.artist} (${track.id})")
}

@Composable
private fun Starting(status: String) {
    Box(Modifier.fillMaxSize().background(app.valen.ui.theme.ValenColors.Background), contentAlignment = Alignment.Center) {
        BasicText(status, style = TextStyle(color = app.valen.ui.theme.ValenColors.Text2))
    }
}

private data class WindowBounds(val width: Float, val height: Float, val x: Float? = null, val y: Float? = null)

private fun loadWindowBounds(file: java.io.File): WindowBounds? {
    if (!file.exists()) return null
    return runCatching {
        val text = file.readText()
        fun num(key: String): Float? =
            Regex(""""$key"\s*:\s*(-?\d+(?:\.\d+)?)""").find(text)?.groupValues?.getOrNull(1)?.toFloatOrNull()
        val w = num("width") ?: return null
        val h = num("height") ?: return null
        WindowBounds(w, h, num("x"), num("y"))
    }.getOrNull()
}

private fun saveWindowBounds(file: java.io.File, state: androidx.compose.ui.window.WindowState) {
    runCatching {
        val pos = state.position
        val w = state.size.width.value
        val h = state.size.height.value
        val x = if (pos is WindowPosition.Absolute) pos.x.value.toString() else "null"
        val y = if (pos is WindowPosition.Absolute) pos.y.value.toString() else "null"
        file.parentFile?.mkdirs()
        file.writeText("""{"width":$w,"height":$h,"x":$x,"y":$y}""")
    }
}

/**
 * The playlist library: what the person keeps, so it lives with the app's data
 * (`$XDG_DATA_HOME/valen/playlists.json`, default `~/.local/share/valen/playlists.json`).
 *
 * The importer asks each service for a song's copy on that service only when the stored copy
 * cannot be played here. Spotify counts as playable while its own session says it is connected;
 * the two native services need no account to play, only a built adapter.
 */
private fun buildPlaylists(
    providers: ProviderSet,
    coordinator: PlaybackCoordinator,
    scope: CoroutineScope,
    async: Boolean = false,
    http: OkHttpClient = OkHttpClient(),
): PlaylistManager {
    val library = PlaylistLibrary(playlistStore(async = async), clock = { System.currentTimeMillis() })
    providers.attach(library)
    // "Offline": every song downloaded or kept whole by the song cache, while there is one.
    app.valen.core.OfflineList(coordinator, library, scope).start()
    return PlaylistManager(
        library = library,
        catalogs = providers.providers.filterIsInstance<PlaylistCatalog>(),
        connected = { coordinator.sessions.value[it] is SessionState.Connected },
        search = { provider, query, limit ->
            coordinator.provider(provider)?.search(query, limit) ?: emptyList()
        },
        // A downloaded song plays whatever its service says; any other needs its service (Spotify
        // only signed in).
        playable = { track ->
            coordinator.isKept(track) || (coordinator.provider(track.provider) != null &&
                (track.provider != ProviderId.SPOTIFY ||
                    coordinator.sessions.value[track.provider] is SessionState.Connected))
        },
        priority = { coordinator.priorityOrder() },
        externalReader = app.valen.audio.ExternalPlaylistFetcher(http),
    )
}

private fun playlistStore(async: Boolean = false): PlaylistStore =
    PlaylistStore(PlatformDirs.data.resolve("playlists.json").toFile(), async = async)

/**
 * Settings live where the desktop keeps them: `$XDG_CONFIG_HOME/valen/settings.json` on Linux,
 * `%APPDATA%\Valen\settings.json` on Windows (see [PlatformDirs]).
 */
/**
 * The listening counted for the profile's stats: `listening.json` in Valen's data folder, beside
 * the playlists.
 */
private fun listeningStore(async: Boolean = false): ListeningStore =
    ListeningStore(PlatformDirs.data.resolve("listening.json").toFile(), async = async)

private fun settingsStore(async: Boolean = false): SettingsStore =
    SettingsStore(PlatformDirs.config.resolve("settings.json").toFile(), async = async)
