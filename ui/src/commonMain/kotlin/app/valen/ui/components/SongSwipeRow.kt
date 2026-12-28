/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import app.valen.ui.util.HapticCue
import app.valen.ui.util.LocalHaptics
import kotlinx.coroutines.launch
import kotlin.math.abs

private val CommitThreshold = 76.dp
private val MaxSwipeTravel = 128.dp
private const val FlingVelocityDp = 540f

/**
 * Swipeable song row painted in Valen's round-marker language: pulling the row drags paper aside
 * to expose a seeded marker-ink swath underneath, popping the action pill and ticking haptics as
 * it crosses the commit threshold.
 */
@Composable
fun SongSwipeRow(
    onSwipeRight: (() -> Unit)? = null,
    rightLabel: String = "Queue",
    rightIcon: ImageVector = Icons.AutoMirrored.Rounded.PlaylistAdd,
    onSwipeLeft: (() -> Unit)? = null,
    leftLabel: String = "Like",
    leftIcon: ImageVector = Icons.Rounded.Favorite,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (onSwipeRight == null && onSwipeLeft == null) {
        Box(modifier = modifier.fillMaxWidth()) { content() }
        return
    }
    val scope = app.valen.ui.LocalAppScope.current
    val reduced = LocalReducedMotion.current
    val haptics = LocalHaptics.current
    val density = LocalDensity.current
    val commitPx = with(density) { CommitThreshold.toPx() }
    val maxPx = with(density) { MaxSwipeTravel.toPx() }
    val flingPx = with(density) { FlingVelocityDp.dp.toPx() }

    val cRight by rememberUpdatedState(onSwipeRight)
    val cLeft by rememberUpdatedState(onSwipeLeft)
    val offsetX = remember { Animatable(0f) }

    val dragging by remember { derivedStateOf { abs(offsetX.value) > 2f } }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(if (dragging) Modifier.clip(Radii.rowShape) else Modifier),
    ) {
        if (dragging) {
            SwipeRevealOverlay(
                offsetX = offsetX,
                commitPx = commitPx,
                reduced = reduced,
                haptics = haptics,
                rightLabel = rightLabel,
                rightIcon = rightIcon,
                leftLabel = leftLabel,
                leftIcon = leftIcon,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (dragging) {
                        Modifier.graphicsLayer { translationX = offsetX.value }
                    } else {
                        Modifier
                    },
                )
                .pointerInput(cRight != null, cLeft != null, reduced) {
                    val tracker = VelocityTracker()
                    detectHorizontalDragGestures(
                        onDragStart = { tracker.resetTracking() },
                        onDragEnd = {
                            val vx = tracker.calculateVelocity().x
                            val x = offsetX.value
                            val fireRight = cRight != null && (x >= commitPx || (x > commitPx * 0.45f && vx >= flingPx))
                            val fireLeft = cLeft != null && (x <= -commitPx || (x < -commitPx * 0.45f && vx <= -flingPx))
                            scope.launch {
                                offsetX.animateTo(0f, if (reduced) Motion.fade() else Motion.paperSettle())
                            }
                            if (fireRight) cRight?.invoke()
                            else if (fireLeft) cLeft?.invoke()
                        },
                        onDragCancel = {
                            scope.launch {
                                offsetX.animateTo(0f, if (reduced) Motion.fade() else Motion.paperSettle())
                            }
                        },
                    ) { change, delta ->
                        val minX = if (cLeft != null) -maxPx else 0f
                        val maxX = if (cRight != null) maxPx else 0f
                        val next = offsetX.value + delta
                        val resisted = if (abs(next) > commitPx) {
                            val sign = if (next >= 0f) 1f else -1f
                            sign * (commitPx + (abs(next) - commitPx) * 0.35f)
                        } else {
                            next
                        }
                        val clamped = resisted.coerceIn(minX, maxX)
                        if (clamped != 0f || offsetX.value != 0f) {
                            change.consume()
                            tracker.addPosition(change.uptimeMillis, change.position)
                            scope.launch { offsetX.snapTo(clamped) }
                        }
                    }
                },
        ) {
            content()
        }
    }
}

/**
 * Only composed while a row is actively being dragged so idle scrolling rows allocate zero
 * color/scale animations, LaunchedEffects, clip paths, or RenderNode layers.
 */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.SwipeRevealOverlay(
    offsetX: Animatable<Float, *>,
    commitPx: Float,
    reduced: Boolean,
    haptics: app.valen.ui.util.ValenHaptics,
    rightLabel: String,
    rightIcon: ImageVector,
    leftLabel: String,
    leftIcon: ImageVector,
) {
    val isRight by remember { derivedStateOf { offsetX.value >= 0f } }
    val committed by remember(commitPx) { derivedStateOf { abs(offsetX.value) >= commitPx } }

    var wasCommitted by remember { mutableStateOf(false) }
    LaunchedEffect(committed) {
        if (committed && !wasCommitted) haptics.play(HapticCue.PaintDip)
        wasCommitted = committed
    }

    val pillPop by animateFloatAsState(
        targetValue = if (committed && !reduced) 1.08f else 1f,
        animationSpec = Motion.squish(),
        label = "swipePillPop",
    )
    val inkTone by animateColorAsState(
        targetValue = if (committed) ValenColors.Primary else ValenColors.Container,
        animationSpec = Motion.press(),
        label = "swipeInk",
    )
    val onInkTone by animateColorAsState(
        targetValue = if (committed) ValenColors.OnPrimary else ValenColors.OnContainer,
        animationSpec = Motion.press(),
        label = "swipeOnInk",
    )

    val rightSide = isRight
    val containerColor = ValenColors.Container
    val primaryColor = ValenColors.Primary
    val markerPath = remember { Path() }
    Canvas(modifier = Modifier.matchParentSize()) {
        val x = offsetX.value
        val reach = abs(x).coerceAtMost(size.width)
        val progress = (reach / commitPx.coerceAtLeast(1f)).coerceIn(0f, 1.3f)
        val bgColor = if (progress >= 1f) primaryColor.copy(alpha = 0.22f) else containerColor.copy(alpha = 0.34f)
        val startX = if (rightSide) 0f else size.width - reach
        drawRoundRect(
            color = bgColor,
            topLeft = Offset(startX, 0f),
            size = Size(reach, size.height),
            cornerRadius = CornerRadius(14.dp.toPx()),
        )
        if (reach > 12.dp.toPx()) {
            val yMid = size.height * 0.5f
            val edgeX = if (rightSide) reach - 6.dp.toPx() else size.width - reach + 6.dp.toPx()
            val anchorX = if (rightSide) 8.dp.toPx() else size.width - 8.dp.toPx()
            markerPath.reset()
            markerPath.moveTo(anchorX, yMid + 1.5.dp.toPx())
            markerPath.quadraticTo(
                (anchorX + edgeX) * 0.5f,
                yMid - 3.dp.toPx(),
                edgeX,
                yMid - 1.dp.toPx(),
            )
            drawPath(
                path = markerPath,
                color = primaryColor.copy(alpha = (0.28f * progress).coerceAtMost(0.42f)),
                style = Stroke(width = 16.dp.toPx(), cap = StrokeCap.Round),
            )
        }
    }
    Box(
        contentAlignment = if (rightSide) Alignment.CenterStart else Alignment.CenterEnd,
        modifier = Modifier
            .matchParentSize()
            .padding(horizontal = Space.step4),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.step1),
            modifier = Modifier
                .graphicsLayer {
                    val progress = (abs(offsetX.value) / commitPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
                    val s = (0.76f + 0.24f * progress) * pillPop
                    scaleX = s
                    scaleY = s
                    alpha = ((progress - 0.12f) / 0.5f).coerceIn(0f, 1f)
                },
        ) {
            Icon(
                imageVector = if (rightSide) rightIcon else leftIcon,
                contentDescription = null,
                tint = if (committed) inkTone else onInkTone,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = if (rightSide) rightLabel else leftLabel,
                style = MaterialTheme.typography.labelMedium,
                color = if (committed) ValenColors.Text else ValenColors.Text2,
            )
        }
    }
}
