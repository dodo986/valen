/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.valen.core.AbLoop
import app.valen.core.PlaybackCoordinator
import app.valen.ui.LocalAppScope
import app.valen.ui.SystemBack
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import app.valen.ui.theme.timeStyle
import app.valen.ui.util.formatTime
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToLong

/** Warm masking tape colour shared with Valen's pasted posters (`#EDE4D3`). */
internal val WarmTapeColor = Color(0xFFEDE4D3)

private const val TapeWindowMs = 20_000f

private enum class TapeDragMode { Tape, StripA, StripB }

/**
 * Floating non-modal A–B Loop Tape card.
 *
 * - On wide windows: a 440dp liquid-glass panel (`GlassSurface`) pouring out on `Motion.liquidLead()`
 *   and `Motion.bloom()`, settled calmly above the stage's rail without dimming or blocking playback.
 * - On phones: a compact opaque `Surface` card with no scrim so the stage stays visible.
 * - Runs a smooth measuring tape (~20 seconds wide) under a fixed primary needle only while open
 *   and playing (requests zero frames when paused or closed).
 * - A and B are strips of warm masking tape (`#EDE4D3` at 44%) slapped onto the tape when set,
 *   draggable directly to tenths of a second, and nudged by ±0.1s.
 * - When playback reaches B and loops back to A, the tape visually rewinds on `Motion.run()` and
 *   the loop counter rolls over on `OdometerNumber`.
 */
@Composable
fun LoopTapeHost(
    visible: Boolean,
    coordinator: PlaybackCoordinator,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val across = remember { Animatable(0f) }
    val down = remember { Animatable(0f) }
    var mounted by remember { mutableStateOf(visible) }

    LaunchedEffect(visible, reduced) {
        if (visible) {
            mounted = true
            if (reduced) {
                across.snapTo(1f)
                down.snapTo(1f)
            } else {
                across.snapTo(0f)
                down.snapTo(0f)
                coroutineScope {
                    launch { across.animateTo(1f, Motion.liquidLead()) }
                    launch { down.animateTo(1f, Motion.bloom()) }
                }
            }
        } else if (mounted) {
            if (reduced) {
                across.snapTo(0f)
                down.snapTo(0f)
            } else {
                coroutineScope {
                    launch { across.animateTo(0f, tween(Motion.ExitMs, easing = Motion.Exit)) }
                    launch { down.animateTo(0f, tween(Motion.ExitMs, easing = Motion.Exit)) }
                }
            }
            mounted = false
        }
    }

    if (!mounted) return

    SystemBack(enabled = visible) { onClose() }

    val snapshot by coordinator.nowPlaying.collectAsState()
    val livePosition = rememberPosition(coordinator)
    val track = snapshot?.track
    val abLoop by coordinator.abLoop.collectAsState()
    val loop = abLoop?.takeIf { track != null && it.trackKey == track.key }
    val durationMs = (snapshot?.durationMs?.takeIf { it > 0L } ?: track?.durationMs ?: 0L).coerceAtLeast(1L)
    val isPlaying = snapshot?.isPlaying == true && snapshot?.isBuffering != true

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val compact = maxWidth < Layout.railFrom

        Box(
            contentAlignment = if (compact) Alignment.BottomCenter else Alignment.BottomEnd,
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = if (compact) Space.step4 else Space.step8,
                    end = if (compact) Space.step4 else Space.step10,
                    bottom = if (compact) Space.step6 else 104.dp,
                ),
        ) {
            val cardModifier = Modifier
                .then(if (compact) Modifier.fillMaxWidth() else Modifier.widthIn(max = 440.dp).fillMaxWidth())
                .graphicsLayer {
                    val a = across.value.coerceIn(0f, 1f)
                    val d = down.value.coerceIn(0f, 1f)
                    if (!reduced) {
                        translationY = (1f - d) * 28.dp.toPx()
                        if (a < 0.998f || d < 0.998f) {
                            clip = true
                            shape = LoopPourShape(a, d)
                        } else {
                            clip = false
                        }
                    }
                    alpha = (d * 1.4f).coerceIn(0f, 1f)
                }

            val innerContent: @Composable () -> Unit = {
                Box(modifier = Modifier.graphicsLayer { alpha = ((across.value.coerceIn(0f, 1f) - 0.25f) / 0.75f).coerceIn(0f, 1f) }) {
                    LoopTapeCardBody(
                        coordinator = coordinator,
                        loop = loop,
                        livePosition = livePosition,
                        durationMs = durationMs,
                        isPlaying = isPlaying,
                        canLoop = track != null && snapshot?.isLive != true,
                        onClose = onClose,
                    )
                }
            }

            if (compact) {
                Box(
                    modifier = cardModifier
                        .clip(Radii.cardShape)
                        .background(ValenColors.Surface)
                        .border(1.dp, ValenColors.Hairline, Radii.cardShape)
                        .clickable(interactionSource = rememberInteraction(), indication = null, onClick = {}),
                ) {
                    innerContent()
                }
            } else {
                GlassSurface(
                    shape = Radii.cardShape,
                    corner = Radii.card,
                    modifier = cardModifier
                        .clickable(interactionSource = rememberInteraction(), indication = null, onClick = {}),
                ) {
                    innerContent()
                }
            }
        }
    }
}

private class LoopPourShape(private val across: Float, private val down: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val drop = with(density) { 44.dp.toPx() }.coerceAtMost(minOf(size.width, size.height))
        val w = drop + (size.width - drop) * across.coerceIn(0f, 1f)
        val h = drop + (size.height - drop) * down.coerceIn(0f, 1f)
        val left = (size.width - w) * 0.5f
        val top = size.height - h
        val r = with(density) { Radii.card.toPx() * 0.78f }.coerceAtMost(minOf(w, h) * 0.5f)
        return Outline.Rounded(RoundRect(Rect(left, top, left + w, top + h), CornerRadius(r, r)))
    }
}

@Composable
private fun LoopTapeCardBody(
    coordinator: PlaybackCoordinator,
    loop: AbLoop?,
    livePosition: State<Long>,
    durationMs: Long,
    isPlaying: Boolean,
    canLoop: Boolean,
    onClose: () -> Unit,
) {
    val scope = LocalAppScope.current
    val animScope = rememberCoroutineScope()
    val reduced = LocalReducedMotion.current

        // plain MutableFloatState inside withFrameNanos so we dodge Animatable churn every frame
    val tapeMsState = remember { mutableFloatStateOf(livePosition.value.toFloat()) }
    val tapeAnim = remember { Animatable(livePosition.value.toFloat()) }
    var dragMode by remember { mutableStateOf<TapeDragMode?>(null) }
    var dragStripAMs by remember { mutableStateOf<Long?>(null) }
    var dragStripBMs by remember { mutableStateOf<Long?>(null) }
    var rewinding by remember { mutableStateOf(false) }

        val slapA = remember { Animatable(if (loop?.startMs != null) 1f else 0f) }
    val slapB = remember { Animatable(if (loop?.endMs != null) 1f else 0f) }
    var prevStart by remember { mutableStateOf(loop?.startMs) }
    var prevEnd by remember { mutableStateOf(loop?.endMs) }

    LaunchedEffect(loop?.startMs, reduced) {
        val nowA = loop?.startMs
        if (nowA != null && prevStart == null) {
            if (reduced) slapA.snapTo(1f)
            else {
                slapA.snapTo(0f)
                slapA.animateTo(1f, tween(Motion.SlapMs, easing = Motion.Kinetic))
            }
        } else if (nowA == null) {
            slapA.snapTo(0f)
        }
        prevStart = nowA
    }

    LaunchedEffect(loop?.endMs, reduced) {
        val nowB = loop?.endMs
        if (nowB != null && prevEnd == null) {
            if (reduced) slapB.snapTo(1f)
            else {
                slapB.snapTo(0f)
                slapB.animateTo(1f, tween(Motion.SlapMs, easing = Motion.Kinetic))
            }
        } else if (nowB == null) {
            slapB.snapTo(0f)
        }
        prevEnd = nowB
    }

        var lastLoopCount by remember { mutableIntStateOf(loop?.loopCount ?: 0) }
    LaunchedEffect(loop?.loopCount) {
        val count = loop?.loopCount ?: 0
        if (count > lastLoopCount && loop?.startMs != null && loop.endMs != null && !reduced) {
            rewinding = true
            tapeAnim.snapTo(loop.endMs!!.toFloat())
            tapeMsState.floatValue = loop.endMs!!.toFloat()
            tapeAnim.animateTo(loop.startMs!!.toFloat(), Motion.run()) {
                tapeMsState.floatValue = value
            }
            rewinding = false
        }
        lastLoopCount = count
    }

        val latestDurMs by rememberUpdatedState(durationMs)

    LaunchedEffect(livePosition, isPlaying, dragMode, rewinding, durationMs) {
        snapshotFlow { livePosition.value }.collect { reportedPositionMs ->
            if (dragMode == TapeDragMode.Tape || rewinding) return@collect
            val delta = abs(tapeMsState.floatValue - reportedPositionMs.toFloat())
            if (!isPlaying || delta > 650f) {
                tapeMsState.floatValue = reportedPositionMs.toFloat().coerceIn(0f, durationMs.toFloat())
            }
        }
    }

            LaunchedEffect(isPlaying, dragMode, rewinding, reduced) {
        if (!isPlaying || dragMode == TapeDragMode.Tape || rewinding) return@LaunchedEffect
        var lastNs = -1L
        while (true) {
            withFrameNanos { now ->
                if (lastNs < 0L) {
                    lastNs = now
                    return@withFrameNanos
                }
                val dtMs = ((now - lastNs) / 1_000_000f).coerceIn(0f, 100f)
                lastNs = now
                val advanced = tapeMsState.floatValue + dtMs
                val report = livePosition.value.toFloat()
                val diff = report - advanced
                                val next = if (abs(diff) > 650f) report else advanced + diff * 0.12f
                tapeMsState.floatValue = next.coerceIn(0f, latestDurMs.toFloat())
            }
        }
    }

    val shownA = dragStripAMs ?: loop?.startMs
    val shownB = dragStripBMs ?: loop?.endMs

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Space.step5, vertical = Space.step4),
    ) {
                Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "A–B loop",
                    style = MaterialTheme.typography.titleLarge,
                    color = ValenColors.Text,
                    maxLines = 1,
                )
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    when {
                        loop?.isActive == true -> {
                            Text(
                                text = "Looping ${formatTime(shownA ?: 0L)} – ${formatTime(shownB ?: 0L)}",
                                style = timeStyle(large = true),
                                color = ValenColors.Primary,
                                maxLines = 1,
                            )
                            if (loop.loopCount > 0) {
                                Text(
                                    text = " · ",
                                    style = timeStyle(large = true),
                                    color = ValenColors.Text3,
                                )
                                OdometerNumber(
                                    value = "${loop.loopCount}",
                                    style = timeStyle(large = true),
                                    color = ValenColors.Text2,
                                )
                                Text(
                                    text = if (loop.loopCount == 1) " time" else " times",
                                    style = timeStyle(large = true),
                                    color = ValenColors.Text2,
                                )
                            }
                        }
                        loop?.hasStart == true && loop.hasEnd && !loop.enabled -> {
                            Text(
                                text = "Paused ${formatTime(shownA ?: 0L)} – ${formatTime(shownB ?: 0L)}",
                                style = timeStyle(large = true),
                                color = ValenColors.Text2,
                                maxLines = 1,
                            )
                        }
                        loop?.hasStart == true -> {
                            Text(
                                text = "A at ${formatTime(shownA ?: 0L)} · set the end",
                                style = timeStyle(large = true),
                                color = ValenColors.Text2,
                                maxLines = 1,
                            )
                        }
                        else -> {
                            Text(
                                text = if (canLoop) "Set the start" else "Unavailable on live streams",
                                style = MaterialTheme.typography.bodySmall,
                                color = ValenColors.Text2,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            IconTap(
                icon = Icons.Rounded.Close,
                label = "Close A–B loop",
                onClick = onClose,
                tint = ValenColors.Text2,
                iconSize = 20.dp,
            )
        }

        Spacer(Modifier.height(Space.step3))

                LoopMeasuringTape(
            centerMsProvider = { tapeMsState.floatValue },
            durationMs = durationMs,
            startMs = shownA,
            endMs = shownB,
            loopEnabled = loop?.enabled != false,
            slapAProvider = { slapA.value },
            slapBProvider = { slapB.value },
            heldA = dragMode == TapeDragMode.StripA,
            heldB = dragMode == TapeDragMode.StripB,
            enabled = canLoop,
            onDragStart = { hitStrip ->
                dragMode = hitStrip
                if (hitStrip == TapeDragMode.StripA) dragStripAMs = loop?.startMs
                if (hitStrip == TapeDragMode.StripB) dragStripBMs = loop?.endMs
            },
            onDragTape = { deltaMs ->
                tapeMsState.floatValue = (tapeMsState.floatValue + deltaMs).coerceIn(0f, durationMs.toFloat())
            },
            onFlingTape = { velocityMsPerSec ->
                dragMode = null
                animScope.launch {
                    tapeAnim.snapTo(tapeMsState.floatValue)
                    tapeAnim.updateBounds(0f, durationMs.toFloat())
                    tapeAnim.animateDecay(velocityMsPerSec, exponentialDecay(frictionMultiplier = 2.4f)) {
                        tapeMsState.floatValue = value
                    }
                    val targetMs = tapeMsState.floatValue.roundToLong().coerceIn(0L, durationMs)
                    scope.launch { coordinator.seek(targetMs) }
                }
            },
            onDragStripA = { newMs ->
                val snapped = ((newMs / 100.0).roundToLong() * 100L).coerceIn(0L, durationMs)
                dragStripAMs = snapped
            },
            onDragStripB = { newMs ->
                val snapped = ((newMs / 100.0).roundToLong() * 100L).coerceIn(0L, durationMs)
                dragStripBMs = snapped
            },
            onCommitStrips = {
                val aVal = dragStripAMs ?: loop?.startMs
                val bVal = dragStripBMs ?: loop?.endMs
                dragStripAMs = null
                dragStripBMs = null
                dragMode = null
                coordinator.setAbLoopBounds(aVal, bVal, enabled = loop?.enabled ?: true)
            },
            modifier = Modifier.fillMaxWidth().height(96.dp),
        )

        Spacer(Modifier.height(Space.step2))

                WholeSongLoopMiniRail(
            positionMsProvider = { tapeMsState.floatValue.roundToLong().coerceIn(0L, durationMs) },
            durationMs = durationMs,
            startMs = shownA,
            endMs = shownB,
            loopEnabled = loop?.enabled != false,
            enabled = canLoop,
            onJump = { targetMs ->
                animScope.launch {
                    tapeAnim.snapTo(tapeMsState.floatValue)
                    tapeAnim.animateTo(targetMs.toFloat(), Motion.run()) {
                        tapeMsState.floatValue = value
                    }
                }
                scope.launch { coordinator.seek(targetMs) }
            },
            modifier = Modifier.fillMaxWidth().height(20.dp),
        )

                if (shownA != null || shownB != null) {
            Spacer(Modifier.height(Space.step2))
            Row(
                horizontalArrangement = Arrangement.spacedBy(Space.step2),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (shownA != null) {
                    TapeNudgePill(
                        tag = "A",
                        timeText = formatTenths(shownA),
                        onMinus = { coordinator.nudgeLoopStart(-100L) },
                        onPlus = { coordinator.nudgeLoopStart(100L) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (shownB != null) {
                    TapeNudgePill(
                        tag = "B",
                        timeText = formatTenths(shownB),
                        onMinus = { coordinator.nudgeLoopEnd(-100L) },
                        onPlus = { coordinator.nudgeLoopEnd(100L) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        Spacer(Modifier.height(Space.step3))

                Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.step2),
            modifier = Modifier.fillMaxWidth(),
        ) {
            LoopActionPill(
                label = "Set A",
                active = shownA != null,
                enabled = canLoop,
                onClick = { coordinator.setLoopStart(tapeMsState.floatValue.roundToLong().coerceIn(0L, durationMs)) },
            )
            LoopActionPill(
                label = "Set B",
                active = shownB != null,
                enabled = canLoop,
                onClick = { coordinator.setLoopEnd(tapeMsState.floatValue.roundToLong().coerceIn(0L, durationMs)) },
            )
            if (loop != null) {
                LoopActionPill(
                    label = "Clear",
                    active = false,
                    enabled = true,
                    onClick = { coordinator.clearAbLoop() },
                )
            }
            Spacer(Modifier.weight(1f))
            if (shownA != null && shownB != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.step2),
                ) {
                    Text(
                        text = "Loop",
                        style = MaterialTheme.typography.labelMedium,
                        color = ValenColors.Text2,
                    )
                    Toggle(
                        checked = loop?.enabled == true,
                        onChange = { coordinator.toggleAbLoop() },
                        label = "Loop",
                    )
                }
            }
        }
    }
}

@Composable
private fun LoopMeasuringTape(
    centerMsProvider: () -> Float,
    durationMs: Long,
    startMs: Long?,
    endMs: Long?,
    loopEnabled: Boolean,
    slapAProvider: () -> Float,
    slapBProvider: () -> Float,
    heldA: Boolean,
    heldB: Boolean,
    enabled: Boolean,
    onDragStart: (TapeDragMode) -> Unit,
    onDragTape: (Float) -> Unit,
    onFlingTape: (Float) -> Unit,
    onDragStripA: (Long) -> Unit,
    onDragStripB: (Long) -> Unit,
    onCommitStrips: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    val tickStyle = timeStyle().copy(color = ValenColors.Text3)
    val majorTickCache = remember(measurer, tickStyle) { HashMap<Int, androidx.compose.ui.text.TextLayoutResult>() }
    val tapeTextStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = 11.sp,
        lineHeight = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = Color(0xFF1A1816),
    )
    val labelA = remember(measurer, tapeTextStyle) { measurer.measure("A", tapeTextStyle) }
    val labelB = remember(measurer, tapeTextStyle) { measurer.measure("B", tapeTextStyle) }

    val primary = ValenColors.Primary
    val ink = ValenColors.Text2
    val faint = ValenColors.Text3

    val latestCenterProvider by rememberUpdatedState(centerMsProvider)
    val latestStart by rememberUpdatedState(startMs)
    val latestEnd by rememberUpdatedState(endMs)
    val latestDur by rememberUpdatedState(durationMs)
    val latestOnDragStart by rememberUpdatedState(onDragStart)
    val latestOnDragTape by rememberUpdatedState(onDragTape)
    val latestOnFlingTape by rememberUpdatedState(onFlingTape)
    val latestOnDragA by rememberUpdatedState(onDragStripA)
    val latestOnDragB by rememberUpdatedState(onDragStripB)
    val latestOnCommit by rememberUpdatedState(onCommitStrips)

    val liftAState = animateFloatAsState(if (heldA) 1f else 0f, Motion.paperLift(), label = "liftA")
    val liftBState = animateFloatAsState(if (heldB) 1f else 0f, Motion.paperLift(), label = "liftB")

    Box(
        modifier = modifier
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.Offscreen
                alpha = if (enabled) 1f else 0.45f
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                var activeMode = TapeDragMode.Tape
                var stripOriginMs = 0L
                var dragAccumMs = 0f
                val velocityTracker = VelocityTracker()
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        velocityTracker.resetTracking()
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val pxPerMs = w / TapeWindowMs
                        val cx = w * 0.5f
                        val hitRadius = 24.dp.toPx()
                        val latestCenter = latestCenterProvider()
                        val ax = latestStart?.let { cx + (it - latestCenter) * pxPerMs }
                        val bx = latestEnd?.let { cx + (it - latestCenter) * pxPerMs }
                        val distA = ax?.let { abs(offset.x - it) } ?: Float.MAX_VALUE
                        val distB = bx?.let { abs(offset.x - it) } ?: Float.MAX_VALUE
                        activeMode = when {
                            distA <= hitRadius && distA <= distB -> {
                                stripOriginMs = latestStart ?: 0L
                                TapeDragMode.StripA
                            }
                            distB <= hitRadius -> {
                                stripOriginMs = latestEnd ?: 0L
                                TapeDragMode.StripB
                            }
                            else -> TapeDragMode.Tape
                        }
                        dragAccumMs = 0f
                        latestOnDragStart(activeMode)
                    },
                    onDragEnd = {
                        if (activeMode == TapeDragMode.Tape) {
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val vxPx = velocityTracker.calculateVelocity().x
                            val vxMs = -vxPx * (TapeWindowMs / w)
                            latestOnFlingTape(vxMs)
                        } else {
                            latestOnCommit()
                        }
                    },
                    onDragCancel = {
                        if (activeMode == TapeDragMode.Tape) latestOnFlingTape(0f) else latestOnCommit()
                    },
                ) { change, dragAmount ->
                    change.consume()
                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val msPerPx = TapeWindowMs / w
                    when (activeMode) {
                        TapeDragMode.Tape -> latestOnDragTape(-dragAmount * msPerPx)
                        TapeDragMode.StripA -> {
                            dragAccumMs += dragAmount * msPerPx
                            latestOnDragA((stripOriginMs + dragAccumMs.roundToLong()).coerceIn(0L, latestDur))
                        }
                        TapeDragMode.StripB -> {
                            dragAccumMs += dragAmount * msPerPx
                            latestOnDragB((stripOriginMs + dragAccumMs.roundToLong()).coerceIn(0L, latestDur))
                        }
                    }
                }
            }
            .drawWithCache {
                val edgeFadeBrush = Brush.horizontalGradient(
                    0f to Color.Transparent,
                    0.15f to Color.Black,
                    0.85f to Color.Black,
                    1f to Color.Transparent,
                )
                onDrawWithContent {
                    drawContent()
                                        drawRect(
                        brush = edgeFadeBrush,
                        blendMode = BlendMode.DstIn,
                    )
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val centerMs = centerMsProvider()
            val w = size.width
            val h = size.height
            val cx = w * 0.5f
            val pxPerMs = w / TapeWindowMs
            val baseY = h - 20.dp.toPx()
            val topBand = 14.dp.toPx()

            fun xOf(ms: Float): Float = cx + (ms - centerMs) * pxPerMs

                        if (startMs != null && endMs != null && endMs > startMs) {
                val xA = xOf(startMs.toFloat()).coerceIn(-20f, w + 20f)
                val xB = xOf(endMs.toFloat()).coerceIn(-20f, w + 20f)
                if (xB > xA) {
                    drawRect(
                        color = primary.copy(alpha = if (loopEnabled) 0.16f else 0.08f),
                        topLeft = Offset(xA, topBand),
                        size = Size(xB - xA, baseY - topBand),
                    )
                }
            }

                        val firstSec = floor(((centerMs - TapeWindowMs * 0.55f) / 1000f)).toInt().coerceAtLeast(0)
            val lastSec = ceil(((centerMs + TapeWindowMs * 0.55f) / 1000f)).toInt()
                .coerceAtMost((durationMs / 1000L).toInt())

                        drawLine(
                color = faint.copy(alpha = 0.25f),
                start = Offset(0f, baseY),
                end = Offset(w, baseY),
                strokeWidth = 1.dp.toPx(),
            )

            for (sec in firstSec..lastSec) {
                val x = xOf(sec * 1000f)
                if (x < -16f || x > w + 16f) continue
                val isMajor = sec % 10 == 0
                val isMid = sec % 5 == 0
                val tickH = when {
                    isMajor -> 26.dp.toPx()
                    isMid -> 17.dp.toPx()
                    else -> 10.dp.toPx()
                }
                drawLine(
                    color = if (isMajor) ink else faint.copy(alpha = if (isMid) 0.72f else 0.45f),
                    start = Offset(x, baseY - tickH),
                    end = Offset(x, baseY),
                    strokeWidth = if (isMajor) 1.5.dp.toPx() else 1.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                if (isMajor) {
                    val layout = majorTickCache.getOrPut(sec) {
                        measurer.measure(formatTime(sec * 1000L), tickStyle)
                    }
                    drawText(layout, topLeft = Offset(x - layout.size.width * 0.5f, baseY + 3.dp.toPx()))
                }
            }

                        if (startMs != null) {
                val ax = xOf(startMs.toFloat())
                if (ax > -40f && ax < w + 40f) {
                    drawWarmTapeStrip(
                        x = ax,
                        topY = topBand - 4.dp.toPx(),
                        bottomY = baseY + 2.dp.toPx(),
                        baseTiltDeg = -2.2f,
                        slap = slapAProvider(),
                        lift = liftAState.value,
                        label = labelA,
                    )
                }
            }
            if (endMs != null) {
                val bx = xOf(endMs.toFloat())
                if (bx > -40f && bx < w + 40f) {
                    drawWarmTapeStrip(
                        x = bx,
                        topY = topBand - 4.dp.toPx(),
                        bottomY = baseY + 2.dp.toPx(),
                        baseTiltDeg = 2.0f,
                        slap = slapBProvider(),
                        lift = liftBState.value,
                        label = labelB,
                    )
                }
            }

                        drawLine(
                color = primary,
                start = Offset(cx, 6.dp.toPx()),
                end = Offset(cx, baseY + 2.dp.toPx()),
                strokeWidth = 2.4.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawCircle(
                color = primary,
                radius = 4.2.dp.toPx(),
                center = Offset(cx, 6.dp.toPx()),
            )
        }
    }
}

private fun DrawScope.drawWarmTapeStrip(
    x: Float,
    topY: Float,
    bottomY: Float,
    baseTiltDeg: Float,
    slap: Float,
    lift: Float,
    label: androidx.compose.ui.text.TextLayoutResult,
) {
    val s = slap.coerceIn(0f, 1f)
    if (s <= 0.01f) return
    val stripW = 20.dp.toPx()
    val stripH = (bottomY - topY).coerceAtLeast(24.dp.toPx())
    val cy = (topY + bottomY) * 0.5f

        val scale = (1f + 0.20f * (1f - s)) * (1f + 0.025f * lift)
    val tilt = baseTiltDeg + 5f * (1f - s) + 0.9f * lift

    withTransform({
        scale(scale, scale, pivot = Offset(x, cy))
        rotate(tilt, pivot = Offset(x, cy))
    }) {
                if (lift > 0.02f) {
            drawRoundRect(
                color = Color.Black.copy(alpha = 0.28f * lift),
                topLeft = Offset(x - stripW * 0.5f + 1.dp.toPx(), topY + 2.dp.toPx()),
                size = Size(stripW, stripH),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            )
        }
                val tapeAlpha = (0.44f + 0.20f * lift) * s
        drawRoundRect(
            color = WarmTapeColor.copy(alpha = tapeAlpha),
            topLeft = Offset(x - stripW * 0.5f, topY),
            size = Size(stripW, stripH),
            cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx()),
        )
                drawLine(
            color = Color.White.copy(alpha = 0.16f * s),
            start = Offset(x - stripW * 0.5f, topY + 1f),
            end = Offset(x + stripW * 0.5f, topY + 1f),
            strokeWidth = 0.8.dp.toPx(),
        )
                drawText(
            textLayoutResult = label,
            topLeft = Offset(x - label.size.width * 0.5f, topY + 5.dp.toPx()),
            alpha = 0.88f * s,
        )
    }
}

@Composable
private fun WholeSongLoopMiniRail(
    positionMsProvider: () -> Long,
    durationMs: Long,
    startMs: Long?,
    endMs: Long?,
    loopEnabled: Boolean,
    enabled: Boolean,
    onJump: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val primary = ValenColors.Primary
    val fillStrong = ValenColors.FillStrong
    val latestDur by rememberUpdatedState(durationMs)
    val latestJump by rememberUpdatedState(onJump)

    Canvas(
        modifier = modifier
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    latestJump((frac * latestDur).roundToLong())
                }
            },
    ) {
        val cy = size.height * 0.5f
        val h = 4.dp.toPx()
        val r = CornerRadius(h * 0.5f, h * 0.5f)
        val dur = durationMs.toFloat().coerceAtLeast(1f)

        drawRoundRect(
            color = fillStrong,
            topLeft = Offset(0f, cy - h * 0.5f),
            size = Size(size.width, h),
            cornerRadius = r,
        )
        val pFrac = (positionMsProvider() / dur).coerceIn(0f, 1f)
        if (pFrac > 0f) {
            drawRoundRect(
                color = primary.copy(alpha = 0.55f),
                topLeft = Offset(0f, cy - h * 0.5f),
                size = Size((size.width * pFrac).coerceAtLeast(h), h),
                cornerRadius = r,
            )
        }
        val aX = startMs?.let { (it / dur).coerceIn(0f, 1f) * size.width }
        val bX = endMs?.let { (it / dur).coerceIn(0f, 1f) * size.width }
        if (aX != null && bX != null && bX > aX) {
            drawRoundRect(
                color = primary.copy(alpha = if (loopEnabled) 0.92f else 0.42f),
                topLeft = Offset(aX, cy - h * 0.5f),
                size = Size((bX - aX).coerceAtLeast(2.dp.toPx()), h),
                cornerRadius = r,
            )
        }
        val flagH = 10.dp.toPx()
        val flagW = 3.dp.toPx()
        aX?.let { x ->
            drawRoundRect(
                color = WarmTapeColor.copy(alpha = 0.80f),
                topLeft = Offset(x - flagW * 0.5f, cy - flagH * 0.5f),
                size = Size(flagW, flagH),
                cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx()),
            )
        }
        bX?.let { x ->
            drawRoundRect(
                color = WarmTapeColor.copy(alpha = 0.80f),
                topLeft = Offset(x - flagW * 0.5f, cy - flagH * 0.5f),
                size = Size(flagW, flagH),
                cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx()),
            )
        }
    }
}

@Composable
private fun TapeNudgePill(
    tag: String,
    timeText: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = modifier
            .clip(Radii.pillShape)
            .background(ValenColors.Fill)
            .padding(horizontal = 4.dp, vertical = 2.dp),
    ) {
        IconTap(
            icon = Icons.Rounded.ChevronLeft,
            label = "Nudge $tag back 0.1 seconds",
            onClick = onMinus,
            tint = ValenColors.Text2,
            iconSize = 16.dp,
            size = 28.dp,
        )
        Text(
            text = "$tag  $timeText",
            style = timeStyle(),
            color = ValenColors.Text,
            maxLines = 1,
        )
        IconTap(
            icon = Icons.Rounded.ChevronRight,
            label = "Nudge $tag forward 0.1 seconds",
            onClick = onPlus,
            tint = ValenColors.Text2,
            iconSize = 16.dp,
            size = 28.dp,
        )
    }
}

@Composable
private fun LoopActionPill(
    label: String,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val src = rememberInteraction()
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .pressScale(src)
            .tap(
                onClick = onClick,
                enabled = enabled,
                shape = Radii.pillShape,
                source = src,
                rest = if (active) ValenColors.Container else ValenColors.Fill,
            )
            .padding(horizontal = Space.step3, vertical = 7.dp)
            .semantics {
                role = Role.Button
                contentDescription = label
            },
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = when {
                !enabled -> ValenColors.Text3
                active -> ValenColors.OnContainer
                else -> ValenColors.Text
            },
            maxLines = 1,
        )
    }
}

private fun formatTenths(ms: Long): String {
    val clamped = ms.coerceAtLeast(0L)
    val tenths = (clamped / 100L) % 10L
    return "${formatTime(clamped)}.$tenths"
}
