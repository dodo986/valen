/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

enum class StageFeedbackKind { SEEK_BACK, SEEK_FORWARD, PLAY, PAUSE, NEXT, PREVIOUS, QUEUE }

data class StageGestureFeedback(
    val kind: StageFeedbackKind,
    val label: String,
    val seq: Int,
)

@Stable
class StageGestureState {
    val offsetX = Animatable(0f)
    val offsetY = Animatable(0f)
    var feedback by mutableStateOf<StageGestureFeedback?>(null)
        private set
    private var seq by mutableIntStateOf(0)

    fun emit(kind: StageFeedbackKind, label: String) {
        seq += 1
        feedback = StageGestureFeedback(kind = kind, label = label, seq = seq)
    }

    internal fun clearIfMatches(id: Int) {
        if (feedback?.seq == id) feedback = null
    }
}

@Composable
fun rememberStageGestureState(): StageGestureState {
    val state = remember { StageGestureState() }
    val current = state.feedback
    LaunchedEffect(current?.seq) {
        val id = current?.seq ?: return@LaunchedEffect
        delay(650L)
        state.clearIfMatches(id)
    }
    return state
}

private enum class DragAxis { NONE, HORIZONTAL, VERTICAL }

/**
 * Poweramp-inspired stage gestures for Now Playing:
 * - Directional-locked swipe left/right: Next / Previous track with live drag follow
 * - Swipe down: Dismiss Now Playing (when [canDismiss])
 * - Swipe up: Open Queue (when [canOpenQueue])
 * - 3-zone double-tap: left third `-10s`, center `Play/Pause`, right third `+10s`
 */
fun Modifier.powerampStageGestures(
    state: StageGestureState,
    canNext: Boolean,
    canPrevious: Boolean,
    canDismiss: Boolean,
    canOpenQueue: Boolean,
    isPlaying: Boolean,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onDismiss: () -> Unit,
    onOpenQueue: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    onSingleTap: (() -> Unit)? = null,
): Modifier = composed {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val slop = LocalViewConfiguration.current.touchSlop * 1.1f
    val dismissThresholdPx = with(density) { 110.dp.toPx() }
    val queueThresholdPx = with(density) { 64.dp.toPx() }
    val maxUpPullPx = with(density) { 48.dp.toPx() }

    val cCanNext by rememberUpdatedState(canNext)
    val cCanPrev by rememberUpdatedState(canPrevious)
    val cCanDismiss by rememberUpdatedState(canDismiss)
    val cCanQueue by rememberUpdatedState(canOpenQueue)
    val cPlaying by rememberUpdatedState(isPlaying)
    val cOnNext by rememberUpdatedState(onNext)
    val cOnPrev by rememberUpdatedState(onPrevious)
    val cOnDismiss by rememberUpdatedState(onDismiss)
    val cOnQueue by rememberUpdatedState(onOpenQueue)
    val cOnSeekBy by rememberUpdatedState(onSeekBy)
    val cOnToggle by rememberUpdatedState(onTogglePlay)
    val cOnTap by rememberUpdatedState(onSingleTap)

    this
        .pointerInput(state) {
            detectTapGestures(
                onTap = { cOnTap?.invoke() },
                onDoubleTap = { pos ->
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    when {
                        pos.x < w * 0.33f -> {
                            cOnSeekBy(-10_000L)
                            state.emit(StageFeedbackKind.SEEK_BACK, "-10s")
                        }
                        pos.x > w * 0.67f -> {
                            cOnSeekBy(10_000L)
                            state.emit(StageFeedbackKind.SEEK_FORWARD, "+10s")
                        }
                        else -> {
                            cOnToggle()
                            if (cPlaying) {
                                state.emit(StageFeedbackKind.PAUSE, "Pause")
                            } else {
                                state.emit(StageFeedbackKind.PLAY, "Play")
                            }
                        }
                    }
                },
            )
        }
        .pointerInput(state, slop) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
                if (down.isConsumed) return@awaitEachGesture
                val isTouch = down.type == PointerType.Touch
                val isPrimaryMouse = down.type == PointerType.Mouse && currentEvent.buttons.isPrimaryPressed
                if (!isTouch && !isPrimaryMouse) return@awaitEachGesture

                val tracker = VelocityTracker()
                tracker.addPosition(down.uptimeMillis, down.position)
                var axis = DragAxis.NONE
                var totalX = 0f
                var totalY = 0f
                var lastPos = down.position

                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    if (change.isConsumed && axis == DragAxis.NONE) break

                    val dx = change.position.x - lastPos.x
                    val dy = change.position.y - lastPos.y
                    lastPos = change.position
                    totalX += dx
                    totalY += dy
                    tracker.addPosition(change.uptimeMillis, change.position)

                    if (axis == DragAxis.NONE) {
                        val ax = abs(totalX)
                        val ay = abs(totalY)
                        if (ax > slop && ax > ay * 1.15f) {
                            axis = DragAxis.HORIZONTAL
                        } else if (ay > slop && ay > ax * 1.15f) {
                            axis = DragAxis.VERTICAL
                        }
                    }

                    if (axis == DragAxis.HORIZONTAL) {
                        change.consume()
                        val allowed = (totalX < 0f && cCanNext) || (totalX > 0f && cCanPrev)
                        val scaled = if (allowed) totalX * 0.85f else totalX * 0.2f
                        scope.launch { state.offsetX.snapTo(scaled) }
                    } else if (axis == DragAxis.VERTICAL) {
                        val wantsDown = totalY > 0f && cCanDismiss
                        val wantsUp = totalY < 0f && cCanQueue
                        if (wantsDown || wantsUp) {
                            change.consume()
                            val scaled = if (totalY > 0f) {
                                totalY.coerceAtMost(dismissThresholdPx * 2.2f)
                            } else {
                                (totalY * 0.45f).coerceAtLeast(-maxUpPullPx)
                            }
                            scope.launch { state.offsetY.snapTo(scaled) }
                        }
                    }
                }

                val v = tracker.calculateVelocity()
                when (axis) {
                    DragAxis.HORIZONTAL -> {
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        val x = state.offsetX.value
                        val goNext = cCanNext && (x < -width * 0.24f || v.x < -750f)
                        val goPrev = cCanPrev && (x > width * 0.24f || v.x > 750f)
                        if (goNext) {
                            cOnNext()
                            state.emit(StageFeedbackKind.NEXT, "Next")
                        } else if (goPrev) {
                            cOnPrev()
                            state.emit(StageFeedbackKind.PREVIOUS, "Previous")
                        }
                        scope.launch { state.offsetX.animateTo(0f, Motion.standard()) }
                    }
                    DragAxis.VERTICAL -> {
                        val y = state.offsetY.value
                        val dismiss = cCanDismiss && (y > dismissThresholdPx || v.y > 850f)
                        val openQueue = cCanQueue && (y < -queueThresholdPx * 0.55f || v.y < -800f)
                        if (dismiss) {
                            scope.launch { state.offsetY.snapTo(0f) }
                            cOnDismiss()
                        } else if (openQueue) {
                            cOnQueue()
                            scope.launch { state.offsetY.animateTo(0f, Motion.standard()) }
                        } else {
                            scope.launch { state.offsetY.animateTo(0f, Motion.standard()) }
                        }
                    }
                    DragAxis.NONE -> Unit
                }
            }
        }
}

/**
 * Renders subtle liquid-glass directional peek indicators and transient double-tap badges over the
 * Now Playing stage.
 */
@Composable
fun StageGestureOverlay(
    state: StageGestureState,
    modifier: Modifier = Modifier,
) {
    val ox = state.offsetX.value
    val oy = state.offsetY.value
    val feedback = state.feedback

    Box(modifier = modifier.fillMaxSize()) {
        // Horizontal skip peek (left / right edge)
        if (abs(ox) > 12f) {
            val isNext = ox < 0f
            val progress = (abs(ox) / 140f).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .align(if (isNext) Alignment.CenterEnd else Alignment.CenterStart)
                    .padding(horizontal = Space.step4)
                    .graphicsLayer {
                        alpha = progress
                        scaleX = 0.85f + 0.15f * progress
                        scaleY = 0.85f + 0.15f * progress
                    }
                    .clip(Radii.pillShape)
                    .background(Color.Black.copy(alpha = 0.52f))
                    .border(1.dp, Color.White.copy(alpha = 0.20f), Radii.pillShape)
                    .padding(horizontal = Space.step3, vertical = Space.step2),
            ) {
                Icon(
                    imageVector = if (isNext) Icons.Rounded.SkipNext else Icons.Rounded.SkipPrevious,
                    contentDescription = null,
                    tint = ValenColors.Text,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        // Upward queue peek
        if (oy < -12f) {
            val progress = (abs(oy) / 56f).coerceIn(0f, 1f)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step1),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = Space.step3)
                    .graphicsLayer {
                        alpha = progress
                        translationY = (1f - progress) * 14f
                    }
                    .clip(Radii.pillShape)
                    .background(Color.Black.copy(alpha = 0.56f))
                    .border(1.dp, Color.White.copy(alpha = 0.18f), Radii.pillShape)
                    .padding(horizontal = Space.step3, vertical = Space.step1 + 2.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowUp,
                    contentDescription = null,
                    tint = ValenColors.Text,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "Queue",
                    style = MaterialTheme.typography.labelMedium,
                    color = ValenColors.Text,
                )
            }
        }

        // Double-tap seek / play-pause transient pill
        AnimatedVisibility(
            visible = feedback != null,
            enter = fadeIn(Motion.fade()) + scaleIn(initialScale = 0.88f, animationSpec = Motion.standard()),
            exit = fadeOut(Motion.fade()) + scaleOut(targetScale = 0.92f, animationSpec = Motion.fade()),
            modifier = Modifier.align(Alignment.Center),
        ) {
            val current = feedback ?: return@AnimatedVisibility
            val icon = when (current.kind) {
                StageFeedbackKind.SEEK_BACK -> Icons.Rounded.FastRewind
                StageFeedbackKind.SEEK_FORWARD -> Icons.Rounded.FastForward
                StageFeedbackKind.PLAY -> Icons.Rounded.PlayArrow
                StageFeedbackKind.PAUSE -> Icons.Rounded.Pause
                StageFeedbackKind.NEXT -> Icons.Rounded.SkipNext
                StageFeedbackKind.PREVIOUS -> Icons.Rounded.SkipPrevious
                StageFeedbackKind.QUEUE -> Icons.Rounded.KeyboardArrowUp
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step2),
                modifier = Modifier
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color.Black.copy(alpha = 0.62f))
                    .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(22.dp))
                    .padding(horizontal = Space.step4, vertical = Space.step2 + 2.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = ValenColors.Primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = current.label,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = ValenColors.Text,
                )
            }
        }
    }
}
