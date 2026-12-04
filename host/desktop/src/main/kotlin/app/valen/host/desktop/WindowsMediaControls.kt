/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.desktop

import app.valen.core.PlaybackCoordinator
import app.valen.core.PlayerSnapshot
import app.valen.core.Track
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Guid
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.LongByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.StdCallLibrary.StdCallCallback
import com.sun.jna.Callback
import com.sun.jna.CallbackReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.Paths
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Windows' media controls (SMTC): the volume flyout's media card, the lock screen, the media keys,
 * and any taskbar widget that lists media sessions all show and drive the same
 * [PlaybackCoordinator] the window does. This is MPRIS's Windows half.
 *
 * Like [MprisService] it is a view: a watcher mirrors the snapshot (playing or paused, the song,
 * its cover, which buttons apply) into the session, and a button pressed there is a command on
 * the coordinator. The session belongs to Valen's own window ([start] takes it), so Windows names
 * and groups it with Valen.
 */
class WindowsMediaControls(
    private val coordinator: PlaybackCoordinator,
    private val scope: CoroutineScope,
) : AutoCloseable {

    private var session: SmtcSession? = null
    private var watcher: Job? = null
    private var artwork: Job? = null

    /** The reason the last [start] failed, when it did. */
    @Volatile var lastError: String? = null
        private set

    /** Opens the session on [window]'s handle; false off Windows or when Windows refuses. */
    suspend fun start(window: java.awt.Window): Boolean {
        if (!Windows.isWindows) return false
        if (session != null) return true
        val hwnd = runCatching { Native.getWindowPointer(window) }.getOrNull()
        if (hwnd == null) {
            lastError = "Valen's window has no handle yet"
            return false
        }
        val opened = withContext(Dispatchers.IO) {
            SmtcSession.open(hwnd) { button -> scope.launch { press(button) } }
        }.onFailure { lastError = it.message }
            .getOrNull() ?: return false
        session = opened
        watch(opened)
        log("open")
        return true
    }

    override fun close() {
        watcher?.cancel()
        watcher = null
        artwork?.cancel()
        artwork = null
        session?.close()
        session = null
    }

    private fun watch(session: SmtcSession) {
        watcher = scope.launch {
            var lastShown: SmtcState? = null
            var lastSong: String? = null
            combine(coordinator.snapshot, coordinator.queue, coordinator.index) { snap, queue, index ->
                SmtcState.of(snap, queue, index) to snap?.track
            }.collect { (state, track) ->
                if (state != lastShown) {
                    lastShown = state
                    session.show(state)
                }
                val song = track?.let { "${it.key}|${it.title}|${it.artist}|${it.album}|${it.artworkUrl}" }
                if (song != lastSong) {
                    lastSong = song
                    artwork?.cancel()
                    if (track != null) describe(session, track)
                }
            }
        }
    }

    /** The words at once, the cover when it has been fetched (and only if the song is still on). */
    private suspend fun describe(session: SmtcSession, track: Track) {
        session.describe(track.title, track.artist, track.album)
        val url = track.artworkUrl ?: return
        artwork = scope.launch {
            val bytes = withContext(Dispatchers.IO) { fetchCover(url) } ?: return@launch
            if (coordinator.snapshot.value?.track?.key == track.key) session.cover(bytes)
        }
    }

    private suspend fun press(button: Int) {
        log("button $button")
        val playing = coordinator.snapshot.value?.isPlaying == true
        when (button) {
            SmtcSession.BUTTON_PLAY -> if (!playing) coordinator.toggle()
            SmtcSession.BUTTON_PAUSE -> if (playing) coordinator.toggle()
            SmtcSession.BUTTON_STOP -> {
                if (playing) coordinator.toggle()
                coordinator.seek(0)
            }
            SmtcSession.BUTTON_NEXT -> coordinator.next()
            SmtcSession.BUTTON_PREVIOUS -> coordinator.previous()
        }
    }

    private fun log(line: String) {
        if (System.getenv("VALEN_SMTC_LOG") != null) System.err.println("valen: SMTC $line")
    }

    companion object {
        private const val MAX_COVER_BYTES = 8 * 1024 * 1024

        /**
         * The cover's bytes: Windows is handed the picture itself, never its address. A web
         * address given to the session is fetched (or not) by whoever reads it, and the flyout
         * and most widgets do not.
         */
        internal fun fetchCover(url: String): ByteArray? = runCatching {
            when {
                url.startsWith("http://") || url.startsWith("https://") -> {
                    val connection = URI.create(url).toURL().openConnection() as HttpURLConnection
                    connection.connectTimeout = 8_000
                    connection.readTimeout = 8_000
                    try {
                        if (connection.responseCode !in 200..299) return@runCatching null
                        connection.inputStream.use { input ->
                            val out = ByteArrayOutputStream()
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                if (out.size() > MAX_COVER_BYTES) return@runCatching null
                            }
                            out.toByteArray()
                        }
                    } finally {
                        connection.disconnect()
                    }
                }
                url.startsWith("file:") -> readLocalCover(Paths.get(URI.create(url)))
                else -> readLocalCover(Paths.get(url))
            }
        }.getOrNull()?.takeIf { it.isNotEmpty() && it.size <= MAX_COVER_BYTES }

        private fun readLocalCover(path: java.nio.file.Path): ByteArray? {
            if (!Files.isRegularFile(path)) return null
            val size = Files.size(path)
            if (size <= 0L || size > MAX_COVER_BYTES) return null
            return Files.readAllBytes(path)
        }
    }
}

/** What the session shows, reduced to what Windows draws. */
internal data class SmtcState(
    val enabled: Boolean,
    val playing: Boolean,
    val canNext: Boolean,
    val canPrevious: Boolean,
) {
    companion object {
        /** The same reading MPRIS makes: no song and no queue is no session at all. */
        fun of(snap: PlayerSnapshot?, queue: List<Track>, index: Int) = SmtcState(
            enabled = snap?.track != null || queue.isNotEmpty(),
            playing = snap?.isPlaying == true,
            canNext = (snap?.canSkip ?: true) && index < queue.lastIndex,
            canPrevious = queue.isNotEmpty(),
        )
    }
}

/**
 * One `SystemMediaTransportControls` session, spoken to through its COM vtables (WinRT has no
 * JVM projection). Every call runs on one thread of its own, which joins the Windows Runtime's
 * multithreaded apartment once; the session object is agile, so that thread is free to be any.
 *
 * Slots are counted from the start of each interface's vtable: 0–2 are IUnknown, 3–5 are
 * IInspectable, so an interface's first own method is slot 6 (see `windows.media.h`).
 */
internal class SmtcSession private constructor(
    private val thread: java.util.concurrent.ExecutorService,
) {
    private val dispatcher = thread.asCoroutineDispatcher()
    @Volatile private var closed = false
    private var roInitialized = false
    private var controls: Pointer? = null
    private var updater: Pointer? = null
    private var music: Pointer? = null
    private var music2: Pointer? = null
    private var handler: ButtonHandler? = null
    private var token: Long = 0

    /** Shows [state]; true when Windows took every part of it. */
    suspend fun show(state: SmtcState): Boolean = onThread {
        val smtc = controls ?: return@onThread false
        val status = if (!state.enabled) STATUS_CLOSED else if (state.playing) STATUS_PLAYING else STATUS_PAUSED
        succeeded(
            comCall(smtc, SMTC_PUT_IS_ENABLED, flag(state.enabled)),
            comCall(smtc, SMTC_PUT_PLAYBACK_STATUS, status),
            comCall(smtc, SMTC_PUT_IS_NEXT_ENABLED, flag(state.canNext)),
            comCall(smtc, SMTC_PUT_IS_PREVIOUS_ENABLED, flag(state.canPrevious)),
        )
    }

    /** The song's words; the cover of the song before is cleared until this one's arrives. */
    suspend fun describe(title: String, artist: String, album: String?): Boolean = onThread {
        val display = updater ?: return@onThread false
        val props = music ?: return@onThread false
        succeeded(
            comCall(display, UPDATER_PUT_THUMBNAIL, null),
            WinRt.withHString(title) { comCall(props, MUSIC_PUT_TITLE, it) },
            WinRt.withHString(artist) { comCall(props, MUSIC_PUT_ARTIST, it) },
            music2?.let { props2 -> WinRt.withHString(album.orEmpty()) { comCall(props2, MUSIC2_PUT_ALBUM_TITLE, it) } } ?: 0,
            comCall(display, UPDATER_UPDATE),
        )
    }

    /**
     * The cover as a stream over its bytes: `SHCreateMemStream` copies them into a COM stream and
     * `CreateRandomAccessStreamOverStream` gives Windows the random-access stream it reads.
     */
    suspend fun cover(bytes: ByteArray): Boolean = onThread {
        if (bytes.isEmpty()) return@onThread false
        val display = updater ?: return@onThread false
        val memory = Memory(bytes.size.toLong()).apply { write(0, bytes, 0, bytes.size) }
        val stream = WinRt.shlwapi.SHCreateMemStream(memory, bytes.size) ?: return@onThread false
        try {
            val randomAccess = PointerByReference()
            if (WinRt.shcore.CreateRandomAccessStreamOverStream(stream, 0, IID_RANDOM_ACCESS_STREAM.pointer, randomAccess) < 0) {
                return@onThread false
            }
            val ra = randomAccess.value ?: return@onThread false
            try {
                val statics = WinRt.factory("Windows.Storage.Streams.RandomAccessStreamReference", IID_STREAM_REFERENCE_STATICS)
                try {
                    val reference = PointerByReference()
                    if (comCall(statics, STREAM_REFERENCE_CREATE_FROM_STREAM, ra, reference) < 0) return@onThread false
                    val ref = reference.value ?: return@onThread false
                    try {
                        succeeded(
                            comCall(display, UPDATER_PUT_THUMBNAIL, ref),
                            comCall(display, UPDATER_UPDATE),
                        )
                    } finally {
                        comRelease(ref)
                    }
                } finally {
                    comRelease(statics)
                }
            } finally {
                comRelease(ra)
            }
        } finally {
            comRelease(stream)
        }
    }

    fun close() {
        closed = true
        runCatching {
            thread.submit<Unit> {
                controls?.let { smtc ->
                    if (handler != null) comCall(smtc, SMTC_REMOVE_BUTTON_PRESSED, token)
                    comCall(smtc, SMTC_PUT_IS_ENABLED, 0)
                }
                listOf(music2, music, updater, controls).forEach { it?.let(::comRelease) }
                music2 = null; music = null; updater = null; controls = null; handler = null
                if (roInitialized) {
                    roInitialized = false
                    WinRt.combase.RoUninitialize()
                }
            }.get(2, TimeUnit.SECONDS)
        }
        dispatcher.close()
    }

    private suspend fun onThread(block: () -> Boolean): Boolean {
        if (closed) return false
        return try {
            withContext(dispatcher) { if (closed) false else block() }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            false
        }
    }

    companion object {
        // ISystemMediaTransportControls
        private const val SMTC_PUT_PLAYBACK_STATUS = 7
        private const val SMTC_GET_DISPLAY_UPDATER = 8
        private const val SMTC_PUT_IS_ENABLED = 11
        private const val SMTC_PUT_IS_PLAY_ENABLED = 13
        private const val SMTC_PUT_IS_STOP_ENABLED = 15
        private const val SMTC_PUT_IS_PAUSE_ENABLED = 17
        private const val SMTC_PUT_IS_PREVIOUS_ENABLED = 25
        private const val SMTC_PUT_IS_NEXT_ENABLED = 27
        private const val SMTC_ADD_BUTTON_PRESSED = 32
        private const val SMTC_REMOVE_BUTTON_PRESSED = 33

        // ISystemMediaTransportControlsDisplayUpdater
        private const val UPDATER_PUT_TYPE = 7
        private const val UPDATER_PUT_THUMBNAIL = 11
        private const val UPDATER_GET_MUSIC_PROPERTIES = 12
        private const val UPDATER_UPDATE = 17

        // IMusicDisplayProperties, IMusicDisplayProperties2
        private const val MUSIC_PUT_TITLE = 7
        private const val MUSIC_PUT_ARTIST = 11
        private const val MUSIC2_PUT_ALBUM_TITLE = 7

        // IRandomAccessStreamReferenceStatics
        private const val STREAM_REFERENCE_CREATE_FROM_STREAM = 8

        // ISystemMediaTransportControlsInterop (IInspectable-based)
        private const val INTEROP_GET_FOR_WINDOW = 6

        // ISystemMediaTransportControlsButtonPressedEventArgs
        internal const val ARGS_GET_BUTTON = 6

        // MediaPlaybackStatus, MediaPlaybackType, SystemMediaTransportControlsButton
        private const val STATUS_CLOSED = 0
        private const val STATUS_PLAYING = 3
        private const val STATUS_PAUSED = 4
        private const val TYPE_MUSIC = 1
        const val BUTTON_PLAY = 0
        const val BUTTON_PAUSE = 1
        const val BUTTON_STOP = 2
        const val BUTTON_NEXT = 6
        const val BUTTON_PREVIOUS = 7

        private val IID_INTEROP = WinRt.iid("DDB0472D-C911-4A1F-86D9-DC3D71A95F5A")
        private val IID_SMTC = WinRt.iid("99FA3FF4-1742-42A6-902E-087D41F965EC")
        private val IID_MUSIC2 = WinRt.iid("00368462-97D3-44B9-B00F-008AFCEFAF18")
        private val IID_RANDOM_ACCESS_STREAM = WinRt.iid("905A0FE1-BC53-11DF-8C49-001E4FC686DA")
        private val IID_STREAM_REFERENCE_STATICS = WinRt.iid("857309DC-3FBF-4E7D-986F-EF3B1A07A964")

        /**
         * The session for [hwnd], with play, pause, stop, previous and next switched on (Windows
         * hides a session whose buttons are all off). [onButton] is called on a Windows thread.
         */
        fun open(hwnd: Pointer, onButton: (Int) -> Unit): Result<SmtcSession> {
            val thread = Executors.newSingleThreadExecutor { task ->
                Thread(task, "valen-smtc").apply { isDaemon = true }
            }
            val session = SmtcSession(thread)
            return runCatching {
                thread.submit<Unit> {
                    val initHr = WinRt.combase.RoInitialize(RO_INIT_MULTITHREADED)
                    if (initHr >= 0) {
                        session.roInitialized = true
                    } else if (initHr != RPC_E_CHANGED_MODE) {
                        hr(initHr, "RoInitialize")
                    }
                    val interop = WinRt.factory("Windows.Media.SystemMediaTransportControls", IID_INTEROP)
                    val smtc = try {
                        val out = PointerByReference()
                        hr(comCall(interop, INTEROP_GET_FOR_WINDOW, hwnd, IID_SMTC.pointer, out), "GetForWindow")
                        out.value
                    } finally {
                        comRelease(interop)
                    }
                    session.controls = smtc
                    val display = comGet(smtc, SMTC_GET_DISPLAY_UPDATER, "DisplayUpdater")
                    session.updater = display
                    hr(comCall(display, UPDATER_PUT_TYPE, TYPE_MUSIC), "DisplayUpdater.Type")
                    val props = comGet(display, UPDATER_GET_MUSIC_PROPERTIES, "MusicProperties")
                    session.music = props
                    session.music2 = queryInterface(props, IID_MUSIC2)
                    for (slot in listOf(SMTC_PUT_IS_PLAY_ENABLED, SMTC_PUT_IS_PAUSE_ENABLED, SMTC_PUT_IS_STOP_ENABLED)) {
                        hr(comCall(smtc, slot, 1), "button switch")
                    }
                    val handler = ButtonHandler(onButton)
                    val registration = LongByReference()
                    hr(comCall(smtc, SMTC_ADD_BUTTON_PRESSED, handler.pointer, registration), "ButtonPressed")
                    session.handler = handler
                    session.token = registration.value
                }.get(5, TimeUnit.SECONDS)
                session
            }.onFailure { session.close() }
        }

        private const val RO_INIT_MULTITHREADED = 1
        private const val RPC_E_CHANGED_MODE = 0x80010106.toInt()

        private fun flag(value: Boolean) = if (value) 1 else 0

        /** True when every HRESULT is a success (S_OK, S_FALSE). */
        private fun succeeded(vararg results: Int) = results.all { it >= 0 }
    }
}

/** The handful of Windows Runtime entry points, and the vtable call every interface goes through. */
internal object WinRt {

    interface Combase : StdCallLibrary {
        fun RoInitialize(initType: Int): Int
        fun RoUninitialize()
        fun RoGetActivationFactory(classId: Pointer, iid: Pointer, factory: PointerByReference): Int
        fun WindowsCreateString(text: WString, length: Int, string: PointerByReference): Int
        fun WindowsDeleteString(string: Pointer): Int
    }

    interface Shlwapi : StdCallLibrary {
        /** A COM stream over a copy of [bytes]; null when out of memory. */
        fun SHCreateMemStream(bytes: Pointer, length: Int): Pointer?
    }

    interface Shcore : StdCallLibrary {
        fun CreateRandomAccessStreamOverStream(stream: Pointer, options: Int, iid: Pointer, out: PointerByReference): Int
    }

    val combase: Combase by lazy { Native.load("combase", Combase::class.java) }
    val shlwapi: Shlwapi by lazy { Native.load("shlwapi", Shlwapi::class.java) }
    val shcore: Shcore by lazy { Native.load("shcore", Shcore::class.java) }

    /** A GUID laid out in native memory, for an `REFIID` argument. */
    fun iid(text: String): Guid.GUID = Guid.GUID.fromString("{$text}").also { it.write() }

    /** [block] with an HSTRING of [text] (null is the empty HSTRING), deleted afterwards. */
    fun <T> withHString(text: String, block: (Pointer?) -> T): T {
        if (text.isEmpty()) return block(null)
        val out = PointerByReference()
        hr(combase.WindowsCreateString(WString(text), text.length, out), "WindowsCreateString")
        try {
            return block(out.value)
        } finally {
            combase.WindowsDeleteString(out.value)
        }
    }

    /** The activation factory (or statics) of a runtime class, as [iid]. */
    fun factory(className: String, iid: Guid.GUID): Pointer = withHString(className) { name ->
        val out = PointerByReference()
        hr(combase.RoGetActivationFactory(name!!, iid.pointer, out), "RoGetActivationFactory($className)")
        out.value
    }
}

/** Calls method [slot] of the COM object [obj]; returns its HRESULT. */
internal fun comCall(obj: Pointer, slot: Int, vararg args: Any?): Int {
    val table = obj.getPointer(0)
    val method = Function.getFunction(table.getPointer(slot.toLong() * Native.POINTER_SIZE), Function.ALT_CONVENTION)
    return method.invokeInt(arrayOf<Any?>(obj, *args))
}

/** A getter that hands back an interface pointer. */
private fun comGet(obj: Pointer, slot: Int, what: String): Pointer {
    val out = PointerByReference()
    hr(comCall(obj, slot, out), what)
    return out.value ?: throw IllegalStateException("$what returned nothing")
}

private fun queryInterface(obj: Pointer, iid: Guid.GUID): Pointer? {
    val out = PointerByReference()
    return if (comCall(obj, 0, iid.pointer, out) >= 0) out.value else null
}

private fun comRelease(obj: Pointer) {
    comCall(obj, 2)
}

private fun hr(result: Int, what: String) {
    if (result < 0) throw IllegalStateException("$what failed (0x%08X)".format(result))
}

/**
 * The `ButtonPressed` handler: a COM object of our own (a vtable of JNA callbacks) implementing
 * `TypedEventHandler<SystemMediaTransportControls, SystemMediaTransportControlsButtonPressedEventArgs>`.
 * It lives as long as the session, so its reference count is not kept; it is agile, so Windows
 * calls it on its own threads without marshalling.
 */
internal class ButtonHandler(private val onButton: (Int) -> Unit) {

    fun interface QueryInterface : StdCallCallback { fun invoke(self: Pointer, iid: Pointer?, out: Pointer?): Int }
    fun interface RefCount : StdCallCallback { fun invoke(self: Pointer): Int }
    fun interface Invoke : StdCallCallback { fun invoke(self: Pointer, sender: Pointer?, args: Pointer?): Int }

    private val accepted = setOf(
        "{00000000-0000-0000-C000-000000000046}", // IUnknown
        "{94EA2B94-E9CC-49E0-C0FF-EE64CA8F5B90}", // IAgileObject
        "{0557E996-7B23-5BAE-AA81-EA0D671143A4}", // the handler's own interface
    )

    // Held in fields: a callback JNA no longer references is collected, and its stub with it.
    private val queryInterface = QueryInterface { self, iid, out ->
        if (out == null) return@QueryInterface E_POINTER
        if (iid == null) {
            out.setPointer(0, Pointer.NULL)
            return@QueryInterface E_NOINTERFACE
        }
        val asked = runCatching { Guid.GUID(iid).toGuidString().uppercase() }.getOrNull()
        if (asked in accepted) {
            out.setPointer(0, self)
            0
        } else {
            out.setPointer(0, Pointer.NULL)
            E_NOINTERFACE
        }
    }
    private val addRef = RefCount { 1 }
    private val release = RefCount { 1 }
    private val invoke = Invoke { _, _, args ->
        if (args != null) {
            val button = IntByReference()
            if (comCall(args, SmtcSession.ARGS_GET_BUTTON, button) >= 0) runCatching { onButton(button.value) }
        }
        0
    }

    private val table = Memory(4L * Native.POINTER_SIZE).apply {
        listOf<Callback>(queryInterface, addRef, release, invoke).forEachIndexed { i, callback ->
            setPointer(i.toLong() * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(callback))
        }
    }

    /** The object itself: one pointer, to the vtable. */
    val pointer: Pointer = Memory(Native.POINTER_SIZE.toLong()).apply { setPointer(0, table) }

    private companion object {
        const val E_NOINTERFACE = 0x80004002.toInt()
        const val E_POINTER = 0x80004003.toInt()
    }
}
