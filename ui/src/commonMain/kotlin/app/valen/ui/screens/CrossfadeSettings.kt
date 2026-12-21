/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.valen.core.CrossfadeMode
import app.valen.core.PlaybackCoordinator
import app.valen.ui.components.Group
import app.valen.ui.components.SegmentedFilter
import app.valen.ui.components.drawDrip
import app.valen.ui.components.pressScale
import app.valen.ui.sound.PencilSlider
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

private val GridModes = listOf(CrossfadeMode.AUTO, CrossfadeMode.MANUAL, CrossfadeMode.CROSSMIX)
private val CardGap = 10.dp
private val SmallCardHeight = 132.dp
private val BigStageHeight = 148.dp
private val MinStageHeight = 44.dp
private val CardPadding = 14.dp
private val CardSpring = spring<Float>(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)

private class CardMotion(
    val x: State<Float>,
    val width: State<Float>,
    val row: State<Float>,
    val opened: State<Float>,
)

/**
 * Mochy-inspired Crossfade / Transition Settings expressed in Valen's design language.
 */
@Composable
internal fun CrossfadeSettingsSection(coordinator: PlaybackCoordinator) {
    val settings by coordinator.settings.collectAsState()
    val mode = settings.effectiveCrossfadeMode()
    val enabled = mode != CrossfadeMode.OFF
    var lastActiveMode by remember {
        mutableStateOf(if (mode != CrossfadeMode.OFF) mode else CrossfadeMode.CROSSMIX)
    }
    if (mode != CrossfadeMode.OFF) lastActiveMode = mode
    val manualSeconds = (settings.crossfadeMs / 1000f).coerceIn(1f, 12f)
    val gridAlpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.58f,
        animationSpec = Motion.standard(),
        label = "crossfadeGridAlpha",
    )

    Group(
        listOf {
            SwitchRow(
                title = "Crossfade",
                body = if (enabled) {
                    "Blend songs smoothly into each other."
                } else {
                    "Play songs back to back with no overlap."
                },
                checked = enabled,
                onChange = { on ->
                    coordinator.setCrossfadeMode(if (on) lastActiveMode else CrossfadeMode.OFF)
                },
            )
        },
    )

    Spacer(Modifier.height(Space.step3))

    TransitionModeGrid(
        selected = mode,
        modifier = Modifier.graphicsLayer { alpha = gridAlpha },
    ) { itemMode, opened ->
        val selected = itemMode == mode
        when (itemMode) {
            CrossfadeMode.AUTO -> TransitionModeCard(
                title = "Auto",
                selected = selected,
                opened = opened,
                onSelect = { coordinator.setCrossfadeMode(CrossfadeMode.AUTO) },
                picture = { TransitionPicture(TransitionStyle.Auto, overlap = 0.34f, active = selected) },
            ) {
                Text(
                    "Smooth 5 s equal-power blend between tracks.",
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Text2,
                    modifier = Modifier.padding(top = Space.step2),
                )
            }

            CrossfadeMode.MANUAL -> TransitionModeCard(
                title = "Manual",
                selected = selected,
                opened = opened,
                onSelect = { coordinator.setCrossfadeMode(CrossfadeMode.MANUAL) },
                picture = {
                    TransitionPicture(
                        TransitionStyle.Manual,
                        overlap = 0.10f + 0.42f * ((manualSeconds - 1f) / 11f),
                        active = selected,
                    )
                },
            ) {
                Text(
                    "Choose the exact overlap duration.",
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Text2,
                    modifier = Modifier.padding(top = Space.step2),
                )
                Spacer(Modifier.height(Space.step2))
                PencilSlider(
                    label = "Duration",
                    value = manualSeconds,
                    onValue = { sec -> coordinator.setCrossfadeMs(sec.roundToInt().coerceIn(1, 12) * 1000) },
                    range = 1f..12f,
                    step = 1f,
                    display = { "${it.roundToInt()} s" },
                )
            }

            CrossfadeMode.CROSSMIX -> TransitionModeCard(
                title = "Crossmix",
                selected = selected,
                opened = opened,
                onSelect = { coordinator.setCrossfadeMode(CrossfadeMode.CROSSMIX) },
                picture = { TransitionPicture(TransitionStyle.CrossMix, overlap = 0.44f, active = selected) },
            ) {
                Text(
                    "Adapts the overlap window to track length for seamless DJ-style mixes.",
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Text2,
                    modifier = Modifier.padding(top = Space.step2),
                )
                Spacer(Modifier.height(Space.step3))
                val lengthOptions = listOf(4_000, 6_000, 10_000)
                val selectedLen = lengthOptions.minBy { abs(it - settings.effectiveCrossfadeMs()) }
                SegmentedFilter(
                    options = lengthOptions,
                    selected = selectedLen,
                    onSelect = { ms ->
                        coordinator.setCrossfadeMode(CrossfadeMode.CROSSMIX)
                        coordinator.setCrossfadeMs(ms)
                    },
                    label = { ms ->
                        when (ms) {
                            4_000 -> "Short (4 s)"
                            6_000 -> "Medium (6 s)"
                            else -> "Long (10 s)"
                        }
                    },
                )
            }

            CrossfadeMode.OFF -> Unit
        }
    }

    AnimatedVisibility(
        visible = mode != CrossfadeMode.OFF,
        enter = expandVertically(Motion.enter()) + fadeIn(Motion.enter()),
        exit = shrinkVertically(Motion.exit()) + fadeOut(Motion.exit()),
    ) {
        Column {
            Spacer(Modifier.height(Space.step3))
            Group(
                listOf {
                    SwitchRow(
                        title = "Keep albums gapless",
                        body = "Skip crossfading between consecutive tracks from the same album.",
                        checked = settings.crossfadeGaplessAlbums,
                        onChange = coordinator::setCrossfadeGaplessAlbums,
                    )
                },
            )
        }
    }
}

@Composable
private fun TransitionModeGrid(
    selected: CrossfadeMode,
    modifier: Modifier = Modifier,
    card: @Composable (mode: CrossfadeMode, opened: State<Float>) -> Unit,
) {
    val wide = if (selected in GridModes) selected else CrossfadeMode.CROSSMIX
    val side = GridModes.filter { it != wide }
    val motions = GridModes.map { mode ->
        val isWide = mode == wide
        CardMotion(
            x = animateFloatAsState(if (isWide) 0f else side.indexOf(mode) * 0.5f, CardSpring, label = "cardX"),
            width = animateFloatAsState(if (isWide) 1f else 0.5f, CardSpring, label = "cardWidth"),
            row = animateFloatAsState(if (isWide) 1f else 0f, CardSpring, label = "cardRow"),
            opened = animateFloatAsState(if (mode == selected) 1f else 0f, CardSpring, label = "cardOpen"),
        )
    }

    Layout(
        content = { GridModes.forEachIndexed { i, mode -> card(mode, motions[i].opened) } },
        modifier = modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val total = constraints.maxWidth
        val gap = CardGap.roundToPx()
        val rowStep = (SmallCardHeight + CardGap).toPx()
        val placeables = measurables.mapIndexed { i, measurable ->
            val width = (motions[i].width.value * (total + gap) - gap).roundToInt().coerceIn(1, total)
            measurable.measure(Constraints.fixedWidth(width))
        }
        val tops = motions.map { (it.row.value * rowStep).roundToInt() }
        val height = placeables.indices.maxOf { tops[it] + placeables[it].height }
        layout(total, height) {
            placeables.forEachIndexed { i, placeable ->
                placeable.place(
                    (motions[i].x.value * (total + gap)).roundToInt(),
                    tops[i],
                    zIndex = if (GridModes[i] == wide) 1f else 0f,
                )
            }
        }
    }
}

@Composable
private fun TransitionModeCard(
    title: String,
    selected: Boolean,
    opened: State<Float>,
    onSelect: () -> Unit,
    picture: @Composable () -> Unit,
    options: @Composable ColumnScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val borderColor = if (selected) ValenColors.Primary.copy(alpha = 0.45f) else ValenColors.Hairline
    Layout(
        contents = listOf(
            { CardHeader(title, opened) },
            {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clip(Radii.rowShape)
                        .background(ValenColors.Surface2),
                ) { picture() }
            },
            {
                Column {
                    AnimatedVisibility(
                        visible = selected,
                        enter = expandVertically(Motion.enter()) + fadeIn(Motion.enter()),
                        exit = shrinkVertically(Motion.exit()) + fadeOut(Motion.exit()),
                    ) {
                        Column(content = options)
                    }
                }
            },
        ),
        modifier = Modifier
            .pressScale(interaction)
            .clip(Radii.cardShape)
            .background(ValenColors.Surface)
            .border(1.dp, borderColor, Radii.cardShape)
            .selectable(
                selected = selected,
                interactionSource = interaction,
                indication = null,
                enabled = !selected,
                role = Role.RadioButton,
                onClick = onSelect,
            ),
    ) { (header, stage, extras), constraints ->
        val pad = CardPadding.roundToPx()
        val space = 10.dp.roundToPx()
        val inner = (constraints.maxWidth - pad * 2).coerceAtLeast(0)
        val headerPlaceable = header.first().measure(Constraints(maxWidth = inner))
        val smallStage = (SmallCardHeight.roundToPx() - pad * 2 - headerPlaceable.height - space)
            .coerceAtLeast(MinStageHeight.roundToPx())
        val open = opened.value
        val stageHeight = (smallStage + (BigStageHeight.roundToPx() - smallStage) * open)
            .roundToInt().coerceAtLeast(1)
        val stagePlaceable = stage.first().measure(Constraints.fixed(inner, stageHeight))
        val extrasPlaceable = extras.firstOrNull()?.measure(Constraints(maxWidth = inner))
        val stageTop = pad + headerPlaceable.height + space
        val height = stageTop + stageHeight + (extrasPlaceable?.height ?: 0) + pad
        layout(constraints.maxWidth, height) {
            headerPlaceable.place(pad, pad)
            stagePlaceable.place(pad, stageTop)
            extrasPlaceable?.place(pad, stageTop + stageHeight)
        }
    }
}

@Composable
private fun CardHeader(title: String, opened: State<Float>) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 2.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = ValenColors.Text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.CenterStart),
        )
        Text(
            text = "SELECTED",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp),
            color = ValenColors.Primary,
            maxLines = 1,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .graphicsLayer { alpha = opened.value.coerceIn(0f, 1f) },
        )
    }
}

private enum class TransitionStyle { Auto, Manual, CrossMix }

@Composable
private fun TransitionPicture(style: TransitionStyle, overlap: Float, active: Boolean) {
    val reduced = LocalReducedMotion.current
    val span by animateFloatAsState(overlap, spring(dampingRatio = 0.85f, stiffness = 200f), label = "overlap")
    val on by animateFloatAsState(if (active) 1f else 0f, tween(450), label = "active")
    val primary = ValenColors.Primary
    val textColor = ValenColors.Text
    var time by remember { mutableFloatStateOf(0f) }
    val tools = remember { PictureTools() }

    LaunchedEffect(active, reduced) {
        if (!active || reduced) return@LaunchedEffect
        var lastNanos = 0L
        while (true) {
            withFrameNanos { nanos ->
                if (lastNanos == 0L) {
                    lastNanos = nanos
                } else {
                    val deltaNanos = nanos - lastNanos
                    if (deltaNanos >= 33_000_000L) {
                        time += (deltaNanos / 1_000_000_000f).coerceIn(0f, 0.08f)
                        lastNanos = nanos
                    }
                }
            }
        }
    }

    Canvas(Modifier.fillMaxSize()) {
        tools.fitTo(density)
        val left = (size.width * 0.06f).coerceIn(10.dp.toPx(), 22.dp.toPx())
        val right = size.width - left
        val wide = right - left
        val shape = tools.shape.update(
            left = left,
            right = right,
            cy = size.height / 2f,
            half = size.height * 0.3f,
            fadeStart = left + wide * (1f - span) / 2f,
            fade = (wide * span).coerceAtLeast(1f),
            manual = style == TransitionStyle.Manual,
        )
        val sweep = left + ((time * 0.16f) % 1f * 1.3f - 0.15f) * wide
        val breath = 0.94f + 0.06f * sin(time * 2.2f) * on

        drawWaveBars(shape, sweep, glow = on, breath = breath, baseColor = textColor, accentColor = primary)
        if (style == TransitionStyle.CrossMix) drawGraffitiCrossmix(tools, shape, time, on, primary)
        drawCrossLines(tools, shape, alpha = 0.5f + 0.35f * on, color = if (active) primary else textColor)
    }
}

private class PictureShape {
    var left: Float = 0f
    var right: Float = 0f
    var cy: Float = 0f
    var half: Float = 0f
    var fadeStart: Float = 0f
    var fade: Float = 1f
    var manual: Boolean = false
    var mid: Float = 0f

    fun update(
        left: Float,
        right: Float,
        cy: Float,
        half: Float,
        fadeStart: Float,
        fade: Float,
        manual: Boolean,
    ): PictureShape {
        this.left = left
        this.right = right
        this.cy = cy
        this.half = half
        this.fadeStart = fadeStart
        this.fade = fade
        this.manual = manual
        this.mid = left + (right - left) / 2f
        return this
    }

    fun opening(x: Float): Float {
        val p = ((x - fadeStart) / fade).coerceIn(0f, 1f)
        val eased = if (manual) 0.35f * p + 0.65f * smoothStep(p) else smootherStep(p)
        return 1f - 2f * eased
    }
}

private class CrossSpeck(val u: Float, val v: Float, val radiusScale: Float, val alpha: Float, val phase: Float)

private class CrossDrip(val u: Float, val v: Float, val lengthScale: Float, val phase: Float)

private class PictureTools {
    val shape = PictureShape()
    val upper = Path()
    val lower = Path()
    val tagRibbon = Path()
    val tagAccent = Path()
    val tagBarbs = Path()
    val crossSpecks: List<CrossSpeck> = run {
        val rng = Random(98642)
        List(20) {
            CrossSpeck(
                u = (rng.nextFloat() * 2f - 1f) * 1.05f,
                v = (rng.nextFloat() * 2f - 1f) * 0.85f,
                radiusScale = 0.9f + rng.nextFloat() * 1.6f,
                alpha = 0.25f + rng.nextFloat() * 0.55f,
                phase = rng.nextFloat() * 6.28f,
            )
        }
    }
    val crossDrips: List<CrossDrip> = listOf(
        CrossDrip(u = -0.34f, v = 0.44f, lengthScale = 0.42f, phase = 0.3f),
        CrossDrip(u = 0.06f, v = 0.56f, lengthScale = 0.62f, phase = 1.6f),
        CrossDrip(u = 0.36f, v = 0.40f, lengthScale = 0.38f, phase = 2.9f),
    )
    var line = Stroke(1f)
        private set
    var haze = Stroke(1f)
        private set
    var tagHaze = Stroke(1f)
        private set
    var tagShadow = Stroke(1f)
        private set
    var tagMain = Stroke(1f)
        private set
    var tagCore = Stroke(1f)
        private set
    var barbStroke = Stroke(1f)
        private set
    private var fittedDensity = 0f
    private var glow: Brush? = null
    private var glowCenter = Offset.Zero
    private var glowRadius = 0f
    private var glowColor = Color.Transparent

    fun fitTo(density: Float) {
        if (density == fittedDensity) return
        fittedDensity = density
        line = Stroke(1.6f * density, cap = StrokeCap.Round)
        haze = Stroke(5f * density, cap = StrokeCap.Round)
        tagHaze = Stroke(7.5f * density, cap = StrokeCap.Round, join = StrokeJoin.Round)
        tagShadow = Stroke(4.2f * density, cap = StrokeCap.Round, join = StrokeJoin.Round)
        tagMain = Stroke(2.5f * density, cap = StrokeCap.Round, join = StrokeJoin.Round)
        tagCore = Stroke(0.95f * density, cap = StrokeCap.Round, join = StrokeJoin.Round)
        barbStroke = Stroke(1.8f * density, cap = StrokeCap.Round, join = StrokeJoin.Round)
    }

    fun glowAt(center: Offset, radius: Float, color: Color): Brush {
        val cached = glow
        if (cached != null && center == glowCenter && radius == glowRadius && color == glowColor) return cached
        glowCenter = center
        glowRadius = radius
        glowColor = color
        return Brush.radialGradient(
            0f to color,
            0.45f to color.copy(alpha = 0.35f),
            1f to Color.Transparent,
            center = center,
            radius = radius,
        ).also { glow = it }
    }
}

private fun DrawScope.drawWaveBars(
    shape: PictureShape,
    sweep: Float,
    glow: Float,
    breath: Float,
    baseColor: Color,
    accentColor: Color,
) {
    val step = 4.5.dp.toPx()
    val barWidth = 1.8.dp.toPx()
    val wide = shape.right - shape.left
    val count = ((wide - step) / step).toInt()
    val start = shape.left + (wide - count * step) / 2f
    val sweepWidth = wide * 0.08f
    val tiny = 0.8.dp.toPx()
    for (i in 0..count) {
        val x = start + i * step
        val u = (x - shape.left) / wide
        val open = abs(shape.opening(x))
        val loud = barLevel(i, if (x < shape.mid) 0f else 2.9f)
        val near = if (glow > 0.01f) exp(-square((x - sweep) / sweepWidth)) * glow else 0f
        val edge = smoothStep((u / 0.08f).coerceIn(0f, 1f)) * smoothStep(((1f - u) / 0.08f).coerceIn(0f, 1f))
        val reach = max(shape.half * open * loud * (breath + 0.14f * near), tiny)
        val alpha = ((0.22f + 0.45f * open) * edge + 0.35f * near).coerceAtMost(1f)
        val tint = if (near > 0.15f) accentColor else baseColor
        drawLine(tint.copy(alpha = alpha), Offset(x, shape.cy - reach), Offset(x, shape.cy + reach), barWidth, StrokeCap.Round)
    }
}

private fun DrawScope.drawCrossLines(tools: PictureTools, shape: PictureShape, alpha: Float, color: Color) {
    drawCrossLine(tools, tools.upper, shape, sign = 1f, alpha = alpha, color = color)
    drawCrossLine(tools, tools.lower, shape, sign = -1f, alpha = alpha, color = color)
}

private fun DrawScope.drawCrossLine(
    tools: PictureTools,
    path: Path,
    shape: PictureShape,
    sign: Float,
    alpha: Float,
    color: Color,
) {
    val step = 1.5.dp.toPx()
    path.reset()
    var x = shape.left
    path.moveTo(x, shape.cy - sign * shape.half * shape.opening(x))
    while (x < shape.right) {
        x = min(x + step, shape.right)
        path.lineTo(x, shape.cy - sign * shape.half * shape.opening(x))
    }
    drawPath(path, color.copy(alpha = alpha * 0.14f), style = tools.haze)
    drawPath(path, color.copy(alpha = alpha), style = tools.line)
}

private fun DrawScope.drawGraffitiCrossmix(
    tools: PictureTools,
    shape: PictureShape,
    time: Float,
    on: Float,
    accentColor: Color,
) {
    val center = Offset(shape.mid, shape.cy)
    val radius = max(shape.fade * 0.54f, size.height * 0.48f)
    val light = 0.10f + 0.14f * on
    drawCircle(tools.glowAt(center, radius, accentColor), radius, center, alpha = light)

    val reach = shape.fade * 0.56f + 10.dp.toPx()
    val amp = shape.half * 0.68f
    val motion = time * 2.0f

    // Primary wildstyle zig-zag / slash-weave across the Crossmix overlap bridge
    val knots = arrayOf(
        -0.96f to 0.08f,
        -0.72f to -0.58f,
        -0.46f to 0.48f,
        -0.20f to -0.78f,
        0.04f to 0.66f,
        0.28f to -0.68f,
        0.54f to 0.44f,
        0.78f to -0.46f,
        0.96f to 0.06f,
    )
    tools.tagRibbon.reset()
    for (idx in knots.indices) {
        val (u, baseV) = knots[idx]
        val wobble = if (idx == 0 || idx == knots.lastIndex) 0f else sin(motion + idx * 0.9f) * 0.10f * on
        val px = shape.mid + u * reach
        val py = shape.cy + (baseV + wobble) * amp
        if (idx == 0) tools.tagRibbon.moveTo(px, py) else tools.tagRibbon.lineTo(px, py)
    }

    // Counter-slash ribbon weaving through the center
    val counterKnots = arrayOf(
        -0.84f to -0.22f,
        -0.38f to 0.56f,
        0.00f to -0.42f,
        0.42f to 0.52f,
        0.84f to -0.20f,
    )
    tools.tagAccent.reset()
    for (idx in counterKnots.indices) {
        val (u, baseV) = counterKnots[idx]
        val wobble = sin(motion * 1.15f + idx * 1.2f) * 0.07f * on
        val px = shape.mid + u * reach
        val py = shape.cy + (baseV + wobble) * amp
        if (idx == 0) tools.tagAccent.moveTo(px, py) else tools.tagAccent.lineTo(px, py)
    }

    val mainAlpha = 0.52f + 0.44f * on
    drawPath(tools.tagRibbon, accentColor.copy(alpha = (0.14f + 0.14f * on)), style = tools.tagHaze)
    translate(left = 1.4.dp.toPx(), top = 2.0.dp.toPx()) {
        drawPath(tools.tagRibbon, Color.Black.copy(alpha = 0.42f), style = tools.tagShadow)
    }
    drawPath(tools.tagAccent, accentColor.copy(alpha = mainAlpha * 0.46f), style = tools.tagMain)
    drawPath(tools.tagRibbon, accentColor.copy(alpha = mainAlpha), style = tools.tagMain)
    drawPath(tools.tagRibbon, Color.White.copy(alpha = 0.25f + 0.35f * on), style = tools.tagCore)

    // Opposing wildstyle arrowheads at bridge ends + 3 quick burst crown slashes above peak
    val tipW = 6.dp.toPx()
    val tipH = 4.8.dp.toPx()
    val leftX = shape.mid - reach * 0.96f
    val leftY = shape.cy + 0.08f * amp
    val rightX = shape.mid + reach * 0.96f
    val rightY = shape.cy + 0.06f * amp
    tools.tagBarbs.reset()
    tools.tagBarbs.moveTo(leftX + tipW, leftY - tipH)
    tools.tagBarbs.lineTo(leftX, leftY)
    tools.tagBarbs.lineTo(leftX + tipW * 0.9f, leftY + tipH)
    tools.tagBarbs.moveTo(rightX - tipW, rightY - tipH)
    tools.tagBarbs.lineTo(rightX, rightY)
    tools.tagBarbs.lineTo(rightX - tipW * 0.9f, rightY + tipH)
    val peakX = shape.mid + 0.02f * reach
    val peakY = shape.cy - amp * 0.92f
    tools.tagBarbs.moveTo(peakX - 6.dp.toPx(), peakY + 2.dp.toPx())
    tools.tagBarbs.lineTo(peakX - 9.dp.toPx(), peakY - 5.dp.toPx())
    tools.tagBarbs.moveTo(peakX, peakY + 1.dp.toPx())
    tools.tagBarbs.lineTo(peakX + 0.5.dp.toPx(), peakY - 7.dp.toPx())
    tools.tagBarbs.moveTo(peakX + 6.dp.toPx(), peakY + 2.dp.toPx())
    tools.tagBarbs.lineTo(peakX + 9.5.dp.toPx(), peakY - 5.dp.toPx())
    drawPath(tools.tagBarbs, accentColor.copy(alpha = mainAlpha * 0.92f), style = tools.barbStroke)

    // Three wet paint drips hanging below lower crossings
    val dripWidth = 2.0.dp.toPx()
    val dripColor = accentColor.copy(alpha = 0.48f + 0.40f * on)
    for (drip in tools.crossDrips) {
        val pulse = 0.88f + 0.12f * sin(motion + drip.phase) * on
        val len = shape.half * drip.lengthScale * (0.78f + 0.22f * on) * pulse
        drawDrip(
            from = Offset(shape.mid + drip.u * reach, shape.cy + drip.v * amp),
            length = len,
            width = dripWidth,
            color = dripColor,
        )
    }

    // Fat-cap overspray mist specks scattered around the bridge
    val speckUnit = density
    for (speck in tools.crossSpecks) {
        val shimmer = 0.65f + 0.35f * sin(motion * 0.8f + speck.phase) * on
        drawCircle(
            color = accentColor.copy(alpha = speck.alpha * (0.45f + 0.55f * on) * shimmer),
            radius = speck.radiusScale * speckUnit,
            center = Offset(shape.mid + speck.u * reach, shape.cy + speck.v * shape.half * 0.88f),
        )
    }
}

private fun barLevel(index: Int, seed: Float): Float {
    val swell = 0.5f + 0.5f * sin(index * 0.31f + seed)
    val ripple = 0.5f + 0.5f * sin(index * 0.83f + seed * 1.7f)
    return 0.38f + 0.36f * swell + 0.16f * ripple + 0.1f * grain(index + (seed * 100f).toInt())
}

private fun grain(index: Int): Float {
    var h = index * 374761393 + 668265263
    h = (h xor (h ushr 13)) * 1274126177
    return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
}

private fun square(x: Float) = x * x

private fun smoothStep(x: Float) = x * x * (3f - 2f * x)

private fun smootherStep(x: Float) = x * x * x * (x * (x * 6f - 15f) + 10f)
