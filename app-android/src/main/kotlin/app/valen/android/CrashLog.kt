/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.android

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lightweight on-device crash & process-exit recorder writing privacy-safe diagnostics (app
 * version, device model, Android API, thread name, stacktrace, or API 30+ [ApplicationExitInfo]
 * for native crashes, ANRs, and LMKD/OOM kills — never tokens or user data) to
 * `filesDir/last-crash.txt` so users can inspect or copy the exact error from Settings → About.
 */
object CrashLog {
    private const val FILE_NAME = "last-crash.txt"
    private const val LAST_EXIT_TS_FILE = "last-exit-ts.txt"
    private const val MAX_CHARS = 32_768
    private const val MAX_TRACE_CHARS = 16_384

    @Volatile
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            record(app, "uncaught:${thread.name}", throwable)
            previous?.uncaughtException(thread, throwable)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Thread({ recordPreviousAbnormalExit(app) }, "valen-exit-info").apply {
                isDaemon = true
                start()
            }
        }
    }

    fun record(context: Context?, source: String, throwable: Throwable) {
        val dir = context?.applicationContext?.filesDir ?: return
        runCatching {
            val sw = StringWriter()
            PrintWriter(sw).use { pw ->
                val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US).format(Date())
                pw.println("Valen ${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID})")
                pw.println("Time: $ts")
                pw.println("Device: ${Build.MANUFACTURER} ${Build.MODEL} (API ${Build.VERSION.SDK_INT})")
                pw.println("Source: $source (thread=${Thread.currentThread().name})")
                pw.println()
                throwable.printStackTrace(pw)
            }
            writeCrashFile(dir, sw.toString().take(MAX_CHARS))
        }
    }

    private fun recordPreviousAbnormalExit(app: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        runCatching {
            val am = app.getSystemService(ActivityManager::class.java) ?: return
            val reasons = am.getHistoricalProcessExitReasons(app.packageName, 0, 5)
            val exit = reasons.firstOrNull { isAbnormalReason(it.reason) } ?: return
            val tsFile = File(app.filesDir, LAST_EXIT_TS_FILE)
            val lastSeenTs = runCatching { tsFile.readText().trim().toLong() }.getOrDefault(0L)
            if (exit.timestamp <= lastSeenTs) return

            // If we already recorded a newer JVM stacktrace for this exact crash, keep it and just mark seen.
            val crashFile = File(app.filesDir, FILE_NAME)
            if (exit.reason == ApplicationExitInfo.REASON_CRASH &&
                crashFile.isFile && crashFile.lastModified() >= exit.timestamp - 5_000L
            ) {
                runCatching { tsFile.writeText(exit.timestamp.toString()) }
                return
            }

            val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US).format(Date(exit.timestamp))
            val sb = StringBuilder()
            sb.appendLine("Valen ${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID})")
            sb.appendLine("Time: $ts")
            sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (API ${Build.VERSION.SDK_INT})")
            sb.appendLine("Source: system-exit:${reasonName(exit.reason)} (status=${exit.status}, importance=${exit.importance})")
            sb.appendLine("Memory: PSS=${exit.pss / 1024} MB, RSS=${exit.rss / 1024} MB")
            exit.description?.takeIf { it.isNotBlank() }?.let { sb.appendLine("Description: $it") }
            val trace = runCatching {
                exit.traceInputStream?.bufferedReader()?.use { reader ->
                    val buf = CharArray(MAX_TRACE_CHARS)
                    val read = reader.read(buf)
                    if (read > 0) String(buf, 0, read) else null
                }
            }.getOrNull()
            if (!trace.isNullOrBlank()) {
                sb.appendLine()
                sb.appendLine("--- System Trace ---")
                sb.append(trace)
            }
            writeCrashFile(app.filesDir, sb.toString().take(MAX_CHARS))
            runCatching { tsFile.writeText(exit.timestamp.toString()) }
        }
    }

    private fun isAbnormalReason(reason: Int): Boolean = when (reason) {
        ApplicationExitInfo.REASON_CRASH,
        ApplicationExitInfo.REASON_CRASH_NATIVE,
        ApplicationExitInfo.REASON_ANR,
        ApplicationExitInfo.REASON_LOW_MEMORY,
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
        ApplicationExitInfo.REASON_SIGNALED,
        -> true
        else -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            reason == ApplicationExitInfo.REASON_FREEZER
    }

    private fun reasonName(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_CRASH -> "JVM_CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "NATIVE_CRASH"
        ApplicationExitInfo.REASON_ANR -> "ANR_FREEZE"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY_LMKD"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCES"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
        else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            reason == ApplicationExitInfo.REASON_FREEZER
        ) "APP_FREEZER" else "EXIT_$reason"
    }

    private fun writeCrashFile(dir: File, text: String) {
        val file = File(dir, FILE_NAME)
        val tmp = File(dir, "$FILE_NAME.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            file.writeText(text)
            tmp.delete()
        }
    }
}
