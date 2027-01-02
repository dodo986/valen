/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * One answer out of a few: a track the options sit in, and a white pill that slides to the one
 * chosen. Used for audio quality.
 */
@Composable
fun <T> SegmentedFilter(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    label: (T) -> String,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val index = options.indexOf(selected).coerceAtLeast(0)
    BoxWithConstraints(
        modifier = modifier
            .widthIn(max = 380.dp)
            .fillMaxWidth()
            .height(Layout.hitTarget)
            .clip(Radii.pillShape)
            .background(ValenColors.Fill)
            .padding(Space.step1),
    ) {
        val segment: Dp = maxWidth / options.size.coerceAtLeast(1)
        val segmentPx = with(androidx.compose.ui.platform.LocalDensity.current) { segment.toPx() }
        val offsetPxState = animateFloatAsState(
            targetValue = segmentPx * index,
            animationSpec = if (reduced) Motion.fade() else Motion.chrome(),
            label = "segmentOffset",
        )
        Box(
            modifier = Modifier
                .graphicsLayer { translationX = offsetPxState.value }
                .width(segment)
                .fillMaxHeight()
                .clip(Radii.pillShape)
                .background(ValenColors.Primary),
        )
        Row(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
            options.forEach { option ->
                val on = option == selected
                val ink by animateColorAsState(
                    targetValue = if (on) ValenColors.OnPrimary else ValenColors.Text2,
                    animationSpec = Motion.press(),
                    label = "segmentInk",
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(Radii.pillShape)
                        .clickable(
                            interactionSource = rememberInteraction(),
                            indication = null,
                            role = Role.RadioButton,
                            onClick = { onSelect(option) },
                        ),
                ) {
                    Text(text = label(option), style = MaterialTheme.typography.labelMedium, color = ink, maxLines = 1)
                }
            }
        }
    }
}

/** Sentinel key for the optional "All" chip inside [FilterChips]. */
private object FilterAllKey

/** One animated liquid droplet inside [FilterChips]. */
private class LiquidChipBlob(
    val key: Any,
    startLeft: Float,
    startRight: Float,
    var restWidth: Float,
    var anchorKey: Any? = null,
    var departing: Boolean = false,
    initialBridge: Float = 0f,
) {
    val left: Animatable<Float, AnimationVector1D> = Animatable(startLeft)
    val right: Animatable<Float, AnimationVector1D> = Animatable(startRight)
    val bulge: Animatable<Float, AnimationVector1D> = Animatable(0f)
    val bridge: Animatable<Float, AnimationVector1D> = Animatable(initialBridge)

    val center: Float get() = (left.value + right.value) * 0.5f
}

/**
 * Chips for narrowing a search or filter: shares Valen's liquid pill animation with
 * [HomeFilterRail] and extends it to multi-select — adding a second chip splits a droplet from
 * the nearest active chip with a concave meniscus bridge, and removing one pulls it back in.
 */
@Composable
fun <T> FilterChips(
    options: List<T>,
    selected: Set<T>,
    onToggle: (T) -> Unit,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    allLabel: String? = null,
    allSelected: Boolean = false,
    onAll: (() -> Unit)? = null,
) {
    val compact = LocalChrome.current.compact
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current
    val scrollState = rememberScrollState()
    val bounds = remember { mutableStateMapOf<Any, Pair<Float, Float>>() }
    val blobs = remember { mutableStateListOf<LiquidChipBlob>() }
    var viewportWidth by remember { mutableStateOf(0) }
    var initialized by remember { mutableStateOf(false) }

    val activeKeys: List<Any> = remember(options, selected, allLabel, allSelected, onAll != null) {
        if (allLabel != null && onAll != null && allSelected) {
            listOf(FilterAllKey)
        } else {
            options.filter { it in selected }.map { it as Any }
        }
    }

    val boundsVersion = activeKeys.map { bounds[it] }
    LaunchedEffect(activeKeys, boundsVersion, reduced) {
        if (activeKeys.isEmpty()) {
            blobs.clear()
            return@LaunchedEffect
        }
        val targets = activeKeys.mapNotNull { key -> bounds[key]?.let { key to it } }.toMap()
        if (targets.size < activeKeys.size) return@LaunchedEffect

        if (!initialized || reduced) {
            initialized = true
            blobs.clear()
            activeKeys.forEach { key ->
                val (l, r) = targets.getValue(key)
                blobs.add(LiquidChipBlob(key = key, startLeft = l, startRight = r, restWidth = (r - l).coerceAtLeast(1f)))
            }
            return@LaunchedEffect
        }

        val currentActive = blobs.filter { !it.departing }
        val currentKeys = currentActive.map { it.key }.toSet()
        val nextKeySet = activeKeys.toSet()
        val addedKeys = activeKeys.filter { it !in currentKeys }
        val removedBlobs = currentActive.filter { it.key !in nextKeySet }

        val targetCenterOf: (Any) -> Float = { key ->
            val (l, r) = targets.getValue(key)
            (l + r) * 0.5f
        }

        // Scroll target: keep the newly added chip (or first active chip) comfortably visible.
        val focusKey = addedKeys.lastOrNull() ?: activeKeys.firstOrNull()
        val focusTarget = focusKey?.let { targets[it] }

        // Helper to animate one blob's leading/trailing edges toward a chip's bounds.
        suspend fun animateEdges(blob: LiquidChipBlob, toLeft: Float, toRight: Float) = coroutineScope {
            val movingRight = toLeft >= blob.left.value
            launch { blob.left.animateTo(toLeft, if (movingRight) Motion.liquidTrail() else Motion.liquidLead()) }
            launch { blob.right.animateTo(toRight, if (movingRight) Motion.liquidLead() else Motion.liquidTrail()) }
        }

        coroutineScope {
            if (focusTarget != null && viewportWidth > 0) {
                launch {
                    val (tL, tR) = focusTarget
                    val padPx = with(density) { Space.step2.toPx() }
                    val minScroll = (tL - padPx).roundToInt().coerceAtLeast(0)
                    val maxScroll = (tR + padPx - viewportWidth).roundToInt().coerceIn(0, scrollState.maxValue)
                    val desired = when {
                        tL - padPx < scrollState.value -> minScroll
                        tR + padPx > scrollState.value + viewportWidth -> maxScroll
                        else -> scrollState.value
                    }
                    if (desired != scrollState.value) {
                        scrollState.animateScrollTo(desired, Motion.standard())
                    }
                }
            }

            // Clean up any stale departing blobs from interrupted transitions.
            blobs.removeAll { it.departing && it.key !in nextKeySet }

            when {
                // 1-to-1 glide (e.g. All -> Spotify, Spotify -> All, single-select switch)
                currentActive.size == 1 && activeKeys.size == 1 && addedKeys.size == 1 -> {
                    val old = currentActive.first()
                    val newKey = activeKeys.first()
                    val (tL, tR) = targets.getValue(newKey)
                    val startL = old.left.value
                    val startR = old.right.value
                    blobs.remove(old)
                    val moved = LiquidChipBlob(
                        key = newKey,
                        startLeft = startL,
                        startRight = startR,
                        restWidth = (tR - tL).coerceAtLeast(1f),
                    )
                    blobs.add(moved)
                    launch { animateEdges(moved, tL, tR) }
                    launch {
                        delay(110L)
                        moved.bulge.snapTo(1f)
                        moved.bulge.animateTo(0f, Motion.jelly())
                    }
                }

                // Multi-select split / merge / mixed transition
                else -> {
                    // Existing blobs that remain selected settle to their current bounds.
                    val staying = blobs.filter { !it.departing && it.key in nextKeySet }
                    staying.forEach { blob ->
                        val (tL, tR) = targets.getValue(blob.key)
                        blob.restWidth = (tR - tL).coerceAtLeast(1f)
                        if (abs(blob.left.value - tL) > 0.5f || abs(blob.right.value - tR) > 0.5f) {
                            launch { animateEdges(blob, tL, tR) }
                        }
                    }

                    // Spawn new blobs by splitting from the nearest existing blob (or departing blob).
                    val donors = staying.ifEmpty { removedBlobs }
                    addedKeys.forEach { newKey ->
                        val (tL, tR) = targets.getValue(newKey)
                        val newCenter = (tL + tR) * 0.5f
                        val parent = donors.minByOrNull { abs(it.center - newCenter) }
                        val spawned = if (parent != null) {
                            LiquidChipBlob(
                                key = newKey,
                                startLeft = parent.left.value,
                                startRight = parent.right.value,
                                restWidth = (tR - tL).coerceAtLeast(1f),
                                anchorKey = parent.key.takeIf { it in nextKeySet },
                                initialBridge = if (parent.key in nextKeySet) 1f else 0f,
                            )
                        } else {
                            LiquidChipBlob(
                                key = newKey,
                                startLeft = tL,
                                startRight = tR,
                                restWidth = (tR - tL).coerceAtLeast(1f),
                            )
                        }
                        blobs.add(spawned)
                        launch { animateEdges(spawned, tL, tR) }
                        if (spawned.anchorKey != null && parent != null) {
                            launch {
                                spawned.bridge.animateTo(0f, tween(Motion.EnterMs, easing = Motion.Enter))
                                spawned.anchorKey = null
                            }
                            launch {
                                parent.bulge.snapTo(-0.55f)
                                parent.bulge.animateTo(0f, Motion.jelly())
                            }
                        }
                        launch {
                            delay(110L)
                            spawned.bulge.snapTo(1f)
                            spawned.bulge.animateTo(0f, Motion.jelly())
                        }
                    }

                    // Departing blobs merge into the nearest surviving target blob.
                    removedBlobs.forEach { gone ->
                        val targetKey = activeKeys.minByOrNull { abs(targetCenterOf(it) - gone.center) } ?: return@forEach
                        val (tL, tR) = targets.getValue(targetKey)
                        val receiver = blobs.firstOrNull { !it.departing && it.key == targetKey }
                        gone.departing = true
                        gone.anchorKey = targetKey
                        launch {
                            gone.bridge.snapTo(1f)
                            coroutineScope {
                                launch { animateEdges(gone, tL, tR) }
                                launch { gone.bridge.animateTo(0f, tween(Motion.EnterMs, easing = Motion.Enter)) }
                            }
                            blobs.remove(gone)
                            if (receiver != null && !receiver.departing) {
                                receiver.bulge.snapTo(1f)
                                receiver.bulge.animateTo(0f, Motion.jelly())
                            }
                        }
                    }
                }
            }
        }
    }

    val primary = ValenColors.Primary
    val sheen = ValenColors.GlassSpecular.copy(alpha = 0.24f)
    val bridgePath = remember { Path() }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .bleed(Space.step2)
            .onSizeChanged { viewportWidth = it.width }
            .horizontalScroll(scrollState),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Space.step2),
            modifier = Modifier
                .padding(horizontal = Space.step2)
                .drawBehind {
                    val baseH = 36.dp.toPx()
                    val topBase = (size.height - baseH) / 2f
                    val maxBridgeGap = 220.dp.toPx()

                    // 1. Draw concave meniscus bridges connecting splitting/merging droplets.
                    for (i in 0 until blobs.size) {
                        val b = blobs[i]
                        val bridgeStrength = b.bridge.value
                        val aKey = b.anchorKey ?: continue
                        if (bridgeStrength <= 0.02f) continue
                        val a = blobs.firstOrNull { it.key == aKey } ?: continue
                        val leftBlob = if (a.center <= b.center) a else b
                        val rightBlob = if (a.center <= b.center) b else a
                        val gap = rightBlob.left.value - leftBlob.right.value
                        if (gap <= 0.5f || gap >= maxBridgeGap) continue
                        val prox = (1f - gap / maxBridgeGap).coerceIn(0f, 1f)
                        val t = (bridgeStrength * prox).coerceIn(0f, 1f)
                        if (t <= 0.02f) continue

                        val cy = size.height * 0.5f
                        val startX = leftBlob.right.value - baseH * 0.26f
                        val endX = rightBlob.left.value + baseH * 0.26f
                        val midX = (startX + endX) * 0.5f
                        val endHalfH = baseH * (0.24f + 0.16f * t)
                        val waistHalfH = baseH * (0.04f + 0.20f * t)

                        bridgePath.reset()
                        bridgePath.moveTo(startX, cy - endHalfH)
                        bridgePath.cubicTo(
                            midX,
                            cy - waistHalfH,
                            midX,
                            cy - waistHalfH,
                            endX,
                            cy - endHalfH,
                        )
                        bridgePath.lineTo(endX, cy + endHalfH)
                        bridgePath.cubicTo(
                            midX,
                            cy + waistHalfH,
                            midX,
                            cy + waistHalfH,
                            startX,
                            cy + endHalfH,
                        )
                        bridgePath.close()
                        drawPath(path = bridgePath, color = primary)
                    }

                    // 2. Draw each liquid pill droplet with volume-preserving squash and dome sheen.
                    for (i in 0 until blobs.size) {
                        val b = blobs[i]
                        val l = b.left.value
                        val r = b.right.value
                        val w = (r - l).coerceAtLeast(1f)
                        val restW = b.restWidth.coerceAtLeast(1f)
                        val stretch = ((w - restW) / restW).coerceIn(0f, 1.5f)
                        val h = (baseH * (1f - 0.11f * stretch.coerceAtMost(1f) + 0.045f * b.bulge.value))
                            .coerceIn(baseH * 0.72f, size.height)
                        val top = if (size.height > baseH) (size.height - h) / 2f else topBase
                        val cr = CornerRadius(h / 2f, h / 2f)
                        drawRoundRect(
                            color = primary,
                            topLeft = Offset(l, top),
                            size = Size(w, h),
                            cornerRadius = cr,
                        )
                        drawRoundRect(
                            brush = Brush.verticalGradient(
                                0f to sheen,
                                0.55f to Color.Transparent,
                                startY = top,
                                endY = top + h,
                            ),
                            topLeft = Offset(l, top),
                            size = Size(w, h),
                            cornerRadius = cr,
                        )
                    }
                },
        ) {
            if (allLabel != null && onAll != null) {
                LiquidFilterChip(
                    label = allLabel,
                    selected = allSelected,
                    compact = compact,
                    reduced = reduced,
                    onClick = onAll,
                    modifier = Modifier.onGloballyPositioned { coords ->
                        val x = coords.positionInParent().x
                        val next = x to (x + coords.size.width.toFloat())
                        if (bounds[FilterAllKey] != next) bounds[FilterAllKey] = next
                    },
                )
            }
            options.forEach { option ->
                val isSelected = !allSelected && option in selected
                LiquidFilterChip(
                    label = label(option),
                    selected = isSelected,
                    compact = compact,
                    reduced = reduced,
                    onClick = { onToggle(option) },
                    modifier = Modifier.onGloballyPositioned { coords ->
                        val x = coords.positionInParent().x
                        val next = x to (x + coords.size.width.toFloat())
                        if (bounds[option as Any] != next) bounds[option as Any] = next
                    },
                )
            }
        }
    }
}

@Composable
private fun LiquidFilterChip(
    label: String,
    selected: Boolean,
    compact: Boolean,
    reduced: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = rememberInteraction()
    val hovered = if (compact) false else source.collectIsHoveredAsState().value
    val fill by animateColorAsState(
        targetValue = when {
            selected -> Color.Transparent
            hovered -> ValenColors.FillStrong
            else -> ValenColors.Fill
        },
        animationSpec = Motion.press(),
        label = "chipFill",
    )
    val ink by animateColorAsState(
        targetValue = if (selected) ValenColors.OnPrimary else ValenColors.Text,
        animationSpec = Motion.standard(),
        label = "chipInk",
    )
    val lens = animateFloatAsState(
        targetValue = if (selected && !reduced) 1.04f else 1f,
        animationSpec = Motion.liquid(),
        label = "chipLens",
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(Layout.hitTarget)
            .pressScale(source)
            .clickable(interactionSource = source, indication = null, role = Role.Checkbox, onClick = onClick),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .height(36.dp)
                .clip(Radii.pillShape)
                .drawBehind {
                    val c = fill
                    if (c.alpha > 0.005f) {
                        val cr = CornerRadius(size.height / 2f, size.height / 2f)
                        drawRoundRect(color = c, cornerRadius = cr)
                    }
                }
                .padding(horizontal = Space.step4),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = ink,
                maxLines = 1,
                modifier = Modifier.graphicsLayer {
                    val s = lens.value
                    scaleX = s
                    scaleY = s
                },
            )
        }
    }
}

/**
 * A single-choice horizontal row of chips sharing one unified liquid droplet.
 *
 * When the choice moves, the droplet's leading edge runs ahead on [Motion.liquidLead] and its
 * trailing edge follows on [Motion.liquidTrail], squashing slightly as it stretches and settling
 * with a [Motion.jelly] bulge. Every chip's label flips to [ValenColors.OnPrimary] strictly
 * inside the droplet's live horizontal bounds (the same paint-edge cut as the update pill), and
 * the row scrolls the chosen chip into view on [Motion.liquid]. Requests zero frames once settled.
 */
@Composable
fun <T> ChipRow(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = Space.step2,
) {
    val compact = LocalChrome.current.compact
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current
    val scrollState = rememberScrollState()
    val bounds = remember { mutableStateMapOf<Int, Pair<Float, Float>>() }
    var viewportWidth by remember { mutableStateOf(0) }

    val selectedIndex = options.indexOf(selected).coerceAtLeast(0)
    val left = remember { Animatable(0f) }
    val right = remember { Animatable(0f) }
    val bulge = remember { Animatable(0f) }
    var restWidth by remember { mutableStateOf(1f) }
    var initialized by remember { mutableStateOf(false) }

    val targetBounds = bounds[selectedIndex]
    LaunchedEffect(selectedIndex, targetBounds, viewportWidth, reduced) {
        val (tL, tR) = targetBounds ?: return@LaunchedEffect
        val targetW = (tR - tL).coerceAtLeast(1f)
        val padPx = with(density) { (horizontalPadding + Space.step4).toPx() }
        val desiredScroll = if (viewportWidth > 0) {
            val minScroll = (tL - padPx).roundToInt().coerceAtLeast(0)
            val maxScroll = (tR + padPx - viewportWidth).roundToInt().coerceIn(0, scrollState.maxValue)
            when {
                tL - padPx < scrollState.value -> minScroll
                tR + padPx > scrollState.value + viewportWidth -> maxScroll
                else -> scrollState.value
            }
        } else {
            scrollState.value
        }
        if (!initialized || reduced) {
            initialized = true
            restWidth = targetW
            left.snapTo(tL)
            right.snapTo(tR)
            bulge.snapTo(0f)
            if (viewportWidth > 0 && desiredScroll != scrollState.value) {
                scrollState.scrollTo(desiredScroll)
            }
            return@LaunchedEffect
        }
        val movingRight = tL >= left.value
        restWidth = targetW
        coroutineScope {
            if (viewportWidth > 0 && desiredScroll != scrollState.value) {
                launch {
                    scrollState.animateScrollTo(desiredScroll, Motion.liquid())
                }
            }
            launch { left.animateTo(tL, if (movingRight) Motion.liquidTrail() else Motion.liquidLead()) }
            launch { right.animateTo(tR, if (movingRight) Motion.liquidLead() else Motion.liquidTrail()) }
            launch {
                delay(110L)
                bulge.snapTo(1f)
                bulge.animateTo(0f, Motion.jelly())
            }
        }
    }

    val primary = ValenColors.Primary
    val sheen = ValenColors.GlassSpecular.copy(alpha = 0.24f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { viewportWidth = it.width }
            .horizontalScroll(scrollState),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Space.step2),
            modifier = Modifier
                .padding(horizontal = horizontalPadding)
                .drawBehind {
                    if (!initialized) return@drawBehind
                    val baseH = 36.dp.toPx()
                    val topBase = (size.height - baseH) / 2f
                    val l = left.value
                    val r = right.value
                    val w = (r - l).coerceAtLeast(1f)
                    val stretch = ((w - restWidth) / restWidth.coerceAtLeast(1f)).coerceIn(0f, 1.5f)
                    val h = (baseH * (1f - 0.11f * stretch.coerceAtMost(1f) + 0.045f * bulge.value))
                        .coerceIn(baseH * 0.72f, size.height)
                    val top = if (size.height > baseH) (size.height - h) / 2f else topBase
                    val cr = CornerRadius(h / 2f, h / 2f)
                    drawRoundRect(
                        color = primary,
                        topLeft = Offset(l, top),
                        size = Size(w, h),
                        cornerRadius = cr,
                    )
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            0f to sheen,
                            0.55f to Color.Transparent,
                            startY = top,
                            endY = top + h,
                        ),
                        topLeft = Offset(l, top),
                        size = Size(w, h),
                        cornerRadius = cr,
                    )
                },
        ) {
            options.forEachIndexed { index, option ->
                val isSelected = index == selectedIndex
                val chipBounds = bounds[index]
                UnifiedChipItem(
                    label = label(option),
                    selected = isSelected,
                    compact = compact,
                    reduced = reduced,
                    chipLeft = chipBounds?.first ?: 0f,
                    dropletLeft = { if (initialized) left.value else -10_000f },
                    dropletRight = { if (initialized) right.value else -10_000f },
                    onClick = { onSelect(option) },
                    modifier = Modifier.onGloballyPositioned { coords ->
                        val x = coords.positionInParent().x
                        val next = x to (x + coords.size.width.toFloat())
                        if (bounds[index] != next) bounds[index] = next
                    },
                )
            }
        }
    }
}

@Composable
private fun UnifiedChipItem(
    label: String,
    selected: Boolean,
    compact: Boolean,
    reduced: Boolean,
    chipLeft: Float,
    dropletLeft: () -> Float,
    dropletRight: () -> Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = rememberInteraction()
    val hovered = if (compact) false else source.collectIsHoveredAsState().value
    val fill by animateColorAsState(
        targetValue = when {
            selected -> Color.Transparent
            hovered -> ValenColors.FillStrong
            else -> ValenColors.Fill
        },
        animationSpec = Motion.press(),
        label = "chipRowFill",
    )
    val lens = animateFloatAsState(
        targetValue = if (selected && !reduced) 1.035f else 1f,
        animationSpec = Motion.liquid(),
        label = "chipRowLens",
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(Layout.hitTarget)
            .pressScale(source)
            .clickable(interactionSource = source, indication = null, role = Role.RadioButton, onClick = onClick),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .height(36.dp)
                .clip(Radii.pillShape)
                .drawBehind {
                    val c = fill
                    if (c.alpha > 0.005f) {
                        val cr = CornerRadius(size.height / 2f, size.height / 2f)
                        drawRoundRect(color = c, cornerRadius = cr)
                    }
                }
                .padding(horizontal = Space.step4),
        ) {
            val scaleMod = Modifier.graphicsLayer {
                val s = lens.value
                scaleX = s
                scaleY = s
            }
            // Base ink (visible everywhere outside the traveling droplet).
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = ValenColors.Text,
                maxLines = 1,
                modifier = scaleMod,
            )
            // On-primary ink clipped strictly to the droplet's live horizontal slice.
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = ValenColors.OnPrimary,
                maxLines = 1,
                modifier = scaleMod.drawWithContent {
                    val padPx = Space.step4.toPx()
                    val textOriginInRow = chipLeft + padPx
                    val clipL = (dropletLeft() - textOriginInRow).coerceIn(0f, size.width)
                    val clipR = (dropletRight() - textOriginInRow).coerceIn(0f, size.width)
                    if (clipR > clipL + 0.5f) {
                        clipRect(left = clipL, top = 0f, right = clipR, bottom = size.height) {
                            this@drawWithContent.drawContent()
                        }
                    }
                },
            )
        }
    }
}

/** A standalone pill chip: primary fill with dark ink when on, a translucent fill when off. */
@Composable
fun FilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = rememberInteraction()
    val hovered by source.collectIsHoveredAsState()
    val fill by animateColorAsState(
        targetValue = when {
            selected -> ValenColors.Primary
            hovered -> ValenColors.FillStrong
            else -> ValenColors.Fill
        },
        animationSpec = Motion.press(),
        label = "chipFill",
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(Layout.hitTarget)
            .pressScale(source)
            .clickable(interactionSource = source, indication = null, role = Role.Checkbox, onClick = onClick),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .height(36.dp)
                .clip(Radii.pillShape)
                .background(fill)
                .padding(horizontal = Space.step4),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) ValenColors.OnPrimary else ValenColors.Text,
                maxLines = 1,
            )
        }
    }
}
