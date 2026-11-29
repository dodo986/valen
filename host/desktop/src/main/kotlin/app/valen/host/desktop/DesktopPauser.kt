/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.desktop

import app.valen.audio.ProcessPauser

/**
 * The desktop's way of stopping the playing process where it is.
 *
 * On Linux and macOS `SIGSTOP`/`SIGCONT` (the [ProcessPauser.Default] the audio library carries)
 * does it; Windows has no such signal, so [Windows.setPaused] calls ntdll directly. Where neither
 * works, the sink closes the stream on Pause and reopens it at the same place — a lookup's delay,
 * but it never claims to be paused while sound goes on.
 */
object DesktopPauser {

    fun create(): ProcessPauser = if (Windows.isWindows) WindowsPauser else ProcessPauser.Default

    private object WindowsPauser : ProcessPauser {

        override val supported: Boolean = true

        override fun setPaused(process: Process, paused: Boolean): Boolean =
            runCatching { Windows.setPaused(process.pid(), paused) }.getOrDefault(false)
    }
}
