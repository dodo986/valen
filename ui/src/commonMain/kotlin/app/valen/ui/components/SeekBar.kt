/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.util.lerp
import androidx.compose.material3.MaterialTheme
import androidx.compose.animation.core.tween
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.valen.core.AbLoop
import app.valen.core.PodcastBookmark
import app.valen.core.SponsorSegment
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import app.valen.ui.theme.timeStyle
import app.valen.ui.util.formatTime
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Position on the stage: a thick white rail that grows under a pointer or a finger, the time
 * elapsed on the left and the time left, counting down, on the right. There is no thumb; the end
 * of the fill is the handle. A pointer resting on the rail turns the times into where a click
 * would land, in full white, and they ease back when it leaves.
 */
@Composable
fun SeekBar(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    live: Boolean = false,
    abLoop: AbLoop? = null,
    sponsorSegments: List<SponsorSegment> = emptyList(),
    bookmarks: List<PodcastBookmark> = emptyList(),
    onOpenAbLoop: (() -> Unit)? = null,
) {
    val latest by rememberUpdatedState(positionMs)
    SeekBar(
        positionMs = { latest },
        durationMs = durationMs,
        onSeek = onSeek,
        modifier = modifier,
        enabled = enabled,
        live = live,
        abLoop = abLoop,
        sponsorSegments = sponsorSegments,
        bookmarks = bookmarks,
        onOpenAbLoop = onOpenAbLoop,
    )
}

@Composable
fun SeekBar(
    positionMs: () -> Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    live: Boolean = false,
    abLoop: AbLoop? = null,
    sponsorSegments: List<SponsorSegment> = emptyList(),
    bookmarks: List<PodcastBookmark> = emptyList(),
    onOpenAbLoop: (() -> Unit)? = null,
) {
    val seek = rememberSeekState(positionMs, durationMs)
    Column(modifier = modifier.fillMaxWidth()) {
        ProgressRail(
            valueProvider = { if (live) 1f else seek.fraction },
            enabled = !live && enabled && durationMs > 0L,
            onScrub = { seek.scrub = it },
            onCommit = { seek.commit(it, onSeek) },
            onHover = { seek.hover = it },
            rest = 6.dp,
            active = 10.dp,
            // Scrubbing raises a drop of the paint with the time in it.
            drop = { fraction -> formatTime((fraction * durationMs).toLong()) },
            abLoop = if (live) null else abLoop,
            sponsorSegments = if (live) emptyList() else sponsorSegments,
            bookmarks = if (live) emptyList() else bookmarks,
            onOpenAbLoop = onOpenAbLoop,
            durationMs = durationMs,
        )
        val tone by animateColorAsState(if (seek.previewing) ValenColors.Text else ValenColors.Text2, Motion.press(), label = "seekTimes")
        val shownSecondMs by remember(durationMs, live) {
            derivedStateOf {
                val raw = if (live) positionMs().coerceAtLeast(0L) else seek.shownMs
                (raw / 1000L) * 1000L
            }
        }
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = formatTime(shownSecondMs),
                style = timeStyle(large = true),
                color = tone,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = when {
                    live -> "Live"
                    durationMs > 0L -> "-" + formatTime((durationMs - shownSecondMs).coerceAtLeast(0L))
                    else -> formatTime(0L)
                },
                style = timeStyle(large = true),
                color = if (live) ValenColors.Primary else tone,
            )
        }
    }
}

/**
 * Position inside the floating player: elapsed, a thin rail, total. All on one line, because the
 * dock has one line to give.
 */
@Composable
fun InlineSeek(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    showTimes: Boolean = true,
) {
    val latest by rememberUpdatedState(positionMs)
    InlineSeek(positionMs = { latest }, durationMs = durationMs, onSeek = onSeek, modifier = modifier, showTimes = showTimes)
}

@Composable
fun InlineSeek(
    positionMs: () -> Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    showTimes: Boolean = true,
) {
    val seek = rememberSeekState(positionMs, durationMs)
    val tone by animateColorAsState(if (seek.previewing) ValenColors.Text else ValenColors.Text2, Motion.press(), label = "dockTimes")
    val shownSecondMs by remember(durationMs) { derivedStateOf { (seek.shownMs / 1000L) * 1000L } }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.step3),
        modifier = modifier,
    ) {
        if (showTimes) {
            Text(
                text = formatTime(shownSecondMs),
                style = timeStyle(),
                color = tone,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(min = 30.dp),
            )
        }
        ProgressRail(
            valueProvider = { seek.fraction },
            enabled = durationMs > 0L,
            onScrub = { seek.scrub = it },
            onCommit = { seek.commit(it, onSeek) },
            onHover = if (showTimes) ({ seek.hover = it }) else null,
            modifier = Modifier.weight(1f),
            rest = 4.dp,
            active = 6.dp,
        )
        if (showTimes) {
            Text(
                text = formatTime(durationMs),
                style = timeStyle(),
                color = ValenColors.Text2,
                modifier = Modifier.widthIn(min = 30.dp),
            )
        }
    }
}

/**
 * What a seek rail shows: the song's place, a drag's preview, a resting pointer's preview, and —
 * between letting go and the player reporting the new place — the place asked for, so the rail
 * never flicks back to where it was first.
 */
private class SeekState(
    private val position: () -> Long,
    private val duration: () -> Long,
) {
    var scrub by mutableStateOf<Float?>(null)

    /** Where the pointer is over the rail, and whether it has rested there long enough to preview. */
    var hover by mutableStateOf<Float?>(null)
    var rested by mutableStateOf(false)

    /** The place asked for by the last seek, until the player reports it. */
    var held by mutableStateOf<Long?>(null)

    private val placeMs: Long
        get() = held?.takeIf { abs(position() - it) > Motion.SeekNearMs } ?: position()

    private val preview: Float?
        get() = scrub ?: hover?.takeIf { rested }

    val fraction: Float
        get() {
            val d = duration()
            return scrub ?: if (d > 0L) (placeMs.toFloat() / d).coerceIn(0f, 1f) else 0f
        }

    /** A drag, or a pointer resting on the rail: the times say where that would be. */
    val previewing: Boolean
        get() = preview != null

    val shownMs: Long
        get() {
            val d = duration()
            val at = preview
            return if (at != null && d > 0L) (at * d).toLong() else placeMs
        }

    fun commit(fraction: Float, onSeek: (Long) -> Unit) {
        scrub = null
        val d = duration()
        if (d > 0L) {
            val at = (fraction * d).toLong()
            held = at
            onSeek(at)
        }
    }
}

@Composable
private fun rememberSeekState(positionMs: () -> Long, durationMs: Long): SeekState {
    val position by rememberUpdatedState(positionMs)
    val duration by rememberUpdatedState(durationMs)
    val state = remember { SeekState({ position() }, { duration }) }
    // The pointer has to rest a moment before the times change: crossing the rail changes nothing.
    val over = state.hover != null
    LaunchedEffect(over) {
        state.rested = false
        if (over) {
            delay(Motion.PreviewHoverMs)
            state.rested = true
        }
    }
    // Let go of the asked-for place once the player is there, or after a while regardless.
    val at = state.held
    LaunchedEffect(at) {
        if (at == null) return@LaunchedEffect
        snapshotFlow { position() }.collect { pos ->
            if (abs(pos - at) <= Motion.SeekNearMs) state.held = null
        }
    }
    LaunchedEffect(at) {
        if (at == null) return@LaunchedEffect
        delay(Motion.SeekHoldMs)
        state.held = null
    }
    return state
}

/**
 * The one rail behind seek and volume. It reports every drag frame through [onScrub] and the
 * final value through [onCommit], so a caller can preview without writing anything until release.
 * [rest] thick normally, [active] under a pointer or while dragging.
 *
 * It is painted, not slid: when the value jumps (a tap further on, a new song) the paint runs to
 * its new place on the run spring, a bead gathering at its head while it runs, rather than
 * teleporting; a song's steady ticks and a drag follow exactly. A pointer resting on it lights the
 * track up to where it would land; [onHover] is told where that is.
 */
@Composable
internal fun ProgressRail(
    value: Float,
    enabled: Boolean,
    onScrub: (Float?) -> Unit,
    onCommit: (Float) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 28.dp,
    rest: Dp = 4.dp,
    active: Dp = 6.dp,
    onHover: ((Float?) -> Unit)? = null,
    /** While dragged, a drop of paint rises above the finger with this label in it (the stage). */
    drop: ((Float) -> String)? = null,
    abLoop: AbLoop? = null,
    sponsorSegments: List<SponsorSegment> = emptyList(),
    bookmarks: List<PodcastBookmark> = emptyList(),
    onOpenAbLoop: (() -> Unit)? = null,
    durationMs: Long = 0L,
) {
    val latest by rememberUpdatedState(value)
    ProgressRail(
        valueProvider = { latest },
        enabled = enabled,
        onScrub = onScrub,
        onCommit = onCommit,
        modifier = modifier,
        height = height,
        rest = rest,
        active = active,
        onHover = onHover,
        drop = drop,
        abLoop = abLoop,
        sponsorSegments = sponsorSegments,
        bookmarks = bookmarks,
        onOpenAbLoop = onOpenAbLoop,
        durationMs = durationMs,
    )
}

@Composable
internal fun ProgressRail(
    valueProvider: () -> Float,
    enabled: Boolean,
    onScrub: (Float?) -> Unit,
    onCommit: (Float) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 28.dp,
    rest: Dp = 4.dp,
    active: Dp = 6.dp,
    onHover: ((Float?) -> Unit)? = null,
    /** While dragged, a drop of paint rises above the finger with this label in it (the stage). */
    drop: ((Float) -> String)? = null,
    abLoop: AbLoop? = null,
    sponsorSegments: List<SponsorSegment> = emptyList(),
    bookmarks: List<PodcastBookmark> = emptyList(),
    onOpenAbLoop: (() -> Unit)? = null,
    durationMs: Long = 0L,
) {
    // Pointer handlers outlive recompositions. In particular, a song change replaces the
    // callback that converts the fraction to milliseconds using that song's duration.
    val currentOnScrub by rememberUpdatedState(onScrub)
    val currentOnCommit by rememberUpdatedState(onCommit)
    val currentOnHover by rememberUpdatedState(onHover)
    val currentAbLoop by rememberUpdatedState(abLoop)
    val currentDurationMs by rememberUpdatedState(durationMs)
    val currentOnOpenAbLoop by rememberUpdatedState(onOpenAbLoop)
    val reduced = LocalReducedMotion.current
    val haptics = app.valen.ui.util.LocalHaptics.current
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableStateOf(valueProvider()) }
    val source = rememberInteraction()
    val hovered by source.collectIsHoveredAsState()
    val trackHeight by animateDpAsState(
        targetValue = if (enabled && (dragging || hovered)) active else rest,
        animationSpec = Motion.standard(),
        label = "railHeight",
    )
    // Where a resting pointer would put it, and how lit that part of the track is.
    var pointerActive by remember { mutableStateOf(false) }
    val pointerAtRef = remember { arrayOfNulls<Float>(1) }
    val lastPointerRef = remember { floatArrayOf(0f) }
    val ghostState = animateFloatAsState(
        targetValue = if (enabled && pointerActive && !dragging) 1f else 0f,
        animationSpec = Motion.standard(),
        label = "railGhost",
    )

    // The paint: exact while it follows, a run on the run spring when it jumps. A run lives
    // in its own job, so the song's steady ticks (four a second) never restart it: it lands where
    // it was sent and then takes the latest place, a tick at most away.
    val paint = remember { Animatable(valueProvider()) }
    val runs = rememberCoroutineScope()
    val run = remember { arrayOfNulls<Job>(1) }
    LaunchedEffect(dragging, reduced) {
        snapshotFlow { valueProvider() }.collect { value ->
            val running = run[0]?.isActive == true
            when {
                dragging || reduced -> {
                    run[0]?.cancel()
                    paint.snapTo(value)
                }
                running && abs(value - paint.targetValue) <= Motion.RunFrom -> Unit
                abs(value - paint.value) > Motion.RunFrom || running -> run[0] = runs.launch {
                    paint.animateTo(value, Motion.run())
                    paint.snapTo(valueProvider())
                }
                else -> paint.snapTo(value)
            }
        }
    }

    fun fractionOf(x: Float, width: Int): Float =
        if (width <= 0) 0f else (x / width).coerceIn(0f, 1f)

    // The drop: up while dragged (blooming out of the rail), its body following the finger on
    // the droplet's slow spring while its neck stays on the paint's head.
    val measurer = rememberTextMeasurer()
    val dropStyle = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum", color = ValenColors.OnPrimary)
    val abLabelStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = 8.sp,
        lineHeight = 9.sp,
        fontWeight = FontWeight.SemiBold,
        color = Color(0xFF1A1816),
    )
    val abLabelA = remember(measurer, abLabelStyle) { measurer.measure("A", abLabelStyle) }
    val abLabelB = remember(measurer, abLabelStyle) { measurer.measure("B", abLabelStyle) }
    val dropUp = remember { Animatable(0f) }
    val dropAt = remember { androidx.compose.runtime.mutableFloatStateOf(valueProvider()) }
    val neckPath = remember { Path() }
    val cachedDropText = remember(dropStyle) { arrayOfNulls<String>(1) }
    val cachedDropLayout = remember(dropStyle) { arrayOfNulls<androidx.compose.ui.text.TextLayoutResult>(1) }
    val showDrop = drop != null && dragging && !reduced
    val target by rememberUpdatedState(dragValue)
    LaunchedEffect(showDrop) {
        if (showDrop) {
            dropAt.floatValue = dragValue
            dropUp.animateTo(1f, Motion.bloom())
        } else {
            dropUp.animateTo(0f, tween(Motion.ExitMs, easing = Motion.Exit))
        }
    }
    // The body follows on the slow droplet spring, stepped on the display's frames while dragged
    // (an animation restarted on every pointer move never got going).
    LaunchedEffect(showDrop) {
        if (!showDrop) return@LaunchedEffect
        val trail = Motion.liquidTrail<Float>()
        var velocity = 0f
        var last = -1L
        while (true) {
            androidx.compose.runtime.withFrameNanos { now ->
                if (last < 0L) last = now
                var left = ((now - last) / 1_000_000_000f).coerceAtMost(0.25f)
                last = now
                var x = dropAt.floatValue
                while (left > 0f) {
                    val dt = minOf(left, 0.004f)
                    left -= dt
                    val pull = -trail.stiffness * (x - target) - 2f * trail.dampingRatio * kotlin.math.sqrt(trail.stiffness) * velocity
                    velocity += pull * dt
                    x += velocity * dt
                }
                dropAt.floatValue = x
            }
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .hoverable(source, enabled)
            .then(
                if (!enabled) Modifier else Modifier
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull() ?: continue
                                if (change.type != PointerType.Mouse && change.type != PointerType.Touch) continue
                                val at = if (event.type == PointerEventType.Exit || (change.type == PointerType.Touch && !change.pressed)) {
                                    null
                                } else {
                                    fractionOf(change.position.x, size.width)
                                }
                                if (at != null) lastPointerRef[0] = at
                                val active = at != null
                                if (pointerActive != active) pointerActive = active
                                if (at != pointerAtRef[0]) {
                                    pointerAtRef[0] = at
                                    currentOnHover?.invoke(at)
                                }
                            }
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            val loopNow = currentAbLoop
                            val durNow = currentDurationMs
                            val openLoop = currentOnOpenAbLoop
                            if (loopNow != null && durNow > 0L && openLoop != null) {
                                val hitPx = 14.dp.toPx()
                                val ax = loopNow.startMs?.let { (it.toFloat() / durNow).coerceIn(0f, 1f) * size.width }
                                val bx = loopNow.endMs?.let { (it.toFloat() / durNow).coerceIn(0f, 1f) * size.width }
                                val hitFlag = (ax != null && abs(offset.x - ax) <= hitPx) ||
                                    (bx != null && abs(offset.x - bx) <= hitPx)
                                if (hitFlag) {
                                    haptics.play(app.valen.ui.util.HapticCue.PaperTick)
                                    openLoop()
                                    return@detectTapGestures
                                }
                            }
                            val fraction = fractionOf(offset.x, size.width)
                            haptics.play(app.valen.ui.util.HapticCue.PaintDip)
                            currentOnScrub(fraction)
                            currentOnCommit(fraction)
                            currentOnScrub(null)
                        }
                    }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                dragging = true
                                haptics.play(app.valen.ui.util.HapticCue.PaintDip)
                                dragValue = fractionOf(offset.x, size.width)
                                currentOnScrub(dragValue)
                            },
                            onDragEnd = {
                                dragging = false
                                haptics.play(app.valen.ui.util.HapticCue.PaperTick)
                                currentOnCommit(dragValue)
                                currentOnScrub(null)
                            },
                            onDragCancel = {
                                dragging = false
                                currentOnScrub(null)
                            },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                dragValue = fractionOf(change.position.x, size.width)
                                currentOnScrub(dragValue)
                            },
                        )
                    },
            ),
    ) {
        val cy = size.height / 2f
        val track = trackHeight.toPx()
        val radius = CornerRadius(track / 2f, track / 2f)
        drawRoundRect(
            color = ValenColors.FillStrong,
            topLeft = Offset(0f, cy - track / 2f),
            size = Size(size.width, track),
            cornerRadius = radius,
        )
        val ghost = ghostState.value
        if (ghost > 0f) {
            // The track lit up to where a click would land, under the paint.
            drawRoundRect(
                color = ValenColors.Fill.copy(alpha = ValenColors.Fill.alpha * ghost),
                topLeft = Offset(0f, cy - track / 2f),
                size = Size((size.width * lastPointerRef[0]).coerceAtLeast(track), track),
                cornerRadius = radius,
            )
        }
        val shown = paint.value.coerceIn(0f, 1f)
        val filled = size.width * shown
        val ink: Color = if (enabled) ValenColors.Primary else ValenColors.Text3
        if (filled > 0f) {
            // Never narrower than it is tall, so the first seconds of a song show as a dot, not a sliver.
            val reach = filled.coerceAtLeast(track)
            drawRoundRect(
                color = ink,
                topLeft = Offset(0f, cy - track / 2f),
                size = Size(reach, track),
                cornerRadius = radius,
            )
            // Running paint gathers at its front in a bead, which flattens out as it stops.
            val bead = (abs(paint.velocity) / Motion.BeadSpeed).coerceIn(0f, 1f)
            if (bead > 0.02f) {
                drawCircle(ink, radius = track / 2f * (1f + Motion.BeadSwell * bead), center = Offset(reach - track / 2f, cy))
            }
        }
        // SponsorBlock segments: fine 45° hand-drawn pencil hatching on the rail (no neon bands).
        if (sponsorSegments.isNotEmpty() && durationMs > 0L) {
            val dur = durationMs.toFloat()
            val hatchInk = ValenColors.Text2.copy(alpha = 0.44f)
            val hatchStep = 4.5.dp.toPx()
            val hatchW = 1.dp.toPx()
            for (seg in sponsorSegments) {
                val sFrac = (seg.startMs / dur).coerceIn(0f, 1f)
                val eFrac = (seg.endMs / dur).coerceIn(sFrac, 1f)
                val segW = ((eFrac - sFrac) * size.width).coerceAtLeast(3.dp.toPx())
                val segX = (sFrac * size.width).coerceIn(0f, (size.width - segW).coerceAtLeast(0f))
                val topY = cy - track / 2f
                val botY = cy + track / 2f
                clipRect(left = segX, top = topY, right = segX + segW, bottom = botY) {
                    drawRect(
                        color = ValenColors.Background.copy(alpha = 0.34f),
                        topLeft = Offset(segX, topY),
                        size = Size(segW, track),
                    )
                    var hx = segX - track
                    while (hx < segX + segW + track) {
                        drawLine(
                            color = hatchInk,
                            start = Offset(hx, botY + 1f),
                            end = Offset(hx + track + 2f, topY - 1f),
                            strokeWidth = hatchW,
                            cap = StrokeCap.Round,
                        )
                        hx += hatchStep
                    }
                }
            }
        }
        // Podcast bookmarks: small warm-tape flags standing neatly on the rail.
        if (bookmarks.isNotEmpty() && durationMs > 0L) {
            val dur = durationMs.toFloat()
            val flagW = 4.5.dp.toPx()
            val flagH = track + 6.dp.toPx()
            for (bm in bookmarks) {
                val bx = ((bm.positionMs / dur).coerceIn(0f, 1f) * size.width)
                    .coerceIn(flagW * 0.5f, (size.width - flagW * 0.5f).coerceAtLeast(flagW * 0.5f))
                rotate(degrees = 2.5f, pivot = Offset(bx, cy)) {
                    drawRoundRect(
                        color = WarmTapeColor.copy(alpha = 0.58f),
                        topLeft = Offset(bx - flagW * 0.5f, cy - flagH * 0.5f),
                        size = Size(flagW, flagH),
                        cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx()),
                    )
                }
            }
        }
        // A–B loop: slightly brighter painted span and two small warm-tape flags standing on the rail.
        if (abLoop != null && durationMs > 0L) {
            val dur = durationMs.toFloat()
            val aX = abLoop.startMs?.let { ((it / dur).coerceIn(0f, 1f) * size.width) }
            val bX = abLoop.endMs?.let { ((it / dur).coerceIn(0f, 1f) * size.width) }
            if (aX != null && bX != null && bX > aX) {
                drawRoundRect(
                    color = ValenColors.Primary.copy(alpha = if (abLoop.enabled) 0.42f else 0.16f),
                    topLeft = Offset(aX, cy - track / 2f),
                    size = Size(bX - aX, track),
                    cornerRadius = radius,
                )
                if (abLoop.enabled) {
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.18f),
                        topLeft = Offset(aX, cy - track / 2f),
                        size = Size(bX - aX, track),
                        cornerRadius = radius,
                    )
                }
            }
            val flagW = 11.dp.toPx()
            val flagH = 12.dp.toPx()
            val tapeAlpha = if (abLoop.enabled) 0.72f else 0.38f
            val flagTop = (cy - track / 2f - flagH + 2.dp.toPx()).coerceAtLeast(0f)
            if (aX != null) {
                val cx = aX.coerceIn(flagW * 0.5f, (size.width - flagW * 0.5f).coerceAtLeast(flagW * 0.5f))
                rotate(degrees = -2.5f, pivot = Offset(cx, flagTop + flagH * 0.5f)) {
                    drawRoundRect(
                        color = WarmTapeColor.copy(alpha = tapeAlpha),
                        topLeft = Offset(cx - flagW * 0.5f, flagTop),
                        size = Size(flagW, flagH + track * 0.5f),
                        cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx()),
                    )
                    drawText(
                        abLabelA,
                        topLeft = Offset(cx - abLabelA.size.width * 0.5f, flagTop + 1.dp.toPx()),
                        alpha = if (abLoop.enabled) 0.90f else 0.55f,
                    )
                }
            }
            if (bX != null) {
                val cx = bX.coerceIn(flagW * 0.5f, (size.width - flagW * 0.5f).coerceAtLeast(flagW * 0.5f))
                rotate(degrees = 2.2f, pivot = Offset(cx, flagTop + flagH * 0.5f)) {
                    drawRoundRect(
                        color = WarmTapeColor.copy(alpha = tapeAlpha),
                        topLeft = Offset(cx - flagW * 0.5f, flagTop),
                        size = Size(flagW, flagH + track * 0.5f),
                        cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx()),
                    )
                    drawText(
                        abLabelB,
                        topLeft = Offset(cx - abLabelB.size.width * 0.5f, flagTop + 1.dp.toPx()),
                        alpha = if (abLoop.enabled) 0.90f else 0.55f,
                    )
                }
            }
        }
        val up = dropUp.value
        if (drop != null && up > 0.01f) {
            val labelText = drop(if (dragging) dragValue else shown)
            val label = if (cachedDropText[0] == labelText && cachedDropLayout[0] != null) {
                cachedDropLayout[0]!!
            } else {
                measurer.measure(labelText, dropStyle).also {
                    cachedDropText[0] = labelText
                    cachedDropLayout[0] = it
                }
            }
            val padX = 12.dp.toPx()
            val padY = 6.dp.toPx()
            val w = label.size.width + padX * 2f
            val h = label.size.height + padY * 2f
            val base = Offset((size.width * shown).coerceAtLeast(track / 2f), cy)
            val rest = Offset(size.width * dropAt.floatValue, cy - track / 2f - Motion.DropRise.toPx() - h / 2f)
            // Rising out of the rail as it blooms, and falling back into it when let go.
            val body = Offset(lerp(base.x, rest.x, up.coerceIn(0f, 1f)), lerp(base.y, rest.y, up))
            val s = up.coerceAtLeast(0f)
            val bw = w * s
            val bh = h * s
            // The neck: wide where it leaves the bubble, thinning to the paint's head.
            neckPath.reset()
            neckPath.apply {
                val top = body.y + bh / 2f - bh * 0.2f
                val half = bh * 0.32f
                moveTo(body.x - half, top)
                quadraticTo(body.x - half * 0.3f, (top + base.y) / 2f, base.x - track * 0.22f, base.y)
                lineTo(base.x + track * 0.22f, base.y)
                quadraticTo(body.x + half * 0.3f, (top + base.y) / 2f, body.x + half, top)
                close()
            }
            drawPath(neckPath, ink)
            drawRoundRect(
                color = ink,
                topLeft = Offset(body.x - bw / 2f, body.y - bh / 2f),
                size = Size(bw, bh),
                cornerRadius = CornerRadius(bh / 2f, bh / 2f),
            )
            if (s > 0.6f) {
                drawText(
                    label,
                    topLeft = Offset(body.x - label.size.width / 2f, body.y - label.size.height / 2f),
                    alpha = ((s - 0.6f) / 0.4f).coerceIn(0f, 1f),
                )
            }
        }
    }
}
