/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.desktop

import app.valen.core.PlatformDirs
import app.valen.core.Programs
import app.valen.host.cdp.CdpBrowser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit

/**
 * One Chrome, launched by Valen itself with a private profile, for the CDP hosts of this host.
 *
 * The profile lives in Valen's data folder (`$XDG_DATA_HOME/valen/chrome` on Linux, default
 * `~/.local/share/valen/chrome`; `%APPDATA%\Valen\chrome` on Windows), so the user's sign-ins
 * survive restarts and never touch the browser they use for everything else.
 * A Chrome already listening on [port] is reused as it is (the user may have started it, or a
 * previous run left it open); only a Chrome this class started is stopped by [close]. The
 * exceptions are switching to a visible sign-in, or returning to headless mode once every page
 * of a visible browser has been closed. The private profile is reused in either direction.
 *
 * It runs **headless** unless asked otherwise: Spotify's Web Player needs a browser engine, not a
 * window, and a headless engine still opens a real audio stream (verified against PipeWire), so
 * music plays with nothing on screen. A sign-in is the one thing a person has to do in a window,
 * hence [start] takes `visible`; `VALEN_CHROME_VISIBLE=1` keeps every launch visible.
 */
class ChromeLauncher(
    val port: Int = DEFAULT_PORT,
    /** A fixed profile folder; null: [profileFor] the browser in use. */
    private val profile: Path? = null,
    val startUrl: String = "https://open.spotify.com",
    /** Re-discovered on a later [start] when the first search found nothing. */
    var binary: Path? = findBinary(),
    /** Waits this long for `/json/version` after launching before giving up. */
    private val readyTimeoutMs: Long = 30_000,
    /** Shared OkHttp client for DevTools HTTP probes. */
    private val sharedHttp: OkHttpClient? = null,
) : AutoCloseable {

    /**
     * The browser's profile: `$XDG_DATA_HOME/valen/chrome` ([VALEN_CHROME_PROFILE] overrides), or a
     * folder inside a sandboxed browser's own when that is the only browser here (see [profileFor]).
     */
    val profileDir: Path get() = profile ?: profileFor(binary)

    /** How many browsers this launcher has launched, so a caller notices a replacement. */
    @Volatile var launchCount: Int = 0
        private set

    /** Whether the browser this launcher uses has no window. */
    @Volatile var headless: Boolean = System.getenv("VALEN_CHROME_VISIBLE") == null
        private set

    /** The DevTools endpoint, the url the CDP hosts attach to. */
    val cdpUrl: String get() = "http://127.0.0.1:$port"

    @Volatile private var process: Process? = null

    /** Live root PID of the Chrome process launched by this instance (used for Windows WASAPI grouping). */
    val browserPid: Long? get() = process?.pid()

    /** Linux only: local PulseAudio proxy rewriting Chromium's audio stream identity to "Valen". */
    @Volatile private var pulseProxy: ValenPulseProxy? = null

    /** Windows only: the job object that ends the browser when Valen does. */
    @Volatile private var job: Windows.KillOnCloseJob? = null

    /**
     * True while [start] is bringing a browser up. A browser that is being started is not a dead
     * browser: without this, a sign-in's restart looks like a crash to anything polling the port
     * and Spotify is reported closed in the middle of a login.
     */
    @Volatile var starting: Boolean = false
        private set

    /** One browser per profile and port: two callers must never launch (or replace) at once. */
    private val startLock = Mutex()

    /** Whether this launcher is talking to a Chrome it started itself. */
    val startedHere: Boolean get() = process != null

    /**
     * Starts Chrome with the private profile, or reuses the one already listening on [port].
     * Returns true when the browser Valen needs is up afterwards; never throws for a missing Chrome
     * (the reason is in [lastError]). With `visible = true` the browser must have a window: a
     * headless one is replaced, and a browser whose state cannot be read is a false with a reason.
     *
     * Calls are serialised: a play that reaches for the browser while a sign-in is replacing it
     * waits for that replacement instead of launching a second Chrome on the same profile (which
     * would hand its command line to the first and exit, leaving the caller with no browser).
     */
    suspend fun start(visible: Boolean = !headless): Boolean = startLock.withLock { startLocked(visible) }

    private suspend fun startLocked(visible: Boolean): Boolean {
        starting = true
        try {
            return launchLocked(visible)
        } finally {
            starting = false
        }
    }

    private suspend fun launchLocked(visible: Boolean): Boolean {
        val wantHeadless = !visible
        val known = binary ?: findBinary()?.also { binary = it }
        if (probe()) {
            // Keep every window the user is still using. Some Chrome builds remain alive after
            // the last window closes; creating a player tab there would reopen a visible window.
            // Only a positively empty page list allows a silent switch back to headless mode.
            val actual = isHeadless()
            if (actual != null) headless = actual
            val returnToBackground = !visible && actual == false && hasOpenPages() == false
            if ((visible && actual == true) || returnToBackground) {
                // A headless browser is replaced by a windowed one even when this launcher did not
                // start it: an earlier Valen run that was killed never called close(), and a
                // person cannot log in to a page they cannot see. Silence here was the bug - a
                // Connect that did nothing looked like a dead button.
                if (!stopBrowserLocked()) {
                    lastError = "Could not replace Chrome on $cdpUrl: quit it and try again"
                    return false
                }
            } else if (visible && actual == null) {
                // Something answers on the port but no browser process owns it: a window cannot be
                // promised, and guessing would either kill the wrong thing or do nothing again.
                lastError = "Chrome answers on $cdpUrl but its window state could not be read: quit that browser and try again"
                return false
            } else {
                lastError = null
                return true
            }
        }
        val exe = known ?: run {
            lastError = "Chrome not found: install Chrome or Chromium, or set VALEN_CHROME_BIN"
            return false
        }
        if (!Programs.isExecutable(exe)) { lastError = "Chrome is not executable: $exe"; return false }
        runCatching { Files.createDirectories(profileDir) }
            .onFailure { lastError = "Could not create ${profileDir}: ${it.message}"; return false }
        if (wantHeadless && profile == null && System.getenv("VALEN_CHROME_PROFILE") == null && isHeliumBinary(exe)) {
            // Headless Helium cannot answer its own Widevine permission prompt; prepare Valen's
            // private profile the way an allowed site in the user's Helium profile is set up.
            runCatching { prepareHeliumProfile(profileDir, PlatformDirs.config.parent) }
                .onFailure {
                    if (System.getenv("VALEN_CHROME_LOG") != null) {
                        System.err.println("valen: Helium Widevine setup failed: ${it.message}")
                    }
                }
        }
        val log = profileDir.resolve("chrome.log")
        // The log is appended to by every launch; past a few megabytes it is started afresh.
        runCatching { if (Files.size(log) > MaxLogBytes) Files.delete(log) }
        val logOffset = runCatching { if (Files.exists(log)) Files.size(log) else 0L }.getOrDefault(0L)
        fun buildCommand(noGpu: Boolean, noSandbox: Boolean): List<String> = buildList {
            add(exe.toString())
            if (wantHeadless) {
                // The engine, without a window. Media still reaches the sound card.
                add("--headless=new")
                if (noGpu) {
                    add("--disable-gpu")
                    add("--disable-gpu-compositing")
                    add("--disable-software-rasterizer")
                }
                add("--renderer-process-limit=1")
                add("--js-flags=--max-old-space-size=192")
                add("--disk-cache-size=16777216")
                add("--media-cache-size=8388608")
                add("--disable-extensions")
                add("--disable-sync")
                add("--disable-translate")
                add("--disable-breakpad")
                add("--disable-crash-reporter")
                add("--disable-notifications")
                add("--disable-speech-api")
                add("--disable-webgl")
                add("--disable-webgl2")
                add("--disable-3d-apis")
                add("--disable-dev-shm-usage")
            }
            // An ordinary Chrome user agent, in a window too: a headless engine would announce
            // itself, and the Web Player refuses a brand browser by name as well ("Helium/0.21…",
            // Edge, Brave). Either way Spotify has to see a Chrome it knows.
            userAgent(exe)?.let { add("--user-agent=$it") }
            add("--user-data-dir=${profileDir.toAbsolutePath()}")
            add("--remote-debugging-port=$port")
            add("--remote-debugging-address=127.0.0.1")
            add("--no-first-run")
            add("--no-default-browser-check")
            add("--disable-default-apps")
            add("--disable-background-networking")
            // Keep the bundled playback engine out of desktop MPRIS / media-key ownership (Valen's
            // own MprisService/SMTC owns media integration) and prevent OS screen-off / lock
            // occlusion from suspending or throttling background Spotify Web Player audio.
            add("--disable-features=HardwareMediaKeyHandling,MediaSessionService,CalculateNativeWinOcclusion,IntensiveWakeUpThrottling")
            add("--autoplay-policy=no-user-gesture-required")
            add("--disable-background-timer-throttling")
            add("--disable-renderer-backgrounding")
            add("--disable-backgrounding-occluded-windows")
            if (noSandbox) add("--no-sandbox")
            add(startUrl)
        }
        val command = buildCommand(noGpu = wantHeadless, noSandbox = false)
        headless = wantHeadless
        launchCount++
        process = launch(command, log) ?: return false
        val ok = awaitReady()
        if (!ok) {
            // A Chrome that refused to run its sandbox (AppImage FUSE mounts or distros that
            // restrict user namespaces) or failed headless GPU init exits at once: retry.
            val newLog = runCatching {
                val all = Files.readAllBytes(log)
                val start = logOffset.toInt().coerceIn(0, all.size)
                String(all, start, all.size - start)
            }.getOrDefault("")
            val saidSandbox = newLog.contains("sandbox", ignoreCase = true)
            val saidGpu = wantHeadless && (newLog.contains("gpu", ignoreCase = true) || newLog.contains("vulkan", ignoreCase = true) || newLog.contains("gl_", ignoreCase = true))
            if (saidSandbox || saidGpu) {
                process?.destroy()
                runCatching { process?.waitFor() }
                val retryCmd = buildCommand(noGpu = wantHeadless && !saidGpu, noSandbox = saidSandbox)
                process = launch(retryCmd, log)
                if (awaitReady()) {
                    lastError = null
                    return true
                }
            }
            if (lastError == null) {
                lastError = "Chrome did not open $cdpUrl within ${readyTimeoutMs / 1000}s: see $log"
            }
        }
        if (ok) lastError = null
        return ok
    }

    /**
     * Starts the browser. Linux runs it under [guarded], a shell that ends it when Valen ends.
     * Windows joins the launched process to a job object the kernel empties when Valen's handle
     * goes away, a crash guard so a headless engine is not left playing with nothing to stop it.
     * It is best-effort: a launcher stub (`Application\chrome.exe`, Edge's `msedge.exe`) spawns the
     * real browser under another pid that may not inherit the job, and a process already in a job
     * cannot always be reassigned. The reliable end is CDP's `Browser.close` by port ([close],
     * [stopBrowserLocked]) — Windows' `ProcessHandle.commandLine()` is empty, so the browser cannot
     * be picked out of the process list by its flags the way Linux reads `/proc`.
     */
    private fun launch(command: List<String>, log: Path): Process? = runCatching {
        val pb = ProcessBuilder(if (Windows.isWindows) command else guarded(command))
        pb.environment().remove("LD_PRELOAD")
        if (!Windows.isWindows) {
            val proxy = pulseProxy ?: ValenPulseProxy.start()?.also { pulseProxy = it }
            pb.environment().putAll(proxy?.environment() ?: ValenPulseProxy.baseEnvProperties())
        }
        pb.redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()))
            .redirectError(ProcessBuilder.Redirect.appendTo(log.toFile()))
            .start()
    }.onFailure { lastError = "Could not start Chrome: ${it.message}" }.getOrNull()?.also { started ->
        if (Windows.isWindows) {
            job?.close()
            job = Windows.KillOnCloseJob.attach(started.pid())
        }
    }

    /**
     * Whether the browser on [port] has no window; null when no browser process can be identified.
     *
     * Read from the process itself, not from `/json/version`: a headless engine is launched with an
     * ordinary user agent on purpose (the Web Player refuses a headless one), so the endpoint's
     * user agent says "Chrome", never "HeadlessChrome", and the old check always answered "visible".
     */
    suspend fun isHeadless(): Boolean? {
        // Windows has no `/proc` to read a browser's flags from. Valen starts the engine itself
        // with its own profile, and knows what it started; a browser it did not start on this port
        // cannot be identified, which is the same answer the Linux path gives for one it cannot read.
        if (Windows.isWindows) return if (startedHere) headless else null
        return withContext(Dispatchers.IO) {
            val line = browserCommandLine() ?: return@withContext null
            flags(line).any { it == "--headless" || it.startsWith("--headless=") }
        }
    }

    /**
     * The command line of the browser itself, when one can be identified. Not its helpers: every
     * renderer and zygote repeats the launch flags (including the DevTools port) but says nothing
     * about windows, so only the process without a `--type=` is the browser.
     */
    private fun browserCommandLine(): String? = runCatching {
        ProcessHandle.allProcesses()
            .filter { isBrowserOnPort(it, "--remote-debugging-port=$port") }
            .filter { handle -> flags(commandLineOf(handle)).none { it.startsWith("--type=") } }
            .findFirst()
            .map { handle -> commandLineOf(handle) }
            .orElse(null)
    }.getOrNull()

    /**
     * Every live process belonging to the browser on this launcher's DevTools port - the browser and
     * its helpers - whichever process started it.
     */
    private fun browserProcesses(): List<ProcessHandle> {
        if (Windows.isWindows) {
            // Command lines are unreadable on Windows, so the browser cannot be enumerated by its
            // flags. The job object holds the browser and its helpers (they inherit it); the
            // launched process is the anchor for the wait loop, and the job is what ends them.
            return process?.let { listOf(it.toHandle()) } ?: emptyList()
        }
        return runCatching {
            ProcessHandle.allProcesses()
                .filter { isBrowserOnPort(it, "--remote-debugging-port=$port") }
                .toList()
        }.getOrDefault(emptyList())
    }

    private fun isBrowserOnPort(handle: ProcessHandle, flag: String): Boolean {
        val line = commandLineOf(handle)
        if (!flags(line).contains(flag)) return false
        val exe = line.substringBefore(' ').substringAfterLast('/').substringAfterLast('\\')
        return BROWSER_EXECUTABLE.containsMatchIn(exe)
    }

    /**
     * The process's own command line, from `/proc` when this machine has it.
     *
     * `ProcessHandle.Info.commandLine()` is not dependable here: for the Helium browser process on
     * this machine it answers with argv[0] alone (`/opt/helium-browser-bin/helium `), so the
     * DevTools flag and `--headless` were invisible — `isHeadless()` said "no browser", the sign-in
     * reported "its window state could not be read", and `stopBrowser()` found nothing to stop.
     * `/proc/<pid>/cmdline` has the complete line, NUL separated, and is readable for our own
     * processes. [ProcessHandle] stays the source of pids and of signals.
     */
    private fun commandLineOf(handle: ProcessHandle): String =
        procCommandLine(handle.pid())
            ?: runCatching { handle.info().commandLine().orElse("") }.getOrDefault("")

    private fun flags(line: String): List<String> = line.split(' ')

    /**
     * Stops the browser this launcher is talking to, whether it started it or an earlier run left
     * it behind, and waits until the port is free. Only ever called when a window is required and
     * the running browser has none: one browser per profile and port can exist at a time.
     */
    suspend fun stopBrowser(): Boolean = startLock.withLock { stopBrowserLocked() }

    private suspend fun stopBrowserLocked(): Boolean {
        val targets = buildList {
            process?.let { add(it.toHandle()) }
            addAll(browserProcesses())
        }.distinct()
        process = null
        job?.close()
        job = null
        if (targets.isEmpty()) return true
        // A signal immediately after login can beat Chromium's asynchronous cookie write.
        // Browser.close flushes the profile; signals remain the fallback for an unresponsive CDP.
        if (runCatching { CdpBrowser.closeBrowser(cdpUrl) }.getOrDefault(false)) {
            val gracefulBy = System.currentTimeMillis() + STOP_TIMEOUT_MS
            while (System.currentTimeMillis() < gracefulBy && targets.any { it.isAlive }) delay(100)
            if (targets.none { it.isAlive } && !probe()) {
                lastError = null
                return true
            }
        }
        targets.forEach { runCatching { it.destroy() } }
        val politeBy = System.currentTimeMillis() + STOP_TIMEOUT_MS
        while (System.currentTimeMillis() < politeBy && targets.any { it.isAlive }) delay(100)
        targets.filter { it.isAlive }.forEach { runCatching { it.destroyForcibly() } }
        val goneBy = System.currentTimeMillis() + STOP_TIMEOUT_MS
        while (System.currentTimeMillis() < goneBy && (targets.any { it.isAlive } || probe())) delay(100)
        if (targets.any { it.isAlive } || probe()) return false
        lastError = null
        return true
    }

    /** The engine's own major version, for a plausible user agent. */
    internal fun userAgent(exe: Path): String? {
        cachedUserAgent?.let { return it }
        val major = if (Windows.isWindows) {
            Windows.engineMajor(exe) ?: 133
        } else {
            runCatching {
                val p = ProcessBuilder(exe.toString(), "--version").redirectErrorStream(true).start()
                val said = p.inputStream.bufferedReader().use { it.readText() }
                p.waitFor(5, TimeUnit.SECONDS)
                engineMajor(said)
            }.getOrNull()
        } ?: return null
        // The whole line is cached, not just its tail: an `also` on the second half of the
        // concatenation cached "Chrome/… Safari/537.36" alone, so every launch after the first
        // announced itself with no Mozilla prefix and the Web Player refused it.
        val platform = if (Windows.isWindows) "Windows NT 10.0; Win64; x64" else "X11; Linux x86_64"
        val agent = "Mozilla/5.0 ($platform) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/$major.0.0.0 Safari/537.36"
        cachedUserAgent = agent
        return agent
    }

    @Volatile private var cachedUserAgent: String? = null

    private fun cdpHttp(): OkHttpClient = http ?: (sharedHttp ?: OkHttpClient())
        .newBuilder()
        .connectTimeout(800, TimeUnit.MILLISECONDS)
        .readTimeout(1500, TimeUnit.MILLISECONDS)
        .build()
        .also { http = it }

    private suspend fun hasOpenPages(): Boolean? = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url("$cdpUrl/json/list").get().build()
            cdpHttp().newCall(request).execute().use { response ->
                if (response.code == 200) hasPageTargets(response.body.string()) else null
            }
        }.getOrNull()
    }

    /** Whether `/json/version` answers now. */
    suspend fun probe(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url("$cdpUrl/json/version").get().build()
            cdpHttp().newCall(request).execute().use { it.code == 200 }
        }.onFailure {
            // A probe that fails for a reason other than "not up yet" is not a slow start: say so.
            if (System.getenv("VALEN_CHROME_LOG") != null) System.err.println("valen: CDP probe $cdpUrl: ${it.javaClass.simpleName}: ${it.message}")
        }.getOrDefault(false)
    }

    /** Waits until `/json/version` answers, or [readyTimeoutMs] passes. */
    suspend fun awaitReady(timeoutMs: Long = readyTimeoutMs): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (probe()) return true
            // On Windows the launched exe is a stub that spawns the real browser and exits at
            // once, so its exit is normal, not a failure — only the port answering matters. On
            // Linux the tracked process is the browser itself (under its guardian shell).
            if (!Windows.isWindows && process?.isAlive == false) {
                // A second Chrome on the same profile hands its command line to the first one
                // and exits at once; the port may answer the moment it is gone.
                if (probe()) return true
                lastError = "Chrome exited while starting: see ${profileDir.resolve("chrome.log")}"
                return false
            }
            delay(200)
        }
        return probe()
    }

    /** Opens [url] in a new tab of this Chrome (a no-op when it is not running). */
    suspend fun openTab(url: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url("$cdpUrl/json/new?$url").put(ByteArray(0).toRequestBody()).build()
            cdpHttp().newCall(request).execute().use { it.code in 200..299 }
        }.getOrDefault(false)
    }

    /** The reason the last [start] failed, when it did. */
    @Volatile var lastError: String? = null
        private set

    @Volatile private var http: OkHttpClient? = null

    /** Stops the Chrome this launcher started; a Chrome that was already running is left alone. */
    override fun close() {
        val p = process
        process = null
        val j = job
        job = null
        j?.close()
        // The job may not hold the browser: a launcher stub spawns it under another pid, and a
        // process already in a job (a build host's, say) cannot always be reassigned. CDP's
        // Browser.close ends it by port, which needs no command line — Windows' is unreadable.
        runCatching {
            runBlocking(Dispatchers.IO) {
                CdpBrowser.closeBrowser(cdpUrl)
                val deadline = System.currentTimeMillis() + STOP_TIMEOUT_MS
                while (System.currentTimeMillis() < deadline && probe()) delay(100)
            }
        }
        if (p != null) runCatching {
            p.destroy()
            if (!p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly()
        }
        pulseProxy?.close()
        pulseProxy = null
    }

    companion object {
        const val DEFAULT_PORT = 9333

        /** How long a browser gets to close politely, then forcibly, before a sign-in gives up. */
        private const val STOP_TIMEOUT_MS = 4_000L

        /**
         * The Chromium major version in a browser's `--version` output.
         *
         * "Google Chrome 157.0.8103.78" and Helium's "Helium 0.21.3.1 (Chromium 157.0.8103.78)"
         * both mean 157: the engine's number, not the brand's. Reading Helium's own 0.21.3.1 as the
         * engine produced `Chrome/0.0.0.0`, and the Web Player answered "Unsupported browser" — the
         * player never started and every bridge call timed out behind it.
         */
        internal fun engineMajor(versionOutput: String): String? {
            Regex("""(?:Chrome|Chromium)[/ ](\d+)\.""").find(versionOutput)?.let { return it.groupValues[1] }
            // A build that prints only a version: take the plausible engine one, never a product's
            // 0.x or 1.x number.
            return Regex("""\b(\d{2,3})\.\d+\.\d+\.\d+""").findAll(versionOutput)
                .map { it.groupValues[1] }
                .maxByOrNull { it.toInt() }
        }

        /**
         * The complete argv of [pid] from `/proc/<pid>/cmdline`, arguments joined by spaces, or
         * null when the file cannot be read (another user's process, a non-Linux machine, a pid
         * that is gone). Arguments are NUL separated there; the NULs become the spaces the flag
         * scanner expects.
         *
         * This exists because [ProcessHandle.Info.commandLine] can answer with argv[0] only, which
         * made a running browser invisible to every process check in this class.
         */
        internal fun procCommandLine(pid: Long): String? = runCatching {
            val raw = Files.readAllBytes(Paths.get("/proc", pid.toString(), "cmdline"))
            if (raw.isEmpty()) return@runCatching null
            String(raw, Charsets.UTF_8).trimEnd('\u0000').replace('\u0000', ' ')
                .takeIf { it.isNotBlank() }
        }.getOrNull()

        /**
         * Where [browser] can keep Valen's profile. A snap or Flatpak browser cannot write to a
         * hidden folder of the home directory, so `~/.local/share/valen/chrome` does not survive it:
         * Chromium falls back to a profile that dies with the window, the sign-in is gone at every
         * start, and each start opens a sign-in window again (a tester on a snap Chromium: "keeps
         * opening Spotify in Chromium, won't stay logged in once I close it"). Inside the sandbox's
         * own folder it persists.
         */
        fun profileFor(browser: Path?): Path {
            System.getenv("VALEN_CHROME_PROFILE")?.takeIf { it.isNotBlank() }?.let { return Paths.get(it) }
            // Windows has no snap or Flatpak: a browser there can always write to Valen's folder.
            if (Windows.isWindows) return defaultProfileDir()
            val home = System.getProperty("user.home")
            when (val box = browser?.let { sandboxOf(it) }) {
                is Sandbox.Snap -> return Paths.get(home, "snap", box.name, "common", "valen-chrome")
                is Sandbox.Flatpak -> return Paths.get(home, ".var", "app", box.appId, "data", "valen-chrome")
                null -> {}
            }
            return defaultProfileDir()
        }

        /** A browser packaged in a sandbox, and how to name its own folder. */
        sealed interface Sandbox {
            data class Snap(val name: String) : Sandbox
            data class Flatpak(val appId: String) : Sandbox
        }

        /**
         * Whether [exe] is a snap or a Flatpak: by its path (`/snap/bin/…`, a Flatpak export), by
         * where it really points, or — Ubuntu's `/usr/bin/chromium-browser` is a small script that
         * starts the snap — by what a launcher script runs.
         */
        fun sandboxOf(exe: Path): Sandbox? {
            fun byPath(p: String): Sandbox? = when {
                p.startsWith("/snap/bin/") -> Sandbox.Snap(p.removePrefix("/snap/bin/").substringBefore('.').ifBlank { "chromium" })
                p.startsWith("/snap/") -> Sandbox.Snap(p.removePrefix("/snap/").substringBefore('/'))
                "/flatpak/exports/bin/" in p -> Sandbox.Flatpak(p.substringAfterLast('/'))
                else -> null
            }
            byPath(exe.toString())?.let { return it }
            val real = runCatching { exe.toRealPath().toString() }.getOrNull()
            if (real != null && real.endsWith("/usr/bin/snap")) return Sandbox.Snap(exe.fileName.toString().removeSuffix("-browser"))
            real?.let { byPath(it) }?.let { return it }
            // A launcher script: read its start (a real browser binary is not text).
            val head = runCatching {
                Files.newInputStream(exe).use { it.readNBytes(8192) }
            }.getOrNull() ?: return null
            if (head.size < 2 || head[0] != '#'.code.toByte() || head[1] != '!'.code.toByte()) return null
            val text = String(head, Charsets.UTF_8)
            Regex("/snap/bin/([A-Za-z0-9_-]+)").find(text)?.let { return Sandbox.Snap(it.groupValues[1]) }
            Regex("snap run ([A-Za-z0-9_-]+)").find(text)?.let { return Sandbox.Snap(it.groupValues[1]) }
            Regex("""flatpak run[^\n]*?([A-Za-z0-9_-]+\.[A-Za-z0-9_.-]+)""").find(text)?.let { return Sandbox.Flatpak(it.groupValues[1]) }
            return null
        }

        /** Valen's data folder plus `chrome`: `$XDG_DATA_HOME/valen/chrome`, `%APPDATA%\Valen\chrome`. */
        fun defaultProfileDir(): Path {
            System.getenv("VALEN_CHROME_PROFILE")?.takeIf { it.isNotBlank() }?.let { return Paths.get(it) }
            return PlatformDirs.data.resolve("chrome")
        }

        /**
         * `$VALEN_CHROME_BIN`, then the Chrome runtime bundled inside the packaged app
         * (`$VALEN_BUNDLED_CHROME` or beside `java.home`), then the project's
         * `.tools/chrome/opt/google/chrome/chrome`, then any Chromium-family browser this machine has.
         *
         * Windows answers from [Windows.browserCandidates]: the bundled engine, then Chrome, then
         * Edge (which every Windows 10 and 11 machine has).
         */
        fun findBinary(): Path? {
            System.getenv("VALEN_CHROME_BIN")?.takeIf { it.isNotBlank() }?.let {
                val p = Paths.get(it)
                if (Programs.isExecutable(p)) return p
            }
            if (Windows.isWindows) return Windows.browserCandidates().firstOrNull()
            bundledBinary()?.let { return it }
            val local = projectRoot()?.resolve(".tools/chrome/opt/google/chrome/chrome")
            if (local != null && Programs.isExecutable(local)) return local
            return systemBinary()
        }

        /**
         * A private Chrome runtime packaged alongside Valen (AppImage `chrome/chrome` or `.deb`
         * `/opt/valen/lib/chrome/chrome`). Used exclusively as Valen's headless playback engine.
         */
        fun bundledBinary(): Path? {
            System.getenv("VALEN_BUNDLED_CHROME")?.takeIf { it.isNotBlank() }?.let {
                val p = Paths.get(it)
                if (Files.isExecutable(p)) return p
            }
            val anchors = buildList {
                System.getProperty("java.home")?.takeIf { it.isNotBlank() }?.let { add(Paths.get(it)) }
                runCatching {
                    ProcessHandle.current().info().command().orElse(null)?.let { Paths.get(it).parent }
                }.getOrNull()?.let { add(it) }
                runCatching {
                    ChromeLauncher::class.java.protectionDomain?.codeSource?.location?.toURI()?.let { Paths.get(it).parent }
                }.getOrNull()?.let { add(it) }
            }
            val relativePaths = listOf(
                "chrome/chrome",
                "../chrome/chrome",
                "../../chrome/chrome",
                "../lib/chrome/chrome",
                "../../lib/chrome/chrome",
            )
            for (anchor in anchors) {
                for (rel in relativePaths) {
                    val candidate = runCatching { anchor.resolve(rel).normalize() }.getOrNull() ?: continue
                    if (Files.isExecutable(candidate)) return candidate
                }
            }
            val deb = Paths.get("/opt/valen/lib/chrome/chrome")
            if (Files.isExecutable(deb)) return deb
            return null
        }

        /**
         * A Chromium-family browser already on the machine. Only the DevTools port and the usual
         * autoplay flags are used, so Chrome, Chromium, Helium, Brave, Vivaldi and Edge all work.
         * Each candidate is asked its `--version` first: a `chrome` on `PATH` that is something
         * else (a wrapper, an unrelated tool) is never launched.
         */
        fun systemBinary(): Path? {
            val found = chromiumCandidates()
            // An ordinary install first: a sandboxed one (snap, Flatpak) only when it is all there is.
            return found.firstOrNull { sandboxOf(it) == null } ?: found.firstOrNull()
        }

        /** Every Chromium-family browser found, in the order of [systemBinary]'s search. */
        private fun chromiumCandidates(): List<Path> {
            // Windows is answered by Windows.browserCandidates: asking a Windows browser its
            // version with `--version` would open a window instead of printing one.
            if (Windows.isWindows) return emptyList()
            val out = ArrayList<Path>()
            val seen = LinkedHashSet<Path>()
            val names = listOf(
                "google-chrome", "google-chrome-stable", "chromium", "chromium-browser", "chrome",
                "helium-browser", "brave-browser", "vivaldi-stable",
                "microsoft-edge", "microsoft-edge-stable",
            )
            fun consider(candidate: Path) {
                if (!seen.add(candidate)) return
                // Asking a sandboxed browser its version starts its sandbox: once the first plain
                // install is found, sandboxed ones are not asked at all.
                if (out.any { sandboxOf(it) == null } && sandboxOf(candidate) != null) return
                if (isChromium(candidate)) out.add(candidate)
            }
            for (name in names) {
                val candidate = onPath(name) ?: continue
                consider(candidate)
                if (out.any { sandboxOf(it) == null }) return out
            }
            for (fixed in KNOWN_BINARIES) {
                val candidate = runCatching { Paths.get(fixed).toAbsolutePath().normalize() }.getOrNull() ?: continue
                if (!Files.isExecutable(candidate)) continue
                consider(candidate)
                if (out.any { sandboxOf(it) == null }) return out
            }
            for (candidate in desktopExecutables()) {
                consider(candidate)
                if (out.any { sandboxOf(it) == null }) return out
            }
            return out
        }

        /** The executable [name] resolves to on `PATH`, if any. */
        private fun onPath(name: String): Path? =
            Programs.onPath(name)?.let { runCatching { it.toAbsolutePath().normalize() }.getOrNull() }

        /**
         * Executables named by this machine's application entries. A browser installed under a name
         * Valen does not know (Helium, a distro build, a Flatpak) still declares itself in its
         * `.desktop` file, so this is the fallback that keeps the list from being a guess.
         */
        private fun desktopExecutables(): List<Path> {
            if (Windows.isWindows) return emptyList()
            val dirs = buildList {
                System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }?.let { add(Paths.get(it, "applications")) }
                add(Paths.get(System.getProperty("user.home"), ".local/share/applications"))
                (System.getenv("XDG_DATA_DIRS")?.takeIf { it.isNotBlank() }?.split(':')
                    ?: listOf("/usr/local/share", "/usr/share"))
                    .forEach { add(Paths.get(it, "applications")) }
                add(Paths.get("/var/lib/flatpak/exports/share/applications"))
                add(Paths.get(System.getProperty("user.home"), ".local/share/flatpak/exports/share/applications"))
            }
            val found = LinkedHashSet<Path>()
            for (dir in dirs.distinct()) {
                val files = runCatching { Files.list(dir).use { s -> s.toList() } }.getOrNull() ?: continue
                for (file in files) {
                    if (!file.fileName.toString().endsWith(".desktop")) continue
                    val text = runCatching { Files.readString(file).take(16_384) }.getOrNull() ?: continue
                    if (!CHROMIUM_HINT.containsMatchIn(text)) continue
                    for (line in text.lineSequence()) {
                        if (!line.startsWith("Exec=")) continue
                        val token = line.removePrefix("Exec=").trim().split(' ').firstOrNull() ?: continue
                        val name = token.trim('"', '\'').substringBefore(' ')
                        if (name.isBlank() || name.contains('%') || name.contains('$')) continue
                        val exe = if (name.contains('/')) Paths.get(name) else onPath(name)
                        if (exe == null || !Files.isExecutable(exe)) continue
                        val absolute = runCatching { exe.toAbsolutePath().normalize() }.getOrNull() ?: continue
                        found.add(absolute)
                    }
                }
            }
            return found.toList()
        }

        /** Whether [exe] answers `--version` as a Chromium build. Never throws, never keeps it open. */
        private fun isChromium(exe: Path): Boolean = runCatching {
            val process = ProcessBuilder(exe.toString(), "--version")
                .redirectErrorStream(true)
                .start()
            try {
                if (!process.waitFor(3, TimeUnit.SECONDS)) return@runCatching false
                val text = process.inputStream.bufferedReader().use { it.readText() }.take(600)
                text.contains("chromium", ignoreCase = true) || text.contains("chrome/", ignoreCase = true)
            } finally {
                process.destroyForcibly()
            }
        }.getOrDefault(false)

        private val CHROMIUM_HINT = Regex("(?i)chromium|google.chrome|helium|brave|vivaldi|microsoft.edge")

        /** A process whose executable name is a Chromium-family browser. */
        private val BROWSER_EXECUTABLE = Regex("(?i)chrom|helium|brave|vivaldi|edge")

        private val KNOWN_BINARIES = listOf(
            "/opt/google/chrome/chrome",
            "/opt/google/chrome-beta/chrome",
            "/opt/helium-browser-bin/helium",
            "/opt/brave.com/brave/brave",
            "/opt/vivaldi/vivaldi",
            "/opt/microsoft/msedge/msedge",
            "/usr/bin/google-chrome",
            "/usr/bin/google-chrome-stable",
            "/usr/bin/chromium",
            "/usr/bin/chromium-browser",
            "/usr/lib/chromium/chromium",
            "/snap/bin/chromium",
            "/var/lib/flatpak/exports/bin/com.google.Chrome",
            "/var/lib/flatpak/exports/bin/org.chromium.Chromium",
        )

        /** The Valen checkout holding `.tools/`, found from the working directory upwards. */
        fun projectRoot(): Path? {
            var dir: Path? = Paths.get(System.getProperty("user.dir")).toAbsolutePath()
            while (dir != null) {
                if (Files.isDirectory(dir.resolve(".tools"))) return dir
                dir = dir.parent
            }
            return null
        }
    }
}

/** Unknown or malformed target lists must never be treated as permission to close a window. */
internal fun hasPageTargets(value: String): Boolean? = runCatching {
    Json.parseToJsonElement(value).jsonArray.map {
        requireNotNull(it.jsonObject["type"]).jsonPrimitive.content
    }.any { it == "page" }
}.getOrNull()


/** Past this size the browser's log is started afresh at the next launch. */
private const val MaxLogBytes = 4L * 1024 * 1024

/** The DRM pattern Helium's own browser stores when a person allows Spotify protected playback. */
private const val SPOTIFY_DRM_PATTERN = "https://open.spotify.com:443,*"

/** The file Helium reads at startup to find its installed Widevine CDM under a profile. */
private const val WIDEVINE_HINT = "latest-component-updated-widevine-cdm"

private val ProfileJson = Json { prettyPrint = true }
private val CompactJson = Json

/** Whether [exe] is Helium (by its path, including a wrapper or Nix store symlink). */
internal fun isHeliumBinary(exe: Path): Boolean {
    if (exe.fileName?.toString().orEmpty().contains("helium", ignoreCase = true)) return true
    val real = runCatching { exe.toRealPath().toString() }.getOrDefault("")
    return real.contains("helium", ignoreCase = true)
}

/**
 * Prepares Valen's private profile for Helium's Widevine, mirroring the consent, site permission
 * and component files of the user's own Helium profile. Helium's headless browser cannot show its
 * DRM prompt, so without this its page rejects EME ("No supported keysystem was found"), Spotify
 * registers no device, and playback stalls. Returns whether anything on disk changed.
 */
internal fun prepareHeliumProfile(profileDir: Path, configHome: Path): Boolean {
    if (Files.exists(profileDir.resolve("SingletonLock"), java.nio.file.LinkOption.NOFOLLOW_LINKS)) return false
    val source = heliumWidevineSource(configHome) ?: return false
    val helium = readJsonObjectIfExists(source.parent.resolve("Local State"))?.obj("helium") ?: return false
    if (helium.bool("widevine_consent") != true || helium.bool("protected_content_enabled") == false) return false
    val permission = readJsonObjectIfExists(source.parent.resolve("Default/Preferences"))?.obj("profile")
        ?.obj("content_settings")?.obj("exceptions")?.obj("helium_drm")?.obj(SPOTIFY_DRM_PATTERN)
    if (permission?.int("setting") != 1) return false
    val version = newestHeliumWidevine(source) ?: return false
    val local = readJsonObjectIfExists(profileDir.resolve("Local State")) ?: return false
    if (local.obj("helium")?.bool("protected_content_enabled") == false ||
        local.obj("helium")?.bool("widevine_consent") == false) return false
    var changed = ensureHeliumWidevine(profileDir, version)
    if (ensureHeliumLocalState(profileDir.resolve("Local State"))) changed = true
    if (ensureSpotifyDrmAllowed(profileDir.resolve("Default").resolve("Preferences"))) changed = true
    return changed
}

private fun ensureHeliumLocalState(path: Path): Boolean {
    val root = readJsonObjectIfExists(path) ?: return false
    val helium = root["helium"] as? JsonObject ?: JsonObject(emptyMap())
    if (helium.bool("widevine_consent") == true && helium.bool("protected_content_enabled") == true) return false
    val updatedHelium = helium.toMutableMap()
    updatedHelium["widevine_consent"] = JsonPrimitive(true)
    updatedHelium["protected_content_enabled"] = JsonPrimitive(true)
    val updatedRoot = root.toMutableMap()
    updatedRoot["helium"] = JsonObject(updatedHelium)
    writeJson(path, JsonObject(updatedRoot))
    return true
}

private fun ensureSpotifyDrmAllowed(path: Path): Boolean {
    val root = readJsonObjectIfExists(path) ?: return false
    val profile = root.obj("profile") ?: JsonObject(emptyMap())
    val contentSettings = profile.obj("content_settings") ?: JsonObject(emptyMap())
    val exceptions = contentSettings.obj("exceptions") ?: JsonObject(emptyMap())
    val drm = exceptions.obj("helium_drm") ?: JsonObject(emptyMap())
    val existing = drm.obj(SPOTIFY_DRM_PATTERN)
    if (existing?.int("setting") == 1) return false
    val entry = (existing ?: JsonObject(emptyMap())).toMutableMap()
    entry["setting"] = JsonPrimitive(1)
    entry["last_modified"] = JsonPrimitive(chromeTimeMicros())
    val updatedDrm = drm.toMutableMap().also { it[SPOTIFY_DRM_PATTERN] = JsonObject(entry) }
    val updatedExceptions = exceptions.toMutableMap().also { it["helium_drm"] = JsonObject(updatedDrm) }
    val updatedContentSettings = contentSettings.toMutableMap().also { it["exceptions"] = JsonObject(updatedExceptions) }
    val updatedProfile = profile.toMutableMap().also { it["content_settings"] = JsonObject(updatedContentSettings) }
    val updatedRoot = root.toMutableMap().also { it["profile"] = JsonObject(updatedProfile) }
    writeJson(path, JsonObject(updatedRoot))
    return true
}

private fun ensureHeliumWidevine(profileDir: Path, version: Path): Boolean {
    val destRoot = profileDir.resolve("WidevineCdm")
    val destVersion = destRoot.resolve(version.fileName.toString())
    var changed = syncTree(version, destVersion)
    val hintPath = destVersion.toAbsolutePath().normalize().toString()
    val hint = destRoot.resolve(WIDEVINE_HINT)
    if (readWidevineHint(hint) != hintPath) {
        Files.createDirectories(destRoot)
        writeTextAtomically(
            hint,
            CompactJson.encodeToString(JsonObject.serializer(), JsonObject(mapOf("Path" to JsonPrimitive(hintPath)))),
        )
        changed = true
    }
    return changed
}

private fun heliumWidevineSource(configHome: Path): Path? {
    val direct = listOf(
        configHome.resolve("net.imput.helium").resolve("WidevineCdm"),
        configHome.resolve("helium").resolve("WidevineCdm"),
    )
    direct.firstOrNull { Files.isDirectory(it) }?.let { return it }
    val home = configHome.parent ?: return null
    return home.resolve(".var/app/net.imput.helium/config/net.imput.helium/WidevineCdm")
        .takeIf { Files.isDirectory(it) }
}

private fun newestHeliumWidevine(root: Path): Path? = runCatching {
    Files.list(root).use { stream ->
        stream.filter { it.fileName.toString().matches(Regex("[0-9]+([.][0-9]+){3}")) &&
            Files.isRegularFile(it.resolve("manifest.json")) &&
            Files.isRegularFile(it.resolve("_platform_specific/linux_x64/libwidevinecdm.so")) }.toList()
            .maxWithOrNull { a, b -> compareVersionNames(a.fileName.toString(), b.fileName.toString()) }
    }
}.getOrNull()

private fun compareVersionNames(a: String, b: String): Int {
    val pa = a.split('.')
    val pb = b.split('.')
    for (i in 0 until maxOf(pa.size, pb.size)) {
        val va = pa.getOrNull(i)?.toIntOrNull()
        val vb = pb.getOrNull(i)?.toIntOrNull()
        val diff = if (va != null && vb != null) {
            va.compareTo(vb)
        } else {
            (pa.getOrNull(i) ?: "").compareTo(pb.getOrNull(i) ?: "")
        }
        if (diff != 0) return diff
    }
    return 0
}

private fun syncTree(source: Path, destination: Path): Boolean {
    if (runCatching { Files.isDirectory(destination) && Files.isSameFile(source, destination) }.getOrDefault(false)) {
        return false
    }
    var changed = false
    Files.walk(source).use { paths ->
        paths.forEach { src ->
            val rel = source.relativize(src)
            val dst = destination.resolve(rel.toString())
            if (Files.isDirectory(src)) {
                if (!Files.isDirectory(dst)) {
                    Files.createDirectories(dst)
                    changed = true
                }
            } else if (Files.isRegularFile(src)) {
                val current = runCatching { Files.size(dst) to Files.getLastModifiedTime(dst).toMillis() }.getOrNull()
                val wanted = Files.size(src) to Files.getLastModifiedTime(src).toMillis()
                if (current != wanted) {
                    dst.parent?.let { Files.createDirectories(it) }
                    Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES)
                    changed = true
                }
            }
        }
    }
    return changed
}

private fun readWidevineHint(path: Path): String? =
    readJsonObjectIfExists(path)?.get("Path")?.let { (it as? JsonPrimitive)?.contentOrNull?.takeIf { p -> p.isNotBlank() } }

private fun readJsonObjectIfExists(path: Path): JsonObject? {
    if (!Files.exists(path)) return JsonObject(emptyMap())
    return runCatching { Json.parseToJsonElement(Files.readString(path)).jsonObject }.getOrNull()
}

private fun writeJson(path: Path, value: JsonObject) {
    writeTextAtomically(path, ProfileJson.encodeToString(JsonElement.serializer(), value))
}

private fun writeTextAtomically(path: Path, text: String) {
    path.parent?.let { Files.createDirectories(it) }
    val temp = Files.createTempFile(path.parent, "valen-", ".tmp")
    Files.writeString(temp, text)
    try {
        Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    } catch (_: AtomicMoveNotSupportedException) {
        Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING)
    }
}

private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

/** Chromium's base::Time::ToInternalValue(): microseconds since 1601-01-01. */
private fun chromeTimeMicros(): String =
    ((System.currentTimeMillis() + 11_644_473_600_000L) * 1_000L).toString()

/**
 * [command] under a guardian that ends the browser when Valen ends, however it ends.
 *
 * A browser started directly outlives a Valen that crashes or is killed: it keeps the Spotify
 * page — and whatever it was playing — running headless with nothing left to stop it, and the next
 * Valen adopts that leftover engine (seen live: a crash at 18:05 left its headless browser playing
 * on, adopted by the next run at 18:20). The guardian is a shell that starts the browser and then
 * waits on its own stdin, a pipe only Valen holds: when Valen's process ends for any reason the
 * pipe closes, the wait returns, and the guardian sends the browser SIGTERM (a clean Chrome exit,
 * so the profile's cookies are written). A browser that exits by itself ends the guardian too.
 *
 * Without a `/bin/sh` the command runs as it is.
 */
internal fun guarded(command: List<String>): List<String> {
    if (!Files.isExecutable(java.nio.file.Paths.get("/bin/sh"))) return command
    val script = """
        exec 3<&0
        "${'$'}@" </dev/null 3<&- &
        child=${'$'}!
        (
            while IFS= read -r _ignored <&3; do :; done
            kill -TERM "${'$'}child" 2>/dev/null
        ) &
        watcher=${'$'}!
        exec 3<&-
        trap 'trap "" TERM INT HUP; kill -TERM "${'$'}child" "${'$'}watcher" 2>/dev/null; wait "${'$'}watcher" 2>/dev/null; exit 0' TERM INT HUP
        wait "${'$'}child" 2>/dev/null
        rc=${'$'}?
        kill -TERM "${'$'}watcher" 2>/dev/null
        wait "${'$'}watcher" 2>/dev/null
        exit "${'$'}rc"
    """.trimIndent()
    return listOf("/bin/sh", "-c", script, "valen-browser") + command
}
