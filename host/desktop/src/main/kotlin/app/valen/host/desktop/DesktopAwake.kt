/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.desktop

import app.valen.core.PlaybackCoordinator
import app.valen.core.PlatformDirs
import app.valen.core.Programs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps the desktop OS from entering idle sleep / Windows Modern Standby while audio is actively
 * playing or buffering, while still letting the display turn off normally.
 *
 * - Windows: calls `SetThreadExecutionState(ES_CONTINUOUS | ES_SYSTEM_REQUIRED)` on a single
 *   dedicated daemon thread (since Windows tracks execution state per thread).
 * - Linux: holds a lightweight `systemd-inhibit --what=sleep:idle` block while playing when
 *   `systemd-inhibit` is installed, releasing immediately on pause/stop/exit.
 */
class DesktopAwake(private val scope: CoroutineScope) : AutoCloseable {
    private val closed = AtomicBoolean(false)
    private var watchJob: Job? = null
    private var keepAliveJob: Job? = null

    private val winExecutor by lazy {
        Executors.newSingleThreadExecutor { r -> Thread(r, "valen-win-awake").apply { isDaemon = true } }
    }
    @Volatile private var winExecutorStarted = false
    @Volatile private var linuxInhibitor: Process? = null
    @Volatile private var active = false

    fun start(coordinator: PlaybackCoordinator) {
        watchJob?.cancel()
        watchJob = scope.launch(Dispatchers.IO) {
            coordinator.nowPlaying
                .map { snap -> snap?.isPlaying == true || snap?.isBuffering == true }
                .distinctUntilChanged()
                .collect { playing ->
                    setAwake(playing)
                }
        }
    }

    private fun setAwake(want: Boolean) {
        if (closed.get()) return
        if (active == want) return
        active = want
        keepAliveJob?.cancel()
        keepAliveJob = null
        if (PlatformDirs.isWindows) {
            applyWindows(want)
            if (want) {
                keepAliveJob = scope.launch(Dispatchers.IO) {
                    while (isActive && active && !closed.get()) {
                        delay(WIN_REFRESH_MS)
                        if (active && !closed.get()) applyWindows(true)
                    }
                }
            }
        } else {
            applyLinux(want)
        }
    }

    private fun applyWindows(want: Boolean) {
        winExecutorStarted = true
        runCatching {
            winExecutor.execute {
                Windows.setSystemAwake(want)
            }
        }
    }

    @Synchronized
    private fun applyLinux(want: Boolean) {
        if (want) {
            if (linuxInhibitor?.isAlive == true) return
            val bin = Programs.find("systemd-inhibit") ?: return
            linuxInhibitor = runCatching {
                ProcessBuilder(
                    bin.toString(),
                    "--what=sleep:idle",
                    "--who=Valen",
                    "--why=Playing music",
                    "--mode=block",
                    "cat",
                )
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
            }.getOrNull()
        } else {
            val proc = linuxInhibitor ?: return
            linuxInhibitor = null
            runCatching { proc.outputStream.close() }
            runCatching { proc.destroy() }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        watchJob?.cancel()
        keepAliveJob?.cancel()
        active = false
        if (PlatformDirs.isWindows) {
            if (winExecutorStarted) {
                runCatching {
                    winExecutor.submit { Windows.setSystemAwake(false) }.get(500, java.util.concurrent.TimeUnit.MILLISECONDS)
                }
                runCatching { winExecutor.shutdownNow() }
            }
        } else {
            applyLinux(false)
        }
    }

    private companion object {
        private const val WIN_REFRESH_MS = 45_000L
    }
}
