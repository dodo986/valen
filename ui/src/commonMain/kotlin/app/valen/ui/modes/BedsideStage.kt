/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.modes

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.valen.core.PlaybackCoordinator
import app.valen.core.PlayerSnapshot
import app.valen.core.PodcastDetector
import app.valen.core.SleepTimer
import app.valen.core.Track
import app.valen.ui.components.Artwork
import app.valen.ui.components.GlassSurface
import app.valen.ui.components.IconTap
import app.valen.ui.components.LocalMiniPlayer
import app.valen.ui.components.OdometerNumber
import app.valen.ui.components.TransportBar
import app.valen.ui.components.pasted
import app.valen.ui.components.pressScale
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.tap
import app.valen.ui.components.taped
import app.valen.ui.menu.AutoSkipButton
import app.valen.ui.menu.LiquidHeart
import app.valen.ui.menu.LocalSongMenu
import app.valen.ui.menu.MenuOrigin
import app.valen.ui.menu.MenuPage
import app.valen.ui.menu.MoreButton
import app.valen.ui.sync.SyncDevicesIconButton
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import app.valen.ui.theme.timeStyle
import app.valen.ui.util.formatTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val ClockFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
private val DateFmt = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)

/**
 * Bedside mode (`NowPlayingStyle.BEDSIDE`): the lights going down for the night.
 *
 * - Entering fades the room to pure OLED black over 900ms (`LightsDownMs`).
 * - Giant Bricolage 124 clock with [OdometerNumber] rolling digits each minute, plus date in Inter 15 at 62%.
 * - One quiet song line beside a small pasted & taped cover (dimmed) and a bare 2dp progress hairline.
 * - Bare transport glyphs rest calmly at 38% until touched; waking brightens them for 6s then fades back over 2s.
 * - Vertical drag anywhere dims brightness (`18%`–`100%`) with a poured liquid-glass `"Brightness 40%"` pill
 *   that appears beside the finger while dragging and pulls back into a drop when released. No slider.
 * - 96dp draining sleep ring tucked quietly in the bottom-right corner. No bordered chips.
 * - Whole layout drifts gently within ±8dp over an hour on minute ticks (zero idle frames between minutes).
 */
@Composable
fun BedsideStage(
    coordinator: PlaybackCoordinator,
    track: Track?,
    snapshot: PlayerSnapshot?,
    position: State<Long>,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    liked: Boolean = false,
    onToggleLiked: (() -> Unit)? = null,
    soundActive: Boolean = false,
    soundSupported: Boolean = true,
    castConnected: Boolean = false,
    onOpenSound: (() -> Unit)? = null,
    onOpenQueue: () -> Unit = {},
    onOpenCast: () -> Unit = {},
    topBarTop: Dp = Space.step2,
    topInset: Dp,
    leftChrome: Dp,
    bottomInset: Dp,
    modifier: Modifier = Modifier,
) {
    val chrome = LocalChrome.current
    val reduced = LocalReducedMotion.current
    val sleep by coordinator.sleep.collectAsState()
    val podcastPrefs by remember(coordinator) {
        coordinator.settings.map { it.podcasts }.distinctUntilChanged()
    }.collectAsState(coordinator.settings.value.podcasts)
    val isPodcast = remember(track?.key, podcastPrefs) { PodcastDetector.isPodcast(track, podcastPrefs) }

    val isPlaying = snapshot?.isPlaying == true
    val isBuffering = snapshot?.isBuffering == true
    val canSkip = snapshot?.canSkip != false
    val durationMs = (snapshot?.durationMs?.takeIf { it > 0L } ?: track?.durationMs ?: 0L).coerceAtLeast(0L)

        val blackout = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(reduced) {
        if (!reduced) blackout.animateTo(1f, tween(Motion.LightsDownMs, easing = Motion.Standard))
    }

        var wakeNonce by remember { mutableIntStateOf(0) }
    var awake by remember { mutableStateOf(false) }
    LaunchedEffect(wakeNonce) {
        if (wakeNonce == 0) return@LaunchedEffect
        awake = true
        delay(6_000L)
        awake = false
    }
    val transportAlphaState = animateFloatAsState(
        targetValue = if (awake) 1f else 0.38f,
        animationSpec = tween(
            durationMillis = if (awake) Motion.StandardMs else 2_000,
            easing = Motion.Standard,
        ),
        label = "bedsideWake",
    )

        val dimState = remember { mutableFloatStateOf(0.76f) }
    var draggingDim by remember { mutableStateOf(false) }
    val dragPosState = remember { mutableStateOf(Offset.Zero) }
    val dimPill = remember { Animatable(0f) }
    LaunchedEffect(draggingDim, reduced) {
        if (draggingDim) {
            if (reduced) dimPill.snapTo(1f) else dimPill.animateTo(1f, Motion.bloom())
        } else {
            if (reduced) dimPill.snapTo(0f) else dimPill.animateTo(0f, tween(Motion.ExitMs, easing = Motion.Exit))
        }
    }

    // ticks on minute boundaries only, otherwise this burns frames all night
    var minuteTick by remember { mutableIntStateOf(0) }
    var clockStr by remember { mutableStateOf(LocalTime.now().format(ClockFmt)) }
    var dateStr by remember { mutableStateOf(LocalDate.now().format(DateFmt)) }
    LaunchedEffect(Unit) {
        while (true) {
            val now = LocalTime.now()
            clockStr = now.format(ClockFmt)
            dateStr = LocalDate.now().format(DateFmt)
            minuteTick = now.minute
            val msToNextMinute = ((60 - now.second) * 1_000L - now.nano / 1_000_000L).coerceIn(500L, 60_500L)
            delay(msToNextMinute)
        }
    }
        val driftAngle = (minuteTick / 60.0) * 2.0 * PI
    val driftX = if (reduced) 0.dp else (cos(driftAngle) * 8.0).dp
    val driftY = if (reduced) 0.dp else (sin(driftAngle) * 6.0).dp

        val nowMs by produceState(initialValue = System.currentTimeMillis(), key1 = sleep) {
        value = System.currentTimeMillis()
        while (sleep is SleepTimer.At) {
            delay(1_000L)
            value = System.currentTimeMillis()
        }
    }

    fun cycleSleep() {
        wakeNonce++
        when (val s = sleep) {
            null -> coordinator.sleepIn(15)
            is SleepTimer.At -> when {
                s.minutes <= 15 -> coordinator.sleepIn(30)
                s.minutes <= 30 -> coordinator.sleepIn(60)
                else -> coordinator.sleepAtEndOfSong()
            }
            SleepTimer.EndOfSong -> coordinator.cancelSleep()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ValenColors.Background)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                        if (ev.type == PointerEventType.Press) {
                            wakeNonce++
                        }
                    }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { wakeNonce++ }
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { start ->
                        draggingDim = true
                        dragPosState.value = start
                        wakeNonce++
                    },
                    onDragEnd = { draggingDim = false },
                    onDragCancel = { draggingDim = false },
                ) { change, dragAmount ->
                    change.consume()
                    dragPosState.value = change.position
                    val delta = -dragAmount / (size.height.coerceAtLeast(320) * 0.72f)
                    dimState.floatValue = (dimState.floatValue + delta).coerceIn(0.18f, 1.0f)
                }
            },
    ) {
                Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    drawRect(Color.Black, alpha = blackout.value)
                },
        )

        BoxWithConstraints(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = dimState.floatValue }
                .padding(
                    start = leftChrome + chrome.gutter,
                    end = chrome.gutter,
                    top = topInset,
                    bottom = bottomInset + Space.step5,
                ),
        ) {
            val compact = maxWidth < 560.dp
            val clockSize = if (compact) 88.sp else 124.sp

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxSize()
                    .offset(x = driftX, y = driftY),
            ) {
                                OdometerNumber(
                    value = clockStr,
                    style = MaterialTheme.typography.displayLarge.copy(
                        fontSize = clockSize,
                        lineHeight = clockSize,
                        letterSpacing = (-0.04).em,
                        fontFeatureSettings = "tnum",
                    ),
                    color = ValenColors.Text,
                )
                Spacer(Modifier.height(Space.step2))
                Text(
                    text = dateStr,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = ValenColors.Text2,
                    maxLines = 1,
                )

                Spacer(Modifier.height(if (compact) Space.step8 else Space.step12))

                if (track != null) {
                                        Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Space.step3),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .graphicsLayer { alpha = 0.78f },
                        ) {
                            Artwork(
                                url = track.artworkUrl,
                                shape = Radii.coverShape,
                                contentDescription = track.title,
                                iconSize = 20.dp,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pasted(seed = track.key.hashCode(), source = rememberInteraction())
                                    .taped(track.key),
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = track.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = ValenColors.Text.copy(alpha = 0.90f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(2.dp))
                            StageArtistCredits(
                                coordinator = coordinator,
                                track = track,
                                style = MaterialTheme.typography.bodySmall,
                                includeAlbum = false,
                                onInteract = { wakeNonce++ },
                            )
                            StageSourceSwitcher(
                                coordinator = coordinator,
                                track = track,
                                isPlaying = isPlaying,
                                isLive = snapshot?.isLive == true,
                                skin = SourceSkin.BedsideWhisper,
                                onInteract = { wakeNonce++ },
                            )
                        }
                    }

                    Spacer(Modifier.height(Space.step4))

                                        BedsideProgressWire(
                        position = position,
                        durationMs = durationMs,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Text(
                        text = "Nothing playing",
                        style = MaterialTheme.typography.bodyMedium,
                        color = ValenColors.Text3,
                    )
                }

                Spacer(Modifier.height(Space.step6))

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Space.step3),
                    modifier = Modifier.graphicsLayer { alpha = transportAlphaState.value },
                ) {
                    TransportBar(
                        isPlaying = isPlaying,
                        isBuffering = isBuffering,
                        canSkipPrevious = canSkip,
                        canSkipNext = canSkip,
                        onPrevious = { wakeNonce++; onPrevious() },
                        onToggle = { wakeNonce++; onToggle() },
                        onNext = { wakeNonce++; onNext() },
                        playSize = 54.dp,
                        skipSize = 34.dp,
                        gap = Space.step8,
                        podcastMode = isPodcast,
                    )

                    if (track != null) {
                        val songMenu = LocalSongMenu.current
                        val sync = coordinator.sync
                        val syncPeersFlow = remember(sync) { sync?.peers ?: kotlinx.coroutines.flow.flowOf(emptyList()) }
                        val syncPeers by syncPeersFlow.collectAsState(initial = sync?.peers?.value ?: emptyList())
                        val hasSyncedPeer = syncPeers.any { it.connected }
                        val soundTint = when {
                            !soundSupported -> ValenColors.Text3
                            soundActive -> ValenColors.Primary
                            else -> ValenColors.Text2
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(if (compact) Space.step1 else Space.step2, Alignment.CenterHorizontally),
                        ) {
                            if (onToggleLiked != null) {
                                LiquidHeart(liked = liked, onToggle = { wakeNonce++; onToggleLiked() })
                            }
                            if (onOpenSound != null) {
                                IconTap(
                                    icon = Icons.Rounded.GraphicEq,
                                    label = "Sound",
                                    onClick = { wakeNonce++; onOpenSound() },
                                    tint = soundTint,
                                    iconSize = 20.dp,
                                )
                            }
                            AutoSkipButton(
                                coordinator = coordinator,
                                currentTrack = track,
                                iconSize = 20.dp,
                                inactiveTint = ValenColors.Text2,
                            )
                            if (coordinator.cast != null) {
                                IconTap(
                                    icon = Icons.Rounded.Cast,
                                    label = "Devices & Cast",
                                    onClick = { wakeNonce++; onOpenCast() },
                                    tint = if (castConnected) ValenColors.Primary else ValenColors.Text2,
                                    iconSize = 20.dp,
                                )
                            }
                            if (hasSyncedPeer) {
                                SyncDevicesIconButton(
                                    coordinator = coordinator,
                                    iconSize = 20.dp,
                                    tint = ValenColors.Text2,
                                )
                            }
                            if (!compact) {
                                IconTap(
                                    icon = Icons.Rounded.Image,
                                    label = "Lyric poster",
                                    onClick = {
                                        wakeNonce++
                                        songMenu.open(
                                            track = track,
                                            origin = MenuOrigin.Player,
                                            page = MenuPage.ShareLyric,
                                        )
                                    },
                                    tint = ValenColors.Text2,
                                    iconSize = 20.dp,
                                )
                            }
                            IconTap(
                                icon = Icons.AutoMirrored.Rounded.QueueMusic,
                                label = "Queue",
                                onClick = { wakeNonce++; onOpenQueue() },
                                tint = ValenColors.Text2,
                                iconSize = 20.dp,
                            )
                        }
                    }
                }
            }

            BedsideSleepCorner(
                sleep = sleep,
                nowMs = nowMs,
                position = position,
                durationMs = durationMs,
                onClick = ::cycleSleep,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(bottom = Space.step1),
            )
        }

        // Quiet wake-on-touch top-right controls (respecting Bedside brightness dimmer)
        if (track != null) {
            val miniPlayer = LocalMiniPlayer.current
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = chrome.gutter - Space.step2, top = topBarTop)
                    .graphicsLayer { alpha = dimState.floatValue * transportAlphaState.value },
            ) {
                if (!chrome.compact && miniPlayer != null) {
                    IconTap(
                        icon = Icons.Rounded.PictureInPictureAlt,
                        label = if (miniPlayer.open) "Close mini player" else "Mini player",
                        onClick = { wakeNonce++; miniPlayer.toggle() },
                        tint = if (miniPlayer.open) ValenColors.Primary else ValenColors.Text2,
                        iconSize = 20.dp,
                    )
                }
                MoreButton(track = track, origin = MenuOrigin.Player, tint = ValenColors.Text, iconSize = 24.dp)
            }
        }

                BedsideDimPill(
            dimPill = dimPill,
            dimState = dimState,
            dragPosState = dragPosState,
        )
    }
}

@Composable
private fun BedsideProgressWire(
    position: State<Long>,
    durationMs: Long,
    modifier: Modifier = Modifier,
) {
    val primary = ValenColors.Primary
    val shownSecMs by remember(durationMs) {
        derivedStateOf { (position.value / 1_000L) * 1_000L }
    }
    Column(modifier = modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp),
        ) {
            val frac = if (durationMs > 0L) (position.value.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
            val r = CornerRadius(size.height / 2f, size.height / 2f)
            drawRoundRect(color = Color.White.copy(alpha = 0.12f), cornerRadius = r)
            if (frac > 0f) {
                drawRoundRect(
                    color = primary.copy(alpha = 0.78f),
                    size = Size(size.width * frac, size.height),
                    cornerRadius = r,
                )
            }
        }
        Spacer(Modifier.height(Space.step2))
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = formatTime(shownSecMs),
                style = timeStyle(),
                color = ValenColors.Text3,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (durationMs > 0L) "-" + formatTime((durationMs - shownSecMs).coerceAtLeast(0L)) else "0:00",
                style = timeStyle(),
                color = ValenColors.Text3,
            )
        }
    }
}

@Composable
private fun BedsideSleepCorner(
    sleep: SleepTimer?,
    nowMs: Long,
    position: State<Long>,
    durationMs: Long,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sleepFrac = when (sleep) {
        is SleepTimer.At -> {
            val left = (sleep.endsAt - nowMs).coerceAtLeast(0L)
            (left.toFloat() / (sleep.minutes * 60_000L).coerceAtLeast(1L)).coerceIn(0f, 1f)
        }
        SleepTimer.EndOfSong -> {
            val d = durationMs.coerceAtLeast(1L)
            ((d - position.value).coerceAtLeast(0L).toFloat() / d).coerceIn(0f, 1f)
        }
        null -> 0f
    }
    val sleepCenterText = when (sleep) {
        is SleepTimer.At -> {
            val left = (sleep.endsAt - nowMs).coerceAtLeast(0L)
            if (left < 60_000L) formatTime(left) else "${(left + 59_999) / 60_000}m"
        }
        SleepTimer.EndOfSong -> "End"
        null -> null
    }
    BedsideSleepRing(
        fraction = sleepFrac,
        active = sleep != null,
        label = sleepCenterText,
        onClick = onClick,
        modifier = modifier,
    )
}

@Composable
private fun BedsideDimPill(
    dimPill: Animatable<Float, *>,
    dimState: State<Float>,
    dragPosState: State<Offset>,
) {
    val showPill by remember { derivedStateOf { dimPill.value > 0.01f } }
    if (!showPill) return
    val pct by remember { derivedStateOf { (dimState.value * 100f).roundToInt() } }
    Box(
        modifier = Modifier
            .offset {
                val p = dragPosState.value
                IntOffset(
                    x = (p.x - 86.dp.toPx()).roundToInt().coerceAtLeast(16),
                    y = (p.y - 68.dp.toPx()).roundToInt().coerceAtLeast(24),
                )
            }
            .graphicsLayer {
                val pillP = dimPill.value
                val s = 0.55f + 0.45f * pillP
                scaleX = s
                scaleY = s
                alpha = pillP.coerceIn(0f, 1f)
            },
    ) {
        GlassSurface(
            shape = Radii.pillShape,
            corner = 24.dp,
        ) {
            Text(
                text = "Brightness $pct%",
                style = timeStyle(large = true).copy(fontWeight = FontWeight.SemiBold),
                color = ValenColors.Text,
                modifier = Modifier.padding(horizontal = Space.step4, vertical = 10.dp),
            )
        }
    }
}

/** 96dp draining ring tucked in the corner of Bedside mode: quiet moon when off, draining ring when set. */
@Composable
private fun BedsideSleepRing(
    fraction: Float,
    active: Boolean,
    label: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val src = rememberInteraction()
    val shown by animateFloatAsState(
        targetValue = if (active) fraction else 0f,
        animationSpec = Motion.standard(),
        label = "bedsideSleepDrain",
    )
    val trackCol = Color.White.copy(alpha = if (active) 0.14f else 0.08f)
    val primary = ValenColors.Primary

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(96.dp)
            .pressScale(src)
            .tap(onClick = onClick, shape = Radii.pillShape, source = src)
            .semantics {
                role = Role.Button
                contentDescription = if (label != null) "Sleep timer $label. Tap to change" else "Sleep timer off. Tap to set"
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(6.dp)) {
            val stroke = 3.5.dp.toPx()
            val inset = stroke / 2f
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(
                color = trackCol,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(stroke),
            )
            if (shown > 0.005f) {
                drawArc(
                    color = primary,
                    startAngle = -90f,
                    sweepAngle = 360f * shown,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Rounded.Bedtime,
                contentDescription = null,
                tint = if (active) ValenColors.Primary else ValenColors.Text3,
                modifier = Modifier.size(if (active) 18.dp else 22.dp),
            )
            if (label != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = label,
                    style = timeStyle().copy(fontWeight = FontWeight.SemiBold),
                    color = ValenColors.Text,
                    maxLines = 1,
                )
            }
        }
    }
}
