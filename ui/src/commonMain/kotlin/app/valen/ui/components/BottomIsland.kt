/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlin.math.roundToInt
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import app.valen.core.Track
import app.valen.ui.Route
import app.valen.ui.artwork.ArtworkTones
import app.valen.ui.menu.LiquidHeart
import app.valen.ui.menu.MenuOrigin
import app.valen.ui.menu.rememberSongMenuOpener
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * The phone's unified bottom island: one liquid-glass shell holding the playing song above a
 * running-paint progress seam and the tab bar below. When nothing is queued it settles cleanly
 * down to the tab capsule alone; when playback starts it blooms upward into two zones.
 *
 * Swiping the top half left or right stretches the glass toward the finger, reveals the skip
 * direction underneath, and switches tracks; adding a song to the queue drops into the player
 * zone and makes the whole island gulp.
 */
@Composable
fun BottomIsland(
    current: Route,
    onNavigate: (Route) -> Unit,
    track: Track?,
    isPlaying: Boolean,
    isBuffering: Boolean,
    canSkipNext: Boolean,
    liked: Boolean,
    positionMs: () -> Long,
    durationMs: Long,
    tones: ArtworkTones?,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onToggleLike: () -> Unit,
    modifier: Modifier = Modifier,
    /** Swiped right: the song before. Without it only a swipe left (next) is taken. */
    onPrevious: (() -> Unit)? = null,
) {
    val reduced = LocalReducedMotion.current
    val flights = LocalFlights.current

    var last by remember { mutableStateOf(track) }
    if (track != null) last = track
    val shown = track ?: last

    val expand = remember { Animatable(if (track != null) 1f else 0f) }
    var hadTrack by remember { mutableStateOf(track != null) }
    LaunchedEffect(track != null, reduced) {
        val has = track != null
        if (has == hadTrack) {
            expand.snapTo(if (has) 1f else 0f)
            return@LaunchedEffect
        }
        hadTrack = has
        if (has) {
            expand.animateTo(1f, if (reduced) Motion.fade() else Motion.bloom())
        } else {
            expand.animateTo(0f, if (reduced) Motion.fade() else Motion.exit())
        }
    }

    val swipe = rememberSwipe(
        canNext = track != null && canSkipNext,
        canPrevious = track != null && onPrevious != null,
        onNext = onNext,
        onPrevious = { onPrevious?.invoke() },
        song = track?.key.orEmpty(),
    )

    val islandShape = remember { RoundedCornerShape(Layout.islandCorner) }
    val targetTint = if (track != null && tones != null) tones.chrome else Color.Transparent
    val tint by animateColorAsState(targetTint, Motion.tint(), label = "islandTint")

    GlassSurface(
        shape = islandShape,
        corner = Layout.islandCorner,
        tint = tint,
        sweepKey = track?.key,
        orbit = track != null && isPlaying,
        gulpKey = flights.landed,
        modifier = modifier
            .widthIn(max = Layout.islandMaxWidth)
            .fillMaxWidth()
            .graphicsLayer {
                if (track != null || expand.value > 0.005f) {
                    val pulled = swipe.reach(size.width)
                    scaleX = 1f + Motion.SwipeStretch * pulled
                    scaleY = 1f - Motion.SwipeStretch * Motion.IslandSwipeSquash * pulled
                    transformOrigin = TransformOrigin(if (swipe.offset.value < 0f) 1f else 0f, 0.35f)
                }
            },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            val playerZoneHeight = Layout.islandPlayerHeight + Layout.islandSeamHeight
            val zoneVisible by remember(shown != null) { derivedStateOf { shown != null && expand.value > 0.005f } }
            if (shown != null && zoneVisible) {
                Box(
                    contentAlignment = Alignment.TopCenter,
                    modifier = Modifier
                        .fillMaxWidth()
                        .layout { measurable, constraints ->
                            val e = expand.value.coerceAtLeast(0f)
                            val h = (playerZoneHeight.toPx() * e).roundToInt().coerceAtLeast(0)
                            val placeable = measurable.measure(constraints.copy(minHeight = h, maxHeight = h))
                            layout(placeable.width, h) { placeable.place(0, 0) }
                        }
                        .clipToBounds(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .requiredHeight(playerZoneHeight),
                    ) {
                        IslandPlayerRow(
                            track = shown,
                            isPlaying = isPlaying,
                            isBuffering = isBuffering,
                            canSkipNext = canSkipNext,
                            canSkipPrevious = onPrevious != null,
                            liked = liked,
                            swipe = swipe,
                            flights = flights,
                            onOpen = onOpen,
                            onToggle = onToggle,
                            onNext = onNext,
                            onToggleLike = onToggleLike,
                            modifier = Modifier.graphicsLayer {
                                val e = expand.value.coerceAtLeast(0f)
                                val clamped = e.coerceIn(0f, 1f)
                                alpha = ((e - 0.28f) / 0.57f).coerceIn(0f, 1f)
                                translationY = (1f - clamped) * 10.dp.toPx()
                            },
                        )
                        IslandSeam(
                            positionMs = positionMs,
                            durationMs = durationMs,
                            isPlaying = isPlaying,
                            tones = tones,
                            expand = { expand.value.coerceIn(0f, 1f) },
                        )
                    }
                }
            }
            BottomNavRow(current = current, onNavigate = onNavigate)
        }
    }
}

@Composable
private fun IslandPlayerRow(
    track: Track,
    isPlaying: Boolean,
    isBuffering: Boolean,
    canSkipNext: Boolean,
    canSkipPrevious: Boolean,
    liked: Boolean,
    swipe: MiniSwipe,
    flights: Flights,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onToggleLike: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(Layout.islandPlayerHeight)
            .clipToBounds()
            .flightDoor(flights)
            .onSizeChanged { swipe.width = it.width.toFloat() }
            .then(swipe.gesture),
    ) {
        val peekDir by remember(canSkipNext, canSkipPrevious) {
            derivedStateOf {
                val off = swipe.offset.value
                when {
                    off < -2f && canSkipNext -> 1
                    off > 2f && canSkipPrevious -> -1
                    else -> 0
                }
            }
        }
        if (peekDir != 0) {
            val forwardPeek = peekDir > 0
            val committed by remember { derivedStateOf { swipe.commitProgress(swipe.width) >= 1f } }
            val peekTint by animateColorAsState(
                targetValue = if (committed) ValenColors.Primary else ValenColors.Text2,
                animationSpec = Motion.press(),
                label = "peekTint",
            )
            val commitPop by animateFloatAsState(
                targetValue = if (committed && !reduced) 1.16f else 1f,
                animationSpec = Motion.squish(),
                label = "peekPop",
            )
            Icon(
                imageVector = if (forwardPeek) Icons.Rounded.SkipNext else Icons.Rounded.SkipPrevious,
                contentDescription = null,
                tint = peekTint,
                modifier = Modifier
                    .align(if (forwardPeek) Alignment.CenterEnd else Alignment.CenterStart)
                    .padding(horizontal = Space.step5)
                    .size(24.dp)
                    .graphicsLayer {
                        val progress = swipe.commitProgress(swipe.width)
                        val peekAlpha = ((progress - 0.16f) / 0.54f).coerceIn(0f, 1f)
                        val peekScale = (0.68f + 0.32f * progress.coerceIn(0f, 1f)) * commitPop
                        alpha = peekAlpha
                        scaleX = peekScale
                        scaleY = peekScale
                    },
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxSize()
                .padding(start = Space.step4, end = Space.step2),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .graphicsLayer {
                        translationX = swipe.offset.value
                        alpha = 1f - 0.85f * swipe.reach(swipe.width * 0.6f)
                    }
                    .tap(
                        onClick = onOpen,
                        shape = Radii.rowShape,
                        onLongClick = rememberSongMenuOpener(track, MenuOrigin.Player),
                    )
                    .padding(end = Space.step1),
            ) {
                PlayerCover(url = track.artworkUrl, size = 40.dp, playing = isPlaying)
                SongLines(
                    track = track,
                    detail = track.artist,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = Space.step3),
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.graphicsLayer {
                    alpha = (1f - swipe.reach(swipe.width * 0.45f) * 1.4f).coerceIn(0f, 1f)
                },
            ) {
                androidx.compose.runtime.key(track.key) {
                    LiquidHeart(liked = liked, onToggle = onToggleLike, iconSize = 20.dp)
                }
                if (isBuffering) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(Layout.hitTarget)) {
                        LiquidWait(modifier = Modifier.size(20.dp))
                    }
                } else {
                    PlayToggle(isPlaying = isPlaying, onToggle = onToggle, iconSize = 28.dp, size = Layout.hitTarget)
                }
                SkipTap(
                    icon = Icons.Rounded.SkipNext,
                    label = "Next",
                    onClick = onNext,
                    forward = true,
                    enabled = canSkipNext,
                    iconSize = 24.dp,
                    size = Layout.hitTarget,
                )
            }
        }
    }
}

@Composable
private fun IslandSeam(
    positionMs: () -> Long,
    durationMs: Long,
    isPlaying: Boolean,
    tones: ArtworkTones?,
    expand: () -> Float,
) {
    val reduced = LocalReducedMotion.current
    val initialProgress = if (durationMs > 0L) (positionMs().toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val paint = remember { Animatable(initialProgress) }
    val runs = rememberCoroutineScope()
    val run = remember { arrayOfNulls<Job>(1) }
    LaunchedEffect(durationMs, reduced) {
        snapshotFlow {
            if (durationMs > 0L) (positionMs().toFloat() / durationMs).coerceIn(0f, 1f) else 0f
        }.collect { progress ->
            val running = run[0]?.isActive == true
            when {
                reduced -> {
                    run[0]?.cancel()
                    paint.snapTo(progress)
                }
                running && abs(progress - paint.targetValue) <= Motion.RunFrom -> Unit
                abs(progress - paint.value) > Motion.RunFrom || running -> run[0] = runs.launch {
                    paint.animateTo(progress, Motion.run())
                    val latest = if (durationMs > 0L) (positionMs().toFloat() / durationMs).coerceIn(0f, 1f) else 0f
                    paint.snapTo(latest)
                }
                else -> paint.snapTo(progress)
            }
        }
    }

    val bar by animateColorAsState(tones?.bright ?: ValenColors.Primary, Motion.tint(), label = "islandBar")
    val playAlpha by animateFloatAsState(
        targetValue = if (isPlaying) 1f else Motion.SeamPausedAlpha,
        animationSpec = Motion.standard(),
        label = "islandSeamAlpha",
    )

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Space.step4)
            .height(Layout.islandSeamHeight)
            .graphicsLayer(),
    ) {
        val e = expand()
        val hairlineW = size.width * e
        if (hairlineW > 0f) {
            val hairH = 1.dp.toPx()
            val left = (size.width - hairlineW) / 2f
            drawRoundRect(
                color = ValenColors.Hairline,
                topLeft = Offset(left, (size.height - hairH) / 2f),
                size = Size(hairlineW, hairH),
                cornerRadius = CornerRadius(hairH / 2f, hairH / 2f),
            )
        }
        val shown = paint.value.coerceIn(0f, 1f)
        val filled = size.width * shown
        if (filled > 0f && e > 0.25f) {
            val track = size.height
            val reach = filled.coerceAtLeast(track)
            val ink = bar.copy(alpha = bar.alpha * playAlpha * ((e - 0.25f) / 0.75f).coerceIn(0f, 1f))
            val corner = CornerRadius(track / 2f, track / 2f)
            drawRoundRect(
                color = ink,
                topLeft = Offset(0f, 0f),
                size = Size(reach, track),
                cornerRadius = corner,
            )
            val bead = (abs(paint.velocity) / Motion.BeadSpeed).coerceIn(0f, 1f)
            if (bead > 0.02f) {
                drawCircle(
                    color = ink,
                    radius = track / 2f * (1f + Motion.BeadSwell * bead),
                    center = Offset(reach - track / 2f, size.height / 2f),
                )
            }
        }
    }
}
