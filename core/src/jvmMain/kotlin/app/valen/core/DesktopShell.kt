/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import java.util.concurrent.TimeUnit

/**
 * Handing a URL, a folder or a file to the desktop's own handler.
 *
 * Linux uses `xdg-open` (then `gio open`, then `sensible-browser`); Windows uses the shell's
 * protocol handler through `rundll32`, which needs no JNA and treats the whole argument as one
 * target, so an `&` in a URL stays a character.
 *
 * It is always a separate process: AWT's `Desktop` would load GTK into Valen on Linux, and GTK's
 * accessibility bridge aborts this JVM (see the picture chooser).
 */
object DesktopShell {

    /** Opens [target] with whatever this desktop uses for it; false when nothing took it. */
    fun open(target: String): Boolean {
        if (PlatformDirs.isWindows) return openWindows(target)
        val commands = listOf(
            listOf("xdg-open", target),
            listOf("gio", "open", target),
            listOf("sensible-browser", target),
        )
        for (command in commands) {
            val exe = Programs.find(command.first()) ?: continue
            if (start(listOf(exe.toString()) + command.drop(1))) return true
        }
        return false
    }

    private fun openWindows(target: String): Boolean {
        // `rundll32 url.dll,FileProtocolHandler <target>`: the documented way to ask Windows to
        // open a URL, a folder or a file with its default program, without a shell to quote for.
        val rundll32 = Programs.onPath("rundll32.exe")?.toString() ?: "rundll32.exe"
        return start(listOf(rundll32, "url.dll,FileProtocolHandler", target))
    }

    private fun start(command: List<String>): Boolean = runCatching {
        val process = ProcessBuilder(command)
            .redirectInput(ProcessBuilder.Redirect.PIPE)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .also {
                // An AppImage's own libraries must not leak into the browser it starts.
                it.environment().remove("LD_LIBRARY_PATH")
                it.environment().remove("LD_PRELOAD")
            }
            .start()
        process.outputStream.close()
        // A handler that fails at once (no such program) is not a success; one that stays up
        // handed the target over and is left to it.
        !process.waitFor(600, TimeUnit.MILLISECONDS) || process.exitValue() == 0
    }.getOrDefault(false)
}
