/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.desktop

import com.sun.jna.CallbackReference
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.StdCallLibrary.StdCallCallback
import com.sun.jna.win32.W32APIOptions
import java.awt.Frame
import java.awt.Rectangle
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import java.util.concurrent.ConcurrentHashMap
import javax.swing.SwingUtilities

/**
 * Valen's window on Windows without Windows' title bar: the page reaches the top edge, and the app
 * draws its own three buttons there.
 *
 * The window keeps the frame Windows gave it, so everything a person expects of one stays Windows'
 * own: the shadow and round corners, resizing from every edge, dragging to a side, Win + arrows,
 * the snap layouts over the maximise button, the menu on a right click. Only two answers change:
 * how much of the window is the page (`WM_NCCALCSIZE`: all of the top) and what a point on it is
 * (`WM_NCHITTEST`: the strip is a title bar to drag by, and each button is that button).
 *
 * An undecorated AWT window would have been less code and lost all of that.
 *
 * Because Windows takes the drawn buttons for its own, their mouse never reaches the page: this
 * class follows it and tells the page which one is hovered or held ([Listener]). Every message
 * arrives on AWT's toolkit thread, so nothing here waits for another thread.
 *
 * Any failure leaves the ordinary title bar in place, dark. `VALEN_NATIVE_FRAME=1` asks for it.
 */
class WindowsFrame private constructor(
    private val window: Frame,
    private val api: User32,
    private val listener: Listener,
) : AutoCloseable {

    enum class Button { Minimize, Maximize, Close }

    /** Called on AWT's event thread. */
    interface Listener {
        /** The page is under the title bar's place (true), or Windows' own bar is back. */
        fun onAttached(attached: Boolean)
        fun onPointer(hovered: Button?, held: Button?)
    }

    /** The strip's height and the buttons' places, in the window's own pixels from its top left. */
    @Volatile var strip: Int = 0
    private val buttons = ConcurrentHashMap<Button, Rectangle>()

    fun place(button: Button, bounds: Rectangle) {
        buttons[button] = bounds
    }

    @Volatile private var hwnd: Pointer? = null
    private var hovered: Button? = null
    private var held: Button? = null
    private var tracking = false
    private var sizeKind = -1

    /** Every window taken over, with the procedure to hand its messages on to. */
    private val originals = ConcurrentHashMap<Long, Pointer>()

    // Held for as long as Windows may call them: a collected callback is a crash.
    private val frameProc = Proc { h, message, w, l -> frameMessage(h, message, w, l) }
    private val childProc = Proc { h, message, w, l -> childMessage(h, message, w, l) }

    private val displayable = HierarchyListener { event ->
        if (event.changeFlags and HierarchyEvent.DISPLAYABILITY_CHANGED.toLong() != 0L && window.isDisplayable) take()
    }

    private fun start() {
        window.addHierarchyListener(displayable)
        if (window.isDisplayable) take()
    }

    /** Takes the window over as soon as it exists, which is before it is first shown. */
    private fun take() {
        val handle = runCatching { Native.getWindowPointer(window) }.getOrNull() ?: return
        if (originals.containsKey(Pointer.nativeValue(handle))) return
        val taken = runCatching {
            // Asked once out here: a Windows without these calls fails now, not inside a message.
            frameHeight(handle)
            hwnd = handle
            subclass(handle, frameProc)
            takeChildren(handle)
            reframe(handle)
        }.onFailure {
            letGo()
            System.err.println("valen: the window keeps Windows' title bar: ${it.message}")
        }.isSuccess
        SwingUtilities.invokeLater { listener.onAttached(taken) }
    }

    private fun subclass(handle: Pointer, proc: Proc) {
        val key = Pointer.nativeValue(handle)
        if (originals.containsKey(key)) return
        // Known before the switch: the first message can arrive on the toolkit thread at once.
        val before = api.GetWindowLongPtrW(handle, GWLP_WNDPROC) ?: error("no window procedure")
        originals[key] = before
        if (api.SetWindowLongPtrW(handle, GWLP_WNDPROC, CallbackReference.getFunctionPointer(proc)) == null) {
            originals.remove(key)
            error("SetWindowLongPtr was refused")
        }
    }

    /**
     * Compose draws in a window of its own inside this one, so Windows asks that one first what is
     * under the pointer; it has to pass the question on.
     */
    private fun takeChildren(parent: Pointer) {
        var child = api.GetWindow(parent, GW_CHILD)
        while (child != null) {
            subclass(child, childProc)
            takeChildren(child)
            child = api.GetWindow(child, GW_HWNDNEXT)
        }
    }

    /** Has Windows ask again how the window is divided. */
    private fun reframe(handle: Pointer) {
        api.SetWindowPos(handle, null, 0, 0, 0, 0, SWP_REFRAME)
    }

    private fun pass(h: Pointer, message: Int, w: Long, l: Long): Long {
        val original = originals[Pointer.nativeValue(h)] ?: return api.DefWindowProcW(h, message, w, l)
        return api.CallWindowProcW(original, h, message, w, l)
    }

    private fun frameMessage(h: Pointer, message: Int, w: Long, l: Long): Long {
        when (message) {
            WM_NCCALCSIZE -> {
                // The first rectangle is the whole window on the way in, the page on the way out.
                val rect = Pointer(l)
                val top = rect.getInt(RECT_TOP)
                val answer = pass(h, message, w, l)
                val zoomed = api.IsZoomed(h)
                // A maximised window hangs over its screen by the width of its frame.
                rect.setInt(RECT_TOP, if (zoomed) top + frameHeight(h) else top)
                // Covering the screen exactly, it would also keep a hidden taskbar from coming back.
                if (zoomed && taskbarHides()) rect.setInt(RECT_BOTTOM, rect.getInt(RECT_BOTTOM) - 1)
                return answer
            }
            WM_NCHITTEST -> {
                val own = pass(h, message, w, l)
                return if (own == HTCLIENT.toLong()) hitAt(h, l).toLong() else own
            }
            WM_NCMOUSEMOVE -> {
                val button = buttonOf(w.toInt())
                if (button != null) track(h)
                point(button, held.takeIf { it == button })
                if (button != null) return 0
            }
            WM_NCMOUSELEAVE -> {
                tracking = false
                point(null, null)
            }
            WM_NCLBUTTONDOWN, WM_NCLBUTTONDBLCLK -> buttonOf(w.toInt())?.let {
                point(it, it)
                // Handled here: the default would draw a button of its own, from Windows 95.
                return 0
            }
            WM_NCLBUTTONUP -> buttonOf(w.toInt())?.let {
                val pressed = held == it
                point(it, null)
                if (pressed) press(it)
                return 0
            }
            // The default takes the mouse until it is let go, and the release then never comes here.
            WM_NCRBUTTONDOWN -> if (w.toInt() == HTCAPTION || buttonOf(w.toInt()) != null) return 0
            WM_NCRBUTTONUP -> if (w.toInt() == HTCAPTION) {
                menu(h, l)
                return 0
            }
            WM_SIZE -> {
                val answer = pass(h, message, w, l)
                takeChildren(h)
                // AWT measures its insets from the division before this one, so a change between
                // normal and maximised is divided once more for it to see.
                if (w.toInt() != sizeKind) {
                    sizeKind = w.toInt()
                    if (sizeKind != SIZE_MINIMIZED) api.PostMessageW(h, WM_REFRAME, 0, 0)
                }
                return answer
            }
            WM_SHOWWINDOW -> takeChildren(h)
            WM_REFRAME -> {
                reframe(h)
                SwingUtilities.invokeLater {
                    window.invalidate()
                    window.validate()
                }
                return 0
            }
            WM_NCDESTROY -> return released(h, message, w, l).also {
                hwnd = null
                sizeKind = -1
            }
        }
        return pass(h, message, w, l)
    }

    private fun childMessage(h: Pointer, message: Int, w: Long, l: Long): Long {
        when (message) {
            WM_NCHITTEST -> {
                val frame = hwnd
                if (frame != null) {
                    if (hitAt(frame, l) != HTCLIENT) return HTTRANSPARENT.toLong()
                    // Back on the page: a button pressed and slid off is let go, whatever else is
                    // told of it (`WM_NCMOUSELEAVE` is not, while the mouse is held).
                    point(null, null)
                }
            }
            WM_NCDESTROY -> return released(h, message, w, l)
        }
        return pass(h, message, w, l)
    }

    private fun released(h: Pointer, message: Int, w: Long, l: Long): Long {
        val original = originals.remove(Pointer.nativeValue(h)) ?: return api.DefWindowProcW(h, message, w, l)
        api.SetWindowLongPtrW(h, GWLP_WNDPROC, original)
        return api.CallWindowProcW(original, h, message, w, l)
    }

    /** What the screen point packed in [lParam] is on the window [h]. */
    private fun hitAt(h: Pointer, lParam: Long): Int {
        val point = Memory(8)
        // Two signed 16-bit numbers: a screen left of or above the first one is negative.
        point.setInt(0, lParam.toShort().toInt())
        point.setInt(4, (lParam shr 16).toShort().toInt())
        api.ScreenToClient(h, point)
        return hit(
            x = point.getInt(0),
            y = point.getInt(4),
            strip = strip,
            edge = if (api.IsZoomed(h)) 0 else frameHeight(h),
            buttons = buttons,
        )
    }

    private fun track(h: Pointer) {
        if (tracking) return
        // TRACKMOUSEEVENT: size, flags, window, hover time.
        val ask = Memory(24)
        ask.clear()
        ask.setInt(0, 24)
        ask.setInt(4, TME_LEAVE or TME_NONCLIENT)
        ask.setPointer(8, h)
        tracking = api.TrackMouseEvent(ask)
    }

    private fun point(over: Button?, down: Button?) {
        if (over == hovered && down == held) return
        hovered = over
        held = down
        SwingUtilities.invokeLater { listener.onPointer(over, down) }
    }

    /** Does what [button] does, the way Windows' own would: asked of the window, not done to it. */
    fun press(button: Button) {
        val h = hwnd ?: return
        val command = when (button) {
            Button.Minimize -> SC_MINIMIZE
            Button.Maximize -> if (api.IsZoomed(h)) SC_RESTORE else SC_MAXIMIZE
            Button.Close -> SC_CLOSE
        }
        api.PostMessageW(h, WM_SYSCOMMAND, command, 0)
    }

    /** The window's own menu at the screen point packed in [lParam], saying what can be done now. */
    private fun menu(h: Pointer, lParam: Long) {
        val menu = api.GetSystemMenu(h, false) ?: return
        val zoomed = api.IsZoomed(h)
        fun allow(command: Long, can: Boolean) {
            api.EnableMenuItem(menu, command.toInt(), if (can) MF_ENABLED else MF_GRAYED)
        }
        allow(SC_RESTORE, zoomed)
        allow(SC_MOVE, !zoomed)
        allow(SC_SIZE, !zoomed)
        allow(SC_MINIMIZE, true)
        allow(SC_MAXIMIZE, !zoomed)
        api.SetMenuDefaultItem(menu, SC_CLOSE.toInt(), 0)
        val x = lParam.toShort().toInt()
        val y = (lParam shr 16).toShort().toInt()
        val chosen = api.TrackPopupMenu(menu, TPM_RETURNCMD or TPM_RIGHTBUTTON, x, y, 0, h, null)
        if (chosen != 0) api.PostMessageW(h, WM_SYSCOMMAND, chosen.toLong(), lParam)
    }

    private fun frameHeight(h: Pointer): Int {
        val dpi = api.GetDpiForWindow(h)
        return api.GetSystemMetricsForDpi(SM_CYSIZEFRAME, dpi) + api.GetSystemMetricsForDpi(SM_CXPADDEDBORDER, dpi)
    }

    private fun taskbarHides(): Boolean = runCatching {
        // APPBARDATA is 48 bytes on 64-bit Windows; only its size is read for this question.
        val data = Memory(48)
        data.clear()
        data.setInt(0, 48)
        shell?.SHAppBarMessage(ABM_GETSTATE, data)?.and(ABS_AUTOHIDE) != 0L
    }.getOrDefault(false)

    override fun close() {
        window.removeHierarchyListener(displayable)
        letGo()
    }

    private fun letGo() {
        for ((key, original) in originals.entries.toList()) {
            runCatching { api.SetWindowLongPtrW(Pointer(key), GWLP_WNDPROC, original) }
            originals.remove(key)
        }
        hwnd?.let { runCatching { reframe(it) } }
        hwnd = null
    }

    private fun interface Proc : StdCallCallback {
        fun callback(hwnd: Pointer, message: Int, wParam: Long, lParam: Long): Long
    }

    @Suppress("FunctionName")
    private interface User32 : StdCallLibrary {
        fun GetWindowLongPtrW(hwnd: Pointer, index: Int): Pointer?
        fun SetWindowLongPtrW(hwnd: Pointer, index: Int, value: Pointer): Pointer?
        fun CallWindowProcW(previous: Pointer, hwnd: Pointer, message: Int, wParam: Long, lParam: Long): Long
        fun DefWindowProcW(hwnd: Pointer, message: Int, wParam: Long, lParam: Long): Long
        fun SetWindowPos(hwnd: Pointer, after: Pointer?, x: Int, y: Int, width: Int, height: Int, flags: Int): Boolean
        fun PostMessageW(hwnd: Pointer, message: Int, wParam: Long, lParam: Long): Boolean
        fun GetSystemMenu(hwnd: Pointer, reset: Boolean): Pointer?
        fun EnableMenuItem(menu: Pointer, item: Int, flags: Int): Int
        fun SetMenuDefaultItem(menu: Pointer, item: Int, byPosition: Int): Boolean
        fun TrackPopupMenu(menu: Pointer, flags: Int, x: Int, y: Int, reserved: Int, hwnd: Pointer, rect: Pointer?): Int
        fun GetWindow(hwnd: Pointer, relation: Int): Pointer?
        fun ScreenToClient(hwnd: Pointer, point: Pointer): Boolean
        fun IsZoomed(hwnd: Pointer): Boolean
        fun TrackMouseEvent(ask: Pointer): Boolean
        fun GetDpiForWindow(hwnd: Pointer): Int
        fun GetSystemMetricsForDpi(index: Int, dpi: Int): Int
    }

    @Suppress("FunctionName")
    private interface Shell32 : StdCallLibrary {
        fun SHAppBarMessage(message: Int, data: Pointer): Long
    }

    @Suppress("FunctionName")
    private interface DwmApi : StdCallLibrary {
        fun DwmSetWindowAttribute(hwnd: Pointer, attribute: Int, value: Pointer, size: Int): Int
    }

    companion object {
        /** Takes [window]'s title bar away, or answers null where it stays (not Windows, or asked to). */
        fun attach(window: Frame, strip: Int, listener: Listener): WindowsFrame? {
            if (!Windows.isWindows || window.isUndecorated) return null
            darken(window)
            if (System.getenv("VALEN_NATIVE_FRAME") == "1") return null
            return runCatching {
                val api = Native.load("user32", User32::class.java, W32APIOptions.DEFAULT_OPTIONS)
                WindowsFrame(window, api, listener).also {
                    it.strip = strip
                    it.start()
                }
            }.onFailure {
                System.err.println("valen: the window keeps Windows' title bar: ${it.message}")
            }.getOrNull()
        }

        private val shell: Shell32? by lazy {
            runCatching { Native.load("shell32", Shell32::class.java) }.getOrNull()
        }

        /**
         * Windows' own dark frame, for the edge line and the window's menu, and for the title bar
         * wherever it stays. Windows 10 before 2004 does not know the attribute and ignores it.
         */
        private fun darken(window: Frame) {
            fun now() {
                runCatching {
                    val dwm = Native.load("dwmapi", DwmApi::class.java)
                    val on = Memory(4).apply { setInt(0, 1) }
                    dwm.DwmSetWindowAttribute(Native.getWindowPointer(window), DWMWA_USE_IMMERSIVE_DARK_MODE, on, 4)
                }
            }
            if (window.isDisplayable) return now()
            window.addHierarchyListener(object : HierarchyListener {
                override fun hierarchyChanged(event: HierarchyEvent) {
                    if (!window.isDisplayable) return
                    window.removeHierarchyListener(this)
                    now()
                }
            })
        }

        /**
         * What a point of the page is to Windows: a button first (into the very corner, as Windows'
         * own are), then the edge the window is resized by, then the strip it is dragged by.
         */
        internal fun hit(x: Int, y: Int, strip: Int, edge: Int, buttons: Map<Button, Rectangle>): Int {
            for ((button, bounds) in buttons) if (bounds.contains(x, y)) return codeOf(button)
            return when {
                y < 0 || y >= maxOf(strip, edge) -> HTCLIENT
                y < edge -> HTTOP
                else -> HTCAPTION
            }
        }

        private fun codeOf(button: Button): Int = when (button) {
            Button.Minimize -> HTMINBUTTON
            Button.Maximize -> HTMAXBUTTON
            Button.Close -> HTCLOSE
        }

        private fun buttonOf(code: Int): Button? = Button.entries.firstOrNull { codeOf(it) == code }

        internal const val HTTRANSPARENT = -1
        internal const val HTCLIENT = 1
        internal const val HTCAPTION = 2
        internal const val HTMINBUTTON = 8
        internal const val HTMAXBUTTON = 9
        internal const val HTTOP = 12
        internal const val HTCLOSE = 20

        private const val GWLP_WNDPROC = -4
        private const val GW_HWNDNEXT = 2
        private const val GW_CHILD = 5
        private const val RECT_TOP = 4L
        private const val RECT_BOTTOM = 12L

        private const val WM_SIZE = 0x0005
        private const val WM_SHOWWINDOW = 0x0018
        private const val WM_NCDESTROY = 0x0082
        private const val WM_NCCALCSIZE = 0x0083
        private const val WM_NCHITTEST = 0x0084
        private const val WM_NCMOUSEMOVE = 0x00A0
        private const val WM_NCLBUTTONDOWN = 0x00A1
        private const val WM_NCLBUTTONUP = 0x00A2
        private const val WM_NCLBUTTONDBLCLK = 0x00A3
        private const val WM_NCRBUTTONDOWN = 0x00A4
        private const val WM_NCRBUTTONUP = 0x00A5
        private const val WM_SYSCOMMAND = 0x0112
        private const val WM_NCMOUSELEAVE = 0x02A2

        /** Valen's own (`WM_APP` and up belong to the program; AWT's start lower and stay low). */
        private const val WM_REFRAME = 0x8000 + 0x3A7

        private const val SIZE_MINIMIZED = 1
        private const val SC_SIZE = 0xF000L
        private const val SC_MOVE = 0xF010L
        private const val SC_MINIMIZE = 0xF020L
        private const val SC_MAXIMIZE = 0xF030L
        private const val SC_CLOSE = 0xF060L
        private const val SC_RESTORE = 0xF120L
        private const val MF_ENABLED = 0x0
        private const val MF_GRAYED = 0x1
        private const val TPM_RIGHTBUTTON = 0x0002
        private const val TPM_RETURNCMD = 0x0100

        /** No move, no resize, no reorder, no activation: only a new division of the frame. */
        private const val SWP_REFRAME = 0x0001 or 0x0002 or 0x0004 or 0x0010 or 0x0020

        private const val SM_CYSIZEFRAME = 33
        private const val SM_CXPADDEDBORDER = 92
        private const val TME_LEAVE = 0x02
        private const val TME_NONCLIENT = 0x10
        private const val ABM_GETSTATE = 4
        private const val ABS_AUTOHIDE = 1L
        private const val DWMWA_USE_IMMERSIVE_DARK_MODE = 20
    }
}
