/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.room

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.valen.core.MusicVideoStream
import app.valen.core.PlaybackCoordinator
import app.valen.core.PlayerSnapshot
import app.valen.core.RepeatMode
import app.valen.core.Track
import app.valen.ui.artwork.ArtworkTones
import app.valen.ui.components.Artwork
import app.valen.ui.components.EmptyState
import app.valen.ui.components.IconTap
import app.valen.ui.components.PlayModes
import app.valen.ui.components.StageVideoPlayer
import app.valen.ui.components.TransportBar
import app.valen.ui.components.VolumeSlider
import app.valen.ui.components.rememberGyroTilt
import app.valen.ui.components.rememberInteraction
import app.valen.ui.menu.LiquidHeart
import app.valen.ui.menu.LocalSongMenu
import app.valen.ui.menu.MenuOrigin
import app.valen.ui.screens.LiveSeekBar
import app.valen.ui.screens.StageMediaSwitch
import app.valen.ui.screens.UpNext
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.RoomColors
import app.valen.ui.theme.RoomType
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import app.valen.ui.util.formatTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.jetbrains.compose.resources.getDrawableResourceBytes
import org.jetbrains.compose.resources.rememberResourceEnvironment
import valen.ui.generated.resources.Res
import valen.ui.generated.resources.room_bg
import valen.ui.generated.resources.room_spill_map
import valen.ui.generated.resources.room_tv_glass
import valen.ui.generated.resources.room_tv_shell
import valen.ui.generated.resources.room_tv_spill
import valen.ui.generated.resources.room_vhs_case
import valen.ui.generated.resources.room_vhs_shadow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

internal class RoomPlates(
    val bg: ImageBitmap,
    val spillMap: ImageBitmap,
    val tvShell: ImageBitmap,
    val tvSpill: ImageBitmap,
    val tvGlass: ImageBitmap,
    val vhsCase: ImageBitmap,
    val vhsShadow: ImageBitmap,
)

internal object RoomPlateCache {
    @Volatile var cached: RoomPlates? = null

    fun clear() {
        cached = null
    }
}

private data class DustSpec(val x: Float, val y: Float, val speed: Float, val phase: Float, val radius: Float)

private val DustMotes = List(12) { i ->
    DustSpec(
        x = 0.44f + ((i * 37) % 100) / 100f * 0.38f,
        y = 0.28f + ((i * 61) % 100) / 100f * 0.46f,
        speed = 0.08f + (i % 5) * 0.025f,
        phase = i * 1.37f,
        radius = 1.1f + (i % 3) * 0.65f,
    )
}

/**
 * Valen's "Room" Now Playing scene: a late-90s silver CRT/VCR combo resting on a dark walnut desk
 * beside closed billowing curtains at midnight. All layers — cloth wind, live CRT phosphor tube,
 * curved glass reflection, Blender 3D VHS slipcase + contact shadow, flush brushed-silver fascia
 * hardware keys, and dynamic artwork-tinted desk/curtain spill — stay synchronized.
 */
@Composable
internal fun RoomStage(
    coordinator: PlaybackCoordinator,
    track: Track?,
    snapshot: PlayerSnapshot?,
    position: State<Long>,
    volume: Float,
    next: Track?,
    tones: ArtworkTones,
    lyricsShown: Boolean,
    visualizerEnabled: Boolean = true,
    videoStream: MusicVideoStream?,
    preferCover: Boolean,
    onPreferCoverChange: (Boolean) -> Unit,
    liked: Boolean,
    onToggleLiked: (() -> Unit)?,
    shuffle: Boolean,
    repeat: RepeatMode,
    onShuffle: () -> Unit,
    onRepeat: () -> Unit,
    onSeek: (Long) -> Unit,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onVolume: (Float) -> Unit,
    onOpenQueue: () -> Unit,
    onBrowse: () -> Unit,
    sleep: @Composable () -> Unit,
    lyrics: (@Composable (Modifier, Boolean) -> Unit)?,
    showVolume: Boolean,
    topInset: Dp,
    leftChrome: Dp,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val lowEnd = app.valen.ui.theme.LocalLowEndDevice.current
    val blurOn = app.valen.ui.theme.LocalElementBlur.current
    val density = LocalDensity.current
    val resEnv = rememberResourceEnvironment()
    val songMenu = LocalSongMenu.current
    val isPlaying = snapshot?.isPlaying == true
    val isBuffering = snapshot?.isBuffering == true
    val canSkip = snapshot?.canSkip != false

    // Async decode & in-memory cache of the 7 Cycles multi-pass WebP plates (~81 KB total)
    var plates by remember { mutableStateOf(RoomPlateCache.cached) }
    LaunchedEffect(Unit) {
        if (plates != null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.Default) {
            RoomPlates(
                bg = getDrawableResourceBytes(resEnv, Res.drawable.room_bg).decodeToImageBitmap(),
                spillMap = getDrawableResourceBytes(resEnv, Res.drawable.room_spill_map).decodeToImageBitmap(),
                tvShell = getDrawableResourceBytes(resEnv, Res.drawable.room_tv_shell).decodeToImageBitmap(),
                tvSpill = getDrawableResourceBytes(resEnv, Res.drawable.room_tv_spill).decodeToImageBitmap(),
                tvGlass = getDrawableResourceBytes(resEnv, Res.drawable.room_tv_glass).decodeToImageBitmap(),
                vhsCase = getDrawableResourceBytes(resEnv, Res.drawable.room_vhs_case).decodeToImageBitmap(),
                vhsShadow = getDrawableResourceBytes(resEnv, Res.drawable.room_vhs_shadow).decodeToImageBitmap(),
            )
        }
        RoomPlateCache.cached = loaded
        plates = loaded
    }

    // Calm clock for gentle curtain wind, CRT hum wave, and dust motes: pauses when idle/paused
    // and steps at ~30 fps instead of running a continuous 60-120 fps frame loop.
    val timeSec = remember { mutableFloatStateOf(0f) }
    val animateRoom = !reduced && !lowEnd && track != null && (isPlaying || isBuffering)
    LaunchedEffect(animateRoom) {
        if (!animateRoom) {
            if (reduced || lowEnd || track == null) timeSec.floatValue = 0f
            return@LaunchedEffect
        }
        while (true) {
            delay(33L)
            timeSec.floatValue += 0.033f
        }
    }

    // CRT power-on horizontal beam expansion
    val power = remember { Animatable(if (track != null && reduced) 1f else 0f) }
    LaunchedEffect(track != null, reduced) {
        val target = if (track != null) 1f else 0f
        if (reduced) {
            power.snapTo(target)
        } else {
            power.animateTo(target, tween(Motion.RoomTubeWarmMs, easing = Motion.Enter))
        }
    }

    // Pause lights-down (smooth dimming of CRT tube, room spill, dust motes, LEDs)
    val lit by animateFloatAsState(
        targetValue = when {
            track == null -> 0f
            isPlaying || isBuffering -> 1f
            else -> Motion.RoomStandbyLight
        },
        animationSpec = when {
            reduced -> Motion.fade()
            isPlaying || isBuffering -> tween(Motion.LightsUpMs, easing = Motion.Enter)
            else -> tween(Motion.LightsDownMs, easing = Motion.Standard)
        },
        label = "roomLit",
    )

    // Dynamic room light-spill hue following Valen's one-colour scheme (cover or preset seed)
    val targetSpill = if (track != null) tones.bright else Color.Transparent
    val spillColor by animateColorAsState(
        targetValue = targetSpill,
        animationSpec = if (reduced) Motion.fade() else tween(Motion.RoomSpillSmoothMs, easing = Motion.Standard),
        label = "roomSpill",
    )

    // Track-change VHS eject-and-swap + CRT static flicker
    val staticBurst = remember { Animatable(0f) }
    val vhsOffset = remember { Animatable(0f) }
    val vhsLift = remember { Animatable(0f) }
    var shownVhsTrack by remember { mutableStateOf(track) }
    var lastTrackKey by remember { mutableStateOf(track?.key) }
    var skipDir by remember { mutableIntStateOf(1) }

    // Subtle retro CRT OSD readout
    var osdText by remember { mutableStateOf<String?>(null) }
    var osdSeq by remember { mutableIntStateOf(0) }
    fun flashOsd(msg: String) {
        osdText = msg
        osdSeq++
    }
    LaunchedEffect(osdSeq) {
        if (osdText == null) return@LaunchedEffect
        delay(Motion.RoomOsdHoldMs)
        osdText = null
    }

    LaunchedEffect(track?.key, reduced) {
        val currentKey = track?.key
        val changed = currentKey != lastTrackKey
        lastTrackKey = currentKey
        if (!changed) return@LaunchedEffect
        if (track == null || reduced) {
            shownVhsTrack = track
            staticBurst.snapTo(0f)
            vhsOffset.snapTo(0f)
            vhsLift.snapTo(0f)
            return@LaunchedEffect
        }
        if (shownVhsTrack == null) {
            shownVhsTrack = track
            vhsOffset.snapTo(skipDir * 0.55f)
            vhsLift.snapTo(1f)
            vhsOffset.animateTo(0f, Motion.vhsSettle())
            vhsLift.animateTo(0f, Motion.vhsSettle())
            return@LaunchedEffect
        }
        // Synchronized VHS eject -> static flicker -> new tape seat
        launch {
            staticBurst.snapTo(0.95f)
            staticBurst.animateTo(0f, tween(Motion.RoomStaticMs, easing = Motion.Exit))
        }
        vhsLift.animateTo(1f, tween(130, easing = Motion.Enter))
        vhsOffset.animateTo(-skipDir * 0.65f, tween(190, easing = Motion.Exit))
        shownVhsTrack = track
        vhsOffset.snapTo(skipDir * 0.65f)
        vhsOffset.animateTo(0f, Motion.vhsSettle())
        vhsLift.animateTo(0f, Motion.vhsSettle())
    }

    // Trigger a subtle brief static blip when switching lyrics or media mode
    var prevLyrics by remember { mutableStateOf(lyricsShown) }
    LaunchedEffect(lyricsShown) {
        if (lyricsShown != prevLyrics && track != null && !reduced) {
            prevLyrics = lyricsShown
            flashOsd(if (lyricsShown) "Lyrics" else "Cover")
            staticBurst.snapTo(0.45f)
            staticBurst.animateTo(0f, tween(240, easing = Motion.Exit))
        }
    }

    // Subtle 2.5D pointer (desktop) / gyro (phone) parallax.
    // Read gyro.x / gyro.y ONLY inside graphicsLayer / Canvas draw scopes so sensor ticks NEVER
    // recompose the 1200-line RoomStage tree!
    val gyro = rememberGyroTilt(!reduced)
    var pointerAimX by remember { mutableFloatStateOf(0f) }
    var pointerAimY by remember { mutableFloatStateOf(0f) }
    val pointerParaX = if (app.valen.ui.isAndroid || reduced) {
        null
    } else {
        animateFloatAsState(
            targetValue = pointerAimX.coerceIn(-1f, 1f),
            animationSpec = Motion.lean(),
            label = "roomParaX",
        )
    }
    val pointerParaY = if (app.valen.ui.isAndroid || reduced) {
        null
    } else {
        animateFloatAsState(
            targetValue = pointerAimY.coerceIn(-1f, 1f),
            animationSpec = Motion.lean(),
            label = "roomParaY",
        )
    }
    fun currentParaX(): Float = if (reduced) 0f else ((pointerParaX?.value ?: 0f) + gyro.x * 0.65f).coerceIn(-1f, 1f)
    fun currentParaY(): Float = if (reduced) 0f else ((pointerParaY?.value ?: 0f) + gyro.y * 0.65f).coerceIn(-1f, 1f)

    // Reusable SkSL/AGSL shader wrappers (disabled on low-end devices or when element blur is off)
    val shadersOn = blurOn && !lowEnd && !reduced && RoomShaders.supported
    val backdropFx = remember(shadersOn) { if (shadersOn) RoomShaders.backdrop() else null }
    val tubeFx = remember(shadersOn) { if (shadersOn) RoomShaders.tube() else null }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(RoomColors.Backdrop)
            .then(
                if (app.valen.ui.isAndroid || reduced) {
                    Modifier
                } else {
                    Modifier.pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                val ch = ev.changes.firstOrNull() ?: continue
                                if (ev.type == PointerEventType.Exit) {
                                    pointerAimX = 0f
                                    pointerAimY = 0f
                                } else if (ch.type == PointerType.Mouse && size.width > 0 && size.height > 0) {
                                    pointerAimX = ((ch.position.x / size.width) * 2f - 1f).coerceIn(-1f, 1f)
                                    pointerAimY = ((ch.position.y / size.height) * 2f - 1f).coerceIn(-1f, 1f)
                                }
                            }
                        }
                    }
                },
            ),
    ) {
        val fullW = constraints.maxWidth.toFloat()
        val fullH = constraints.maxHeight.toFloat()
        val d = density.density
        val vp = computeRoomViewport(
            containerW = fullW,
            containerH = fullH,
            leftChromePx = leftChrome.toSafePx(d),
            topInsetPx = topInset.toSafePx(d),
        )
        val maxParaPx = Motion.RoomParallaxMaxDp.toSafePx(d)
        val airMaxX = (6.dp).toSafePx(d)
        val airMaxY = (3.dp).toSafePx(d)

        val loaded = plates
        if (loaded != null) {
            // ── Unified 3D Camera Rig: camera pans/looks gently around the desk while TV & props stay anchored ──
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            if (!reduced) {
                                val px = currentParaX()
                                val py = currentParaY()
                                scaleX = Motion.RoomCameraOverscan
                                scaleY = Motion.RoomCameraOverscan
                                translationX = -px * maxParaPx
                                translationY = -py * maxParaPx * 0.50f
                                rotationY = px * Motion.RoomCameraTiltYDeg
                                rotationX = -py * Motion.RoomCameraTiltXDeg
                                cameraDistance = 26f * d
                            }
                        },
                ) {
                    // ── Layer 1: Dark Bedroom Backdrop (Cloth-Wind Curtains + Raytraced Light Spill) ──
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clipToBounds()
                            .wrapContentSize(align = Alignment.TopStart, unbounded = true),
                    ) {
                        Box(
                            modifier = Modifier
                                .offset { IntOffset(vp.originX.roundToInt(), vp.originY.roundToInt()) }
                                .size(width = (vp.sceneW / d).dp, height = (vp.sceneH / d).dp)
                                .graphicsLayer {
                                    clip = true
                                    val t = timeSec.floatValue
                                    val flicker = if (isPlaying && !reduced) {
                                        sin(t * 7.3f) * 0.35f + sin(t * 13.7f) * 0.25f
                                    } else {
                                        0f
                                    }
                                    renderEffect = backdropFx?.apply(
                                        width = size.width,
                                        height = size.height,
                                        time = t,
                                        curtainX0 = RoomGeometry.CurtainBounds.x,
                                        curtainY0 = RoomGeometry.CurtainBounds.y,
                                        curtainX1 = RoomGeometry.CurtainBounds.x + RoomGeometry.CurtainBounds.w,
                                        curtainY1 = RoomGeometry.CurtainBounds.y + RoomGeometry.CurtainBounds.h,
                                        curtainSeamX = RoomGeometry.CurtainSeamX,
                                        spillX = RoomGeometry.SpillOriginX,
                                        spillY = RoomGeometry.SpillOriginY,
                                        deskX = RoomGeometry.DeskOriginX,
                                        deskY = RoomGeometry.DeskOriginY,
                                        spillR = spillColor.red,
                                        spillG = spillColor.green,
                                        spillB = spillColor.blue,
                                        spillA = if (track != null) lit * 0.90f else 0f,
                                        flicker = flicker,
                                    )
                                },
                        ) {
                            Image(
                                bitmap = loaded.bg,
                                contentDescription = null,
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier.fillMaxSize(),
                            )
                            // Physically raytraced Cycles CRT light bounce tinted live by spillColor
                            if (track != null && lit > 0.01f) {
                                val tintColor = lerp(spillColor.copy(alpha = 1f), Color.White, 0.18f)
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    val flicker = if (isPlaying && !reduced) {
                                        sin(timeSec.floatValue * 7.3f) * 0.35f + sin(timeSec.floatValue * 13.7f) * 0.25f
                                    } else {
                                        0f
                                    }
                                    drawImage(
                                        image = loaded.spillMap,
                                        dstSize = IntSize(
                                            size.width.roundToInt().coerceAtLeast(1),
                                            size.height.roundToInt().coerceAtLeast(1),
                                        ),
                                        alpha = (lit * (0.92f + flicker * 0.08f)).coerceIn(0f, 1f),
                                        colorFilter = ColorFilter.tint(tintColor, BlendMode.Modulate),
                                        blendMode = BlendMode.Screen,
                                    )
                                }
                            }
                        }
                    }

                    // Soft portrait-phone vertical blend into RoomColors.Backdrop anchored to the plate bottom edge
                    if (vp.isPortrait) {
                        Box(
                            modifier = Modifier
                                .offset { IntOffset(vp.originX.roundToInt(), vp.originY.roundToInt()) }
                                .size(width = (vp.sceneW / d).dp, height = (vp.sceneH / d).dp)
                                .background(
                                    Brush.verticalGradient(
                                        0f to RoomColors.Backdrop.copy(alpha = 0.72f),
                                        0.16f to Color.Transparent,
                                        0.76f to Color.Transparent,
                                        0.99f to RoomColors.Backdrop,
                                        1f to RoomColors.Backdrop,
                                    ),
                                ),
                        )
                    }

                    // Optional beat-reactive liquid graffiti mural sprayed across the bedroom wall behind the CRT
                    if (visualizerEnabled && track != null) {
                        app.valen.ui.components.StageGraffitiBackdrop(
                            trackKey = track.key,
                            positionMs = { position.value },
                            playing = isPlaying,
                            accent = tones.bright,
                            placement = app.valen.ui.components.StageBackdropPlacement.BEHIND_TV,
                            intensity = 0.85f,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    // ── Foreground CRT + VHS Assembly (physically anchored in camera space) ──
                    val tubeRect = vp.rectOf(RoomGeometry.TubeRect)
                    val shellRect = vp.rectOf(RoomGeometry.TvShellRect)
                    val glassRect = vp.rectOf(RoomGeometry.TvGlassRect)
                    val vhsRect = vp.rectOf(RoomGeometry.VhsRestRect)
                    val shadowRect = vp.rectOf(RoomGeometry.VhsShadowRect)
                    val fasciaRect = vp.rectOf(RoomGeometry.VcrFasciaRect)

                    var swipeAccum by remember { mutableFloatStateOf(0f) }

                    // ── Layer 2: Live Curved CRT Tube (Artwork / Video / Lyrics / Retro OSD) ──
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(tubeRect.left.roundToInt(), tubeRect.top.roundToInt()) }
                            .size(width = (tubeRect.width / d).dp, height = (tubeRect.height / d).dp)
                            .clipToBounds()
                            .background(RoomColors.GlassOff)
                            .graphicsLayer {
                                clip = true
                                rotationY = RoomGeometry.ScreenRotationY
                                cameraDistance = RoomGeometry.ScreenCameraDistance * d
                                renderEffect = tubeFx?.apply(
                                    width = size.width,
                                    height = size.height,
                                    time = timeSec.floatValue,
                                    power = power.value,
                                    lit = lit,
                                    staticAmount = staticBurst.value,
                                )
                            }
                            .then(
                                if (track != null && lyrics == null) {
                                    Modifier
                                        .pointerInput(track.key, canSkip) {
                                            detectHorizontalDragGestures(
                                                onDragStart = { swipeAccum = 0f },
                                                onHorizontalDrag = { _, drag -> swipeAccum += drag },
                                                onDragEnd = {
                                                    if (canSkip && abs(swipeAccum) > 56f) {
                                                        if (swipeAccum < 0f) {
                                                            skipDir = 1
                                                            flashOsd("▶▶ Next")
                                                            onNext()
                                                        } else {
                                                            skipDir = -1
                                                            flashOsd("◀◀ Previous")
                                                            onPrevious()
                                                        }
                                                    }
                                                    swipeAccum = 0f
                                                },
                                            )
                                        }
                                        .clickable(
                                            interactionSource = rememberInteraction(),
                                            indication = null,
                                            onClickLabel = if (isPlaying) "Pause" else "Play",
                                            onClick = {
                                                flashOsd(if (isPlaying) "❚❚ Paused" else "▶ Playing")
                                                onToggle()
                                            },
                                        )
                                } else {
                                    Modifier
                                },
                            ),
                    ) {
                        if (track != null) {
                            var videoReady by remember(track.key, preferCover, videoStream?.url) { mutableStateOf(false) }
                            val videoAlpha by animateFloatAsState(
                                targetValue = if (videoStream != null && !preferCover && videoReady) 1f else 0f,
                                animationSpec = Motion.fade(),
                                label = "roomVideoAlpha",
                            )
                            val artAlpha by animateFloatAsState(
                                targetValue = if (lyrics != null) 0.14f else 1f,
                                animationSpec = Motion.fade(),
                                label = "roomArtDimForLyrics",
                            )
                            AnimatedContent(
                                targetState = track,
                                contentKey = { it.artworkUrl ?: it.key },
                                transitionSpec = {
                                    fadeIn(Motion.enter()) togetherWith fadeOut(Motion.exit())
                                },
                                label = "roomTubeArt",
                                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = artAlpha },
                            ) { shown ->
                                Artwork(
                                    url = shown.artworkUrl,
                                    shape = RectangleShape,
                                    contentDescription = shown.title,
                                    measure = shown.key == track.key,
                                    animate = true,
                                    decodeSize = 480.dp,
                                    iconSize = 56.dp,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            if (videoStream != null && !preferCover && lyrics == null) {
                                StageVideoPlayer(
                                    url = videoStream.url,
                                    playing = isPlaying,
                                    positionMs = { position.value },
                                    onReady = { videoReady = true },
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer { alpha = videoAlpha },
                                )
                            }
                            if (lyrics != null) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Color.Black.copy(alpha = 0.30f)),
                                )
                                lyrics(
                                    Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = Space.step5, vertical = Space.step4),
                                    true,
                                )
                            }
                            // Fallback scanlines + curved vignette when runtime shaders are unavailable
                            if (tubeFx == null) {
                                val scanBrush = remember {
                                    val tile = ImageBitmap(1, 3)
                                    androidx.compose.ui.graphics.Canvas(tile).drawRect(
                                        0f,
                                        0f,
                                        1f,
                                        1f,
                                        androidx.compose.ui.graphics.Paint().apply {
                                            color = Color.Black.copy(alpha = 0.16f)
                                        },
                                    )
                                    ShaderBrush(ImageShader(tile, TileMode.Repeated, TileMode.Repeated))
                                }
                                Spacer(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .drawBehind {
                                            drawRect(scanBrush)
                                            if (lit < 0.99f) {
                                                drawRect(Color.Black.copy(alpha = ((1f - lit) * 0.65f).coerceIn(0f, 1f)))
                                            }
                                        },
                                )
                            }
                            // Retro VCR on-screen display readout
                            AnimatedVisibility(
                                visible = osdText != null,
                                enter = fadeIn(tween(90)),
                                exit = fadeOut(tween(Motion.RoomOsdFadeMs)),
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(start = Space.step4, top = Space.step3),
                            ) {
                                Text(
                                    text = osdText.orEmpty(),
                                    style = RoomType.osd.copy(
                                        shadow = androidx.compose.ui.graphics.Shadow(
                                            color = RoomColors.OsdShadow,
                                            offset = Offset(1f, 1.5f),
                                            blurRadius = 2f,
                                        ),
                                    ),
                                    color = RoomColors.OsdText,
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    // ── Layer 3: Sculpted Silver CRT Cabinet + Raytraced Bezel Spill + Glass Reflection ──
                    val hasTvSpill = track != null && lit > 0.01f
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(shellRect.left.roundToInt(), shellRect.top.roundToInt()) }
                            .size(width = (shellRect.width / d).dp, height = (shellRect.height / d).dp)
                            .graphicsLayer {
                                compositingStrategy = if (hasTvSpill) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                            },
                    ) {
                        Image(
                            bitmap = loaded.tvShell,
                            contentDescription = null,
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.fillMaxSize(),
                        )
                        if (track != null && lit > 0.01f) {
                            val tintColor = lerp(spillColor.copy(alpha = 1f), Color.White, 0.22f)
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                drawImage(
                                    image = loaded.tvSpill,
                                    dstSize = IntSize(
                                        size.width.roundToInt().coerceAtLeast(1),
                                        size.height.roundToInt().coerceAtLeast(1),
                                    ),
                                    alpha = (lit * 0.86f).coerceIn(0f, 1f),
                                    colorFilter = ColorFilter.tint(tintColor, BlendMode.Modulate),
                                    blendMode = BlendMode.Screen,
                                )
                            }
                        }
                    }
                    Image(
                        bitmap = loaded.tvGlass,
                        contentDescription = null,
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier
                            .offset { IntOffset(glassRect.left.roundToInt(), glassRect.top.roundToInt()) }
                            .size(width = (glassRect.width / d).dp, height = (glassRect.height / d).dp),
                    )

                    // ── Layer 4: Blender 3D VHS Slipcase + Curved Contact Shadow + Live Spine ──
                    val lift = vhsLift.value
                    val slidePx = vhsOffset.value * vhsRect.width * 1.18f
                    val liftPx = -lift * (vhsRect.height * 0.28f)
                    val shadowAlpha = (1f - lift * 0.62f - abs(vhsOffset.value) * 0.7f).coerceIn(0f, 1f)
                    Image(
                        bitmap = loaded.vhsShadow,
                        contentDescription = null,
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    (shadowRect.left + slidePx * 0.5f).roundToInt(),
                                    shadowRect.top.roundToInt(),
                                )
                            }
                            .size(width = (shadowRect.width / d).dp, height = (shadowRect.height / d).dp)
                            .graphicsLayer { alpha = shadowAlpha },
                    )
                    if (shownVhsTrack != null) {
                        val vhsTrack = shownVhsTrack!!
                        Box(
                            modifier = Modifier
                                .offset {
                                    IntOffset(
                                        (vhsRect.left + slidePx).roundToInt(),
                                        (vhsRect.top + liftPx).roundToInt(),
                                    )
                                }
                                .size(width = (vhsRect.width / d).dp, height = (vhsRect.height / d).dp)
                                .graphicsLayer {
                                    rotationZ = RoomGeometry.VhsTiltDeg - lift * 1.6f
                                    alpha = (1f - abs(vhsOffset.value) * 0.85f).coerceIn(0f, 1f)
                                }
                                .clickable(
                                    interactionSource = rememberInteraction(),
                                    indication = null,
                                    onClickLabel = "Song menu",
                                    onClick = { songMenu.open(track = vhsTrack, origin = MenuOrigin.Player) },
                                ),
                        ) {
                            Image(
                                bitmap = loaded.vhsCase,
                                contentDescription = null,
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier.fillMaxSize(),
                            )
                            // Printed spine label mapped onto Blender's exact front spine face
                            val spine = RoomGeometry.VhsSpineLabelRect
                            Box(
                                modifier = Modifier
                                    .offset {
                                        IntOffset(
                                            (spine.x * vhsRect.width).roundToInt(),
                                            (spine.y * vhsRect.height).roundToInt(),
                                        )
                                    }
                                    .size(
                                        width = ((spine.w * vhsRect.width) / d).dp,
                                        height = ((spine.h * vhsRect.height) / d).dp,
                                    )
                                    .graphicsLayer {
                                        rotationZ = RoomGeometry.VhsSpineTiltDeg
                                    }
                                    .background(RoomColors.VhsSpineBase)
                                    .drawBehind {
                                        // Subtle primary hairline accent printed along the top edge of the spine label
                                        drawRect(
                                            color = ValenColors.Primary.copy(alpha = 0.72f),
                                            size = Size(size.width, 1.5f),
                                        )
                                        drawRect(
                                            color = RoomColors.VhsSpineDivider,
                                            topLeft = Offset(0f, size.height - 1f),
                                            size = Size(size.width, 1f),
                                        )
                                    },
                            ) {
                                val spineHdp = spine.h * vhsRect.height / d
                                val spineCompact = (spine.w * vhsRect.width / d) < 205f
                                val showArtistOnSpine = spineHdp >= 26f
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 4.dp, vertical = if (showArtistOnSpine) 2.dp else 1.dp),
                                ) {
                                    Artwork(
                                        url = vhsTrack.artworkUrl,
                                        shape = RoundedCornerShape(1.5.dp),
                                        contentDescription = null,
                                        measure = false,
                                        animate = false,
                                        decodeSize = 64.dp,
                                        modifier = Modifier
                                            .fillMaxHeight(0.84f)
                                            .width(((spine.h * vhsRect.height * 0.84f) / d).dp)
                                            .border(0.5.dp, RoomColors.VhsSpineDivider, RoundedCornerShape(1.5.dp)),
                                    )
                                    Spacer(Modifier.width(if (spineCompact) 4.dp else 6.dp))
                                    Column(
                                        verticalArrangement = Arrangement.Center,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text(
                                            text = vhsTrack.title,
                                            style = RoomType.vhsTitle.copy(
                                                fontSize = if (spineCompact) RoomType.vhsArtist.fontSize else RoomType.vhsTitle.fontSize,
                                                lineHeight = if (spineCompact) RoomType.vhsArtist.lineHeight else RoomType.vhsTitle.lineHeight,
                                            ),
                                            color = RoomColors.VhsSpineTitle,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (showArtistOnSpine) {
                                            Text(
                                                text = vhsTrack.artist,
                                                style = RoomType.vhsArtist.copy(
                                                    fontSize = if (spineCompact) RoomType.vhsDuration.fontSize else RoomType.vhsArtist.fontSize,
                                                    lineHeight = if (spineCompact) RoomType.vhsDuration.lineHeight else RoomType.vhsArtist.lineHeight,
                                                ),
                                                color = RoomColors.VhsSpineArtist,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    val dur = vhsTrack.durationMs
                                    if (dur > 0L && !spineCompact) {
                                        Box(
                                            modifier = Modifier
                                                .padding(horizontal = 4.dp)
                                                .width(1.dp)
                                                .fillMaxHeight(0.62f)
                                                .background(RoomColors.VhsSpineDivider),
                                        )
                                        Text(
                                            text = formatTime(dur),
                                            style = RoomType.vhsDuration,
                                            color = RoomColors.VhsSpineMeta,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // ── Layer 5: Non-interactive Brushed-Aluminum VCR Branding & Pinhole Status LED ──
                    VcrFaceplateMark(
                        fasciaRect = fasciaRect,
                        density = d,
                        enabled = track != null,
                        lit = lit,
                    )
                }
            }

            // ── Layer 6: Subtle Airborne Dust Motes in CRT Light Cone (light lens foreground) ──
            if (!reduced && track != null && lit > 0.05f) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val t = timeSec.floatValue
                    DustMotes.forEach { mote ->
                        val airShiftX = currentParaX() * airMaxX
                        val airShiftY = currentParaY() * airMaxY
                        val mx = vp.originX + (mote.x + sin(t * mote.speed * 2f + mote.phase) * 0.018f) * vp.sceneW + airShiftX
                        val my = vp.originY + (mote.y - ((t * mote.speed * 0.045f + mote.phase) % 0.14f)) * vp.sceneH + airShiftY
                        val twinkle = (0.45f + 0.55f * sin(t * 0.9f + mote.phase * 2.1f))
                        drawCircle(
                            color = RoomColors.DustMote.copy(alpha = 0.22f * lit * twinkle),
                            radius = mote.radius * d,
                            center = Offset(mx, my),
                        )
                    }
                }
            }
        }

        // ── Layer 7: Native Valen Now Playing Desk / Phone HUD ──
        val gutter = LocalChrome.current.gutter
        if (track == null) {
            Box(
                contentAlignment = if (vp.isPortrait) Alignment.BottomCenter else Alignment.CenterStart,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        start = if (vp.isPortrait) gutter else leftChrome + gutter,
                        end = gutter,
                        bottom = if (vp.isPortrait) Space.step12 else 0.dp,
                    ),
            ) {
                Box(modifier = Modifier.widthIn(max = 360.dp)) {
                    EmptyState(
                        title = "The TV is off",
                        body = "Nothing is queued. Search for a song to switch it on.",
                        actionLabel = "Search music",
                        onAction = onBrowse,
                        centered = vp.isPortrait,
                    )
                }
            }
        } else {
            val handlePrevious = {
                skipDir = -1
                flashOsd("◀◀ Previous")
                onPrevious()
            }
            val handleToggle = {
                flashOsd(if (isPlaying) "❚❚ Paused" else "▶ Playing")
                onToggle()
            }
            val handleNext = {
                skipDir = 1
                flashOsd("▶▶ Next")
                onNext()
            }
            val modes = PlayModes(
                shuffle = shuffle,
                repeat = repeat,
                onShuffle = {
                    flashOsd(if (shuffle) "Shuffle off" else "Shuffle on")
                    onShuffle()
                },
                onRepeat = {
                    val nextLabel = when (repeat) {
                        RepeatMode.OFF -> "Repeat all"
                        RepeatMode.ALL -> "Repeat one"
                        RepeatMode.ONE -> "Repeat off"
                    }
                    flashOsd(nextLabel)
                    onRepeat()
                },
            )

            if (vp.isPortrait) {
                // Portrait Phone: Valen transport + seek + Up Next tucked cleanly below the CRT
                Column(
                    verticalArrangement = Arrangement.spacedBy(Space.step3),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = gutter, vertical = Space.step5),
                ) {
                    if (videoStream != null) {
                        Row(horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
                            StageMediaSwitch(
                                preferCover = preferCover,
                                onSelectCover = {
                                    flashOsd(if (it) "Cover" else "Video")
                                    onPreferCoverChange(it)
                                },
                            )
                        }
                    }
                    LiveSeekBar(
                        position = position,
                        durationMs = snapshot?.durationMs ?: track.durationMs,
                        enabled = snapshot?.canSeek ?: true,
                        onSeek = onSeek,
                    )
                    TransportBar(
                        isPlaying = isPlaying,
                        isBuffering = isBuffering,
                        canSkipPrevious = canSkip,
                        canSkipNext = canSkip,
                        onPrevious = handlePrevious,
                        onToggle = handleToggle,
                        onNext = handleNext,
                        modes = modes,
                        playSize = 56.dp,
                        skipSize = 36.dp,
                        gap = Space.step4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (showVolume) {
                        VolumeSlider(volume = volume, onVolume = onVolume, railWidth = null, modifier = Modifier.fillMaxWidth())
                    }
                    sleep()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Space.step2),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            UpNext(next = next, onOpenQueue = onOpenQueue)
                        }
                        if (onToggleLiked != null) {
                            key(track.key) {
                                LiquidHeart(
                                    liked = liked,
                                    onToggle = {
                                        flashOsd(if (liked) "Removed like" else "Liked")
                                        onToggleLiked()
                                    },
                                )
                            }
                        }
                    }
                }
            } else {
                // Desktop / Landscape: clean Valen desk dock across the quiet lower walnut strip
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                1f to RoomColors.Backdrop.copy(alpha = 0.78f),
                            ),
                        )
                        .padding(start = leftChrome + gutter, end = gutter, top = Space.step4, bottom = Space.step4),
                ) {
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(Space.step5),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Box(modifier = Modifier.widthIn(min = 180.dp, max = 260.dp)) {
                            Column(verticalArrangement = Arrangement.spacedBy(Space.step1)) {
                                sleep()
                                UpNext(next = next, onOpenQueue = onOpenQueue)
                            }
                        }
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Space.step1),
                            modifier = Modifier.weight(1f),
                        ) {
                            TransportBar(
                                isPlaying = isPlaying,
                                isBuffering = isBuffering,
                                canSkipPrevious = canSkip,
                                canSkipNext = canSkip,
                                onPrevious = handlePrevious,
                                onToggle = handleToggle,
                                onNext = handleNext,
                                modes = modes,
                                playSize = 44.dp,
                                skipSize = 30.dp,
                                gap = Space.step4,
                            )
                            LiveSeekBar(
                                position = position,
                                durationMs = snapshot?.durationMs ?: track.durationMs,
                                enabled = snapshot?.canSeek ?: true,
                                onSeek = onSeek,
                                modifier = Modifier.widthIn(max = 540.dp),
                            )
                        }
                        val bottomChrome = LocalChrome.current.bottom
                        val rightToolsLift by androidx.compose.animation.core.animateDpAsState(
                            targetValue = if (bottomChrome > 0.dp) bottomChrome + Space.step1 else 0.dp,
                            animationSpec = if (reduced) Motion.fade() else Motion.liquid(),
                            label = "roomRightToolsLift",
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Space.step2),
                            modifier = Modifier.padding(bottom = rightToolsLift),
                        ) {
                            if (onToggleLiked != null) {
                                key(track.key) {
                                    LiquidHeart(
                                        liked = liked,
                                        onToggle = {
                                            flashOsd(if (liked) "Removed like" else "Liked")
                                            onToggleLiked()
                                        },
                                    )
                                }
                            }
                            IconTap(
                                icon = Icons.AutoMirrored.Rounded.QueueMusic,
                                label = "Queue",
                                onClick = onOpenQueue,
                                iconSize = 22.dp,
                            )
                            if (videoStream != null) {
                                StageMediaSwitch(
                                    preferCover = preferCover,
                                    onSelectCover = {
                                        flashOsd(if (it) "Cover" else "Video")
                                        onPreferCoverChange(it)
                                    },
                                )
                            }
                            if (showVolume) {
                                VolumeSlider(volume = volume, onVolume = onVolume, railWidth = 104.dp)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Purely visual VCR faceplate detailing on the silver bezel: laser-etched `valen` wordmark above
 * the cassette door and a tiny recessed standby/active pinhole jewel LED on the lower right.
 */
@Composable
private fun VcrFaceplateMark(
    fasciaRect: Rect,
    density: Float,
    enabled: Boolean,
    lit: Float,
) {
    val wDp = (fasciaRect.width / density).dp
    val hDp = (fasciaRect.height / density).dp
    val compact = wDp < 245.dp

    Box(
        modifier = Modifier
            .offset { IntOffset(fasciaRect.left.roundToInt(), fasciaRect.top.roundToInt()) }
            .size(width = wDp, height = hDp)
            .graphicsLayer {
                rotationY = RoomGeometry.ScreenRotationY
                rotationZ = RoomGeometry.VcrFasciaRollDeg
                cameraDistance = RoomGeometry.ScreenCameraDistance * density
            },
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = hDp * 0.03f),
        ) {
            Text(
                text = "valen",
                style = RoomType.bezelMark.copy(
                    fontSize = if (compact) RoomType.bezelMark.fontSize * 0.78f else RoomType.bezelMark.fontSize,
                ),
                color = RoomColors.BezelEngraveLight,
                modifier = Modifier.offset(y = 0.75.dp),
            )
            Text(
                text = "valen",
                style = RoomType.bezelMark.copy(
                    fontSize = if (compact) RoomType.bezelMark.fontSize * 0.78f else RoomType.bezelMark.fontSize,
                ),
                color = RoomColors.BezelEngraveDark,
            )
        }

        val ledCol = when {
            !enabled -> RoomColors.BezelSeam
            lit > 0.6f -> ValenColors.Primary.copy(alpha = 0.92f)
            else -> RoomColors.StandbyEmber
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(bottom = hDp * 0.16f, end = wDp * 0.06f)
                .size(if (compact) 4.dp else 4.5.dp)
                .drawBehind {
                    if (enabled && lit > 0.6f) {
                        drawCircle(
                            color = ValenColors.Primary.copy(alpha = 0.30f * lit),
                            radius = size.minDimension * 1.15f,
                        )
                    }
                }
                .clip(CircleShape)
                .background(RoomColors.BezelSeam)
                .padding(0.75.dp)
                .clip(CircleShape)
                .background(ledCol),
        )
    }
}
