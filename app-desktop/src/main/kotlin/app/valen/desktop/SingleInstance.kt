/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.desktop

import app.valen.core.PlatformDirs
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.charset.StandardCharsets
import java.nio.file.AccessDeniedException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * One Valen per user: two copies would share the Chrome profile, DevTools port, media session
 * and settings files.
 *
 * The lock is an OS file lock, so a crash, a forced kill or a shutdown releases it with the
 * process — a leftover lock file never blocks the next start. The file is deliberately never
 * deleted: unlinking a lock file while another process holds it lets a third process create a
 * new inode and lock that too. The channel and lock are kept for the life of the process.
 */
internal class SingleInstanceLock private constructor(
    private val channel: FileChannel,
    private val lock: FileLock,
) : AutoCloseable {

    override fun close() {
        runCatching { lock.release() }
        runCatching { channel.close() }
    }

    internal companion object {
        /**
         * Takes the exclusive lock on [file], or returns null when another instance (in this
         * process or another) holds it. An I/O or unsupported-file-system error is thrown so
         * the caller can choose to start without the guard rather than lock the person out.
         */
        fun tryAcquire(file: Path): SingleInstanceLock? {
            file.parent?.let { Files.createDirectories(it) }
            val channel = FileChannel.open(
                file,
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
            )
            val lock = try {
                channel.tryLock()
            } catch (_: OverlappingFileLockException) {
                channel.close()
                return null
            } catch (e: Throwable) {
                runCatching { channel.close() }
                throw e
            }
            if (lock == null) {
                runCatching { channel.close() }
                return null
            }
            return SingleInstanceLock(channel, lock)
        }
    }
}

/** Descriptor for the running instance's authenticated loopback IPC endpoint. */
internal data class IpcEndpoint(
    val pid: Long?,
    val port: Int,
    val token: String,
)

/**
 * The process-wide single-instance guard called once at the start of a windowed run.
 *
 * Uses a local OS file lock ([PlatformDirs.cache]/valen.lock) paired with a sibling loopback IPC
 * descriptor (`valen.lock.ipc`). Re-launching Valen while another copy is already running (even
 * hidden in the system tray) wakes and focuses the existing window instead of silently exiting.
 * Never reads the locked file itself so Windows mandatory file locking cannot interfere.
 */
internal object SingleInstance {
    private const val DEFAULT_WAIT_MS = 3_000L
    private const val RETRY_STEP_MS = 100L
    private const val CONNECT_TIMEOUT_MS = 500
    private const val READ_TIMEOUT_MS = 1_500
    private const val ACTIVATE_CMD = "ACTIVATE"

    private val stateLock = Any()

    @Volatile
    private var held: SingleInstanceLock? = null

    @Volatile
    private var server: ServerSocket? = null

    @Volatile
    private var serverToken: String? = null

    @Volatile
    private var ipcPath: Path? = null

    private val shutdownHookRegistered = AtomicBoolean(false)
    private val onActivateHandler = AtomicReference<((String?) -> Unit)?>(null)
    private val pendingActivation = AtomicBoolean(false)
    private val pendingPlayRaw = AtomicReference<String?>(null)

    fun lockFile(): Path = PlatformDirs.cache.resolve("valen.lock")

    fun ipcFileFor(lockFile: Path): Path = lockFile.resolveSibling("${lockFile.fileName}.ipc")

    /**
     * Registers a callback invoked when a second launch asks this instance to show its window
     * (with an optional `--play` argument forwarded from the second launch). If an activation
     * arrived before the UI registered this callback, it is delivered immediately.
     */
    fun onActivate(handler: ((String?) -> Unit)?) {
        onActivateHandler.set(handler)
        if (handler != null && pendingActivation.getAndSet(false)) {
            handler(pendingPlayRaw.getAndSet(null))
        }
    }

    /**
     * Returns true when this process may start: either it took the lock, or the lock itself
     * could not be used (a read-only or unusual filesystem), in which case Valen starts anyway
     * rather than become impossible to open.
     *
     * Returns false when another Valen is already running; if that instance's IPC endpoint is
     * reachable, it is asked to bring its window to the front (forwarding [playRaw] if set).
     * While another instance is shutting down, retries for up to [waitMs] ms so a quick relaunch
     * hands off smoothly instead of failing.
     */
    fun claim(
        file: Path = lockFile(),
        playRaw: String? = null,
        waitMs: Long = DEFAULT_WAIT_MS,
    ): Boolean {
        if (held != null) return true
        val ipc = ipcFileFor(file)
        val deadline = System.nanoTime() + waitMs.coerceAtLeast(0L) * 1_000_000L

        while (true) {
            val acquired = try {
                SingleInstanceLock.tryAcquire(file)
            } catch (e: FileSystemException) {
                val parent = file.parent
                val transient = (e is AccessDeniedException || e.javaClass.simpleName == "FileSystemException") &&
                    parent != null && Files.isDirectory(parent) && Files.isWritable(parent)
                if (transient && System.nanoTime() < deadline) {
                    Thread.sleep(RETRY_STEP_MS)
                    continue
                }
                if (transient) {
                    System.err.println("valen: Valen is already running (lock unavailable: ${e.message ?: e.javaClass.simpleName})")
                    return false
                }
                System.err.println(
                    "valen: could not check for another running copy (${e.message ?: e.javaClass.simpleName}); starting anyway",
                )
                return true
            } catch (e: Exception) {
                System.err.println(
                    "valen: could not check for another running copy (${e.message ?: e.javaClass.simpleName}); starting anyway",
                )
                return true
            }

            if (acquired != null) {
                synchronized(stateLock) {
                    if (held != null) {
                        acquired.close()
                        return true
                    }
                    held = acquired
                    startIpcServer(ipc)
                    if (shutdownHookRegistered.compareAndSet(false, true)) {
                        runCatching {
                            Runtime.getRuntime().addShutdownHook(Thread({ release() }, "valen-instance-release"))
                        }
                    }
                }
                return true
            }

            // Another instance holds the lock: ask it to raise its window over loopback IPC.
            val endpoint = readIpcDescriptor(ipc)
            if (endpoint != null && sendActivate(endpoint, playRaw)) {
                System.err.println("valen: activated existing Valen window")
                return false
            }

            if (System.nanoTime() >= deadline) {
                val pidNote = endpoint?.pid?.let { " (pid $it)" }.orEmpty()
                System.err.println("valen: Valen is already running$pidNote")
                return false
            }
            Thread.sleep(RETRY_STEP_MS)
        }
    }

    /**
     * Stops accepting activations while keeping the OS lock held until teardown completes.
     * Any relaunch that arrives during shutdown waits cleanly until [release] frees the lock.
     */
    fun beginShutdown() {
        val toClose: ServerSocket?
        val toDelete: Path?
        synchronized(stateLock) {
            toClose = server
            server = null
            serverToken = null
            toDelete = ipcPath
            ipcPath = null
        }
        runCatching { toClose?.close() }
        if (toDelete != null) {
            runCatching { Files.deleteIfExists(toDelete) }
        }
    }

    /** Stops IPC, clears callbacks, and releases the OS lock immediately. Safe to call repeatedly. */
    fun release() {
        beginShutdown()
        val lockToClose: SingleInstanceLock?
        synchronized(stateLock) {
            lockToClose = held
            held = null
            onActivateHandler.set(null)
            pendingActivation.set(false)
            pendingPlayRaw.set(null)
        }
        lockToClose?.close()
    }

    private fun startIpcServer(ipcFile: Path) {
        val sock = try {
            ServerSocket(0, 8, InetAddress.getLoopbackAddress())
        } catch (e: Exception) {
            System.err.println("valen: single-instance IPC unavailable (${e.message ?: e.javaClass.simpleName})")
            return
        }
        val token = randomHexToken()
        server = sock
        serverToken = token
        ipcPath = ipcFile
        runCatching { writeIpcDescriptor(ipcFile, ProcessHandle.current().pid(), sock.localPort, token) }
            .onFailure {
                System.err.println("valen: could not write IPC descriptor (${it.message ?: it.javaClass.simpleName})")
            }

        Thread({
            while (!sock.isClosed) {
                val client = try {
                    sock.accept()
                } catch (_: Exception) {
                    break
                }
                handleClient(client, token)
            }
        }, "valen-single-instance").apply {
            isDaemon = true
            start()
        }
    }

    private fun handleClient(client: Socket, expectedToken: String) {
        client.use { socket ->
            runCatching {
                socket.soTimeout = 1_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                val writer = OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8)
                val line = reader.readLine()?.trim() ?: return@runCatching
                val parts = line.split(' ', limit = 3)
                if (parts.size < 2 || parts[0] != ACTIVATE_CMD) {
                    writer.write("ERR\n")
                    writer.flush()
                    return@runCatching
                }
                val provided = parts[1].toByteArray(StandardCharsets.UTF_8)
                val expected = expectedToken.toByteArray(StandardCharsets.UTF_8)
                if (!MessageDigest.isEqual(provided, expected)) {
                    writer.write("ERR\n")
                    writer.flush()
                    return@runCatching
                }
                val playRaw = parts.getOrNull(2)?.takeIf { it.isNotEmpty() }?.let {
                    runCatching { URLDecoder.decode(it, StandardCharsets.UTF_8) }.getOrNull()
                }
                writer.write("OK\n")
                writer.flush()

                val handler = onActivateHandler.get()
                if (handler != null) {
                    handler(playRaw)
                } else {
                    if (playRaw != null) pendingPlayRaw.set(playRaw)
                    pendingActivation.set(true)
                }
            }
        }
    }

    internal fun sendActivate(endpoint: IpcEndpoint, playRaw: String? = null): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), endpoint.port), CONNECT_TIMEOUT_MS)
                socket.soTimeout = READ_TIMEOUT_MS
                val writer = OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8)
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                val encodedPlay = playRaw?.takeIf { it.isNotBlank() }?.let {
                    " " + URLEncoder.encode(it, StandardCharsets.UTF_8)
                }.orEmpty()
                writer.write("$ACTIVATE_CMD ${endpoint.token}$encodedPlay\n")
                writer.flush()
                reader.readLine()?.trim() == "OK"
            }
        } catch (_: Exception) {
            false
        }
    }

    internal fun readIpcDescriptor(ipcFile: Path): IpcEndpoint? = runCatching {
        if (!Files.isRegularFile(ipcFile)) return@runCatching null
        val map = HashMap<String, String>()
        Files.readAllLines(ipcFile, StandardCharsets.UTF_8).forEach { line ->
            val idx = line.indexOf('=')
            if (idx > 0) {
                map[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
            }
        }
        val port = map["port"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return@runCatching null
        val token = map["token"]?.takeIf { it.isNotEmpty() } ?: return@runCatching null
        val pid = map["pid"]?.toLongOrNull()
        IpcEndpoint(pid = pid, port = port, token = token)
    }.getOrNull()

    private fun writeIpcDescriptor(ipcFile: Path, pid: Long, port: Int, token: String) {
        ipcFile.parent?.let { Files.createDirectories(it) }
        val content = "pid=$pid\nport=$port\ntoken=$token\n"
        val tmp = ipcFile.resolveSibling("${ipcFile.fileName}.tmp.$pid")
        try {
            Files.writeString(tmp, content, StandardCharsets.UTF_8)
            if (!PlatformDirs.isWindows) {
                runCatching {
                    Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-------"))
                }
            }
            try {
                Files.move(tmp, ipcFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: Exception) {
                Files.move(tmp, ipcFile, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: Exception) {
            runCatching { Files.deleteIfExists(tmp) }
            throw e
        }
    }

    private fun randomHexToken(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        val chars = CharArray(bytes.size * 2)
        val hex = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            chars[i * 2] = hex[v ushr 4]
            chars[i * 2 + 1] = hex[v and 0x0F]
        }
        return String(chars)
    }
}
