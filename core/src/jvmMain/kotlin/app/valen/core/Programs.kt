/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Finding the programs Valen runs: `ffplay`, `ffprobe`, `ffmpeg`, a browser, `reg`.
 *
 * One place, because the rules differ and the rest of the code kept getting them half right:
 * `PATH` is split by `;` on Windows and `:` elsewhere, and Windows only runs a file with an
 * extension from `PATHEXT` (so `ffplay` is not found where `ffplay.exe` is). `Files.isExecutable`
 * is not a useful test there either: Windows decides by extension, not by a mode bit.
 */
object Programs {

    private val windows: Boolean = PlatformDirs.isWindows

    /** `PATHEXT`, upper-cased as Windows keeps it; `.EXE` alone is enough when it is not set. */
    private val extensions: List<String> = if (!windows) {
        listOf("")
    } else {
        val raw = System.getenv("PATHEXT")?.takeIf { it.isNotBlank() }
            ?: ".COM;.EXE;.BAT;.CMD"
        raw.split(';').mapNotNull { it.trim().takeIf { it.isNotEmpty() } }.ifEmpty { listOf(".EXE") }
    }

    /** A file this platform would run. */
    fun isExecutable(path: Path): Boolean = when {
        !Files.isRegularFile(path) -> false
        // Windows decides by extension, not by a mode bit, and `Files.isExecutable` there answers
        // "yes" for any readable file: `ffplay` without `.exe` would look runnable and would not be.
        windows -> extensions.any { path.fileName.toString().endsWith(it, ignoreCase = true) }
        else -> Files.isExecutable(path)
    }

    /**
     * [name] as an executable: `$env` when it names one, otherwise the first match on `PATH`.
     * On Windows every `PATHEXT` extension is tried, so `find("ffplay")` answers `ffplay.exe`.
     */
    fun find(name: String, env: String? = null): Path? {
        env?.let { variable ->
            System.getenv(variable)?.takeIf { it.isNotBlank() }?.let { value ->
                val path = runCatching { Paths.get(value) }.getOrNull()
                if (path != null && isExecutable(path)) return path.toAbsolutePath()
            }
        }
        bundled(name)?.let { return it }
        return findOn(name, System.getenv("PATH").orEmpty())
    }

    /**
     * FFmpeg packaged beside Valen on Windows (`<app>\app\resources\ffmpeg\…`), ahead of anything
     * on the machine: the bundle is the build Valen was verified with. The same lookup lives in
     * `libs/audio`'s `BundledTools` for the sinks, which cannot reach this JVM-half object.
     */
    private fun bundled(name: String): Path? {
        if (!windows) return null
        val roots = buildList {
            System.getenv("VALEN_BUNDLED_FFMPEG")?.takeIf { it.isNotBlank() }?.let { add(Paths.get(it)) }
            System.getProperty("compose.application.resources.dir")?.takeIf { it.isNotBlank() }?.let { add(Paths.get(it)) }
            System.getProperty("java.home")?.takeIf { it.isNotBlank() }?.let { add(Paths.get(it)) }
            runCatching { ProcessHandle.current().info().command().orElse(null)?.let { Paths.get(it).parent } }
                .getOrNull()?.let { add(it) }
        }
        for (root in roots) {
            for (relative in listOf("ffmpeg", "../ffmpeg", "../../ffmpeg", "ffmpeg/bin", "../ffmpeg/bin")) {
                for (exe in listOf("$name.exe", name)) {
                    val candidate = runCatching { root.resolve(relative).resolve(exe).normalize() }.getOrNull() ?: continue
                    if (isExecutable(candidate)) return candidate.toAbsolutePath()
                }
            }
        }
        return null
    }

    /** [name] looked for in [path] only: the same rules, without the environment. */
    internal fun findOn(name: String, path: String): Path? {
        val dirs = path.split(File.pathSeparatorChar).filter { it.isNotBlank() } + windowsDirs
        for (dir in dirs) {
            val direct = runCatching { Paths.get(dir, name) }.getOrNull()
            // A name that already carries a runnable extension is asked for as it is.
            if (direct != null && isExecutable(direct)) return runCatching { direct.toAbsolutePath() }.getOrNull()
            for (extension in extensions) {
                if (extension.isEmpty()) continue
                val candidate = runCatching { Paths.get(dir, name + extension) }.getOrNull() ?: continue
                if (isExecutable(candidate)) return candidate.toAbsolutePath()
            }
        }
        return null
    }

    /**
     * Where Windows puts programs this process's `PATH` may not name: a package installed while
     * Valen runs only reaches a shell started afterwards, and a program started by an installer
     * keeps the environment it inherited. Walked once, then remembered.
     */
    private val windowsDirs: List<String> by lazy {
        if (!windows) return@lazy emptyList()
        val out = LinkedHashSet<String>()
        fun add(path: String?) {
            if (!path.isNullOrBlank()) out.add(path)
        }
        val local = System.getenv("LOCALAPPDATA")
        val home = System.getProperty("user.home")
        val programData = System.getenv("PROGRAMDATA")
        val programFiles = System.getenv("ProgramFiles")
        add(local?.let { "$it\\Microsoft\\WinGet\\Links" })
        add("$home\\scoop\\shims")
        add(programData?.let { "$it\\chocolatey\\bin" })
        add("C:\\ffmpeg\\bin")
        add(programFiles?.let { "$it\\ffmpeg\\bin" })
        add(programFiles?.let { "$it\\FFmpeg\\bin" })
        add(local?.let { "$it\\Programs\\ffmpeg\\bin" })
        // A winget package keeps its payload under Packages\<id>\<name-version>\bin.
        runCatching {
            val packages = local?.let { Paths.get(it, "Microsoft", "WinGet", "Packages") } ?: return@runCatching
            if (!Files.isDirectory(packages)) return@runCatching
            Files.walk(packages, 3).use { stream ->
                stream.filter { Files.isDirectory(it) && it.fileName.toString() == "bin" }
                    .forEach { out.add(it.toString()) }
            }
        }
        out.toList()
    }

    /** [name] as a string for `ProcessBuilder`, or null when this machine has no such program. */
    fun findString(name: String, env: String? = null): String? = find(name, env)?.toString()

    /** [name] on `PATH` only (no override variable). */
    fun onPath(name: String): Path? = find(name)
}
