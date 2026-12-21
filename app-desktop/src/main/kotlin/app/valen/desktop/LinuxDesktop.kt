/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.desktop

import app.valen.core.PlatformDirs
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption

/**
 * What a Linux desktop needs to show Valen as Valen rather than as a Kotlin process.
 *
 * The window's X11 class is [APP_ID] (`X11WindowSizing` sets it before the window exists), and
 * a run that did not come from an installed package — the AppImage, a checkout's app image —
 * leaves a desktop entry and icon in the user's XDG folders so the dock and overview can find
 * them. An installed `.deb` already ships both in `/usr/share`, so nothing is written there.
 */
internal object LinuxDesktop {
    const val APP_ID = "valen"

    /**
     * Writes `$XDG_DATA_HOME/applications/valen.desktop` and the icon in hicolor when the
     * process is an AppImage or a Valen app-image launcher and no package installed an entry.
     * Returns true when a file was written or changed.
     */
    fun ensureInstalled(
        executable: String? = runningExecutable(),
        dataHome: Path = dataHome(),
        dataDirs: List<Path> = dataDirs(),
        icon: ByteArray? = null,
    ): Boolean {
        if (!PlatformDirs.isLinux) return false
        // A Gradle/dev run has no AppImage or `Valen` launcher of its own, but the dock still
        // needs an entry to resolve `valen` to the right icon (and not an older stash entry).
        val exec = executable?.takeIf { it.isNotBlank() } ?: fallbackExecutable()
        if (dataDirs.any { Files.isRegularFile(it.resolve("applications/$APP_ID.desktop")) }) return false
        val iconBytes = icon ?: return false

        val iconFile = dataHome.resolve("icons/hicolor/512x512/apps/$APP_ID.png")
        val entryFile = dataHome.resolve("applications/$APP_ID.desktop")
        val entry = entryText(exec).toByteArray(Charsets.UTF_8)

        var changed = false
        if (!hasContent(iconFile, iconBytes)) {
            write(iconFile, iconBytes)
            changed = true
        }
        if (!hasContent(entryFile, entry)) {
            write(entryFile, entry)
            changed = true
        }
        return changed
    }

    /** The desktop entry `Exec=` points at: the AppImage's own file, else a `Valen` launcher. */
    internal fun runningExecutable(
        env: Map<String, String> = System.getenv(),
        command: String? = ProcessHandle.current().info().command().orElse(null),
    ): String? {
        env["APPIMAGE"]?.takeIf { it.isNotBlank() }?.let { return it }
        val cmd = command?.takeIf { it.isNotBlank() } ?: return null
        val name = runCatching { Paths.get(cmd).fileName?.toString() }.getOrNull() ?: return null
        return if (name.equals("valen", ignoreCase = true)) cmd else null
    }

    /** What a development run's entry can point at: the checkout's app image, else `valen`. */
    internal fun fallbackExecutable(
        workDir: Path = Paths.get(System.getProperty("user.dir") ?: "."),
    ): String {
        val launcher = workDir.resolve("app-desktop/build/compose/binaries/main/app/Valen/bin/Valen")
        return if (Files.isExecutable(launcher)) launcher.toString() else APP_ID
    }

    internal fun entryText(exec: String): String =
        """
        [Desktop Entry]
        Type=Application
        Version=1.0
        Name=Valen
        GenericName=Music Player
        Comment=A music player for Spotify, YouTube Music and SoundCloud
        Exec=${execArgument(exec)} %U
        Icon=$APP_ID
        Terminal=false
        Categories=AudioVideo;Audio;Player;
        Keywords=music;player;spotify;youtube;music;soundcloud;
        StartupNotify=true
        StartupWMClass=$APP_ID
        MimeType=x-scheme-handler/valen;
        """.trimIndent() + "\n"

    /** One `Exec` argument quoted as the Desktop Entry spec requires. */
    internal fun execArgument(path: String): String {
        val escaped = buildString(path.length + 2) {
            for (c in path) {
                when (c) {
                    '"', '`', '$', '\\' -> {
                        append('\\')
                        append(c)
                    }
                    '%' -> append("%%")
                    else -> append(c)
                }
            }
        }
        return "\"$escaped\""
    }

    internal fun dataHome(env: Map<String, String> = System.getenv(), home: Path = PlatformDirs.home): Path {
        val raw = env["XDG_DATA_HOME"]?.takeIf { it.isNotBlank() }
        return if (raw != null) {
            Paths.get(raw)
        } else {
            home.resolve(".local/share")
        }
    }

    internal fun dataDirs(
        env: Map<String, String> = System.getenv(),
        home: Path = PlatformDirs.home,
    ): List<Path> {
        val dirs = mutableListOf<Path>()
        val raw = env["XDG_DATA_DIRS"]?.takeIf { it.isNotBlank() } ?: "/usr/local/share:/usr/share"
        raw.split(':').filter { it.isNotBlank() }.forEach { dirs.add(Paths.get(it)) }
        // Flatpak exports sit outside XDG_DATA_DIRS on many desktops.
        dirs.add(home.resolve(".local/share/flatpak/exports/share"))
        dirs.add(Paths.get("/var/lib/flatpak/exports/share"))
        return dirs
    }

    private fun hasContent(file: Path, bytes: ByteArray): Boolean =
        Files.isRegularFile(file) &&
            runCatching { Files.readAllBytes(file).contentEquals(bytes) }.getOrDefault(false)

    private fun write(file: Path, bytes: ByteArray) {
        file.parent?.let { Files.createDirectories(it) }
        val temp = file.resolveSibling(file.fileName.toString() + ".tmp")
        Files.write(temp, bytes)
        try {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
