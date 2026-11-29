/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import java.nio.file.Paths

/**
 * FFmpeg packaged beside Valen (`<app>\app\resources\ffmpeg\ffplay.exe`), so a Windows copy plays
 * without anything installed on the machine. The anchors are the browser's (see the desktop
 * host's `Windows.bundledBrowserCandidates`): where jpackage puts the application resources, and
 * the folders a development run stands in. Windows only — elsewhere the system's FFmpeg is the
 * one, as it always was.
 *
 * Found here rather than through `core.Programs`: this library is also the phone's, and that
 * object lives in core's JVM half, which an APK does not contain.
 */
object BundledTools {

    /** [name] (`ffplay`, `ffmpeg`, `ffprobe`) from the bundle, or null when there is none. */
    fun find(name: String): String? {
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)) return null
        val roots = buildList {
            System.getenv("VALEN_BUNDLED_FFMPEG")?.takeIf { it.isNotBlank() }?.let { add(Paths.get(it)) }
            System.getProperty("compose.application.resources.dir")?.takeIf { it.isNotBlank() }?.let { add(Paths.get(it)) }
            System.getProperty("java.home")?.takeIf { it.isNotBlank() }?.let { add(Paths.get(it)) }
            runCatching { ProcessHandle.current().info().command().orElse(null)?.let { Paths.get(it).parent } }
                .getOrNull()?.let { add(it) }
            runCatching {
                BundledTools::class.java.protectionDomain?.codeSource?.location?.toURI()?.let { Paths.get(it).parent }
            }.getOrNull()?.let { add(it) }
        }
        val names = listOf("$name.exe", name)
        val relatives = listOf("ffmpeg", "../ffmpeg", "../../ffmpeg", "ffmpeg/bin", "../ffmpeg/bin")
        for (root in roots) {
            for (relative in relatives) {
                for (exe in names) {
                    val candidate = runCatching { root.resolve(relative).resolve(exe).normalize() }.getOrNull() ?: continue
                    if (candidate.toFile().isFile) return candidate.toAbsolutePath().toString()
                }
            }
        }
        return null
    }
}