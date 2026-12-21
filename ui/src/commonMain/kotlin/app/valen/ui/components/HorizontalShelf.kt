/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * A horizontal shelf of cards or posters. On compact touch screens it is a plain [LazyRow]; on
 * desktop (`!chrome.compact`) it adds soft edge-fade scrims and animated glass left/right arrow
 * buttons so mouse users can glide through overflowing shelves without hunting for a scrollbar.
 *
 * Note: Home lives inside `backdropSource`, so arrow buttons draw their frosted dark glass look
 * directly from [ValenColors] rather than reading `LocalBackdrop`.
 */
@Composable
fun HorizontalShelf(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(Space.step4),
    arrowCenterY: Dp? = null,
    arrowSize: Dp = 44.dp,
    label: String = "shelf",
    content: LazyListScope.() -> Unit,
) {
    val chrome = LocalChrome.current
    val reduced = LocalReducedMotion.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    if (chrome.compact) {
        LazyRow(
            state = state,
            horizontalArrangement = horizontalArrangement,
            contentPadding = PaddingValues(horizontal = chrome.gutter),
            modifier = modifier
                .fillMaxWidth()
                .bleed(chrome.gutter),
            content = content,
        )
        return
    }

    val shelfInteraction = remember { MutableInteractionSource() }
    val shelfHovered by shelfInteraction.collectIsHoveredAsState()
    val canScrollBackward by remember(state) { derivedStateOf { state.canScrollBackward } }
    val canScrollForward by remember(state) { derivedStateOf { state.canScrollForward } }
    var scrollJob by remember { mutableStateOf<Job?>(null) }

    val scrimSpec = if (reduced) Motion.fade<Float>() else Motion.standard<Float>()
    val leftScrimAlpha by animateFloatAsState(
        targetValue = if (canScrollBackward) 1f else 0f,
        animationSpec = scrimSpec,
        label = "shelfLeftScrim",
    )
    val rightScrimAlpha by animateFloatAsState(
        targetValue = if (canScrollForward) 1f else 0f,
        animationSpec = scrimSpec,
        label = "shelfRightScrim",
    )

    val slidePx = with(density) { Motion.ShelfArrowSlide.roundToPx() }
    val scrollByDirection: (Int) -> Unit = { direction ->
        scrollJob?.cancel()
        val viewportWidth = state.layoutInfo.viewportSize.width.toFloat()
        val minStep = with(density) { 280.dp.toPx() }
        val delta = (viewportWidth * 0.78f).coerceAtLeast(minStep) * direction
        scrollJob = scope.launch {
            if (reduced) {
                state.scrollBy(delta)
            } else {
                state.animateScrollBy(
                    value = delta,
                    animationSpec = tween(durationMillis = Motion.ShelfScrollMs, easing = Motion.Standard),
                )
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .bleed(chrome.gutter)
            .hoverable(shelfInteraction),
    ) {
        LazyRow(
            state = state,
            horizontalArrangement = horizontalArrangement,
            contentPadding = PaddingValues(horizontal = chrome.gutter),
            modifier = Modifier
                .fillMaxWidth()
                .touchDragScroll(state, Orientation.Horizontal),
            content = content,
        )

        // Non-interactive edge-fade scrims that visually ground the floating arrows.
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawBehind {
                    val scrimWidth = 72.dp.toPx().coerceAtMost(size.width * 0.25f)
                    if (leftScrimAlpha > 0.005f) {
                        val edgeColor = ValenColors.Background.copy(alpha = 0.88f * leftScrimAlpha)
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(edgeColor, Color.Transparent),
                                startX = 0f,
                                endX = scrimWidth,
                            ),
                            topLeft = Offset.Zero,
                            size = Size(scrimWidth, size.height),
                        )
                    }
                    if (rightScrimAlpha > 0.005f) {
                        val edgeColor = ValenColors.Background.copy(alpha = 0.88f * rightScrimAlpha)
                        val startX = size.width - scrimWidth
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(Color.Transparent, edgeColor),
                                startX = startX,
                                endX = size.width,
                            ),
                            topLeft = Offset(startX, 0f),
                            size = Size(scrimWidth, size.height),
                        )
                    }
                },
        )

        val topOffset = arrowCenterY?.let { (it - arrowSize / 2).coerceAtLeast(0.dp) }
        val leftAlignment = if (topOffset != null) Alignment.TopStart else Alignment.CenterStart
        val rightAlignment = if (topOffset != null) Alignment.TopEnd else Alignment.CenterEnd
        val leftPadding = if (topOffset != null) {
            PaddingValues(start = 12.dp, top = topOffset)
        } else {
            PaddingValues(start = 12.dp)
        }
        val rightPadding = if (topOffset != null) {
            PaddingValues(end = 12.dp, top = topOffset)
        } else {
            PaddingValues(end = 12.dp)
        }

        AnimatedVisibility(
            visible = canScrollBackward,
            enter = if (reduced) {
                fadeIn(Motion.fade())
            } else {
                fadeIn(Motion.enter()) +
                    slideInHorizontally(Motion.liquid()) { -slidePx } +
                    scaleIn(Motion.liquid(), initialScale = 0.78f)
            },
            exit = if (reduced) {
                fadeOut(Motion.fade())
            } else {
                fadeOut(Motion.exit()) +
                    slideOutHorizontally(Motion.exit()) { -slidePx } +
                    scaleOut(Motion.exit(), targetScale = 0.78f)
            },
            modifier = Modifier
                .align(leftAlignment)
                .padding(leftPadding),
        ) {
            ShelfArrowButton(
                direction = -1,
                arrowSize = arrowSize,
                shelfHovered = shelfHovered,
                contentDescription = "Scroll $label left",
                onClick = { scrollByDirection(-1) },
            )
        }

        AnimatedVisibility(
            visible = canScrollForward,
            enter = if (reduced) {
                fadeIn(Motion.fade())
            } else {
                fadeIn(Motion.enter()) +
                    slideInHorizontally(Motion.liquid()) { slidePx } +
                    scaleIn(Motion.liquid(), initialScale = 0.78f)
            },
            exit = if (reduced) {
                fadeOut(Motion.fade())
            } else {
                fadeOut(Motion.exit()) +
                    slideOutHorizontally(Motion.exit()) { slidePx } +
                    scaleOut(Motion.exit(), targetScale = 0.78f)
            },
            modifier = Modifier
                .align(rightAlignment)
                .padding(rightPadding),
        ) {
            ShelfArrowButton(
                direction = 1,
                arrowSize = arrowSize,
                shelfHovered = shelfHovered,
                contentDescription = "Scroll $label right",
                onClick = { scrollByDirection(1) },
            )
        }
    }
}

@Composable
internal fun ShelfArrowButton(
    direction: Int,
    arrowSize: Dp,
    shelfHovered: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val buttonInteraction = remember { MutableInteractionSource() }
    val hovered by buttonInteraction.collectIsHoveredAsState()
    val focused by buttonInteraction.collectIsFocusedAsState()
    val active = hovered || focused
    val emphasized = shelfHovered || active

    val restAlpha by animateFloatAsState(
        targetValue = if (emphasized) 1f else 0.82f,
        animationSpec = if (reduced) Motion.fade() else Motion.standard(),
        label = "shelfArrowAlpha",
    )
    val restShift by animateDpAsState(
        targetValue = if (reduced || emphasized) 0.dp else Motion.ShelfArrowRestOffset * direction,
        animationSpec = if (reduced) Motion.soft() else Motion.liquid(),
        label = "shelfArrowShift",
    )
    val hoverScale by animateFloatAsState(
        targetValue = if (!reduced && active) Motion.ShelfArrowHoverScale else 1f,
        animationSpec = if (reduced) Motion.soft() else Motion.liquid(),
        label = "shelfArrowHoverScale",
    )
    val haloAlpha by animateFloatAsState(
        targetValue = if (active) 0.34f else 0f,
        animationSpec = if (reduced) Motion.fade() else Motion.tint(),
        label = "shelfArrowHalo",
    )
    val rimColor by animateColorAsState(
        targetValue = if (active) ValenColors.Primary.copy(alpha = 0.72f) else ValenColors.GlassEdge,
        animationSpec = if (reduced) Motion.fade() else Motion.tint(),
        label = "shelfArrowRim",
    )
    val iconTint by animateColorAsState(
        targetValue = if (active) ValenColors.Text else ValenColors.Text.copy(alpha = 0.88f),
        animationSpec = if (reduced) Motion.fade() else Motion.tint(),
        label = "shelfArrowTint",
    )
    val hoverNudge by animateDpAsState(
        targetValue = if (!reduced && active) Motion.ShelfArrowNudge * direction else 0.dp,
        animationSpec = if (reduced) Motion.soft() else Motion.liquid(),
        label = "shelfArrowNudge",
    )
    val kickOffset = remember { Animatable(0f) }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(arrowSize)
            .graphicsLayer {
                alpha = restAlpha
                translationX = restShift.toPx()
                scaleX = hoverScale
                scaleY = hoverScale
            }
            .pressScale(buttonInteraction)
            .drawBehind {
                val radius = size.minDimension / 2f
                // Grounding shadow ring so the disc lifts off bright album covers.
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color.Black.copy(alpha = 0.48f), Color.Transparent),
                        center = center,
                        radius = radius * 1.45f,
                    ),
                    radius = radius * 1.45f,
                )
                if (haloAlpha > 0.005f) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(ValenColors.Primary.copy(alpha = haloAlpha), Color.Transparent),
                            center = center,
                            radius = radius * 1.55f,
                        ),
                        radius = radius * 1.55f,
                    )
                }
            }
            .clip(CircleShape)
            .background(ValenColors.Surface2.copy(alpha = 0.90f))
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        ValenColors.GlassSpecular.copy(alpha = if (active) 0.28f else 0.18f),
                        ValenColors.GlassSheen,
                        Color.Transparent,
                    ),
                ),
            )
            .border(width = 1.dp, color = rimColor, shape = CircleShape)
            .clickable(
                interactionSource = buttonInteraction,
                indication = null,
                role = Role.Button,
                onClick = {
                    if (!reduced) {
                        val kickPx = with(density) { Motion.KickDistance.toPx() } * direction
                        scope.launch {
                            kickOffset.animateTo(
                                targetValue = kickPx,
                                animationSpec = tween(durationMillis = Motion.KickMs, easing = Motion.Exit),
                            )
                            kickOffset.animateTo(0f, Motion.squish())
                        }
                    }
                    onClick()
                },
            ),
    ) {
        Icon(
            imageVector = if (direction < 0) Icons.Rounded.ChevronLeft else Icons.Rounded.ChevronRight,
            contentDescription = contentDescription,
            tint = iconTint,
            modifier = Modifier
                .size(arrowSize * 0.54f)
                .graphicsLayer {
                    translationX = hoverNudge.toPx() + kickOffset.value
                },
        )
    }
}
