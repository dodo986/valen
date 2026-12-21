/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.desktop

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class SingleInstanceLockTest {

    private fun tempDir(): Path = Files.createTempDirectory("valen-single-instance").also {
        it.toFile().deleteOnExit()
    }

    @Test
    fun `a second lock in the same process is refused until the first is released`() {
        val file = tempDir().resolve("data/valen.lock")
        val first = SingleInstanceLock.tryAcquire(file)
        assertNotNull(first)
        assertTrue(Files.isRegularFile(file))

        assertNull(SingleInstanceLock.tryAcquire(file))

        first!!.close()
        // The file is left in place for the next lock; an unlocked leftover is not a lock.
        assertTrue(Files.isRegularFile(file))
        val again = SingleInstanceLock.tryAcquire(file)
        assertNotNull(again)
        again!!.close()
    }

    @Test
    fun `a leftover lock file from a killed run is taken over`() {
        val file = tempDir().resolve("valen.lock")
        Files.write(file, byteArrayOf(1, 2, 3))
        val lock = SingleInstanceLock.tryAcquire(file)
        assertNotNull(lock)
        lock!!.close()
        assertTrue(Files.isRegularFile(file))
    }

    @Test
    fun `stale ipc file from a crashed run does not block claiming an unlocked lock file`() {
        val file = tempDir().resolve("valen.lock")
        val ipc = SingleInstance.ipcFileFor(file)
        Files.writeString(ipc, "pid=999999\nport=1\ntoken=deadbeef\n")
        try {
            assertTrue(SingleInstance.claim(file, waitMs = 300L))
            // New IPC descriptor overwrote the stale one with a live endpoint.
            val live = SingleInstance.readIpcDescriptor(ipc)
            assertNotNull(live)
            assertTrue(live!!.token != "deadbeef")
        } finally {
            SingleInstance.release()
        }
    }

    @Test
    @Timeout(30)
    fun `another process holding the lock blocks this one and killing it releases the lock`() {
        val file = tempDir().resolve("valen.lock")
        val process = startProbe(file)
        try {
            val reader = process.inputStream.bufferedReader()
            assertEquals("locked", reader.readLine())
            assertNull(SingleInstanceLock.tryAcquire(file))

            process.destroyForcibly()
            assertTrue(process.waitFor(10, TimeUnit.SECONDS))

            // The OS released the dead process's lock.
            val lock = SingleInstanceLock.tryAcquire(file)
            assertNotNull(lock)
            lock!!.close()
        } finally {
            process.destroyForcibly()
            process.waitFor(10, TimeUnit.SECONDS)
        }
    }

    @Test
    @Timeout(30)
    fun `claim holds the lock for the process lifetime`() {
        val file = tempDir().resolve("valen.lock")
        val owner = startProbe(file, "claim")
        try {
            assertEquals("claimed", owner.inputStream.bufferedReader().readLine())
            assertNull(SingleInstanceLock.tryAcquire(file))

            owner.outputStream.close()
            assertTrue(owner.waitFor(10, TimeUnit.SECONDS))
            assertEquals(0, owner.exitValue())

            val lock = SingleInstanceLock.tryAcquire(file)
            assertNotNull(lock)
            lock!!.close()
        } finally {
            owner.destroyForcibly()
            owner.waitFor(10, TimeUnit.SECONDS)
        }
    }

    @Test
    @Timeout(30)
    fun `a second process exits as busy while the first holds the lock`() {
        val file = tempDir().resolve("valen.lock")
        val owner = startProbe(file)
        try {
            assertEquals("locked", owner.inputStream.bufferedReader().readLine())

            val second = startProbe(file)
            val text = second.inputStream.bufferedReader().use { it.readText().trim() }
            assertTrue(second.waitFor(10, TimeUnit.SECONDS))
            assertEquals("busy", text)

            owner.outputStream.close()
            assertTrue(owner.waitFor(10, TimeUnit.SECONDS))
            assertEquals(0, owner.exitValue())
        } finally {
            owner.destroyForcibly()
            owner.waitFor(10, TimeUnit.SECONDS)
        }
    }

    @Test
    @Timeout(30)
    fun `second launch activates existing instance over loopback IPC and forwards play request`() {
        val file = tempDir().resolve("valen.lock")
        val owner = startProbe(file, "claim")
        try {
            val reader = owner.inputStream.bufferedReader()
            assertEquals("claimed", reader.readLine())

            // Second launch claims the same lock file: should activate owner and return false.
            assertFalse(SingleInstance.claim(file, playRaw = "spotify:test-track", waitMs = 1_000L))
            assertEquals("activated:spotify:test-track", reader.readLine())

            owner.outputStream.close()
            assertTrue(owner.waitFor(10, TimeUnit.SECONDS))
            assertEquals(0, owner.exitValue())
        } finally {
            owner.destroyForcibly()
            owner.waitFor(10, TimeUnit.SECONDS)
        }
    }

    @Test
    @Timeout(30)
    fun `second launch waits through graceful shutdown handoff and takes over lock`() {
        val file = tempDir().resolve("valen.lock")
        val owner = startProbe(file, "graceful-exit")
        try {
            val reader = owner.inputStream.bufferedReader()
            assertEquals("claimed", reader.readLine())
            // Trigger graceful shutdown: owner closes IPC immediately and holds lock for 350ms.
            owner.outputStream.write('\n'.code)
            owner.outputStream.flush()
            assertEquals("shutting-down", reader.readLine())

            // Second launch starts while owner is still shutting down; should wait and take over.
            assertTrue(SingleInstance.claim(file, waitMs = 3_000L))
            assertTrue(owner.waitFor(10, TimeUnit.SECONDS))
        } finally {
            SingleInstance.release()
            owner.destroyForcibly()
            owner.waitFor(10, TimeUnit.SECONDS)
        }
    }

    @Test
    fun `wrong IPC token is rejected and does not trigger activation`() {
        val file = tempDir().resolve("valen.lock")
        val triggered = CountDownLatch(1)
        val received = AtomicReference<String?>(null)
        try {
            assertTrue(SingleInstance.claim(file))
            SingleInstance.onActivate {
                received.set(it)
                triggered.countDown()
            }
            val live = SingleInstance.readIpcDescriptor(SingleInstance.ipcFileFor(file))
            assertNotNull(live)
            val bad = live!!.copy(token = "0".repeat(live.token.length))
            assertFalse(SingleInstance.sendActivate(bad, "spotify:evil"))
            assertFalse(triggered.await(200, TimeUnit.MILLISECONDS))
            assertNull(received.get())
        } finally {
            SingleInstance.release()
        }
    }

    @Test
    fun `an unusable lock file lets Valen start instead of locking the person out`() {
        val dir = tempDir()
        val blocker = dir.resolve("not-a-folder")
        Files.writeString(blocker, "file")
        // Its parent is a regular file, so the lock file cannot be created.
        assertTrue(SingleInstance.claim(blocker.resolve("valen.lock"), waitMs = 300L))
    }

    @Test
    fun `claim refuses while a lock is held and does not keep it`() {
        val file = tempDir().resolve("valen.lock")
        val holder = SingleInstanceLock.tryAcquire(file)
        assertNotNull(holder)
        try {
            assertFalse(SingleInstance.claim(file, waitMs = 300L))
            assertFalse(SingleInstance.claim(file, waitMs = 300L))
        } finally {
            holder!!.close()
        }
    }

    private fun startProbe(file: Path, mode: String? = null): Process {
        val java = Paths.get(System.getProperty("java.home"), "bin", if (app.valen.core.PlatformDirs.isWindows) "java.exe" else "java")
        val classpath = listOf(
            SingleInstanceLock::class.java,
            SingleInstanceLockProbe::class.java,
            app.valen.core.PlatformDirs::class.java,
            Unit::class.java,
        ).mapNotNull { clazz ->
            runCatching { Paths.get(clazz.protectionDomain.codeSource.location.toURI()).toString() }.getOrNull()
        }.distinct().joinToString(File.pathSeparator)
        val command = mutableListOf(
            java.toString(),
            "-cp",
            classpath,
            SingleInstanceLockProbe::class.java.name,
            file.toString(),
        )
        if (mode != null) command.add(mode)
        return ProcessBuilder(command)
            .redirectErrorStream(true)
            .start()
    }
}

/** A separate JVM for the cross-process lock test: holds the lock until stdin closes. */
internal object SingleInstanceLockProbe {
    @JvmStatic
    fun main(args: Array<String>) {
        when (args.getOrNull(1)) {
            "claim" -> {
                if (!SingleInstance.claim(Paths.get(args[0]), waitMs = 300L)) {
                    println("busy")
                    System.out.flush()
                    return
                }
                SingleInstance.onActivate { playRaw ->
                    println("activated:${playRaw.orEmpty()}")
                    System.out.flush()
                }
                println("claimed")
                System.out.flush()
                System.`in`.read()
                SingleInstance.release()
            }
            "graceful-exit" -> {
                if (!SingleInstance.claim(Paths.get(args[0]), waitMs = 300L)) {
                    println("busy")
                    System.out.flush()
                    return
                }
                println("claimed")
                System.out.flush()
                System.`in`.read()
                SingleInstance.beginShutdown()
                println("shutting-down")
                System.out.flush()
                Thread.sleep(350L)
                SingleInstance.release()
            }
            else -> {
                val lock = SingleInstanceLock.tryAcquire(Paths.get(args[0]))
                if (lock == null) {
                    println("busy")
                    System.out.flush()
                    return
                }
                try {
                    println("locked")
                    System.out.flush()
                    System.`in`.read()
                } finally {
                    lock.close()
                }
            }
        }
    }
}
