/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.desktop

import app.valen.core.AppRelease
import app.valen.core.PlatformDirs
import app.valen.core.Programs
import app.valen.core.UpdateRoute
import app.valen.core.DesktopShell
import app.valen.update.UpdateInstaller
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.map

/**
 * How this copy of Valen is updated, decided once from where it runs:
 *
 * - **An AppImage** (`$APPIMAGE`): Valen replaces its own file. The new one is written beside it and
 *   moved over it in one step, so the file is always a whole AppImage; the running one keeps its
 *   mounted copy until it closes. Restart starts the new file once this process is gone.
 * - **The .deb** (`/opt/valen`): the package tool installs it (`pkexec apt-get`, which asks for the
 *   password in the desktop's own window), or the desktop's installer opens it.
 * - **The Windows installer** (`%ProgramFiles%\Valen` or `%LOCALAPPDATA%\Programs\Valen`): Windows
 *   holds a running program's own file open, so the installer cannot replace it while Valen runs.
 *   Valen closes as part of the press, and one helper waits for it to end, installs the release
 *   quietly (one UAC prompt) and starts Valen again from the same path.
 * - **Nix** (anything under `/nix/store`) and **a build from source**: Valen only says a release is
 *   out. Nix copies are the flake's to update; replacing a store path is not Valen's to do.
 */
internal class DesktopInstaller(private val quit: () -> Unit) : UpdateInstaller {

    private val exe: Path? = if (PlatformDirs.isWindows) windowsExe() else
        runCatching { Files.readSymbolicLink(Paths.get("/proc/self/exe")) }.getOrNull()

    private val appImage: Path? = System.getenv("APPIMAGE")?.takeIf { it.isNotBlank() }
        ?.let { runCatching { Paths.get(it).toRealPath() }.getOrNull() }
        ?.takeIf { Files.isRegularFile(it) }

    private val fromNix = !PlatformDirs.isWindows && (
        listOfNotNull(exe, appImage).any { it.startsWith("/nix/store") } ||
            System.getenv("APPDIR")?.startsWith("/nix/store") == true
        )

    private val fromDeb = !PlatformDirs.isWindows && exe?.startsWith("/opt/valen") == true

    /** A copy the Windows installer put here, rather than a folder someone unzipped. */
    private val fromInstaller = PlatformDirs.isWindows && exe != null && isInstalledWindowsPath(exe)

    override val route: UpdateRoute = when {
        fromNix -> UpdateRoute.Tell
        fromInstaller -> UpdateRoute.System
        appImage != null -> UpdateRoute.Itself
        fromDeb -> UpdateRoute.System
        else -> UpdateRoute.Tell
    }

    override val platform: String? = when (route) {
        UpdateRoute.Itself -> "linux-appimage"
        UpdateRoute.System -> if (fromInstaller) "windows-exe" else "linux-deb"
        UpdateRoute.Tell -> null
    }

    override val elsewhere: String? = when {
        fromNix -> "This copy comes from Nix, so it is updated with the flake."
        route == UpdateRoute.Tell -> "This is a build from source. Releases are on GitHub."
        else -> null
    }

    override suspend fun install(file: File, release: AppRelease): UpdateInstaller.Outcome = when (route) {
        UpdateRoute.Itself -> replaceAppImage(file)
        UpdateRoute.System -> if (fromInstaller) installWindows(file, release) else installDeb(file)
        UpdateRoute.Tell -> UpdateInstaller.Outcome.Failed("This copy is not updated by Valen")
    }

    private fun replaceAppImage(file: File): UpdateInstaller.Outcome {
        val target = appImage ?: return UpdateInstaller.Outcome.Failed("Valen could not find its AppImage")
        val dir = target.parent
        if (!Files.isWritable(dir)) {
            return UpdateInstaller.Outcome.Failed("Valen cannot write to ${dir}, so it cannot replace itself there")
        }
        // Written in the same folder first, so the move is a rename on one file system: the
        // AppImage's name always holds a whole file, the old one or the new one.
        val next = dir.resolve(".${target.fileName}.update")
        return try {
            Files.copy(file.toPath(), next, StandardCopyOption.REPLACE_EXISTING)
            Files.setPosixFilePermissions(next, PosixFilePermissions.fromString("rwxr-xr-x"))
            Files.move(next, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            file.delete()
            UpdateInstaller.Outcome.InPlace
        } catch (e: Exception) {
            runCatching { Files.deleteIfExists(next) }
            UpdateInstaller.Outcome.Failed("Valen could not replace its AppImage: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun installDeb(file: File): UpdateInstaller.Outcome {
        val pkexec = onPath("pkexec")
        val apt = onPath("apt-get")
        if (pkexec != null && apt != null) {
            val process = ProcessBuilder(pkexec, apt, "install", "-y", "--allow-downgrades", file.absolutePath)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start()
            if (!process.waitFor(15, TimeUnit.MINUTES)) {
                process.destroy()
                return UpdateInstaller.Outcome.Failed("The package tool did not finish")
            }
            return when (process.exitValue()) {
                0 -> UpdateInstaller.Outcome.InPlace
                // pkexec: the password window was closed, or not given.
                126, 127 -> UpdateInstaller.Outcome.Failed("The install was not allowed")
                else -> UpdateInstaller.Outcome.Failed("apt-get could not install the update (${process.exitValue()})")
            }
        }
        // No apt here: the desktop's own software installer opens the package.
        return if (openTarget(file.absolutePath)) UpdateInstaller.Outcome.HandedOver
        else UpdateInstaller.Outcome.Failed("Nothing here installs a .deb; it is in ${file.parent}")
    }

    /**
     * One helper does the whole update, and Valen closes as part of the press. Windows keeps Valen's
     * own .exe open, so the installer cannot replace it while Valen runs: the helper waits for this
     * process to end, installs quietly, and only then starts Valen again from the same path — the new
     * version when the install succeeded, the old one when it did not, so a declined prompt never
     * leaves the person without a player. Two helpers waiting on the same pid (one installing, one
     * restarting) used to race: the restart started the old .exe while the installer was replacing it.
     */
    private fun installWindows(file: File, release: AppRelease): UpdateInstaller.Outcome {
        val target = exe?.toString()
            ?: return UpdateInstaller.Outcome.Failed("Valen could not find its own launcher")
        val script = windowsUpdateScript(
            pid = ProcessHandle.current().pid(),
            installer = file.absolutePath,
            elevate = true,
            target = target,
            note = File(updatesFolder(), INSTALL_NOTE),
            releaseCode = release.code,
        )
        if (!runPowerShell(script)) {
            return UpdateInstaller.Outcome.Failed("Windows could not start the installer; it is in ${file.parent}")
        }
        quit()
        return UpdateInstaller.Outcome.HandedOver
    }

    /** The note a helper left when an install did not finish, read once so it is said once. */
    override fun pendingFailure(code: Int): String? {
        val note = File(updatesFolder(), INSTALL_NOTE)
        val text = runCatching { note.readText().trim() }.getOrNull() ?: return null
        runCatching { note.delete() }
        return noteReason(text, code)
    }

    /** A hidden, non-interactive PowerShell that outlives this process. */
    private fun runPowerShell(script: String): Boolean {
        val powershell = Programs.onPath("powershell.exe")?.toString()
            ?: "C:\\Windows\\System32\\WindowsPowerShell\\v1.0\\powershell.exe"
        return runCatching {
            ProcessBuilder(powershell, "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-Command", script)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            true
        }.getOrDefault(false)
    }

    /**
     * Starts the new version once this process has gone (one Valen at a time: the profile, the
     * DevTools port and the media session are shared), then closes this one the usual way. A Windows
     * install never comes here: its own helper starts the new version once the install is done.
     */
    override fun restart() {
        val start = when (route) {
            UpdateRoute.Itself -> appImage?.toString()
            UpdateRoute.System -> exe?.toString()
            UpdateRoute.Tell -> null
        } ?: return
        val pid = ProcessHandle.current().pid().toString()
        val wait = "while kill -0 \"$1\" 2>/dev/null; do sleep 0.3; done; exec \"$2\""
        val command = buildList {
            onPath("setsid")?.let { add(it) }
            addAll(listOf("/bin/sh", "-c", wait, "valen-restart", pid, start))
        }
        runCatching {
            ProcessBuilder(command)
                .redirectInput(ProcessBuilder.Redirect.from(File("/dev/null")))
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .also { pb ->
                    // The new AppImage sets its own; the old mount's would point at a folder that goes away.
                    listOf("APPIMAGE", "APPDIR", "ARGV0", "OWD").forEach { pb.environment().remove(it) }
                }
                .start()
        }.onFailure {
            System.err.println("valen: could not start the new version: ${it.message}")
            return
        }
        quit()
    }

    override fun open(url: String) {
        if (url.startsWith("https://")) openTarget(url)
    }

    /** The desktop's own "open this": `xdg-open` on Linux, the shell's handler on Windows. */
    private fun openTarget(target: String): Boolean {
        if (PlatformDirs.isWindows) return DesktopShell.open(target)
        return runCatching {
            ProcessBuilder(onPath("xdg-open") ?: return false, target)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            true
        }.getOrDefault(false)
    }

    private fun onPath(name: String): String? = Programs.findString(name)

    internal companion object {
        /** What the helper leaves when an install did not finish: `<release number>:<exit code>`. */
        const val INSTALL_NOTE = "install-note.txt"

        /**
         * The helper's whole work, in order: wait for Valen to end, install, note a failure, start
         * Valen again. jpackage's `.exe` is msiwrapper, which hands its arguments to `msiexec /i`, so
         * `/quiet /norestart` installs with no window. The wrapper does not elevate itself, and a
         * quiet per-machine install cannot ask for elevation, so [elevate] raises the one UAC prompt.
         * Valen is started afterwards either way: the same path is the new version once the install
         * succeeded and the old one when it did not.
         */
        fun windowsUpdateScript(
            pid: Long,
            installer: String,
            elevate: Boolean,
            target: String,
            note: File,
            releaseCode: Int,
        ): String {
            val run = if (elevate) "-Verb RunAs" else "-NoNewWindow"
            return "Wait-Process -Id $pid -ErrorAction SilentlyContinue; " +
                "\$code = -1; " +
                "try { \$p = Start-Process -FilePath '${psEscape(installer)}' -ArgumentList '/quiet','/norestart' " +
                "$run -Wait -PassThru -ErrorAction Stop; \$code = 0; try { \$code = \$p.ExitCode } catch { } } " +
                "catch { \$code = if (\$_.Exception.Message -match 'cancel') { 1602 } else { -1 } }; " +
                "if (\$code -ne 0 -and \$code -ne 3010) { " +
                "Set-Content -LiteralPath '${psEscape(note.absolutePath)}' -Value ('$releaseCode:' + \$code) -Encoding ASCII }; " +
                "Start-Process -FilePath '${psEscape(target)}' -NoNewWindow"
        }

        /** The note's words for the release it names; null when it names another, or cannot be read. */
        fun noteReason(text: String, code: Int): String? {
            val forRelease = text.substringBefore(':').toIntOrNull() ?: return null
            return if (forRelease == code) installReason(text.substringAfter(':')) else null
        }

        /** Why a quiet install did not finish, in the words Windows' own exit codes mean. */
        fun installReason(code: String): String = when (code.trim()) {
            "1602" -> "The install was not allowed"
            "1618" -> "Another install is running; try again when it has finished"
            "1638" -> "Windows says another version of Valen is already installed"
            "-1" -> "Windows could not run the installer"
            else -> "Windows could not install the update (${code.trim()})"
        }

        /** The launcher `Valen.exe` this process runs, as Windows names it. */
        fun windowsExe(): Path? {
            val command = runCatching { ProcessHandle.current().info().command().orElse(null) }.getOrNull()
            if (!command.isNullOrBlank()) return runCatching { Paths.get(command).toAbsolutePath() }.getOrNull()
            // `java.home` is `<app>\runtime`: the launcher is one level up.
            return runCatching {
                Paths.get(System.getProperty("java.home")).parent?.resolve("Valen.exe")
            }.getOrNull()
        }

        /** Whether [exe] sits where the MSI puts it, rather than in a folder someone unzipped. */
        fun isInstalledWindowsPath(exe: Path): Boolean {
            val roots = listOfNotNull(
                System.getenv("ProgramFiles"),
                System.getenv("ProgramFiles(x86)"),
                System.getenv("LOCALAPPDATA")?.let { "$it\\Programs" },
            )
            val path = exe.toString().lowercase()
            return roots.any { path.startsWith(it.lowercase()) }
        }

        /** A single-quoted PowerShell literal. */
        fun psEscape(text: String): String = text.replace("'", "''")
    }
}

/** Where the desktop's updater keeps its state and downloads: Valen's cache folder plus `updates`. */
internal fun updatesFolder(): File = PlatformDirs.cache.resolve("updates").toFile()

/** The desktop's updater and how it is joined to the app once the coordinator exists. */
internal class DesktopUpdater(val updates: app.valen.update.GithubUpdater) {
    private var coordinator: app.valen.core.PlaybackCoordinator? = null

    /** Follows Settings → About. A ready release is shown by the UI's update sheet. */
    fun follow(coordinator: app.valen.core.PlaybackCoordinator) {
        this.coordinator = coordinator
        updates.start(coordinator.settings.map { it.updates })
    }
}

internal fun desktopUpdater(
    scope: kotlinx.coroutines.CoroutineScope,
    rootHttp: okhttp3.OkHttpClient = okhttp3.OkHttpClient(),
    quit: () -> Unit,
): DesktopUpdater {
    val http = rootHttp.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    val updates = app.valen.update.GithubUpdater(
        current = ValenBuild.VERSION,
        repo = System.getenv("VALEN_UPDATE_REPO")?.takeIf { it.contains('/') } ?: ValenBuild.UPDATE_REPO,
        installer = DesktopInstaller(quit),
        http = http,
        scope = scope,
        folder = updatesFolder(),
    )
    return DesktopUpdater(updates)
}
