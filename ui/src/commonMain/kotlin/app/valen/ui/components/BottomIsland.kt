/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlin.math.roundToInt
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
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
import app.valen.ui.util.HapticCue
import app.valen.ui.util.LocalHaptics
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
    /** Tapping the already-selected tab (e.g. re-tap Search to focus the field). */
    onRetap: ((Route) -> Unit)? = null,
    /** Optional subtitle override (e.g. `"Desk Linux · Artist"` when mirroring a synced peer). */
    detailOverride: String? = null,
) {
    val reduced = LocalReducedMotion.current
    val flights = LocalFlights.current
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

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

    // Play a soft gulp haptic when a queued song drop lands inside the island.
    var seenLanded by remember { mutableStateOf(flights.landed) }
    LaunchedEffect(flights.landed) {
        if (flights.landed != seenLanded) {
            seenLanded = flights.landed
            haptics.play(HapticCue.GlassGulp)
        }
    }

    val swipe = rememberSwipe(
        canNext = track != null && canSkipNext,
        canPrevious = track != null && onPrevious != null,
        onNext = onNext,
        onPrevious = { onPrevious?.invoke() },
        song = track?.key.orEmpty(),
    )

    // Pulling the top half upward lifts and stretches the glass slightly before blooming into Stage.
    val pullUpPx = remember { Animatable(0f) }
    val pullCommitPx = with(density) { Motion.IslandPullCommit.toPx() }
    val pullFlingPx = with(density) { Motion.IslandPullFlingDp.dp.toPx() }
    val cOnOpen by rememberUpdatedState(onOpen)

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
                    val lifted = (pullUpPx.value / pullCommitPx.coerceAtLeast(1f)).coerceIn(0f, 1.35f)
                    scaleX = 1f + Motion.SwipeStretch * pulled - Motion.IslandPullStretchY * 0.35f * lifted
                    scaleY = 1f - Motion.SwipeStretch * Motion.IslandSwipeSquash * pulled + Motion.IslandPullStretchY * lifted
                    translationY = -pullUpPx.value * 0.42f
                    transformOrigin = if (lifted > 0.01f) {
                        TransformOrigin(0.5f, 1f)
                    } else {
                        TransformOrigin(if (swipe.offset.value < 0f) 1f else 0f, 0.35f)
                    }
                }
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(if (track != null) ValenColors.Background.copy(alpha = 0.24f) else Color.Transparent),
        ) {
            val zoneVisible by remember(shown != null) { derivedStateOf { shown != null && expand.value > 0.005f } }
            if (shown != null && zoneVisible) {
                Box(
                    contentAlignment = Alignment.TopCenter,
                    modifier = Modifier
                        .fillMaxWidth()
                        .layout { measurable, constraints ->
                            val e = expand.value.coerceAtLeast(0f)
                            val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = androidx.compose.ui.unit.Constraints.Infinity))
                            val h = (placeable.height * e).roundToInt().coerceAtLeast(0)
                            layout(placeable.width, h) { placeable.place(0, 0) }
                        }
                        .clipToBounds(),
                ) {
                    Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(if (track != null) ValenColors.Background.copy(alpha = 0.24f) else Color.Transparent),
        ) {
                        IslandPlayerRow(
                            track = shown,
                            detail = detailOverride ?: shown.artist,
                            isPlaying = isPlaying,
                            isBuffering = isBuffering,
                            canSkipNext = canSkipNext,
                            canSkipPrevious = onPrevious != null,
                            liked = liked,
                            swipe = swipe,
                            pullUpPx = pullUpPx,
                            pullCommitPx = pullCommitPx,
                            pullFlingPx = pullFlingPx,
                            flights = flights,
                            onOpen = {
                                haptics.play(HapticCue.GlassGulp)
                                cOnOpen()
                            },
                            onToggle = onToggle,
                            onNext = onNext,
                            onToggleLike = onToggleLike,
                            modifier = Modifier.graphicsLayer {
                                val e = expand.value.coerceAtLeast(0f)
                                val clamped = e.coerceIn(0f, 1f)
                                alpha = ((e - 0.28f) / 0.57f).coerceIn(0f, 1f)
                                translationY = (1f - clamped) * 8.dp.toPx()
                            },
                        )
                        IslandSeam(
                            positionMs = positionMs,
                            durationMs = durationMs,
                            isPlaying = isPlaying,
                            isBuffering = isBuffering,
                            tones = tones,
                            expand = { expand.value.coerceIn(0f, 1f) },
                        )
                    }
                }
            }
            BottomNavRow(current = current, onNavigate = onNavigate, onRetap = onRetap)
        }
    }
}

@Composable
private fun IslandPlayerRow(
    track: Track,
    detail: String,
    isPlaying: Boolean,
    isBuffering: Boolean,
    canSkipNext: Boolean,
    canSkipPrevious: Boolean,
    liked: Boolean,
    swipe: MiniSwipe,
    pullUpPx: Animatable<Float, *>,
    pullCommitPx: Float,
    pullFlingPx: Float,
    flights: Flights,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onToggleLike: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val cOnOpen by rememberUpdatedState(onOpen)

    val committed by remember { derivedStateOf { swipe.commitProgress(swipe.width) >= 1f } }
    var wasCommitted by remember { mutableStateOf(false) }
    LaunchedEffect(committed) {
        if (committed && !wasCommitted) haptics.play(HapticCue.GlassSnap)
        wasCommitted = committed
    }

    val pullLipReady by remember(pullCommitPx) { derivedStateOf { pullUpPx.value >= pullCommitPx } }
    val pullProgress by remember(pullCommitPx) {
        derivedStateOf { (pullUpPx.value / pullCommitPx.coerceAtLeast(1f)).coerceIn(0f, 1f) }
    }
    val pullCueColor by animateColorAsState(
        targetValue = if (pullLipReady) ValenColors.Primary else ValenColors.Text2,
        animationSpec = Motion.press(),
        label = "pullCueColor",
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = Layout.islandPlayerHeight)
            .clipToBounds()
            .flightDoor(flights)
            .onSizeChanged { swipe.width = it.width.toFloat() }
            .pointerInput(swipe, pullCommitPx, pullFlingPx, reduced) {
                val slop = viewConfiguration.touchSlop
                val tracker = VelocityTracker()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    tracker.resetTracking()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    var totalX = 0f
                    var totalY = 0f
                    var axis = 0 // 0 = undecided, 1 = horizontal skip, 2 = vertical pull-up
                    var pullCrossed = false
                    var bumped = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            when (axis) {
                                1 -> swipe.release(tracker.calculateVelocity().x)
                                2 -> {
                                    val vy = tracker.calculateVelocity().y
                                    val open = pullUpPx.value >= pullCommitPx || vy <= -pullFlingPx
                                    scope.launch {
                                        pullUpPx.animateTo(0f, if (reduced) Motion.fade() else Motion.liquid())
                                    }
                                    if (open) cOnOpen()
                                }
                            }
                            break
                        }
                        val delta = change.positionChange()
                        if (delta == Offset.Zero) continue
                        tracker.addPosition(change.uptimeMillis, change.position)
                        totalX += delta.x
                        totalY += delta.y
                        if (axis == 0) {
                            if (abs(totalX) > slop && abs(totalX) >= abs(totalY) * 1.15f) {
                                axis = 1
                                swipe.start()
                            } else if (totalY < -slop && abs(totalY) > abs(totalX) * 1.2f) {
                                axis = 2
                            }
                        }
                        when (axis) {
                            1 -> {
                                change.consume()
                                val blocked = (totalX < 0f && !canSkipNext) || (totalX > 0f && !canSkipPrevious)
                                if (blocked && !bumped && abs(totalX) > slop * 2.2f) {
                                    bumped = true
                                    haptics.play(HapticCue.Bump)
                                }
                                swipe.drag(delta.x)
                            }
                            2 -> {
                                change.consume()
                                val raw = (-totalY).coerceAtLeast(0f)
                                val eased = if (raw <= pullCommitPx) raw else pullCommitPx + (raw - pullCommitPx) * 0.35f
                                val clamped = eased.coerceAtMost(pullCommitPx * 1.45f)
                                if (!pullCrossed && clamped >= pullCommitPx) {
                                    pullCrossed = true
                                    haptics.play(HapticCue.GlassSnap)
                                } else if (pullCrossed && clamped < pullCommitPx * 0.85f) {
                                    pullCrossed = false
                                }
                                scope.launch { pullUpPx.snapTo(clamped) }
                            }
                        }
                    }
                }
            },
    ) {
        // State-driven pull-up cue: appears only while the user drags upward to open the stage.
        if (pullProgress > 0.08f) {
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowUp,
                contentDescription = null,
                tint = pullCueColor,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 1.dp)
                    .size(16.dp)
                    .graphicsLayer {
                        alpha = ((pullProgress - 0.08f) / 0.45f).coerceIn(0f, 1f)
                        translationY = (1f - pullProgress) * 4.dp.toPx()
                    },
            )
        }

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
            val peekTint by animateColorAsState(
                targetValue = if (committed) ValenColors.Primary else ValenColors.Text2,
                animationSpec = Motion.press(),
                label = "peekTint",
            )
            val commitPop by animateFloatAsState(
                targetValue = if (committed && !reduced) 1.18f else 1f,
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

        val openMenu = rememberSongMenuOpener(track, MenuOrigin.Player)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = Space.step3, end = Space.step1, top = Space.step2, bottom = Space.step2),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = Layout.hitTarget)
                    .graphicsLayer {
                        translationX = swipe.offset.value
                        alpha = 1f - 0.85f * swipe.reach(swipe.width * 0.6f)
                    }
                    .semantics {
                        contentDescription = "Open Now Playing: ${track.title} by $detail"
                    }
                    .tap(
                        onClick = onOpen,
                        shape = Radii.rowShape,
                        onLongClick = {
                            haptics.play(HapticCue.PaperLift)
                            openMenu()
                        },
                    )
                    .padding(end = Space.step1),
            ) {
                PlayerCover(url = track.artworkUrl, size = 38.dp, playing = isPlaying)
                SongLines(
                    track = track,
                    detail = detail,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = Space.step2),
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.graphicsLayer {
                    alpha = (1f - swipe.reach(swipe.width * 0.45f) * 1.4f).coerceIn(0f, 1f)
                },
            ) {
                androidx.compose.runtime.key(track.key) {
                    LiquidHeart(liked = liked, onToggle = onToggleLike, iconSize = 19.dp)
                }
                if (isBuffering) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(Layout.hitTarget)) {
                        LiquidWait(modifier = Modifier.size(20.dp))
                    }
                } else {
                    val playSource = rememberInteraction()
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(Layout.hitTarget)
                            .pressScale(playSource)
                            .tap(
                                onClick = {
                                    haptics.play(HapticCue.GlassTap)
                                    onToggle()
                                },
                                shape = CircleShape,
                                source = playSource,
                            ),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(ValenColors.Primary),
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (isPlaying) "Pause" else "Play",
                                tint = ValenColors.OnPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
                SkipTap(
                    icon = Icons.Rounded.SkipNext,
                    label = "Next",
                    onClick = onNext,
                    forward = true,
                    enabled = canSkipNext,
                    tint = ValenColors.Text2,
                    iconSize = 22.dp,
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
    isBuffering: Boolean,
    tones: ArtworkTones?,
    expand: () -> Float,
) {
    val reduced = LocalReducedMotion.current
    val wallVisible = app.valen.ui.LocalWallVisible.current
    val initialProgress = if (durationMs > 0L) (positionMs().toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val paint = remember { Animatable(initialProgress) }
    val runs = rememberCoroutineScope()
    val run = remember { arrayOfNulls<Job>(1) }
    LaunchedEffect(durationMs, reduced, wallVisible) {
        if (!wallVisible) return@LaunchedEffect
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

    // Stepped buffering droplet along the seam — only ticks while actively buffering and visible.
    var bufferPhase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(isBuffering, reduced, wallVisible) {
        if (!isBuffering || reduced || !wallVisible) {
            bufferPhase = 0f
            return@LaunchedEffect
        }
        while (true) {
            delay(45L)
            bufferPhase = (bufferPhase + 0.045f) % 1f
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
        if (size.width <= 1f || size.height <= 0f) return@Canvas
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
        if (isBuffering && !reduced && e > 0.25f) {
            val bandW = (size.width * 0.28f).coerceAtLeast(1f)
            val startX = (size.width + bandW) * bufferPhase - bandW
            val track = size.height
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    0f to Color.Transparent,
                    0.5f to bar.copy(alpha = 0.85f),
                    1f to Color.Transparent,
                    startX = startX,
                    endX = startX + bandW,
                ),
                topLeft = Offset(startX.coerceAtLeast(0f), 0f),
                size = Size(bandW.coerceAtMost(size.width), track),
                cornerRadius = CornerRadius(track / 2f, track / 2f),
            )
            return@Canvas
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
            val tipRadius = track / 2f * (1f + Motion.BeadSwell * bead + if (isPlaying) 0.25f else 0f)
            drawCircle(
                color = if (isPlaying) ValenColors.GlassSpecular.copy(alpha = 0.75f * playAlpha) else ink,
                radius = tipRadius,
                center = Offset(reach - track / 2f, size.height / 2f),
            )
        }
    }
}
