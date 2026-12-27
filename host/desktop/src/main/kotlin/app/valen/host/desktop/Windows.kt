/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.desktop

import app.valen.core.PlatformDirs
import app.valen.core.Programs
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.ptr.IntByReference
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.TimeUnit

/**
 * The Windows half of the desktop host: what has no Unix equivalent.
 *
 * Everything here is inert until it is called, and the classes that use it ask
 * [PlatformDirs.isWindows] first, so a Linux build carries the jar without ever loading a stub.
 * The pieces are the browser's lifetime (a job object, because Windows has no guardian shell), a
 * process stopped where it is (ntdll, because there is no `SIGSTOP`), Discord's named pipe (the JVM
 * has no named-pipe channel), and the browser's own version (which Windows will not print).
 */
internal object Windows {

    val isWindows: Boolean get() = PlatformDirs.isWindows

    // ── Processes ──────────────────────────────────────────────────────────────

    /** `PROCESS_SUSPEND_RESUME`: what ntdll needs to stop a process where it is. */
    private const val PROCESS_SUSPEND_RESUME = 0x0800

    private interface NtDll : Library {
        fun NtSuspendProcess(processHandle: WinNT.HANDLE): Int
        fun NtResumeProcess(processHandle: WinNT.HANDLE): Int
    }

    private val ntdll: NtDll? by lazy {
        if (!isWindows) null else runCatching { Native.load("ntdll", NtDll::class.java) }.getOrNull()
    }

    /**
     * Stops or continues [pid] where it is. Windows' own process handle is opened for this one
     * call and closed again: `NtSuspendProcess` is documented as "not for production use" but is
     * what every suspend tool on Windows uses, and it keeps the audio clock honest where killing
     * and reopening the stream would not.
     */
    fun setPaused(pid: Long, paused: Boolean): Boolean {
        val library = ntdll ?: return false
        val handle = Kernel32.INSTANCE.OpenProcess(PROCESS_SUSPEND_RESUME, false, pid.toInt())
        if (handle == null || handle == WinNT.INVALID_HANDLE_VALUE) return false
        return try {
            val status = if (paused) library.NtSuspendProcess(handle) else library.NtResumeProcess(handle)
            status == 0
        } finally {
            runCatching { Kernel32.INSTANCE.CloseHandle(handle) }
        }
    }

    private const val ES_CONTINUOUS = -0x80000000 // 0x80000000
    private const val ES_SYSTEM_REQUIRED = 0x00000001

    private interface PowerApi : Library {
        fun SetThreadExecutionState(esFlags: Int): Int
    }

    private val powerApi: PowerApi? by lazy {
        if (!isWindows) null else runCatching { Native.load("kernel32", PowerApi::class.java) }.getOrNull()
    }

    /**
     * Prevents Windows Modern Standby (S0ix) from suspending audio/network while music is playing
     * and the display turns off. Intentionally omits `ES_DISPLAY_REQUIRED` so the screen can still
     * turn off normally. Must be called from the same dedicated thread for set and clear.
     */
    fun setSystemAwake(awake: Boolean): Boolean {
        val api = powerApi ?: return false
        val flags = if (awake) (ES_CONTINUOUS or ES_SYSTEM_REQUIRED) else ES_CONTINUOUS
        return runCatching { api.SetThreadExecutionState(flags) != 0 }.getOrDefault(false)
    }

    /**
     * The two kernel32 calls jna-platform does not map, declared here. Everything else in this
     * file goes through the mapped ones.
     */
    private interface JobApi : Library {
        fun CreateJobObjectW(attributes: Pointer?, name: WString?): WinNT.HANDLE
        fun SetInformationJobObject(job: WinNT.HANDLE, infoClass: Int, info: Pointer, length: Int): Boolean
        fun AssignProcessToJobObject(job: WinNT.HANDLE, process: WinNT.HANDLE): Boolean
    }

    private val jobApi: JobApi? by lazy {
        if (!isWindows) null else runCatching { Native.load("kernel32", JobApi::class.java) }.getOrNull()
    }

    /**
     * The pipe calls jna-platform maps with a `Structure` argument (which it rewrites on every
     * call, over what the kernel filled in while a transfer was pending) or not at all. Declared
     * here by pointer, like [JobApi].
     */
    private interface PipeApi : Library {
        fun ReadFile(file: WinNT.HANDLE, buffer: Pointer, length: Int, transferred: IntByReference, overlapped: Pointer): Boolean
        fun WriteFile(file: WinNT.HANDLE, buffer: Pointer, length: Int, transferred: IntByReference, overlapped: Pointer): Boolean
        fun GetOverlappedResult(file: WinNT.HANDLE, overlapped: Pointer, transferred: IntByReference, wait: Boolean): Boolean
        fun CancelIoEx(file: WinNT.HANDLE, overlapped: Pointer?): Boolean
    }

    private val pipeApi: PipeApi? by lazy {
        if (!isWindows) null else runCatching { Native.load("kernel32", PipeApi::class.java) }.getOrNull()
    }

    /** `JOBOBJECT_BASIC_LIMIT_INFORMATION`, laid out by JNA for this pointer size. */
    @Structure.FieldOrder(
        "PerProcessUserTimeLimit", "PerJobUserTimeLimit", "LimitFlags",
        "MinimumWorkingSetSize", "MaximumWorkingSetSize", "ActiveProcessLimit",
        "Affinity", "PriorityClass", "SchedulingClass",
    )
    class BasicLimitInformation : Structure() {
        @JvmField var PerProcessUserTimeLimit: Long = 0
        @JvmField var PerJobUserTimeLimit: Long = 0
        @JvmField var LimitFlags: Int = 0
        @JvmField var MinimumWorkingSetSize: Long = 0
        @JvmField var MaximumWorkingSetSize: Long = 0
        @JvmField var ActiveProcessLimit: Int = 0
        @JvmField var Affinity: Long = 0
        @JvmField var PriorityClass: Int = 0
        @JvmField var SchedulingClass: Int = 0
    }

    /** `IO_COUNTERS`: six 64-bit totals Windows fills in and this code never reads. */
    @Structure.FieldOrder(
        "ReadOperationCount", "WriteOperationCount", "OtherOperationCount",
        "ReadTransferCount", "WriteTransferCount", "OtherTransferCount",
    )
    class IoCounters : Structure() {
        @JvmField var ReadOperationCount: Long = 0
        @JvmField var WriteOperationCount: Long = 0
        @JvmField var OtherOperationCount: Long = 0
        @JvmField var ReadTransferCount: Long = 0
        @JvmField var WriteTransferCount: Long = 0
        @JvmField var OtherTransferCount: Long = 0
    }

    /** `JOBOBJECT_EXTENDED_LIMIT_INFORMATION`, the structure the kill-on-close flag lives in. */
    @Structure.FieldOrder(
        "BasicLimitInformation", "IoInfo",
        "ProcessMemoryLimit", "JobMemoryLimit",
        "PeakProcessMemoryUsed", "PeakJobMemoryUsed",
    )
    class ExtendedLimitInformation : Structure() {
        @JvmField var BasicLimitInformation: BasicLimitInformation = BasicLimitInformation()
        @JvmField var IoInfo: IoCounters = IoCounters()
        @JvmField var ProcessMemoryLimit: Long = 0
        @JvmField var JobMemoryLimit: Long = 0
        @JvmField var PeakProcessMemoryUsed: Long = 0
        @JvmField var PeakJobMemoryUsed: Long = 0
    }

    private const val JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE = 0x2000
    private const val JobObjectExtendedLimitInformation = 9

    /**
     * A job object that kills everything in it when Valen's handle to it goes away — a crash or a
     * kill included. This is the guardian: Linux has a shell waiting on a pipe, Windows has the
     * kernel's own rule, so a headless browser can never outlive the player that started it.
     */
    class KillOnCloseJob private constructor(private val handle: WinNT.HANDLE) : AutoCloseable {

        @Volatile private var closed = false

        override fun close() {
            if (closed) return
            closed = true
            runCatching { Kernel32.INSTANCE.CloseHandle(handle) }
        }

        companion object {
            /** Puts the process [pid] in a new job; null when Windows would not. */
            fun attach(pid: Long): KillOnCloseJob? {
                val api = jobApi ?: return null
                return runCatching {
                    val job = api.CreateJobObjectW(null, null)
                    if (job == null || job == WinNT.INVALID_HANDLE_VALUE) return@runCatching null
                    val info = ExtendedLimitInformation()
                    info.BasicLimitInformation.LimitFlags = JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE
                    info.write()
                    if (!api.SetInformationJobObject(
                            job,
                            JobObjectExtendedLimitInformation,
                            info.pointer,
                            info.size(),
                        )
                    ) {
                        Kernel32.INSTANCE.CloseHandle(job)
                        return@runCatching null
                    }
                    val process = Kernel32.INSTANCE.OpenProcess(
                        WinNT.PROCESS_SET_QUOTA or WinNT.PROCESS_TERMINATE,
                        false,
                        pid.toInt(),
                    )
                    if (process == null || process == WinNT.INVALID_HANDLE_VALUE) {
                        Kernel32.INSTANCE.CloseHandle(job)
                        return@runCatching null
                    }
                    val assigned = api.AssignProcessToJobObject(job, process)
                    Kernel32.INSTANCE.CloseHandle(process)
                    if (!assigned) {
                        Kernel32.INSTANCE.CloseHandle(job)
                        return@runCatching null
                    }
                    KillOnCloseJob(job)
                }.getOrNull()
            }
        }
    }

    // ── Discord's named pipe ───────────────────────────────────────────────────

    /**
     * Discord's local RPC on Windows is the same framed JSON over `\\.\pipe\discord-ipc-N`. The
     * JVM has no named-pipe channel, so it is opened and driven through Kernel32 directly, byte
     * for byte as the Unix socket is.
     *
     * The handle is overlapped, and that is the whole point: on a synchronous pipe handle Windows
     * serialises operations, so a blocking `ReadFile` with nothing to read holds up every
     * `WriteFile` on the same handle. Discord's session is exactly that shape — a reader waiting
     * for answers beside a sender posting the activity — and with a synchronous handle the
     * activity never lands. Each transfer here waits on its own event instead, and a close
     * cancels the pending read so the reader is let go rather than left blocked.
     */
    class NamedPipe private constructor(private val handle: WinNT.HANDLE) : AutoCloseable {

        @Volatile private var closed = false

        fun read(buffer: ByteBuffer): Int {
            if (closed) throw IOException("Discord closed the link")
            val remaining = buffer.remaining()
            if (remaining == 0) return 0
            val bytes = ByteArray(remaining)
            val count = transfer(read = true, bytes, remaining)
            if (count <= 0) throw IOException("Discord closed the link")
            buffer.put(bytes, 0, count)
            return count
        }

        fun write(buffer: ByteBuffer): Int {
            if (closed) throw IOException("Discord closed the link")
            val length = buffer.remaining()
            if (length == 0) return 0
            val bytes = ByteArray(length)
            buffer.get(bytes)
            return transfer(read = false, bytes, length)
        }

        /**
         * One transfer. The buffer is native memory on purpose: an overlapped call returns while
         * the kernel still reads or writes the buffer, and a pinned Java array would not stay put
         * for that. The OVERLAPPED is laid out by JNA and passed by pointer, so nothing rewrites
         * the fields the kernel fills in while the transfer is pending.
         */
        private fun transfer(read: Boolean, bytes: ByteArray, length: Int): Int {
            val api = pipeApi ?: throw IOException("Discord closed the link")
            val event = Kernel32.INSTANCE.CreateEvent(null, true, false, null)
            if (event == null || event == WinNT.INVALID_HANDLE_VALUE) throw IOException("Discord closed the link")
            val memory = Memory(length.toLong())
            val overlapped = WinBase.OVERLAPPED()
            overlapped.hEvent = event
            overlapped.write()
            val transferred = IntByReference()
            try {
                if (!read) memory.write(0, bytes, 0, length)
                val started = if (read) api.ReadFile(handle, memory, length, transferred, overlapped.pointer)
                else api.WriteFile(handle, memory, length, transferred, overlapped.pointer)
                if (!started) {
                    if (Kernel32.INSTANCE.GetLastError() != ERROR_IO_PENDING) throw IOException("Discord closed the link")
                    if (Kernel32.INSTANCE.WaitForSingleObject(event, WinBase.INFINITE) != WinBase.WAIT_OBJECT_0) {
                        throw IOException("Discord closed the link")
                    }
                    if (!api.GetOverlappedResult(handle, overlapped.pointer, transferred, false)) {
                        throw IOException("Discord closed the link")
                    }
                }
                val count = transferred.value
                if (read && count > 0) memory.read(0, bytes, 0, count)
                return count
            } finally {
                runCatching { Kernel32.INSTANCE.CloseHandle(event) }
                memory.close()
            }
        }

        override fun close() {
            if (closed) return
            closed = true
            runCatching { pipeApi?.CancelIoEx(handle, null) }
            runCatching { Kernel32.INSTANCE.CloseHandle(handle) }
        }

        companion object {
            private const val ERROR_IO_PENDING = 997

            /** Opens `\\.\pipe\<name>`, or null when Discord is not listening there. */
            fun open(name: String): NamedPipe? = runCatching {
                val handle = Kernel32.INSTANCE.CreateFile(
                    "\\\\.\\pipe\\$name",
                    WinNT.GENERIC_READ or WinNT.GENERIC_WRITE,
                    0,
                    null,
                    WinNT.OPEN_EXISTING,
                    WinNT.FILE_FLAG_OVERLAPPED,
                    null,
                )
                if (handle == null || handle == WinNT.INVALID_HANDLE_VALUE) return@runCatching null
                NamedPipe(handle)
            }.getOrNull()
        }
    }

    // ── The browser ────────────────────────────────────────────────────────────

    /**
     * The browsers Windows actually has, best first: Valen's bundled engine, then Chrome, then
     * Edge (which every Windows 10 and 11 machine carries, and is Chromium), then the rest.
     */
    fun browserCandidates(): List<Path> {
        val out = ArrayList<Path>()
        val seen = HashSet<String>()
        fun consider(path: Path?) {
            if (path == null) return
            val absolute = runCatching { path.toAbsolutePath().normalize() }.getOrNull() ?: return
            if (!Programs.isExecutable(absolute)) return
            if (seen.add(absolute.toString().lowercase())) out.add(absolute)
        }
        for (exe in bundledBrowserCandidates()) consider(exe)
        if (out.isNotEmpty()) return out
        for (fixed in knownBrowsers()) consider(fixed)
        if (out.isNotEmpty()) return out
        // A per-user MSI install or a moved folder: the App Paths entry is where an installer
        // always writes it. Asked only now, because each one is a `reg` process.
        for (exe in listOf("chrome.exe", "msedge.exe", "brave.exe")) consider(appPath(exe))
        if (out.isNotEmpty()) return out
        for (name in listOf("chrome.exe", "msedge.exe", "brave.exe", "vivaldi.exe", "chromium.exe")) {
            consider(Programs.onPath(name))
        }
        return out
    }

    /** A Chrome runtime packaged beside Valen (`<app>\chrome\chrome.exe`). */
    private fun bundledBrowserCandidates(): List<Path> {
        val roots = buildList {
            System.getenv("VALEN_BUNDLED_CHROME")?.takeIf { it.isNotBlank() }?.let { add(Paths.get(it)) }
            // Where jpackage puts the application resources that Compose was given: the packaged
            // engine lands here (`<app>\app\resources\chrome\chrome.exe`).
            System.getProperty("compose.application.resources.dir")?.takeIf { it.isNotBlank() }?.let { add(Paths.get(it)) }
            System.getProperty("java.home")?.takeIf { it.isNotBlank() }?.let { add(Paths.get(it)) }
            runCatching { ProcessHandle.current().info().command().orElse(null)?.let { Paths.get(it).parent } }
                .getOrNull()?.let { add(it) }
            runCatching {
                ChromeLauncher::class.java.protectionDomain?.codeSource?.location?.toURI()?.let { Paths.get(it).parent }
            }.getOrNull()?.let { add(it) }
        }
        val relatives = listOf(
            "chrome/chrome.exe",
            "../chrome/chrome.exe",
            "../../chrome/chrome.exe",
            "../lib/chrome/chrome.exe",
            "../../lib/chrome/chrome.exe",
            "chrome-win64/chrome.exe",
            "../chrome-win64/chrome.exe",
        )
        val found = ArrayList<Path>()
        for (root in roots) {
            for (relative in relatives) {
                val candidate = runCatching { root.resolve(relative).normalize() }.getOrNull() ?: continue
                if (Files.isRegularFile(candidate)) found.add(candidate)
            }
        }
        return found
    }

    /** Chrome, Edge and the other Chromium builds at the places their installers use. */
    private fun knownBrowsers(): List<Path> {
        val programFiles = listOfNotNull(
            System.getenv("ProgramFiles"),
            System.getenv("ProgramFiles(x86)"),
            System.getenv("ProgramW6432"),
        ).distinct()
        val localAppData = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
        val out = ArrayList<Path>()
        val relatives = listOf(
            "Google/Chrome/Application/chrome.exe",
            "Microsoft/Edge/Application/msedge.exe",
            "BraveSoftware/Brave-Browser/Application/brave.exe",
            "Vivaldi/Application/vivaldi.exe",
            "Chromium/Application/chrome.exe",
        )
        for (root in programFiles) {
            for (relative in relatives) out.add(Paths.get(root, relative))
        }
        localAppData?.let { root -> for (relative in relatives) out.add(Paths.get(root, relative)) }
        return out
    }

    /** `HKLM\…\App Paths\<exe>`'s default value, which is the program itself. */
    private fun appPath(exe: String): Path? = runCatching {
        val key = "HKLM\\SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\App Paths\\$exe"
        val process = ProcessBuilder("reg", "query", key, "/ve")
            .redirectErrorStream(true)
            .start()
        val text = process.inputStream.bufferedReader().use { it.readText() }
        if (!process.waitFor(3, TimeUnit.SECONDS) || process.exitValue() != 0) return@runCatching null
        val raw = text.lineSequence()
            .firstOrNull { it.contains("REG_SZ") }
            ?.substringAfter("REG_SZ")
            ?.trim()
            ?.trim('"')
            ?: return@runCatching null
        if (raw.isBlank()) null else Paths.get(raw)
    }.getOrNull()

    /**
     * The engine's major version, which is what a plausible user agent needs.
     *
     * Windows Chrome ignores `--version` (it opens a window instead, which is never a side effect
     * reading a version may have), so the number is read from where the installers keep it: the
     * versioned folder beside the launcher (`Application\157.0.8103.78\chrome.exe`, and the
     * `chrome.exe` above it is a stub pointing at the newest one), or a `chrome-version.txt`
     * shipped beside a bundled engine. A build laid out as neither gets no agent at all, which the
     * launcher reports; it is never guessed at, because a wrong number is what the Web Player
     * answers "Unsupported browser" to.
     */
    fun engineMajor(exe: Path): String? {
        versionInFolder(exe)?.let { return it }
        return runCatching { Files.readString(exe.resolveSibling("chrome-version.txt")).trim() }.getOrNull()
            ?.let { said ->
                said.substringBefore('.').takeIf { v -> v.isNotEmpty() && v.all(Char::isDigit) }
                    ?: ChromeLauncher.engineMajor(said)
            }
    }

    /**
     * The highest `N.N.N.N` folder name on the way up from [exe]: `…\Application\157.0.8103.78\
     * chrome.exe`, or `…\Application\chrome.exe` whose sibling folders are the versions.
     */
    internal fun versionInFolder(exe: Path): String? {
        val version = Regex("""^(\d{2,3})\.\d+\.\d+\.\d+$""")
        var dir = exe.parent
        while (dir != null) {
            version.matchEntire(dir.fileName?.toString().orEmpty())?.let { return it.groupValues[1] }
            dir = dir.parent
        }
        // `Application\chrome.exe`: the versions are its subfolders.
        val application = exe.parent ?: return null
        return runCatching {
            Files.list(application).use { stream ->
                stream.toList()
                    .filter { Files.isDirectory(it) }
                    .mapNotNull { version.matchEntire(it.fileName.toString())?.groupValues?.get(1)?.toIntOrNull() }
                    .maxOrNull()
                    ?.toString()
            }
        }.getOrNull()
    }
}
