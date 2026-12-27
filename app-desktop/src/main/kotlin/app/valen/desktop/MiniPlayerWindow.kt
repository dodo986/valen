/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingWindow
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowDecoration
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import app.valen.core.PipConfig
import app.valen.core.PipProtocol
import app.valen.core.PipSizePreset
import app.valen.core.PipState
import app.valen.core.PipStyle
import app.valen.core.PlatformDirs
import app.valen.ui.components.PipMiniPlayerContent
import kotlinx.coroutines.flow.StateFlow
import java.awt.Cursor
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Rectangle
import java.io.File
import javax.swing.SwingUtilities
import kotlin.math.roundToInt

internal object MiniPlayerGeometry {
    const val DEFAULT_WIDTH = 340
    const val DEFAULT_HEIGHT = 380
    const val MIN_WIDTH = 220
    const val MIN_HEIGHT = 104
    const val MAX_WIDTH = 640
    const val MAX_HEIGHT = 640
    const val SCREEN_MARGIN = 24
    const val EDGE_HIT_PX = 8
    const val CORNER_HIT_PX = 14
    private const val MIN_VISIBLE_PX = 64

    enum class ResizeEdge {
        NONE, N, S, E, W, NE, NW, SE, SW
    }

    fun hitTestResizeEdge(x: Int, y: Int, width: Int, height: Int): ResizeEdge {
        if (width <= 0 || height <= 0) return ResizeEdge.NONE
        val left = x < EDGE_HIT_PX
        val right = x >= width - EDGE_HIT_PX
        val top = y < EDGE_HIT_PX
        val bottom = y >= height - EDGE_HIT_PX

        val nearLeft = x < CORNER_HIT_PX
        val nearRight = x >= width - CORNER_HIT_PX
        val nearTop = y < CORNER_HIT_PX
        val nearBottom = y >= height - CORNER_HIT_PX

        return when {
            (top && nearLeft) || (left && nearTop) -> ResizeEdge.NW
            (top && nearRight) || (right && nearTop) -> ResizeEdge.NE
            (bottom && nearLeft) || (left && nearBottom) -> ResizeEdge.SW
            (bottom && nearRight) || (right && nearBottom) -> ResizeEdge.SE
            top -> ResizeEdge.N
            bottom -> ResizeEdge.S
            left -> ResizeEdge.W
            right -> ResizeEdge.E
            else -> ResizeEdge.NONE
        }
    }

    fun cursorForEdge(edge: ResizeEdge): Cursor = when (edge) {
        ResizeEdge.N -> Cursor.getPredefinedCursor(Cursor.N_RESIZE_CURSOR)
        ResizeEdge.S -> Cursor.getPredefinedCursor(Cursor.S_RESIZE_CURSOR)
        ResizeEdge.E -> Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR)
        ResizeEdge.W -> Cursor.getPredefinedCursor(Cursor.W_RESIZE_CURSOR)
        ResizeEdge.NE -> Cursor.getPredefinedCursor(Cursor.NE_RESIZE_CURSOR)
        ResizeEdge.NW -> Cursor.getPredefinedCursor(Cursor.NW_RESIZE_CURSOR)
        ResizeEdge.SE -> Cursor.getPredefinedCursor(Cursor.SE_RESIZE_CURSOR)
        ResizeEdge.SW -> Cursor.getPredefinedCursor(Cursor.SW_RESIZE_CURSOR)
        ResizeEdge.NONE -> Cursor.getDefaultCursor()
    }

    fun computeResizedBounds(start: Rectangle, edge: ResizeEdge, dx: Int, dy: Int): Rectangle {
        var x = start.x
        var y = start.y
        var w = start.width
        var h = start.height

        when (edge) {
            ResizeEdge.E, ResizeEdge.NE, ResizeEdge.SE -> {
                w = (start.width + dx).coerceIn(MIN_WIDTH, MAX_WIDTH)
            }
            ResizeEdge.W, ResizeEdge.NW, ResizeEdge.SW -> {
                w = (start.width - dx).coerceIn(MIN_WIDTH, MAX_WIDTH)
                x = start.x + (start.width - w)
            }
            else -> Unit
        }
        when (edge) {
            ResizeEdge.S, ResizeEdge.SE, ResizeEdge.SW -> {
                h = (start.height + dy).coerceIn(MIN_HEIGHT, MAX_HEIGHT)
            }
            ResizeEdge.N, ResizeEdge.NE, ResizeEdge.NW -> {
                h = (start.height - dy).coerceIn(MIN_HEIGHT, MAX_HEIGHT)
                y = start.y + (start.height - h)
            }
            else -> Unit
        }
        return Rectangle(x, y, w, h)
    }

    fun defaultBounds(usableScreen: Rectangle): Rectangle {
        val w = DEFAULT_WIDTH.coerceAtMost(usableScreen.width.coerceAtLeast(MIN_WIDTH))
        val h = DEFAULT_HEIGHT.coerceAtMost(usableScreen.height.coerceAtLeast(MIN_HEIGHT))
        val x = usableScreen.x + (usableScreen.width - w - SCREEN_MARGIN).coerceAtLeast(0)
        val y = usableScreen.y + (usableScreen.height - h - SCREEN_MARGIN).coerceAtLeast(0)
        return Rectangle(x, y, w, h)
    }

    fun clampToScreens(bounds: Rectangle, screens: List<Rectangle>): Rectangle {
        val w = bounds.width.coerceIn(MIN_WIDTH, MAX_WIDTH)
        val h = bounds.height.coerceIn(MIN_HEIGHT, MAX_HEIGHT)
        val clampedSize = Rectangle(bounds.x, bounds.y, w, h)
        if (screens.isEmpty()) return clampedSize

        val visibleEnough = screens.any { screen ->
            val inter = screen.intersection(clampedSize)
            !inter.isEmpty && inter.width >= MIN_VISIBLE_PX && inter.height >= MIN_VISIBLE_PX
        }
        if (visibleEnough) return clampedSize

        val target = screens.first()
        val x = clampedSize.x.coerceIn(target.x, (target.x + target.width - w).coerceAtLeast(target.x))
        val y = clampedSize.y.coerceIn(target.y, (target.y + target.height - h).coerceAtLeast(target.y))
        return Rectangle(x, y, w, h)
    }

    fun currentScreens(): List<Rectangle> = runCatching {
        val ge = GraphicsEnvironment.getLocalGraphicsEnvironment()
        val devices = ge.screenDevices
        if (devices.isNotEmpty()) {
            devices.map { it.defaultConfiguration.bounds }
        } else {
            listOf(ge.maximumWindowBounds)
        }
    }.getOrDefault(emptyList())

    fun primaryUsableBounds(): Rectangle = runCatching {
        GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
    }.getOrDefault(Rectangle(0, 0, 1280, 720))

    fun loadBounds(file: File): Rectangle? {
        if (!file.exists()) return null
        return runCatching {
            val text = file.readText()
            // Legacy files written before utility-window first-launch sizing lack `"boundsVersion":2`.
            if (!Regex(""""boundsVersion"\s*:\s*2""").containsMatchIn(text)) return null
            fun num(key: String): Int? =
                Regex(""""$key"\s*:\s*(-?\d+(?:\.\d+)?)""").find(text)?.groupValues?.getOrNull(1)?.toFloatOrNull()?.roundToInt()
            val w = num("width")?.coerceAtLeast(MIN_WIDTH) ?: return null
            val h = num("height")?.coerceAtLeast(MIN_HEIGHT) ?: return null
            val x = num("x") ?: return null
            val y = num("y") ?: return null
            Rectangle(x, y, w, h)
        }.getOrNull()
    }

    fun loadConfig(file: File): PipConfig {
        if (!file.exists()) return PipConfig()
        val text = runCatching { file.readText() }.getOrNull() ?: return PipConfig()
        val configIdx = text.indexOf("\"config\":")
        if (configIdx >= 0) {
            val start = text.indexOf('{', configIdx)
            val end = text.lastIndexOf('}')
            if (start >= 0 && end > start) {
                val inner = text.substring(start, end)
                runCatching { return PipProtocol.decodeConfig(inner) }
            }
        }
        // Backwards compatibility with earlier mini-player.json carrying only `"lyrics":true`.
        val legacyLyrics = Regex(""""lyrics"\s*:\s*(true|false)""").find(text)?.groupValues?.getOrNull(1) == "true"
        return PipConfig(lyricsMode = legacyLyrics)
    }

    fun saveState(file: File, bounds: Rectangle, config: PipConfig = PipConfig()) {
        runCatching {
            file.parentFile?.mkdirs()
            val cfg = PipProtocol.encodeConfig(config)
            file.writeText(
                """{"boundsVersion":2,"width":${bounds.width},"height":${bounds.height},"x":${bounds.x},"y":${bounds.y},"config":$cfg}""",
            )
        }
    }
}

/**
 * Floating Picture-in-Picture mini player window for Linux and Windows.
 *
 * Rendered inside its own isolated JVM process (see [MiniPlayerProcessHost]) so off-screen /
 * off-workspace compositor frame throttling on one window can never stall the other window's
 * AWT EDT or GLX swap loop.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun MiniPlayerWindow(
    stateFlow: StateFlow<PipState>,
    boundsFile: File,
    icon: Painter?,
    onToggle: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onSetVolume: (Float) -> Unit,
    onToggleLike: () -> Unit,
    onRetryLyrics: () -> Unit,
    onRestoreMain: () -> Unit,
    onClose: () -> Unit,
) {
    val state by stateFlow.collectAsState()
    var config by remember(boundsFile) { mutableStateOf(MiniPlayerGeometry.loadConfig(boundsFile)) }
    var customizerOpen by remember { mutableStateOf(false) }

    val initialBounds = remember(boundsFile) {
        val screens = MiniPlayerGeometry.currentScreens()
        val loaded = MiniPlayerGeometry.loadBounds(boundsFile)
        val raw = loaded ?: MiniPlayerGeometry.defaultBounds(MiniPlayerGeometry.primaryUsableBounds())
        MiniPlayerGeometry.clampToScreens(raw, screens)
    }
    val windowState = rememberWindowState(
        size = DpSize(initialBounds.width.dp, initialBounds.height.dp),
        position = WindowPosition.Absolute(initialBounds.x.dp, initialBounds.y.dp),
    )

    fun handleKey(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val cur = stateFlow.value
        return when (event.key) {
            Key.Escape -> {
                if (customizerOpen) {
                    customizerOpen = false
                } else {
                    onClose()
                }
                true
            }
            Key.I -> {
                onClose()
                true
            }
            Key.C -> {
                customizerOpen = !customizerOpen
                true
            }
            Key.Tab -> {
                val styles = PipStyle.entries
                val nextStyle = styles[(styles.indexOf(config.style) + 1) % styles.size]
                config = config.copy(style = nextStyle, lyricsMode = false)
                true
            }
            Key.Enter -> {
                onRestoreMain()
                true
            }
            Key.Spacebar, Key.MediaPlayPause -> {
                onToggle()
                true
            }
            Key.MediaNext -> {
                onNext()
                true
            }
            Key.MediaPrevious -> {
                onPrevious()
                true
            }
            Key.DirectionRight -> {
                if (event.isCtrlPressed) {
                    onNext()
                } else {
                    val dur = cur.durationMs.takeIf { it > 0L } ?: cur.track?.durationMs ?: 0L
                    if (cur.track != null && dur > 0L) {
                        onSeek((cur.positionMs + 5_000L).coerceIn(0L, (dur - 1_000L).coerceAtLeast(0L)))
                    }
                }
                true
            }
            Key.DirectionLeft -> {
                if (event.isCtrlPressed) {
                    onPrevious()
                } else if (cur.track != null) {
                    onSeek((cur.positionMs - 5_000L).coerceAtLeast(0L))
                }
                true
            }
            Key.DirectionUp -> {
                val next = ((cur.volume + 0.05f) / 0.05f).roundToInt() * 0.05f
                onSetVolume(next.coerceIn(0f, 1f))
                true
            }
            Key.DirectionDown -> {
                val next = ((cur.volume - 0.05f) / 0.05f).roundToInt() * 0.05f
                onSetVolume(next.coerceIn(0f, 1f))
                true
            }
            Key.M -> {
                onSetVolume(if (cur.volume > 0.001f) 0f else 0.5f)
                true
            }
            Key.L -> {
                if (cur.track != null) onToggleLike()
                true
            }
            Key.Y -> {
                config = config.copy(lyricsMode = !config.lyricsMode)
                true
            }
            else -> false
        }
    }

    SwingWindow(
        onCloseRequest = onClose,
        state = windowState,
        title = "Valen Mini Player",
        icon = icon,
        decoration = WindowDecoration.Undecorated(),
        transparent = false,
        resizable = true,
        alwaysOnTop = config.alwaysOnTop,
        onKeyEvent = ::handleKey,
        init = { win ->
            // Applied BEFORE the native X11/Windows window maps: UTILITY tells Linux tiling
            // compositors (Niri, Hyprland, Sway, KDE, GNOME) to float the PiP window at its
            // initial requested size (340×380 on first launch) while keeping it freely resizable.
            runCatching { win.type = java.awt.Window.Type.UTILITY }
            DesktopWindowBackground.apply(win)
            win.minimumSize = Dimension(MiniPlayerGeometry.MIN_WIDTH, MiniPlayerGeometry.MIN_HEIGHT)
            win.preferredSize = Dimension(initialBounds.width, initialBounds.height)
            win.setBounds(initialBounds)
        },
    ) {
        val dragOrigin = remember { arrayOf<Point?>(null, null) }

        LaunchedEffect(config.alwaysOnTop) {
            SwingUtilities.invokeLater {
                window.isAlwaysOnTop = config.alwaysOnTop
            }
        }

        DisposableEffect(window) {
            val detach = X11WindowSizing.attachSyncWatcher(window)
            DesktopWindowBackground.apply(window)
            SwingUtilities.invokeLater {
                window.minimumSize = Dimension(MiniPlayerGeometry.MIN_WIDTH, MiniPlayerGeometry.MIN_HEIGHT)
                window.isAlwaysOnTop = config.alwaysOnTop
            }
            onDispose {
                val finalBounds = runCatching { window.bounds }.getOrNull()
                if (finalBounds != null && finalBounds.width >= MiniPlayerGeometry.MIN_WIDTH && finalBounds.height >= MiniPlayerGeometry.MIN_HEIGHT) {
                    MiniPlayerGeometry.saveState(boundsFile, finalBounds, config)
                }
                detach()
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(window) {
                    awaitPointerEventScope {
                        var activeEdge = MiniPlayerGeometry.ResizeEdge.NONE
                        var resizeStartMouse: Point? = null
                        var resizeStartBounds: Rectangle? = null
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull() ?: continue
                            val pos = change.position
                            when (event.type) {
                                PointerEventType.Move -> {
                                    val startMouse = resizeStartMouse
                                    val startBounds = resizeStartBounds
                                    if (activeEdge != MiniPlayerGeometry.ResizeEdge.NONE && startMouse != null && startBounds != null) {
                                        val now = MouseInfo.getPointerInfo()?.location
                                        if (now != null) {
                                            val dx = now.x - startMouse.x
                                            val dy = now.y - startMouse.y
                                            val next = MiniPlayerGeometry.computeResizedBounds(startBounds, activeEdge, dx, dy)
                                            window.setBounds(next)
                                            change.consume()
                                        }
                                    } else {
                                        val hoverEdge = MiniPlayerGeometry.hitTestResizeEdge(
                                            pos.x.roundToInt(),
                                            pos.y.roundToInt(),
                                            size.width,
                                            size.height,
                                        )
                                        window.cursor = MiniPlayerGeometry.cursorForEdge(hoverEdge)
                                    }
                                }
                                PointerEventType.Press -> {
                                    if (event.buttons.isPrimaryPressed) {
                                        val edge = MiniPlayerGeometry.hitTestResizeEdge(
                                            pos.x.roundToInt(),
                                            pos.y.roundToInt(),
                                            size.width,
                                            size.height,
                                        )
                                        if (edge != MiniPlayerGeometry.ResizeEdge.NONE) {
                                            activeEdge = edge
                                            resizeStartMouse = MouseInfo.getPointerInfo()?.location
                                            resizeStartBounds = window.bounds
                                            window.cursor = MiniPlayerGeometry.cursorForEdge(edge)
                                            change.consume()
                                        }
                                    }
                                }
                                PointerEventType.Release -> {
                                    if (activeEdge != MiniPlayerGeometry.ResizeEdge.NONE) {
                                        activeEdge = MiniPlayerGeometry.ResizeEdge.NONE
                                        resizeStartMouse = null
                                        resizeStartBounds = null
                                        MiniPlayerGeometry.saveState(boundsFile, window.bounds, config)
                                        window.cursor = Cursor.getDefaultCursor()
                                        change.consume()
                                    }
                                }
                                PointerEventType.Exit -> {
                                    if (activeEdge == MiniPlayerGeometry.ResizeEdge.NONE) {
                                        window.cursor = Cursor.getDefaultCursor()
                                    }
                                }
                            }
                        }
                    }
                },
        ) {
            PipMiniPlayerContent(
                state = state,
                onToggle = onToggle,
                onPrevious = onPrevious,
                onNext = onNext,
                onSeek = onSeek,
                onSetVolume = onSetVolume,
                onToggleLike = onToggleLike,
                onRetryLyrics = onRetryLyrics,
                onRestoreMain = onRestoreMain,
                onClose = onClose,
                config = config,
                onUpdateConfig = { updated ->
                    config = updated
                    runCatching { window.bounds }.getOrNull()?.let { b ->
                        MiniPlayerGeometry.saveState(boundsFile, b, updated)
                    }
                },
                onApplySizePreset = { preset: PipSizePreset ->
                    val cur = window.bounds
                    val next = MiniPlayerGeometry.clampToScreens(
                        Rectangle(cur.x, cur.y, preset.width, preset.height),
                        MiniPlayerGeometry.currentScreens(),
                    )
                    windowState.size = DpSize(next.width.dp, next.height.dp)
                    window.setBounds(next)
                    val updated = if (preset.label == "Lyrics") config.copy(lyricsMode = true) else config
                    config = updated
                    MiniPlayerGeometry.saveState(boundsFile, next, updated)
                },
                customizerOpen = customizerOpen,
                onToggleCustomizer = { customizerOpen = !customizerOpen },
                onWindowDragStart = {
                    dragOrigin[0] = MouseInfo.getPointerInfo()?.location
                    dragOrigin[1] = window.location
                },
                onWindowDrag = {
                    val startMouse = dragOrigin[0] ?: return@PipMiniPlayerContent
                    val startWin = dragOrigin[1] ?: return@PipMiniPlayerContent
                    val now = MouseInfo.getPointerInfo()?.location ?: return@PipMiniPlayerContent
                    window.setLocation(
                        startWin.x + (now.x - startMouse.x),
                        startWin.y + (now.y - startMouse.y),
                    )
                },
                onWindowDragEnd = {
                    dragOrigin[0] = null
                    dragOrigin[1] = null
                    val clamped = MiniPlayerGeometry.clampToScreens(window.bounds, MiniPlayerGeometry.currentScreens())
                    if (clamped != window.bounds) window.setBounds(clamped)
                    MiniPlayerGeometry.saveState(boundsFile, clamped, config)
                },
            )
        }
    }
}
