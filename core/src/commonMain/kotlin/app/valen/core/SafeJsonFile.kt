/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Atomic, backup-recovering JSON file storage.
 *
 * Writes go to a sibling `.tmp` file, flush and `fsync`, rotate the previous valid primary into
 * `.bak` (when [keepBackup] is true), and atomically rename over [file] with transient-lock retries
 * for Windows. Reads fall back to `.bak` and `.tmp` before returning [default] and quarantine
 * unreadable files instead of silently letting the next save overwrite `.bak`.
 *
 * Uses Java 8 / Android API 26+ file calls only (`File`, `FileOutputStream`, `Files.move`).
 */
class SafeJsonFile(
    val file: File,
    private val ownerOnly: Boolean = false,
    private val keepBackup: Boolean = true,
) {
    private val lock = Any()
    private var primaryWasCorrupt = false

    val backup: File = File(file.parentFile, "${file.name}.bak")
    val temp: File = File(file.parentFile, "${file.name}.tmp")

    fun <T> load(decode: (String) -> T, default: () -> T): T = synchronized(lock) {
        var primaryError: Throwable? = null
        if (file.isFile) {
            try {
                val text = readNonBlankUtf8(file)
                val value = decode(text)
                primaryWasCorrupt = false
                return@synchronized value
            } catch (t: Throwable) {
                primaryError = t
                System.err.println(
                    "valen: could not read ${file.name} (${t.javaClass.simpleName}: ${t.message}); trying backup",
                )
                if (file.length() > 0L) {
                    quarantine(file, "${file.name}.corrupt-")
                }
            }
        }

        if (backup.isFile) {
            runCatching {
                val bytes = backup.readBytes()
                val text = String(bytes, Charsets.UTF_8)
                if (text.isBlank()) error("empty backup")
                val value = decode(text)
                System.err.println("valen: recovered ${file.name} from ${backup.name}")
                runCatching { writeTempAndMove(bytes, file) }
                primaryWasCorrupt = false
                return@synchronized value
            }
        }

        if (temp.isFile) {
            runCatching {
                val text = readNonBlankUtf8(temp)
                val value = decode(text)
                System.err.println("valen: recovered ${file.name} from ${temp.name}")
                runCatching {
                    moveReplacing(temp.toPath(), file.toPath())
                    applyOwnerFilePerms(file)
                }
                primaryWasCorrupt = false
                return@synchronized value
            }
        }

        if (backup.isFile && backup.length() > 0L) {
            quarantine(backup, "${file.name}.bak.corrupt-")
        }
        if (primaryError != null && file.isFile) {
            primaryWasCorrupt = true
        }
        default()
    }

    fun save(text: String) = synchronized(lock) {
        val parent = file.parentFile
        if (parent != null) {
            parent.mkdirs()
            applyOwnerDirPerms(parent)
        }
        val bytes = text.toByteArray(Charsets.UTF_8)
        var moved = false
        try {
            writeSync(temp, bytes)
            applyOwnerFilePerms(temp)

            if (keepBackup && !primaryWasCorrupt && file.isFile && file.length() > 0L) {
                val bakTmp = File(parent, "${file.name}.bak.tmp")
                try {
                    // Prefer a zero-copy hard link on POSIX desktop filesystems so backup rotation
                    // does not read, duplicate, and double-fsync the previous file on every save.
                    // Skip link(2) on Android where SELinux denies untrusted_app hard links.
                    runCatching { bakTmp.delete() }
                    val linked = if (!IS_ANDROID) {
                        runCatching {
                            Files.createLink(bakTmp.toPath(), file.toPath())
                            true
                        }.getOrDefault(false)
                    } else {
                        false
                    }
                    if (!linked) {
                        file.inputStream().use { input ->
                            FileOutputStream(bakTmp).use { output ->
                                input.copyTo(output, bufferSize = 8192)
                                output.flush()
                            }
                        }
                        applyOwnerFilePerms(bakTmp)
                    }
                    moveReplacing(bakTmp.toPath(), backup.toPath())
                    applyOwnerFilePerms(backup)
                } catch (t: Throwable) {
                    runCatching { bakTmp.delete() }
                    throw t
                }
            }

            moveReplacing(temp.toPath(), file.toPath())
            moved = true
            applyOwnerFilePerms(file)
            primaryWasCorrupt = false
        } finally {
            if (!moved) {
                runCatching { temp.delete() }
            }
        }
    }

    fun deleteBackup() = synchronized(lock) {
        runCatching { backup.delete() }
        runCatching { File(file.parentFile, "${file.name}.bak.tmp").delete() }
        Unit
    }

    private fun readNonBlankUtf8(target: File): String {
        val text = String(target.readBytes(), Charsets.UTF_8)
        if (text.isBlank()) error("empty file")
        return text
    }

    private fun writeTempAndMove(bytes: ByteArray, target: File) {
        val parent = target.parentFile
        if (parent != null) {
            parent.mkdirs()
            applyOwnerDirPerms(parent)
        }
        val staging = File(parent, "${target.name}.recover.tmp")
        var moved = false
        try {
            writeSync(staging, bytes)
            applyOwnerFilePerms(staging)
            moveReplacing(staging.toPath(), target.toPath())
            moved = true
            applyOwnerFilePerms(target)
        } finally {
            if (!moved) runCatching { staging.delete() }
        }
    }

    private fun writeSync(target: File, bytes: ByteArray) {
        FileOutputStream(target).use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
    }

    private fun quarantine(source: File, prefix: String) {
        runCatching {
            val parent = source.parentFile ?: return@runCatching
            val ts = System.currentTimeMillis()
            var dest = File(parent, "$prefix$ts")
            var counter = 1
            while (dest.exists()) {
                dest = File(parent, "$prefix$ts-$counter")
                counter++
            }
            writeSync(dest, source.readBytes())
            applyOwnerFilePerms(dest)
            val existing = parent.listFiles { _, name -> name.startsWith(prefix) }
                ?.sortedBy { it.name }
                .orEmpty()
            val excess = existing.size - MAX_QUARANTINE
            if (excess > 0) {
                existing.take(excess).forEach { runCatching { it.delete() } }
            }
        }
    }

    private fun applyOwnerDirPerms(dir: File) {
        if (!ownerOnly) return
        runCatching {
            Files.setPosixFilePermissions(dir.toPath(), PosixFilePermissions.fromString("rwx------"))
        }
    }

    private fun applyOwnerFilePerms(target: File) {
        if (!ownerOnly) return
        runCatching {
            Files.setPosixFilePermissions(target.toPath(), PosixFilePermissions.fromString("rw-------"))
        }
    }

    companion object {
        private const val MAX_QUARANTINE = 3
        private val IS_ANDROID: Boolean =
            System.getProperty("java.vendor")?.contains("Android", ignoreCase = true) == true ||
                System.getProperty("java.vm.name")?.contains("Dalvik", ignoreCase = true) == true

        fun moveReplacing(source: Path, target: Path) {
            for (attempt in 0 until 5) {
                try {
                    try {
                        Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                    } catch (_: AtomicMoveNotSupportedException) {
                        Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
                    }
                    return
                } catch (e: FileSystemException) {
                    if (attempt == 4) throw e
                    Thread.sleep(20L shl attempt)
                }
            }
        }
    }
}

/**
 * Coalescing background writer for [SafeJsonFile]: UI/ticker callers enqueue a snapshot encoder
 * without blocking on `fsync()`, and rapid updates collapse so only the latest state is serialized
 * and written on a single-lane IO dispatcher.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AsyncJsonWriter(private val file: SafeJsonFile) {
    private val pending = AtomicReference<(() -> String)?>(null)
    private val scheduled = AtomicBoolean(false)
    private val writeMutex = Mutex()

    fun enqueue(encode: () -> String) {
        pending.set(encode)
        scheduleDrain()
    }

    private fun scheduleDrain() {
        if (!scheduled.compareAndSet(false, true)) return
        ioScope.launch {
            try {
                drain()
            } finally {
                scheduled.set(false)
                if (pending.get() != null) scheduleDrain()
            }
        }
    }

    private suspend fun drain() {
        writeMutex.withLock {
            while (true) {
                val fn = pending.getAndSet(null) ?: break
                runCatching { file.save(fn()) }.onFailure {
                    System.err.println("valen: could not save ${file.file.name}: ${it.message}")
                }
            }
        }
    }

    /** Blocks until any queued write finishes. Call from background shutdown/onStop hooks. */
    fun flush() {
        runBlocking(Dispatchers.IO) { drain() }
    }

    private companion object {
        val ioScope = CoroutineScope(
            SupervisorJob() + Dispatchers.IO.limitedParallelism(1) + kotlinx.coroutines.CoroutineExceptionHandler { _, err ->
                System.err.println("valen: async json save error: ${err.message}")
            },
        )
    }
}
