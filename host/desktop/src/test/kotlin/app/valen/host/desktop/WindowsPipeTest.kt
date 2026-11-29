/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.desktop

import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.ptr.IntByReference
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * The Windows named pipe against a pipe this test stands up itself: a write must land while a
 * read is pending on the same handle (the shape Discord's session runs — a reader waiting beside
 * a sender), and a close must let a blocked reader go. A synchronous handle serialises the two
 * and deadlocks the first case; [Windows.NamedPipe] is overlapped for exactly this.
 */
class WindowsPipeTest {

    @Test
    @Timeout(30)
    fun `a write lands while a read is pending, and a close lets the reader go`() {
        assumeTrue(app.valen.core.PlatformDirs.isWindows, "the Windows named pipe")
        val name = "valen-pipe-test-${ProcessHandle.current().pid()}-${System.nanoTime()}"
        val server = Kernel32.INSTANCE.CreateNamedPipe(
            "\\\\.\\pipe\\$name",
            WinNT.PIPE_ACCESS_DUPLEX,
            WinNT.PIPE_TYPE_BYTE or WinNT.PIPE_READMODE_BYTE or WinNT.PIPE_WAIT,
            1, 4096, 4096, 0, null,
        )
        assertTrue(server != null && server != WinNT.INVALID_HANDLE_VALUE, "the test pipe exists")
        val payload = "a frame from the sender".toByteArray()
        val echoed = AtomicReference<ByteArray>()
        val readDone = CountDownLatch(1)
        val readerStarted = CountDownLatch(1)
        val failure = AtomicReference<Throwable>()

        // The server: accept, take what the client writes, send it back.
        val serve = Thread {
            try {
                Kernel32.INSTANCE.ConnectNamedPipe(server, null)
                val inBuf = ByteArray(payload.size)
                val got = IntByReference()
                var off = 0
                while (off < inBuf.size) {
                    val chunk = ByteArray(inBuf.size - off)
                    if (!Kernel32.INSTANCE.ReadFile(server, chunk, chunk.size, got, null)) return@Thread
                    System.arraycopy(chunk, 0, inBuf, off, got.value)
                    off += got.value
                }
                val wrote = IntByReference()
                Kernel32.INSTANCE.WriteFile(server, inBuf, inBuf.size, wrote, null)
            } catch (t: Throwable) {
                failure.compareAndSet(null, t)
            }
        }
        serve.isDaemon = true
        serve.start()

        val pipe = Windows.NamedPipe.open(name)
        assertTrue(pipe != null, "the client opened the pipe")
        try {
            // The reader goes first and blocks: nothing has been sent yet.
            val reader = Thread {
                try {
                    val buffer = ByteBuffer.allocate(payload.size)
                    readerStarted.countDown()
                    while (buffer.hasRemaining()) pipe!!.read(buffer)
                    echoed.set(buffer.array())
                } catch (t: Throwable) {
                    failure.compareAndSet(null, t)
                } finally {
                    readDone.countDown()
                }
            }
            reader.isDaemon = true
            reader.start()
            assertTrue(readerStarted.await(5, TimeUnit.SECONDS))
            Thread.sleep(200) // the read is pending now

            // The write must not wait for the read — that wait is the bug this pins.
            val out = ByteBuffer.wrap(payload)
            val sender = Thread {
                try {
                    while (out.hasRemaining()) pipe!!.write(out)
                } catch (t: Throwable) {
                    failure.compareAndSet(null, t)
                }
            }
            sender.isDaemon = true
            sender.start()
            sender.join(5_000)
            assertTrue(!sender.isAlive, "the write landed while the read was pending")
            assertTrue(readDone.await(5, TimeUnit.SECONDS), "the echo came back to the reader")
            assertArrayEquals(payload, echoed.get())

            // A close lets a blocked reader go instead of leaving it in its wait.
            val blocked = CountDownLatch(1)
            val letGo = CountDownLatch(1)
            val stuck = Thread {
                try {
                    blocked.countDown()
                    pipe!!.read(ByteBuffer.allocate(8))
                } catch (_: IOException) {
                    // expected: the close cancelled the pending read
                } catch (t: Throwable) {
                    failure.compareAndSet(null, t)
                } finally {
                    letGo.countDown()
                }
            }
            stuck.isDaemon = true
            stuck.start()
            assertTrue(blocked.await(5, TimeUnit.SECONDS))
            Thread.sleep(200)
            pipe!!.close()
            assertTrue(letGo.await(5, TimeUnit.SECONDS), "the close let the blocked reader go")
            assertTrue(failure.get() == null, "nothing failed: ${failure.get()}")
        } finally {
            runCatching { pipe?.close() }
            runCatching { Kernel32.INSTANCE.DisconnectNamedPipe(server) }
            runCatching { Kernel32.INSTANCE.CloseHandle(server) }
        }
    }
}