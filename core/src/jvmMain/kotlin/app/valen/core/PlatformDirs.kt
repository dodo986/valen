/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Where this desktop keeps what it keeps: settings, playlists, the listening log, the song cache,
 * the private Chrome profile, downloads.
 *
 * On Linux that is the XDG layout Valen has always used (`$XDG_CONFIG_HOME/valen`,
 * `$XDG_DATA_HOME/valen`, `$XDG_CACHE_HOME/valen`, `$XDG_MUSIC_DIR`), and every one of those
 * variables still wins when it is set, so a screenshot run can point a scratch folder at it.
 *
 * On Windows the same four things live where a Windows program puts them: `%APPDATA%\Valen` for
 * what the person owns (settings, playlists, sessions), `%LOCALAPPDATA%\Valen` for what can be
 * thrown away or is large (the song cache, lyrics, the Chrome profile, update downloads), and the
 * `Music` folder for downloads. The folder is capitalised there, as Windows applications do.
 *
 * One object so the two halves can never drift: a settings store writing to one folder while the
 * lyrics cache reads another is how a person loses their playlists.
 */
object PlatformDirs {

    val isWindows: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
    val isMac: Boolean = System.getProperty("os.name").orEmpty().contains("Mac", ignoreCase = true)
    val isLinux: Boolean = !isWindows && !isMac

    /** `~`, from the JVM (Windows answers `C:\Users\<name>`). */
    val home: Path = Paths.get(System.getProperty("user.home"))

    /** What Valen's folder is called under the config, data and cache roots. */
    private val folder: String = if (isWindows) "Valen" else "valen"

    private fun env(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() }

    /** Settings, the Lyprio endpoint, the playlists, the listening log, service sessions. */
    val config: Path = root(
        override = env("XDG_CONFIG_HOME"),
        windows = env("APPDATA")?.let { Paths.get(it) },
        mac = home.resolve("Library/Application Support"),
        linux = home.resolve(".config"),
    ).resolve(folder)

    /** Everything Valen owns that is not settings: playlists, sessions, downloads index. */
    val data: Path = root(
        override = env("XDG_DATA_HOME"),
        windows = env("APPDATA")?.let { Paths.get(it) },
        mac = home.resolve("Library/Application Support"),
        linux = home.resolve(".local/share"),
    ).resolve(folder)

    /** Songs, lyrics, covers, the Chrome profile, update downloads: safe to delete. */
    val cache: Path = root(
        override = env("XDG_CACHE_HOME"),
        windows = env("LOCALAPPDATA")?.let { Paths.get(it) },
        mac = home.resolve("Library/Caches"),
        linux = home.resolve(".cache"),
    ).resolve(folder)

    /** Where downloaded playlists go, unless `VALEN_DOWNLOADS_DIR` says otherwise. */
    val music: Path = run {
        env("XDG_MUSIC_DIR")?.let { return@run Paths.get(it) }
        if (isWindows) {
            // Windows redirects Music (OneDrive, another drive); the shell's own answer is the
            // only one that follows that, so it is asked before the plain guess.
            knownMusicFolder() ?: home.resolve("Music")
        } else {
            xdgMusicDir() ?: home.resolve("Music")
        }
    }

    /** A file or folder under [root], with the parents made. */
    fun under(root: Path, vararg parts: String): Path {
        var path = root
        parts.forEach { path = path.resolve(it) }
        return path
    }

    /**
     * Where downloads go: `$VALEN_DOWNLOADS_DIR`, else `Music/Valen`. Kept here rather than in
     * `libs:audio`, whose shelf is also the phone's and cannot see this object.
     */
    val downloads: Path = env("VALEN_DOWNLOADS_DIR")?.let { Paths.get(it) } ?: music.resolve("Valen")

    /** The parent made, then the path: what every store does before it writes. */
    fun prepared(path: Path): Path {
        path.parent?.let { runCatching { Files.createDirectories(it) } }
        return path
    }

    private fun root(override: String?, windows: Path?, mac: Path, linux: Path): Path = when {
        override != null -> Paths.get(override)
        isWindows -> windows ?: home.resolve("AppData/Roaming")
        isMac -> mac
        else -> linux
    }

    /** `XDG_MUSIC_DIR` from `~/.config/user-dirs.dirs`, which is how a Linux desktop redirects it. */
    private fun xdgMusicDir(): Path? = runCatching {
        val file = root(
            override = env("XDG_CONFIG_HOME"),
            windows = null,
            mac = home.resolve("Library/Application Support"),
            linux = home.resolve(".config"),
        ).resolve("user-dirs.dirs")
        if (!Files.isRegularFile(file)) return@runCatching null
        Files.readAllLines(file)
            .firstOrNull { it.startsWith("XDG_MUSIC_DIR=") }
            ?.substringAfter('=')?.trim('"')
            ?.replace("\$HOME", home.toString())
            ?.let { Paths.get(it) }
    }.getOrNull()

    /**
     * `FOLDERID_Music` as the shell knows it, from the registry's user-shell-folders entry. A
     * `%USERPROFILE%\Music` that the person has moved to another drive would otherwise not be
     * found, and downloads would land in a folder nobody opens.
     */
    private fun knownMusicFolder(): Path? = runCatching {
        val key = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Explorer\\User Shell Folders"
        val process = ProcessBuilder("reg", "query", key, "/v", "My Music")
            .redirectErrorStream(true)
            .start()
        val text = process.inputStream.bufferedReader().use { it.readText() }
        if (!process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS) || process.exitValue() != 0) return@runCatching null
        // "    My Music    REG_EXPAND_SZ    C:\Users\me\Music"
        val raw = text.lineSequence()
            .firstOrNull { it.contains("My Music") }
            ?.trim()
            ?.split(Regex("\\s{2,}"))
            ?.lastOrNull()
            ?: return@runCatching null
        if (raw.isBlank()) return@runCatching null
        // The value is REG_EXPAND_SZ: `%USERPROFILE%` and friends stand for what they say.
        val expanded = Regex("%([^%]+)%").replace(raw) { m -> System.getenv(m.groupValues[1]) ?: m.value }
        Paths.get(expanded).takeIf { Files.isDirectory(it) }
    }.getOrNull()

    /**
     * Copies user data left in the old XDG-under-home folders (`~/.config/valen`,
     * `~/.local/share/valen`) into `%APPDATA%\Valen` on Windows when an older build stored it
     * there. Never deletes the source files and never overwrites populated data in the target.
     */
    fun migrateLegacyWindowsData() {
        if (!isWindows || env("XDG_CONFIG_HOME") != null || env("XDG_DATA_HOME") != null) return
        migrateLegacy(
            legacyConfig = home.resolve(".config/valen"),
            legacyData = home.resolve(".local/share/valen"),
            targetConfig = config,
            targetData = data,
        )
    }

    internal fun migrateLegacy(
        legacyConfig: Path,
        legacyData: Path,
        targetConfig: Path,
        targetData: Path,
    ) {
        if (!Files.isDirectory(legacyConfig) && !Files.isDirectory(legacyData)) return

        runCatching {
            val legacy = legacyConfig.resolve("settings.json")
            val target = targetConfig.resolve("settings.json")
            if (isNonEmptyFile(legacy)) {
                val legacyText = Files.readString(legacy)
                val shouldCopy = isMissingOrEmpty(target) || (
                    isDefaultSettings(SettingsStore(read = { Files.readString(target) }, write = {}).load()) &&
                        !isDefaultSettings(SettingsStore(read = { legacyText }, write = {}).load())
                    )
                if (shouldCopy) SafeJsonFile(target.toFile()).save(legacyText)
            }
        }

        runCatching {
            val legacy = legacyConfig.resolve("lyprio.json")
            val target = targetConfig.resolve("lyprio.json")
            if (isNonEmptyFile(legacy) && isMissingOrEmpty(target)) {
                SafeJsonFile(target.toFile()).save(Files.readString(legacy))
            }
        }

        runCatching {
            val legacy = legacyData.resolve("playlists.json")
            val target = targetData.resolve("playlists.json")
            if (isNonEmptyFile(legacy)) {
                val legacyText = Files.readString(legacy)
                val shouldCopy = isMissingOrEmpty(target) || (
                    PlaylistStore(read = { Files.readString(target) }, write = {}).load().isEmpty() &&
                        PlaylistStore(read = { legacyText }, write = {}).load().isNotEmpty()
                    )
                if (shouldCopy) SafeJsonFile(target.toFile()).save(legacyText)
            }
        }

        runCatching {
            val legacy = legacyData.resolve("listening.json")
            val target = targetData.resolve("listening.json")
            if (isNonEmptyFile(legacy)) {
                val legacyText = Files.readString(legacy)
                val targetLog = ListeningStore(read = { Files.readString(target) }, write = {}).load()
                val legacyLog = ListeningStore(read = { legacyText }, write = {}).load()
                val shouldCopy = isMissingOrEmpty(target) || (
                    targetLog.totalMs == 0L && targetLog.plays == 0 &&
                        (legacyLog.totalMs > 0L || legacyLog.plays > 0)
                    )
                if (shouldCopy) SafeJsonFile(target.toFile()).save(legacyText)
            }
        }

        runCatching {
            val legacy = legacyData.resolve("sessions.json")
            val target = targetData.resolve("sessions.json")
            if (isNonEmptyFile(legacy) && isMissingOrEmpty(target)) {
                SafeJsonFile(target.toFile(), ownerOnly = true).save(Files.readString(legacy))
            }
        }

        runCatching {
            val legacy = legacyData.resolve("downloads.json")
            val target = targetData.resolve("downloads.json")
            if (isNonEmptyFile(legacy) && isMissingOrEmpty(target)) {
                SafeJsonFile(target.toFile()).save(Files.readString(legacy))
            }
        }

        runCatching { copyMissingTree(legacyData.resolve("profile"), targetData.resolve("profile")) }
        runCatching { copyMissingTree(legacyData.resolve("chrome"), targetData.resolve("chrome")) }
    }

    private fun isDefaultSettings(s: AppSettings): Boolean =
        !s.onboarded &&
            s.profileName.isBlank() &&
            s.favouriteArtists.isEmpty() &&
            s.favouriteSongs.isEmpty() &&
            s.session == null

    private fun isNonEmptyFile(path: Path): Boolean =
        Files.isRegularFile(path) && runCatching { Files.size(path) > 0L }.getOrDefault(false)

    private fun isMissingOrEmpty(path: Path): Boolean =
        !Files.exists(path) || runCatching { Files.size(path) == 0L }.getOrDefault(false)

    private fun copyMissingTree(sourceDir: Path, targetDir: Path) {
        if (!Files.isDirectory(sourceDir)) return
        Files.walk(sourceDir).use { stream ->
            stream.forEach { src ->
                runCatching {
                    val rel = sourceDir.relativize(src)
                    val dst = targetDir.resolve(rel)
                    if (Files.isDirectory(src)) {
                        Files.createDirectories(dst)
                    } else if (Files.isRegularFile(src) && !Files.exists(dst)) {
                        dst.parent?.let { Files.createDirectories(it) }
                        Files.copy(src, dst)
                    }
                }
            }
        }
    }
}
