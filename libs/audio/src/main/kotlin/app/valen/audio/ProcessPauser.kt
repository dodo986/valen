/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import java.util.concurrent.TimeUnit

/**
 * Stopping a running process where it is, and starting it again: the desktop sink's transport.
 *
 * Unix has `SIGSTOP`/`SIGCONT`, which is how `ffplay` has always been paused here. Windows has no
 * such signal, so the desktop passes in a `WindowsProcessPauser` (ntdll's `NtSuspendProcess`).
 * Where neither exists [supported] is false, and [FfplayPlayer] falls back to closing the stream
 * and reopening it at the paused place — a lookup's worth of delay, but it never claims to be
 * paused while sound goes on.
 */
interface ProcessPauser {

    /** Whether this machine can stop a running process where it is. */
    val supported: Boolean

    /** Stop (or continue) [process] where it is; false when the machine would not. */
    fun setPaused(process: Process, paused: Boolean): Boolean

    companion object {
        /** Unix signals, and "cannot" everywhere else. */
        val Default: ProcessPauser = UnixPauser
    }
}

private object UnixPauser : ProcessPauser {

    /**
     * `kill` itself, not `kill -0` (which needs a pid): what is asked is whether it is here. Found
     * here rather than through `core.Programs`, which is the desktop's JVM half: this library is
     * also the phone's.
     *
     * Never on Windows, even where a Git Bash puts `kill` on PATH: its `kill -STOP` of a native
     * Windows process exits 0 and suspends nothing, so a pauser that claimed it could stop a
     * process there would leave sound playing through a "pause". Windows stops a process through
     * the desktop host's ntdll pauser, or not at all (the stream is closed and reopened instead).
     */
    private val kill: String? = run {
        if (System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)) return@run null
        val dirs = System.getenv("PATH").orEmpty().split(java.io.File.pathSeparator).filter { it.isNotBlank() }
        dirs.asSequence().map { java.io.File(it, "kill") }.firstOrNull { it.isFile && it.canExecute() }?.absolutePath
    }

    override val supported: Boolean = kill != null && runCatching {
        ProcessBuilder(kill, "--help")
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .start()
            .waitFor(2, TimeUnit.SECONDS)
        true
    }.getOrDefault(false)

    override fun setPaused(process: Process, paused: Boolean): Boolean = runCatching {
        ProcessBuilder(kill ?: return false, if (paused) "-STOP" else "-CONT", process.pid().toString())
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .start()
            .waitFor(1, TimeUnit.SECONDS)
    }.getOrDefault(false)
}
