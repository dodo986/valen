/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.desktop

import androidx.compose.ui.awt.ComposeWindow
import app.valen.core.PlatformDirs
import java.awt.Dimension
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.awt.Insets
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.awt.event.WindowStateListener
import java.beans.PropertyChangeListener
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import javax.swing.SwingUtilities
import javax.swing.Timer
import kotlin.math.max

internal const val XWM_NO_WM = 2
internal const val XWM_OTHER_WM = 3
internal const val XWM_COMPIZ_WM = 12
internal const val XWM_LG3D_WM = 13
internal const val XWM_CWM_WM = 14

private val NON_REPARENTING_ENV_VARS = listOf(
    "NIRI_SOCKET",
    "SWAYSOCK",
    "HYPRLAND_INSTANCE_SIGNATURE",
    "UMBRIEL_SOCKET",
    "BSPWM_SOCKET",
    "AWESOME_SOCKET",
    "RIVER_INIT",
    "QTILE_XEPHYR",
)

private val REPARENTING_WM_NAMES = setOf(
    "xfwm4",
    "openbox",
    "marco",
    "muffin",
    "fluxbox",
    "blackbox",
    "pekwm",
    "jwm",
    "fvwm",
    "windowmaker",
    "wmaker",
    "ctwm",
    "twm",
    "weston",
    "i3",
    "kwin",
    "mutter",
    "gnome",
    "metacity",
    "enlightenment",
    "icewm",
    "sawfish",
)

private val NON_REPARENTING_WM_NAMES = setOf(
    "wlroots",
    "xwayland-satellite",
    "umbriel",
    "niri",
    "sway",
    "hyprland",
    "river",
    "labwc",
    "wayfire",
    "cosmic",
    "dwl",
    "cage",
    "mangowc",
    "miracle",
    "scroll",
    "jay",
    "gamescope",
    "dwm",
    "bspwm",
    "xmonad",
    "awesome",
    "qtile",
    "herbstluftwm",
    "spectrwm",
    "stumpwm",
    "leftwm",
    "ratpoison",
    "exwm",
    "notion",
    "wmii",
    "frankenwm",
    "monsterwm",
)

private val TOKEN_SPLIT = Regex("[\\s()/,;:]+")

internal fun shouldEnableNonReparenting(
    env: Map<String, String>,
    wmid: Int,
    wmName: String?,
): Boolean {
    // Respect explicit user choice.
    if (env.containsKey("_JAVA_AWT_WM_NONREPARENTING")) return false
    // OpenJDK already handles NO_WM/COMPIZ/LG3D/CWM as non-reparenting and all other IDs as known reparenting WMs.
    if (wmid != XWM_OTHER_WM) return false

    val normalized = wmName?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    if (normalized != null) {
        if (matchesKnownWm(normalized, REPARENTING_WM_NAMES)) return false
        if (matchesKnownWm(normalized, NON_REPARENTING_WM_NAMES)) return true
    }

    val onWayland = !env["WAYLAND_DISPLAY"].isNullOrBlank() ||
        env["XDG_SESSION_TYPE"].equals("wayland", ignoreCase = true)
    if (onWayland) return true

    return NON_REPARENTING_ENV_VARS.any { !env[it].isNullOrBlank() }
}

private fun matchesKnownWm(normalizedWmName: String, names: Set<String>): Boolean {
    val tokens = normalizedWmName.split(TOKEN_SPLIT).filter { it.isNotEmpty() }
    return tokens.any { token ->
        names.any { known ->
            token == known ||
                token.startsWith("$known-") ||
                (known == "i3" && token == "i3wm") ||
                (known == "fvwm" && token.startsWith("fvwm")) ||
                (known == "miracle" && token.startsWith("miracle")) ||
                (known == "kwin" && token.startsWith("kwin")) ||
                (known == "mutter" && token.startsWith("mutter")) ||
                (known == "cosmic" && token.startsWith("cosmic"))
        }
    }
}

internal data class WindowSyncSnapshot(
    val shellWidth: Int,
    val shellHeight: Int,
    val peerClientWidth: Int,
    val peerClientHeight: Int,
    val currentInsets: Insets,
    val insetsCorrected: Boolean,
    val contentBounds: Rectangle?,
    val windowWidth: Int,
    val windowHeight: Int,
    val contentPaneWidth: Int,
    val contentPaneHeight: Int,
    val parentIsRoot: Boolean,
    val isReparented: Boolean,
    val isNonReparentingWm: Boolean,
    val wmid: Int,
    val hasExplicitEnvOverride: Boolean,
)

internal data class WindowSyncPlan(
    val flipNonReparenting: Boolean,
    val zeroInsets: Boolean,
    val resyncGeometry: Boolean,
    val forceHandleResize: Boolean,
    val targetInsets: Insets,
)

internal fun planWindowSync(
    snapshot: WindowSyncSnapshot,
    allowLateNonReparentingFlip: Boolean,
): WindowSyncPlan {
    if (snapshot.shellWidth <= 0 || snapshot.shellHeight <= 0) {
        return WindowSyncPlan(
            flipNonReparenting = false,
            zeroInsets = false,
            resyncGeometry = false,
            forceHandleResize = false,
            targetInsets = Insets(
                snapshot.currentInsets.top,
                snapshot.currentInsets.left,
                snapshot.currentInsets.bottom,
                snapshot.currentInsets.right,
            ),
        )
    }

    val sizeDiverged = snapshot.shellWidth != snapshot.peerClientWidth ||
        snapshot.shellHeight != snapshot.peerClientHeight
    val flipNonReparenting = snapshot.parentIsRoot &&
        !snapshot.isReparented &&
        !snapshot.isNonReparentingWm &&
        !snapshot.hasExplicitEnvOverride &&
        snapshot.wmid == XWM_OTHER_WM &&
        (sizeDiverged || allowLateNonReparentingFlip)

    val effectiveNonReparenting = snapshot.isNonReparentingWm || flipNonReparenting
    val zeroInsets = snapshot.parentIsRoot &&
        !snapshot.isReparented &&
        effectiveNonReparenting &&
        (snapshot.currentInsets != Insets(0, 0, 0, 0) || !snapshot.insetsCorrected)

    val targetInsets = if (snapshot.parentIsRoot && !snapshot.isReparented && effectiveNonReparenting) {
        Insets(0, 0, 0, 0)
    } else {
        Insets(
            snapshot.currentInsets.top,
            snapshot.currentInsets.left,
            snapshot.currentInsets.bottom,
            snapshot.currentInsets.right,
        )
    }

    val expectedX = -targetInsets.left
    val expectedY = -targetInsets.top
    val expectedW = snapshot.shellWidth + targetInsets.left + targetInsets.right
    val expectedH = snapshot.shellHeight + targetInsets.top + targetInsets.bottom

    val contentMatches = snapshot.contentBounds != null &&
        snapshot.contentBounds.x == expectedX &&
        snapshot.contentBounds.y == expectedY &&
        snapshot.contentBounds.width == expectedW &&
        snapshot.contentBounds.height == expectedH

    val swingMatches = snapshot.windowWidth == expectedW &&
        snapshot.windowHeight == expectedH &&
        snapshot.contentPaneWidth == snapshot.shellWidth &&
        snapshot.contentPaneHeight == snapshot.shellHeight

    val peerMatches = snapshot.peerClientWidth == snapshot.shellWidth &&
        snapshot.peerClientHeight == snapshot.shellHeight &&
        !zeroInsets

    val resyncGeometry = !peerMatches || !contentMatches || !swingMatches
    val forceHandleResize = resyncGeometry && contentMatches && !swingMatches

    return WindowSyncPlan(
        flipNonReparenting = flipNonReparenting,
        zeroInsets = zeroInsets,
        resyncGeometry = resyncGeometry,
        forceHandleResize = forceHandleResize,
        targetInsets = targetInsets,
    )
}

/**
 * Verified OpenJDK 21 `sun.awt.X11` reflection bindings.
 * All classes live in `sun.awt.X11` (opened via `--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED`).
 */
internal object X11Reflect {
    class Bindings(
        val xwmClass: Class<*>,
        val awtWMNonReparenting: Field,
        val awtAppClassName: Field,
        val getWMID: Method,
        val getWM: Method,
        val isNonReparentingWM: Method,
        val getNETProtocol: Method,
        val storedInsets: Field,
        val getWMName: Method,
        val targetToPeer: Method,
        val getDisplay: Method,
        val awtLock: Method,
        val awtUnlock: Method,
        val isVisible: Method,
        val isMapped: Method,
        val getScreenNumber: Method,
        val getBounds: Method,
        val getScale: Method,
        val isReparented: Method,
        val updateChildrenSizes: Method,
        val xDecoratedPeerClass: Class<*>,
        val getShell: Method,
        val dimensions: Field,
        val currentInsets: Field,
        val insetsCorrected: Field,
        val content: Field,
        val reconfigureContentWindow: Method,
        val contentHandleResize: Method,
        val wdCtor: Constructor<*>,
        val wdGetLocation: Method,
        val wdGetClientSize: Method,
        val getWindowGeometry: Method,
        val getParentWindow: Method,
        val rootWindow: Method,
        val xFramePeerClass: Class<*>,
    )

    @Volatile
    private var cached: Bindings? = null

    fun verifyBindings(): Result<Unit> = runCatching {
        loadBindings()
        Unit
    }

    fun bindings(): Bindings = cached ?: loadBindings().also { cached = it }

    private fun loadBindings(): Bindings {
        val loader = X11Reflect::class.java.classLoader
        fun load(name: String): Class<*> = Class.forName(name, false, loader)
        fun field(cls: Class<*>, name: String): Field =
            cls.getDeclaredField(name).apply { isAccessible = true }
        fun method(cls: Class<*>, name: String, vararg params: Class<*>): Method =
            cls.getDeclaredMethod(name, *params).apply { isAccessible = true }

        val xwmClass = load("sun.awt.X11.XWM")
        val xnetProtocolClass = load("sun.awt.X11.XNETProtocol")
        val xToolkitClass = load("sun.awt.X11.XToolkit")
        val xBaseWindowClass = load("sun.awt.X11.XBaseWindow")
        val xWindowClass = load("sun.awt.X11.XWindow")
        val xWindowPeerClass = load("sun.awt.X11.XWindowPeer")
        val xDecoratedPeerClass = load("sun.awt.X11.XDecoratedPeer")
        val xContentWindowClass = load("sun.awt.X11.XContentWindow")
        val windowDimensionsClass = load("sun.awt.X11.WindowDimensions")
        val xlibUtilClass = load("sun.awt.X11.XlibUtil")
        val xlibWrapperClass = load("sun.awt.X11.XlibWrapper")
        val xFramePeerClass = load("sun.awt.X11.XFramePeer")

        val wdCtor = windowDimensionsClass.getDeclaredConstructor(
            Point::class.java,
            Dimension::class.java,
            Insets::class.java,
            Boolean::class.javaPrimitiveType,
        ).apply { isAccessible = true }

        return Bindings(
            xwmClass = xwmClass,
            awtWMNonReparenting = field(xwmClass, "awtWMNonReparenting"),
            awtAppClassName = field(xToolkitClass, "awtAppClassName"),
            getWMID = method(xwmClass, "getWMID"),
            getWM = method(xwmClass, "getWM"),
            isNonReparentingWM = method(xwmClass, "isNonReparentingWM"),
            getNETProtocol = method(xwmClass, "getNETProtocol"),
            storedInsets = field(xwmClass, "storedInsets"),
            getWMName = method(xnetProtocolClass, "getWMName"),
            targetToPeer = method(xToolkitClass, "targetToPeer", Any::class.java),
            getDisplay = method(xToolkitClass, "getDisplay"),
            awtLock = method(xBaseWindowClass, "awtLock"),
            awtUnlock = method(xBaseWindowClass, "awtUnlock"),
            isVisible = method(xBaseWindowClass, "isVisible"),
            isMapped = method(xBaseWindowClass, "isMapped"),
            getScreenNumber = method(xBaseWindowClass, "getScreenNumber"),
            getBounds = method(xBaseWindowClass, "getBounds"),
            getScale = method(xWindowClass, "getScale"),
            isReparented = method(xWindowClass, "isReparented"),
            updateChildrenSizes = method(xWindowPeerClass, "updateChildrenSizes"),
            xDecoratedPeerClass = xDecoratedPeerClass,
            getShell = method(xDecoratedPeerClass, "getShell"),
            dimensions = field(xDecoratedPeerClass, "dimensions"),
            currentInsets = field(xDecoratedPeerClass, "currentInsets"),
            insetsCorrected = field(xDecoratedPeerClass, "insets_corrected"),
            content = field(xDecoratedPeerClass, "content"),
            reconfigureContentWindow = method(xDecoratedPeerClass, "reconfigureContentWindow", windowDimensionsClass),
            contentHandleResize = method(xContentWindowClass, "handleResize", Rectangle::class.java),
            wdCtor = wdCtor,
            wdGetLocation = method(windowDimensionsClass, "getLocation"),
            wdGetClientSize = method(windowDimensionsClass, "getClientSize"),
            getWindowGeometry = method(
                xlibUtilClass,
                "getWindowGeometry",
                Long::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
            ),
            getParentWindow = method(xlibUtilClass, "getParentWindow", Long::class.javaPrimitiveType!!),
            rootWindow = method(
                xlibWrapperClass,
                "RootWindow",
                Long::class.javaPrimitiveType!!,
                Long::class.javaPrimitiveType!!,
            ),
            xFramePeerClass = xFramePeerClass,
        )
    }
}

/**
 * Ensures AWT's X11 window peer tracks the WM's real shell geometry on non-reparenting compositors
 * (Umbriel, Niri, Hyprland, Sway, River, Labwc, etc.) and recovers from dropped/raced
 * `ConfigureNotify` events on any Linux WM.
 */
object X11WindowSizing {
    private val logEnabled = System.getenv("VALEN_WINDOW_LOG") != null

    private fun log(message: String) {
        if (logEnabled) System.err.println("valen[x11-size]: $message")
    }

    private fun isXToolkitActive(): Boolean {
        if (PlatformDirs.isWindows || GraphicsEnvironment.isHeadless()) return false
        return Toolkit.getDefaultToolkit().javaClass.name == "sun.awt.X11.XToolkit"
    }

    /**
     * AWT names the X11 window class after the main class (`app-valen-desktop-MainKt`), which
     * is what the compositor shows in its overview, groups windows by, and looks the dock icon
     * up with. Name it [LinuxDesktop.APP_ID] before the first window exists so the compositor
     * sees Valen (and its installed desktop entry and icon).
     */
    internal fun nameApplication() {
        if (PlatformDirs.isWindows || GraphicsEnvironment.isHeadless()) return
        runCatching {
            // Constructs XToolkit first, which writes the main-class name we replace.
            if (!isXToolkitActive()) return
            X11Reflect.bindings().awtAppClassName.set(null, LinuxDesktop.APP_ID)
        }.onFailure {
            System.err.println("valen: could not set the X11 window class: ${it.message}")
        }
    }

    /**
     * Layer 1: detects non-reparenting compositors/WMs before the first window is created, sets
     * `XWM.awtWMNonReparenting = 1`, and seeds zero insets for `XFramePeer` so `XContentWindow`
     * starts at full size instead of `width-10 × height-30`.
     */
    fun prepareBeforeWindow() {
        nameApplication()
        if (System.getenv("_JAVA_AWT_WM_NONREPARENTING") != null) return
        runCatching {
            if (!isXToolkitActive()) return
            val b = X11Reflect.bindings()
            val wmid = b.getWMID.invoke(null) as Int
            val wm = b.getWM.invoke(null)
            val netProtocol = b.getNETProtocol.invoke(wm)
            val wmName = netProtocol?.let { b.getWMName.invoke(it) as? String }
            val enable = shouldEnableNonReparenting(System.getenv(), wmid, wmName)
            log("prepareBeforeWindow wmid=$wmid wmName=$wmName enableNonReparenting=$enable")
            if (enable) {
                b.awtWMNonReparenting.setInt(null, 1)
                seedZeroStoredInsets(b, wm)
            }
        }.onFailure {
            System.err.println("valen: could not configure X11 non-reparenting mode: ${it.message}")
        }
    }

    /**
     * Layer 2: attaches event-driven geometry synchronization to [window] (startup one-shot checks
     * plus a coalesced 80ms EDT sync on resize/state/focus/display changes, with zero idle polling).
     */
    fun attachSyncWatcher(window: ComposeWindow): () -> Unit {
        if (!isXToolkitActive()) return {}
        val b = runCatching { X11Reflect.bindings() }.getOrElse {
            log("bindings unavailable: ${it.message}")
            return {}
        }

        val state = WatcherState(window, b)
        val install = {
            if (!state.detached) state.attach()
        }
        if (SwingUtilities.isEventDispatchThread()) {
            install()
        } else {
            SwingUtilities.invokeLater(install)
        }
        return {
            if (SwingUtilities.isEventDispatchThread()) {
                state.detach()
            } else {
                SwingUtilities.invokeLater { state.detach() }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedZeroStoredInsets(b: X11Reflect.Bindings, wmInstance: Any? = null) {
        val wm = wmInstance ?: b.getWM.invoke(null) ?: return
        val map = b.storedInsets.get(wm) as? MutableMap<Class<*>, Insets> ?: return
        synchronized(map) {
            map[b.xFramePeerClass] = Insets(0, 0, 0, 0)
        }
    }

    private class WatcherState(
        private val window: ComposeWindow,
        private val b: X11Reflect.Bindings,
    ) {
        var detached = false
        private var startupScheduled = false
        private var firstShownAtMs = if (window.isShowing) System.currentTimeMillis() else 0L
        private val timers = mutableListOf<Timer>()

        private val coalescedTimer = Timer(80) {
            if (detached) return@Timer
            noteShownIfNeeded()
            val allowLateFlip = firstShownAtMs > 0L && (System.currentTimeMillis() - firstShownAtMs) >= 300L
            syncOnce(allowLateFlip)
        }.apply { isRepeats = false }

        private val windowListener = object : WindowAdapter() {
            override fun windowOpened(e: WindowEvent) {
                noteShownIfNeeded()
                scheduleStartupTimers()
                coalescedTimer.restart()
            }

            override fun windowActivated(e: WindowEvent) {
                coalescedTimer.restart()
            }

            override fun windowDeiconified(e: WindowEvent) {
                coalescedTimer.restart()
            }
        }

        private val windowStateListener = WindowStateListener {
            coalescedTimer.restart()
        }

        private val componentListener = object : ComponentAdapter() {
            override fun componentResized(e: ComponentEvent) {
                coalescedTimer.restart()
            }

            override fun componentShown(e: ComponentEvent) {
                noteShownIfNeeded()
                scheduleStartupTimers()
                coalescedTimer.restart()
            }

            override fun componentMoved(e: ComponentEvent) {
                coalescedTimer.restart()
            }
        }

        private val propertyListener = PropertyChangeListener {
            coalescedTimer.restart()
        }

        fun attach() {
            timers.add(coalescedTimer)
            window.addWindowListener(windowListener)
            window.addWindowStateListener(windowStateListener)
            window.addComponentListener(componentListener)
            window.addPropertyChangeListener("graphicsConfiguration", propertyListener)
            if (window.isShowing) {
                noteShownIfNeeded()
                scheduleStartupTimers()
            }
        }

        fun detach() {
            if (detached) return
            detached = true
            timers.forEach { it.stop() }
            timers.clear()
            window.removeWindowListener(windowListener)
            window.removeWindowStateListener(windowStateListener)
            window.removeComponentListener(componentListener)
            window.removePropertyChangeListener("graphicsConfiguration", propertyListener)
        }

        private fun noteShownIfNeeded() {
            if (firstShownAtMs == 0L && window.isShowing) {
                firstShownAtMs = System.currentTimeMillis()
            }
        }

        private fun scheduleStartupTimers() {
            if (startupScheduled || detached) return
            startupScheduled = true
            val checks = listOf(60 to false, 180 to false, 400 to true, 1000 to true)
            for ((delayMs, allowLateFlip) in checks) {
                val t = Timer(delayMs) {
                    if (!detached) syncOnce(allowLateFlip)
                }.apply { isRepeats = false }
                timers.add(t)
                t.start()
            }
        }

        private fun syncOnce(allowLateNonReparentingFlip: Boolean) {
            if (detached || !window.isDisplayable || !window.isShowing) return
            if ((window.extendedState and Frame.ICONIFIED) != 0) return

            val peer = runCatching { b.targetToPeer.invoke(null, window) }.getOrNull() ?: return
            if (!b.xDecoratedPeerClass.isInstance(peer)) return

            var needsUiRefresh = false
            runCatching {
                b.awtLock.invoke(peer)
                try {
                    val peerVisible = b.isVisible.invoke(peer) as Boolean
                    val peerMapped = b.isMapped.invoke(peer) as Boolean
                    if (!peerVisible || !peerMapped) return@runCatching

                    val shell = b.getShell.invoke(peer) as Long
                    if (shell == 0L) return@runCatching

                    val scale = max(1, b.getScale.invoke(peer) as Int)
                    val shellRect = b.getWindowGeometry.invoke(null, shell, scale) as? Rectangle ?: return@runCatching
                    if (shellRect.width <= 0 || shellRect.height <= 0) return@runCatching

                    val parent = b.getParentWindow.invoke(null, shell) as Long
                    val display = b.getDisplay.invoke(null) as Long
                    val screen = b.getScreenNumber.invoke(peer) as Long
                    val root = b.rootWindow.invoke(null, display, screen) as Long
                    val parentIsRoot = parent != 0L && parent == root

                    val dims = b.dimensions.get(peer) ?: return@runCatching
                    val peerClientSize = b.wdGetClientSize.invoke(dims) as Dimension
                    val currentInsets = (b.currentInsets.get(peer) as? Insets) ?: Insets(0, 0, 0, 0)
                    val insetsCorrected = b.insetsCorrected.getBoolean(peer)
                    val content = b.content.get(peer)
                    val contentBounds = content?.let { b.getBounds.invoke(it) as? Rectangle }
                    val isReparented = b.isReparented.invoke(peer) as Boolean
                    val isNonReparenting = b.isNonReparentingWM.invoke(null) as Boolean
                    val wmid = b.getWMID.invoke(null) as Int
                    val contentPane = window.contentPane

                    val snapshot = WindowSyncSnapshot(
                        shellWidth = shellRect.width,
                        shellHeight = shellRect.height,
                        peerClientWidth = peerClientSize.width,
                        peerClientHeight = peerClientSize.height,
                        currentInsets = currentInsets,
                        insetsCorrected = insetsCorrected,
                        contentBounds = contentBounds,
                        windowWidth = window.width,
                        windowHeight = window.height,
                        contentPaneWidth = contentPane?.width ?: 0,
                        contentPaneHeight = contentPane?.height ?: 0,
                        parentIsRoot = parentIsRoot,
                        isReparented = isReparented,
                        isNonReparentingWm = isNonReparenting,
                        wmid = wmid,
                        hasExplicitEnvOverride = System.getenv("_JAVA_AWT_WM_NONREPARENTING") != null,
                    )

                    val plan = planWindowSync(snapshot, allowLateNonReparentingFlip)
                    if (!plan.flipNonReparenting && !plan.zeroInsets && !plan.resyncGeometry) {
                        return@runCatching
                    }

                    log(
                        "sync shell=${shellRect.width}x${shellRect.height} peer=${peerClientSize.width}x${peerClientSize.height} " +
                            "win=${window.width}x${window.height} pane=${contentPane?.width}x${contentPane?.height} " +
                            "parentIsRoot=$parentIsRoot reparented=$isReparented nonRep=$isNonReparenting " +
                            "plan=$plan",
                    )

                    if (plan.flipNonReparenting) {
                        b.awtWMNonReparenting.setInt(null, 1)
                        seedZeroStoredInsets(b)
                    }
                    if (plan.zeroInsets) {
                        b.currentInsets.set(peer, Insets(0, 0, 0, 0))
                        b.insetsCorrected.setBoolean(peer, true)
                    }
                    if (plan.resyncGeometry) {
                        val loc = b.wdGetLocation.invoke(dims) as Point
                        val copiedInsets = Insets(
                            plan.targetInsets.top,
                            plan.targetInsets.left,
                            plan.targetInsets.bottom,
                            plan.targetInsets.right,
                        )
                        val newDims = b.wdCtor.newInstance(
                            Point(loc),
                            Dimension(shellRect.width, shellRect.height),
                            copiedInsets,
                            true,
                        )
                        b.dimensions.set(peer, newDims)
                        b.reconfigureContentWindow.invoke(peer, newDims)
                        if (plan.forceHandleResize && content != null) {
                            val expectedContentRect = Rectangle(
                                -copiedInsets.left,
                                -copiedInsets.top,
                                shellRect.width + copiedInsets.left + copiedInsets.right,
                                shellRect.height + copiedInsets.top + copiedInsets.bottom,
                            )
                            b.contentHandleResize.invoke(content, expectedContentRect)
                        }
                        b.updateChildrenSizes.invoke(peer)
                    }
                    needsUiRefresh = plan.resyncGeometry || plan.zeroInsets
                } finally {
                    b.awtUnlock.invoke(peer)
                }
            }.onFailure {
                log("syncOnce failed: ${it.message}")
            }

            if (needsUiRefresh) {
                SwingUtilities.invokeLater {
                    if (!detached && window.isDisplayable) {
                        window.validate()
                        window.repaint()
                    }
                }
            }
        }
    }
}
