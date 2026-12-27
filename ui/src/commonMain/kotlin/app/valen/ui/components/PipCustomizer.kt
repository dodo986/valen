/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.valen.core.ColorPreset
import app.valen.core.PipBackdrop
import app.valen.core.PipConfig
import app.valen.core.PipSizePreset
import app.valen.core.PipStyle
import app.valen.ui.sound.PageRule
import app.valen.ui.sound.dotPage
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlin.math.PI
import kotlin.math.sin

private val STUDIO_ACCENTS = listOf(
    ColorPreset.VALEN_PINK,
    ColorPreset.CYAN,
    ColorPreset.AMBER,
    ColorPreset.EMERALD,
    ColorPreset.VIOLET,
    ColorPreset.CRIMSON,
    ColorPreset.MONOCHROME,
)

/**
 * Valen Mini Player Studio — styled as a dot-grid notebook page slapped onto the dimmed wall
 * with two strips of torn tape (matching Valen's `KeysPage` and `SoundScreen` craft).
 * Opened via the Tune glyph or pressing `C`; every setting previews live and persists immediately.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PipCustomizerOverlay(
    visible: Boolean,
    config: PipConfig,
    accent: Color,
    onUpdateConfig: (PipConfig) -> Unit,
    onApplySizePreset: (PipSizePreset) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val shown = remember { Animatable(if (visible) 1f else 0f) }
    var slapNonce by remember { mutableIntStateOf(if (visible) 1 else 0) }
    LaunchedEffect(visible) {
        if (visible) {
            slapNonce++
            shown.animateTo(1f, if (reduced) Motion.fade() else tween(Motion.SlapMs, easing = Motion.Kinetic))
        } else {
            shown.animateTo(0f, Motion.exit())
        }
    }
    if (!visible && shown.value <= 0.001f) return

    BoxWithConstraints(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .zIndex(10f)
            .fillMaxSize()
            .graphicsLayer { alpha = shown.value.coerceIn(0f, 1f) }
            .background(ValenColors.Background.copy(alpha = 0.72f))
            .clickable(interactionSource = rememberInteraction(), indication = null, onClick = onDismiss),
    ) {
        val tight = maxHeight < 210.dp
        val narrow = maxWidth < 310.dp
        val p = shown.value

        Box(
            modifier = Modifier
                .padding(horizontal = if (tight) 8.dp else 14.dp, vertical = if (tight) 8.dp else 16.dp)
                .widthIn(max = 420.dp)
                .fillMaxSize()
                .graphicsLayer {
                    if (!reduced && !tight) {
                        val grow = if (visible) Motion.SlapScale else Motion.LiftScale
                        val s = grow + (1f - grow) * p
                        scaleX = s
                        scaleY = s
                        rotationZ = -0.85f + (if (visible) Motion.SlapDegrees * 0.6f else 0f) * (1f - p)
                    }
                }
                .then(if (tight) Modifier else Modifier.taped(slapNonce))
                .clickable(interactionSource = rememberInteraction(), indication = null, onClick = {})
                .dotPage()
                .drawBehind {
                    // Notebook left ink margin rule in the active accent color
                    val marginX = 12.dp.toPx()
                    drawLine(
                        color = accent.copy(alpha = 0.28f),
                        start = Offset(marginX, 0f),
                        end = Offset(marginX, size.height),
                        strokeWidth = 1.5.dp.toPx(),
                    )
                }
                .border(1.dp, Color.White.copy(alpha = 0.10f), Radii.cardShape),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(Space.step3),
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 22.dp, end = 14.dp, top = 14.dp, bottom = 14.dp),
            ) {
                // Street-zine header with Valen tag, Bricolage display title, marker slash, bare Close glyph
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Studio",
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = (-0.03).em,
                                ),
                                color = ValenColors.Text,
                            )
                            Tag(
                                ink = accent,
                                mist = accent.copy(alpha = 0.35f),
                                initial = true,
                                modifier = Modifier.height(15.dp),
                            )
                        }
                        // Hand-drawn marker underline under title
                        Canvas(modifier = Modifier.width(74.dp).height(6.dp)) {
                            val strokePath = Path().apply {
                                moveTo(0f, size.height * 0.65f)
                                val steps = 10
                                for (i in 1..steps) {
                                    val t = i / steps.toFloat()
                                    val wobble = sin(t * PI.toFloat() * 1.4f) * 1.6.dp.toPx()
                                    lineTo(size.width * t, size.height * 0.55f + wobble)
                                }
                            }
                            drawPath(
                                path = strokePath,
                                color = accent.copy(alpha = 0.85f),
                                style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round),
                            )
                        }
                    }

                    IconTap(
                        icon = Icons.Rounded.Close,
                        label = "Close studio",
                        onClick = onDismiss,
                        tint = ValenColors.Text2,
                        iconSize = 18.dp,
                        size = 32.dp,
                    )
                }

                // 1. Visual Style Deck — miniature sketched wireframes
                NotebookSection("Deck", accent = accent) {
                    val styles = PipStyle.entries
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            StyleSketchCard(
                                style = styles[0],
                                selected = config.style == styles[0] && !config.lyricsMode,
                                accent = accent,
                                onClick = { onUpdateConfig(config.copy(style = styles[0], lyricsMode = false)) },
                                modifier = Modifier.weight(1f),
                            )
                            StyleSketchCard(
                                style = styles[1],
                                selected = config.style == styles[1] && !config.lyricsMode,
                                accent = accent,
                                onClick = { onUpdateConfig(config.copy(style = styles[1], lyricsMode = false)) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            StyleSketchCard(
                                style = styles[2],
                                selected = config.style == styles[2] && !config.lyricsMode,
                                accent = accent,
                                onClick = { onUpdateConfig(config.copy(style = styles[2], lyricsMode = false)) },
                                modifier = Modifier.weight(1f),
                            )
                            StyleSketchCard(
                                style = styles[3],
                                selected = config.style == styles[3] && !config.lyricsMode,
                                accent = accent,
                                onClick = { onUpdateConfig(config.copy(style = styles[3], lyricsMode = false)) },
                                modifier = Modifier.weight(1f),
                            )
                        }

                        // Dedicated Full Lyrics Stage marker-swiped strip
                        NotebookSwipeRow(
                            label = "Full Lyrics Stage",
                            detail = "Y",
                            active = config.lyricsMode,
                            accent = accent,
                            seed = 701,
                            leadingIcon = Icons.Rounded.Lyrics,
                            onClick = { onUpdateConfig(config.copy(lyricsMode = !config.lyricsMode)) },
                        )
                    }
                }

                PageRule()

                // 2. Wall / Backdrop (with real swatch previews including #00FF00 Chroma)
                NotebookSection("Wall & OBS Key", accent = accent) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        PipBackdrop.entries.forEach { bg ->
                            BackdropSwatchTile(
                                backdrop = bg,
                                selected = config.backdrop == bg,
                                accent = accent,
                                onClick = { onUpdateConfig(config.copy(backdrop = bg)) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                PageRule()

                // 3. Ink / Accent Swatches
                NotebookSection("Ink", accent = accent) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        val autoSelected = config.accentOverride == null
                        val source = rememberInteraction()
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier
                                .height(26.dp)
                                .pressScale(source)
                                .clip(Radii.pillShape)
                                .markerSwipe(active = autoSelected, color = accent.copy(alpha = 0.28f), seed = 313)
                                .border(
                                    width = 1.dp,
                                    color = if (autoSelected) accent.copy(alpha = 0.8f) else ValenColors.Hairline,
                                    shape = Radii.pillShape,
                                )
                                .clickable(interactionSource = source, indication = null) {
                                    onUpdateConfig(config.copy(accentOverride = null))
                                }
                                .padding(horizontal = 10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = if (autoSelected) accent else ValenColors.Text2,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = "Cover",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (autoSelected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = if (autoSelected) ValenColors.Text else ValenColors.Text2,
                            )
                        }

                        STUDIO_ACCENTS.forEach { preset ->
                            val selected = config.accentOverride == preset
                            val swatch = Color(preset.seedHex)
                            val dotSource = rememberInteraction()
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(24.dp)
                                    .pressScale(dotSource)
                                    .clip(CircleShape)
                                    .background(swatch)
                                    .border(
                                        width = if (selected) 2.dp else 1.dp,
                                        color = if (selected) Color.White else Color.White.copy(alpha = 0.18f),
                                        shape = CircleShape,
                                    )
                                    .clickable(interactionSource = dotSource, indication = null) {
                                        onUpdateConfig(config.copy(accentOverride = preset))
                                    },
                            ) {
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = preset.label,
                                        tint = Color.Black,
                                        modifier = Modifier.size(13.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                PageRule()

                // 4. Elements & Streamer toggles — notebook marker-swiped toggles
                NotebookSection("On the Wall", accent = accent) {
                    val toggles = listOf(
                        Triple("Idle lyrics", config.showIdleLyrics) { onUpdateConfig(config.copy(showIdleLyrics = !config.showIdleLyrics)) },
                        Triple("Graffiti EQ", config.showVisualizer) { onUpdateConfig(config.copy(showVisualizer = !config.showVisualizer)) },
                        Triple("Valen tag", config.showTag) { onUpdateConfig(config.copy(showTag = !config.showTag)) },
                        Triple("Clock", config.showTime) { onUpdateConfig(config.copy(showTime = !config.showTime)) },
                        Triple("Always on top", config.alwaysOnTop) { onUpdateConfig(config.copy(alwaysOnTop = !config.alwaysOnTop)) },
                        Triple("OBS clean", config.cleanObsMode) { onUpdateConfig(config.copy(cleanObsMode = !config.cleanObsMode)) },
                    )
                    if (narrow) {
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            toggles.forEachIndexed { idx, (label, active, onClick) ->
                                NotebookSwipeRow(
                                    label = label,
                                    detail = if (active) "ON" else "OFF",
                                    active = active,
                                    accent = accent,
                                    seed = 400 + idx * 17,
                                    onClick = onClick,
                                )
                            }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            toggles.chunked(2).forEachIndexed { rowIdx, pair ->
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    pair.forEachIndexed { colIdx, (label, active, onClick) ->
                                        NotebookToggleTag(
                                            label = label,
                                            active = active,
                                            accent = accent,
                                            seed = 500 + rowIdx * 31 + colIdx * 13,
                                            onClick = onClick,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                PageRule()

                // 5. One-click Streamer Size Presets — beveled KeyCap style from KeysPage
                NotebookSection("Frame Size", accent = accent) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        PipSizePreset.ALL.forEach { preset ->
                            StudioKeyCapPreset(
                                preset = preset,
                                accent = accent,
                                onClick = { onApplySizePreset(preset) },
                            )
                        }
                    }
                }

                Spacer(Modifier.height(2.dp))
            }
        }
    }
}

@Composable
private fun NotebookSection(
    title: String,
    accent: Color,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(4.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.85f)),
            )
            Text(
                text = title.uppercase(),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.10.em,
                ),
                color = ValenColors.Text2,
            )
        }
        content()
    }
}

/**
 * Miniature sketched layout preview card for each [PipStyle].
 */
@Composable
private fun StyleSketchCard(
    style: PipStyle,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = rememberInteraction()
    val borderColor by animateColorAsState(
        targetValue = if (selected) accent.copy(alpha = 0.92f) else ValenColors.Hairline,
        animationSpec = Motion.standard(),
        label = "styleCardBorder",
    )
    Column(
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(5.dp),
        modifier = modifier
            .pressScale(source)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) accent.copy(alpha = 0.13f) else ValenColors.Fill.copy(alpha = 0.55f))
            .border(if (selected) 1.5.dp else 1.dp, borderColor, RoundedCornerShape(10.dp))
            .clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 7.dp),
    ) {
        // Tiny schematic drawing of this deck style
        Canvas(modifier = Modifier.fillMaxWidth().height(30.dp)) {
            val ink = if (selected) accent else Color.White.copy(alpha = 0.55f)
            val soft = Color.White.copy(alpha = if (selected) 0.24f else 0.12f)
            val w = size.width
            val h = size.height
            when (style) {
                PipStyle.STREET_POSTER -> {
                    // Tilted taped poster + tiny graffiti slashes below
                    val side = h * 0.62f
                    val cx = w * 0.5f
                    val cy = h * 0.36f
                    rotate(-4f, pivot = Offset(cx, cy)) {
                        drawRoundRect(
                            color = soft,
                            topLeft = Offset(cx - side / 2f, cy - side / 2f),
                            size = Size(side, side),
                            cornerRadius = CornerRadius(3.dp.toPx()),
                        )
                        drawRoundRect(
                            color = ink,
                            topLeft = Offset(cx - side / 2f, cy - side / 2f),
                            size = Size(side, side),
                            cornerRadius = CornerRadius(3.dp.toPx()),
                            style = Stroke(1.2.dp.toPx()),
                        )
                        // Mini corner tape ticks
                        drawLine(Color.White.copy(alpha = 0.65f), Offset(cx - side * 0.6f, cy - side * 0.32f), Offset(cx - side * 0.26f, cy - side * 0.62f), 2.dp.toPx())
                        drawLine(Color.White.copy(alpha = 0.65f), Offset(cx + side * 0.26f, cy - side * 0.62f), Offset(cx + side * 0.6f, cy - side * 0.32f), 2.dp.toPx())
                    }
                    // Tiny wildstyle graffiti slash + dripping paint drops
                    val tagPath = Path().apply {
                        moveTo(w * 0.16f, h - 4.dp.toPx())
                        lineTo(w * 0.36f, h - 7.dp.toPx())
                        lineTo(w * 0.54f, h - 3.dp.toPx())
                        lineTo(w * 0.72f, h - 7.5.dp.toPx())
                        lineTo(w * 0.86f, h - 4.5.dp.toPx())
                    }
                    drawPath(tagPath, ink, style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round))
                    drawCircle(ink, 1.4.dp.toPx(), Offset(w * 0.54f, h - 0.8.dp.toPx()))
                    drawCircle(ink.copy(alpha = 0.75f), 1.0.dp.toPx(), Offset(w * 0.34f, h - 1.2.dp.toPx()))
                }
                PipStyle.VINYL_DECK -> {
                    // Square sleeve on left + vinyl disc peeking right
                    val side = h * 0.72f
                    val sy = (h - side) / 2f
                    val sx = w * 0.26f
                    drawCircle(
                        color = ink.copy(alpha = 0.45f),
                        radius = side * 0.46f,
                        center = Offset(sx + side * 0.96f, h / 2f),
                    )
                    drawCircle(
                        color = ink,
                        radius = side * 0.46f,
                        center = Offset(sx + side * 0.96f, h / 2f),
                        style = Stroke(1.2.dp.toPx()),
                    )
                    drawCircle(
                        color = ValenColors.Surface,
                        radius = side * 0.14f,
                        center = Offset(sx + side * 0.96f, h / 2f),
                    )
                    drawRoundRect(
                        color = ValenColors.Surface,
                        topLeft = Offset(sx, sy),
                        size = Size(side, side),
                        cornerRadius = CornerRadius(3.dp.toPx()),
                    )
                    drawRoundRect(
                        color = ink,
                        topLeft = Offset(sx, sy),
                        size = Size(side, side),
                        cornerRadius = CornerRadius(3.dp.toPx()),
                        style = Stroke(1.3.dp.toPx()),
                    )
                }
                PipStyle.STREAM_HUD -> {
                    // ON AIR pill + side cover + broadcast title lines
                    drawRoundRect(ink, Offset(2.dp.toPx(), 1.dp.toPx()), Size(w * 0.34f, 4.dp.toPx()), CornerRadius(2.dp.toPx()))
                    val side = h * 0.54f
                    drawRoundRect(soft, Offset(2.dp.toPx(), h * 0.32f), Size(side, side), CornerRadius(3.dp.toPx()))
                    drawRoundRect(ink, Offset(2.dp.toPx(), h * 0.32f), Size(side, side), CornerRadius(3.dp.toPx()), style = Stroke(1.1.dp.toPx()))
                    val tx = side + 7.dp.toPx()
                    drawLine(Color.White.copy(alpha = 0.75f), Offset(tx, h * 0.44f), Offset(w - 4.dp.toPx(), h * 0.44f), 2.2.dp.toPx(), StrokeCap.Round)
                    drawLine(ink.copy(alpha = 0.7f), Offset(tx, h * 0.68f), Offset(tx + (w - tx) * 0.55f, h * 0.68f), 1.8.dp.toPx(), StrokeCap.Round)
                }
                PipStyle.FULL_BLEED -> {
                    // Full-frame cinema cover with bottom caption bar
                    drawRoundRect(soft, Offset(2.dp.toPx(), 1.dp.toPx()), Size(w - 4.dp.toPx(), h - 2.dp.toPx()), CornerRadius(4.dp.toPx()))
                    drawRoundRect(ink, Offset(2.dp.toPx(), 1.dp.toPx()), Size(w - 4.dp.toPx(), h - 2.dp.toPx()), CornerRadius(4.dp.toPx()), style = Stroke(1.2.dp.toPx()))
                    drawLine(Color.White.copy(alpha = 0.8f), Offset(6.dp.toPx(), h - 6.dp.toPx()), Offset(w * 0.65f, h - 6.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
                }
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = style.label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 11.5.sp,
                ),
                color = if (selected) ValenColors.Text else ValenColors.Text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(accent),
                )
            }
        }
    }
}

@Composable
private fun BackdropSwatchTile(
    backdrop: PipBackdrop,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = rememberInteraction()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        modifier = modifier
            .height(32.dp)
            .pressScale(source)
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) accent.copy(alpha = 0.16f) else ValenColors.Fill.copy(alpha = 0.55f))
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) accent.copy(alpha = 0.9f) else ValenColors.Hairline,
                shape = RoundedCornerShape(9.dp),
            )
            .clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = 6.dp),
    ) {
        val swatchModifier = when (backdrop) {
            PipBackdrop.AMBIENT -> Modifier.background(
                Brush.linearGradient(listOf(accent, Color(0xFF1D1824))),
                CircleShape,
            )
            PipBackdrop.OLED -> Modifier.background(Color.Black, CircleShape)
            PipBackdrop.CHROMA_GREEN -> Modifier.background(Color(0xFF00FF00), CircleShape)
        }
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .then(swatchModifier)
                .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape),
        )
        Text(
            text = when (backdrop) {
                PipBackdrop.AMBIENT -> "Wall"
                PipBackdrop.OLED -> "OLED"
                PipBackdrop.CHROMA_GREEN -> "Chroma"
            },
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                fontSize = 11.sp,
            ),
            color = if (selected) ValenColors.Text else ValenColors.Text2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun NotebookSwipeRow(
    label: String,
    detail: String,
    active: Boolean,
    accent: Color,
    seed: Int,
    onClick: () -> Unit,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    val source = rememberInteraction()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(source)
            .clip(RoundedCornerShape(9.dp))
            .markerSwipe(active = active, color = accent.copy(alpha = 0.24f), seed = seed)
            .border(
                width = 1.dp,
                color = if (active) accent.copy(alpha = 0.72f) else ValenColors.Hairline,
                shape = RoundedCornerShape(9.dp),
            )
            .clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            modifier = Modifier.weight(1f),
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = if (active) accent else ValenColors.Text2,
                    modifier = Modifier.size(15.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = if (active) ValenColors.Text else ValenColors.Text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = detail,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.06.em,
            ),
            color = if (active) accent else ValenColors.Text3,
        )
    }
}

@Composable
private fun NotebookToggleTag(
    label: String,
    active: Boolean,
    accent: Color,
    seed: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = rememberInteraction()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = modifier
            .pressScale(source)
            .clip(RoundedCornerShape(8.dp))
            .markerSwipe(active = active, color = accent.copy(alpha = 0.22f), seed = seed)
            .border(
                width = 1.dp,
                color = if (active) accent.copy(alpha = 0.65f) else ValenColors.Hairline,
                shape = RoundedCornerShape(8.dp),
            )
            .clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                fontSize = 11.sp,
            ),
            color = if (active) ValenColors.Text else ValenColors.Text2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (active) accent else ValenColors.Hairline),
        )
    }
}

/**
 * Beveled key-cap style preset button inspired by Valen's `KeysPage.kt`.
 */
@Composable
private fun StudioKeyCapPreset(
    preset: PipSizePreset,
    accent: Color,
    onClick: () -> Unit,
) {
    val source = rememberInteraction()
    val capShape = RoundedCornerShape(6.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier
            .pressScale(source)
            .drawBehind {
                // Beveled lower key-cap edge (matching KeysPage KeyCap)
                drawLine(
                    color = accent.copy(alpha = 0.35f),
                    start = Offset(6.dp.toPx(), size.height + 0.5.dp.toPx()),
                    end = Offset(size.width - 6.dp.toPx(), size.height + 0.5.dp.toPx()),
                    strokeWidth = 1.5.dp.toPx(),
                )
            }
            .background(ValenColors.Fill, capShape)
            .border(1.dp, ValenColors.Text3.copy(alpha = 0.48f), capShape)
            .clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
    ) {
        Text(
            text = preset.label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 11.sp),
            color = ValenColors.Text,
            maxLines = 1,
        )
        Text(
            text = "${preset.width}×${preset.height}",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
            color = ValenColors.Text3,
            maxLines = 1,
        )
    }
}
