/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.invalidatePlacement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Press squeezes a control and lets it spring back with a little overshoot, like something
 * elastic; skipped entirely when the host asks for less motion.
 *
 * Implemented as a [LayoutModifierNode] so idle buttons allocate zero Animatables, zero
 * coroutines during composition, and zero graphicsLayer RenderNodes until pressed.
 */
@Composable
fun Modifier.pressScale(source: MutableInteractionSource): Modifier {
    if (LocalReducedMotion.current) return this
    return this.then(PressScaleElement(source))
}

private data class PressScaleElement(
    private val source: MutableInteractionSource,
) : ModifierNodeElement<PressScaleNode>() {
    override fun create(): PressScaleNode = PressScaleNode(source)
    override fun update(node: PressScaleNode) {
        node.updateSource(source)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "pressScale"
    }
}

private class PressScaleNode(
    private var source: MutableInteractionSource,
) : Modifier.Node(), LayoutModifierNode {
    private var collectJob: Job? = null
    private var animJob: Job? = null
    private var anim: Animatable<Float, *>? = null
    private var scale = 1f

    override fun onAttach() {
        startCollecting()
    }

    override fun onDetach() {
        collectJob?.cancel()
        collectJob = null
        animJob?.cancel()
        animJob = null
        scale = 1f
    }

    fun updateSource(newSource: MutableInteractionSource) {
        if (source === newSource) return
        source = newSource
        if (isAttached) startCollecting()
    }

    private fun startCollecting() {
        collectJob?.cancel()
        collectJob = coroutineScope.launch {
            var pressCount = 0
            source.interactions.collect { interaction ->
                val wasPressed = pressCount > 0
                when (interaction) {
                    is PressInteraction.Press -> pressCount++
                    is PressInteraction.Release, is PressInteraction.Cancel -> pressCount = (pressCount - 1).coerceAtLeast(0)
                    else -> return@collect
                }
                val isPressed = pressCount > 0
                if (isPressed != wasPressed) {
                    animateTo(if (isPressed) Motion.PressedScale else 1f)
                }
            }
        }
    }

    private fun animateTo(target: Float) {
        animJob?.cancel()
        val a = anim ?: Animatable(scale).also { anim = it }
        animJob = coroutineScope.launch {
            a.animateTo(target, Motion.squish()) {
                if (scale != value) {
                    scale = value
                    invalidatePlacement()
                }
            }
            if (scale != a.value) {
                scale = a.value
                invalidatePlacement()
            }
        }
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            val s = scale
            if (s == 1f) {
                placeable.place(0, 0)
            } else {
                placeable.placeWithLayer(0, 0) {
                    scaleX = s
                    scaleY = s
                }
            }
        }
    }
}

@Composable
fun rememberInteraction(): MutableInteractionSource = remember { MutableInteractionSource() }

/**
 * The app's one way to make something pressable. No ripple: a pointer resting on it lifts the fill
 * a step, a press lifts it another, and keyboard focus shows the same lift, so every row, tile and
 * icon answers the same way on a desktop and under a finger.
 *
 * Uses a single [IndicationNodeFactory] node so scrolling lists allocate zero Animatables, zero
 * extra LaunchedEffects, and zero clip-path RenderNodes while rows are at rest.
 */
@Composable
fun Modifier.tap(
    onClick: () -> Unit,
    shape: Shape = RectangleShape,
    enabled: Boolean = true,
    source: MutableInteractionSource = rememberInteraction(),
    /** The fill at rest; hover and press are laid over it. */
    rest: Color = Color.Transparent,
    role: Role = Role.Button,
    /** A press held down: the way a finger opens a song's menu. */
    onLongClick: (() -> Unit)? = null,
    /**
     * The person is about to press this: a pointer has rested on it a moment, or a finger is
     * already down. For work worth starting early (a song's address); called once per approach.
     */
    onIntent: (() -> Unit)? = null,
): Modifier {
    val compact = LocalChrome.current.compact
    val intentRef = if (onIntent != null) rememberUpdatedState(onIntent) else null
    val indication = remember(shape, enabled, compact, intentRef) {
        ValenTapIndication(
            shape = shape,
            enabled = enabled,
            compact = compact,
            onIntent = intentRef?.let { ref -> { ref.value() } },
        )
    }
    // Only clip the subtree when a resting surface fill is requested (cards/tiles whose children
    // sit flush against the outer curve); transparent rows draw their press fill directly as an
    // outline only while active, eliminating per-row path clipping during scroll.
    val base = if (rest.alpha > 0f) {
        clip(shape).background(rest)
    } else {
        this
    }
    return if (onLongClick == null) {
        base.clickable(interactionSource = source, indication = indication, enabled = enabled, role = role, onClick = onClick)
    } else {
        @OptIn(ExperimentalFoundationApi::class)
        base.combinedClickable(
            interactionSource = source,
            indication = indication,
            enabled = enabled,
            role = role,
            onLongClick = onLongClick,
            onClick = onClick,
        )
    }
}

private data class ValenTapIndication(
    private val shape: Shape,
    private val enabled: Boolean,
    private val compact: Boolean,
    private val onIntent: (() -> Unit)?,
) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        ValenTapIndicationNode(interactionSource, shape, enabled, compact, onIntent)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ValenTapIndication) return false
        return shape == other.shape &&
            enabled == other.enabled &&
            compact == other.compact &&
            (onIntent != null) == (other.onIntent != null)
    }

    override fun hashCode(): Int {
        var h = shape.hashCode()
        h = 31 * h + enabled.hashCode()
        h = 31 * h + compact.hashCode()
        h = 31 * h + (onIntent != null).hashCode()
        return h
    }
}

private class ValenTapIndicationNode(
    private val source: InteractionSource,
    private val shape: Shape,
    private val enabled: Boolean,
    private val compact: Boolean,
    private val onIntent: (() -> Unit)?,
) : Modifier.Node(), DrawModifierNode {
    private var collectJob: Job? = null
    private var animJob: Job? = null
    private var hoverIntentJob: Job? = null
    private var alphaAnim: Animatable<Float, *>? = null
    private var overlayAlpha = 0f
    private var focused = false
    private var pressOrigin: Offset = Offset.Unspecified
    private var pressWeight = 0f

    private var cachedSize = Size.Unspecified
    private var cachedDirection: LayoutDirection? = null
    private var cachedOutline: Outline? = null

    override fun onAttach() {
        if (!enabled && onIntent == null) return
        collectJob = coroutineScope.launch {
            var presses = 0
            var hovers = 0
            var focuses = 0
            source.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        presses++
                        pressOrigin = interaction.pressPosition
                        pressWeight = 1f
                        hoverIntentJob?.cancel()
                        onIntent?.invoke()
                    }
                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        presses = (presses - 1).coerceAtLeast(0)
                        if (presses == 0) pressWeight = 0f
                    }
                    is HoverInteraction.Enter -> {
                        if (!compact) {
                            hovers++
                            if (onIntent != null && presses == 0) {
                                hoverIntentJob?.cancel()
                                hoverIntentJob = coroutineScope.launch {
                                    delay(Motion.IntentHoverMs)
                                    onIntent.invoke()
                                }
                            }
                        }
                    }
                    is HoverInteraction.Exit -> {
                        if (!compact) {
                            hovers = (hovers - 1).coerceAtLeast(0)
                            if (hovers == 0) hoverIntentJob?.cancel()
                        }
                    }
                    is FocusInteraction.Focus -> {
                        focuses++
                        if (!focused) {
                            focused = true
                            invalidateDraw()
                        }
                    }
                    is FocusInteraction.Unfocus -> {
                        focuses = (focuses - 1).coerceAtLeast(0)
                        if (focuses == 0 && focused) {
                            focused = false
                            invalidateDraw()
                        }
                    }
                    else -> return@collect
                }
                if (!enabled) return@collect
                val target = when {
                    presses > 0 -> ValenColors.Fill.alpha
                    hovers > 0 || focuses > 0 -> ValenColors.Hover.alpha
                    else -> 0f
                }
                animateAlpha(target)
            }
        }
    }

    override fun onDetach() {
        collectJob?.cancel()
        collectJob = null
        animJob?.cancel()
        animJob = null
        hoverIntentJob?.cancel()
        hoverIntentJob = null
        overlayAlpha = 0f
        focused = false
    }

    private fun animateAlpha(target: Float) {
        if (target == overlayAlpha && animJob?.isActive != true) return
        animJob?.cancel()
        val a = alphaAnim ?: Animatable(overlayAlpha).also { alphaAnim = it }
        animJob = coroutineScope.launch {
            a.animateTo(target, Motion.press()) {
                if (overlayAlpha != value) {
                    overlayAlpha = value
                    invalidateDraw()
                }
            }
            if (overlayAlpha != a.value) {
                overlayAlpha = a.value
                invalidateDraw()
            }
        }
    }

    override fun ContentDrawScope.draw() {
        val a = overlayAlpha.coerceIn(0f, 1f)
        val drawFocusRing = enabled && focused
        var outline: Outline? = null
        if ((a > 0.001f || drawFocusRing) && shape !== RectangleShape) {
            outline = if (cachedSize == size && cachedDirection == layoutDirection && cachedOutline != null) {
                cachedOutline!!
            } else {
                shape.createOutline(size, layoutDirection, this).also {
                    cachedSize = size
                    cachedDirection = layoutDirection
                    cachedOutline = it
                }
            }
        }
        if (a > 0.001f) {
            val localized = pressWeight > 0f && pressOrigin != Offset.Unspecified && size.minDimension >= 40.dp.toPx()
            val brush = if (localized) {
                Brush.radialGradient(
                    0f to Color.White.copy(alpha = (a * 1.15f).coerceAtMost(0.12f)),
                    0.65f to Color.White.copy(alpha = a * 0.72f),
                    1f to Color.White.copy(alpha = a * 0.45f),
                    center = pressOrigin,
                    radius = maxOf(size.width, size.height).coerceAtLeast(1f) * 0.85f,
                )
            } else {
                null
            }
            val fill = Color.White.copy(alpha = a)
            if (shape === RectangleShape) {
                if (brush != null) drawRect(brush) else drawRect(fill)
            } else {
                val shapeOutline = outline!!
                if (brush != null) drawOutline(shapeOutline, brush) else drawOutline(shapeOutline, fill)
            }
        }
        drawContent()
        if (drawFocusRing) {
            val stroke = Stroke(width = 2.dp.toPx())
            val ringColor = ValenColors.Primary
            if (shape === RectangleShape) {
                drawRect(color = ringColor, style = stroke)
            } else {
                drawOutline(outline = outline!!, color = ringColor, style = stroke)
            }
        }
    }
}

/**
 * A right click, where there is a mouse: [action] gets where it happened, in root coordinates. It
 * is taken before anything under it sees the press, so a row's own click never fires with it.
 */
@Composable
fun Modifier.onSecondaryClick(action: (Offset) -> Unit): Modifier {
    if (LocalChrome.current.compact) return this
    val placed = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val latest = rememberUpdatedState(action)
    return onPlaced { placed[0] = it }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.type != PointerEventType.Press || !event.buttons.isSecondaryPressed) continue
                    val change = event.changes.firstOrNull() ?: continue
                    change.consume()
                    val origin = placed[0]?.takeIf { it.isAttached }?.positionInRoot() ?: Offset.Zero
                    latest.value(origin + change.position)
                }
            }
        }
}

/** An icon with a full-size hit target. The glyph is small; what a finger presses never is. */
@Composable
fun IconTap(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = ValenColors.Text2,
    iconSize: Dp = 22.dp,
    size: Dp = Layout.hitTarget,
) {
    val source = rememberInteraction()
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .pressScale(source)
            .tap(onClick = onClick, shape = CircleShape, enabled = enabled, source = source),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (enabled) tint else ValenColors.Text3,
            modifier = Modifier.size(iconSize),
        )
    }
}
