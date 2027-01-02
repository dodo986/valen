/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.DrawableResource
import app.valen.core.NavigationStyle
import app.valen.core.NowPlayingStyle
import app.valen.core.PenFrequency
import app.valen.ui.profile.rememberResourceGifPainter
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalLowEndDevice
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.RoomColors
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import org.jetbrains.compose.resources.painterResource
import valen.ui.generated.resources.Res
import valen.ui.generated.resources.stage_preview_bedside
import valen.ui.generated.resources.stage_preview_classic
import valen.ui.generated.resources.stage_preview_deck
import valen.ui.generated.resources.stage_preview_drive
import valen.ui.generated.resources.stage_preview_immersive
import valen.ui.generated.resources.stage_preview_room

private fun NavigationStyle.previewGifPath(): String = when (this) {
    NavigationStyle.SIDEBAR -> "files/nav_preview_sidebar.gif"
    NavigationStyle.TOP_BAR -> "files/nav_preview_top_bar.gif"
    NavigationStyle.STUDIO_FRAME -> "files/nav_preview_studio_frame.gif"
    NavigationStyle.UNIFIED_DOCK -> "files/nav_preview_unified_dock.gif"
}

private fun NowPlayingStyle.previewDrawable(): DrawableResource = when (this) {
    NowPlayingStyle.IMMERSIVE -> Res.drawable.stage_preview_immersive
    NowPlayingStyle.CLASSIC -> Res.drawable.stage_preview_classic
    NowPlayingStyle.ROOM -> Res.drawable.stage_preview_room
    NowPlayingStyle.DECK -> Res.drawable.stage_preview_deck
    NowPlayingStyle.BEDSIDE -> Res.drawable.stage_preview_bedside
    NowPlayingStyle.DRIVE -> Res.drawable.stage_preview_drive
}

/**
 * Interactive 2×2 animated GIF preview gallery for wide-window navigation layouts.
 * Shared across Settings, the Beta 4 What's New showcase, and Welcome onboarding.
 */
@Composable
fun NavigationStyleGallery(
    selected: NavigationStyle,
    onSelect: (NavigationStyle) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cards = listOf(
        Triple(NavigationStyle.SIDEBAR, "Sidebar", "Floating left panel with playlists"),
        Triple(NavigationStyle.TOP_BAR, "Top bar", "Wide floating glass bar with playlists"),
        Triple(NavigationStyle.STUDIO_FRAME, "Studio frame", "Connected top bar and slim cover rail"),
        Triple(NavigationStyle.UNIFIED_DOCK, "Unified dock", "Open canvas with twin bottom capsules"),
    )

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        if (maxWidth >= 480.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.step4)) {
                cards.chunked(2).forEach { pair ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(Space.step4),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        pair.forEach { (style, title, subtitle) ->
                            NavigationPreviewCard(
                                title = title,
                                subtitle = subtitle,
                                selected = selected == style,
                                style = style,
                                onClick = { onSelect(style) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(Space.step3)) {
                cards.forEach { (style, title, subtitle) ->
                    NavigationPreviewCard(
                        title = title,
                        subtitle = subtitle,
                        selected = selected == style,
                        style = style,
                        onClick = { onSelect(style) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun NavigationPreviewCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    style: NavigationStyle,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val compact = LocalChrome.current.compact
    val lowEnd = LocalLowEndDevice.current
    val animate = selected || (!compact && !lowEnd)
    val painter = rememberResourceGifPainter(style.previewGifPath(), maxEdge = if (compact) 420 else 560, animate = animate)
    PreviewGalleryCard(
        title = title,
        subtitle = subtitle,
        selected = selected,
        onClick = onClick,
        subtitleMaxLines = 1,
        badgePadding = Space.step3,
        footerPaddingH = Space.step4,
        previewBg = ValenColors.Surface2,
        modifier = modifier,
    ) { alpha ->
        if (painter != null) {
            Image(
                painter = painter,
                contentDescription = "$title navigation preview",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { this.alpha = alpha },
            )
        }
    }
}

/**
 * Interactive 6-up gallery for Now Playing stage styles (`Immersive`, `Classic`, `Room`, `Deck`,
 * `Bedside`, `Drive`) using real captured stage previews across Settings, Welcome, and What's New.
 */
@Composable
fun StageStyleGallery(
    selected: NowPlayingStyle,
    onSelect: (NowPlayingStyle) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cards = listOf(
        Triple(NowPlayingStyle.IMMERSIVE, "Immersive", "Maximized fading cover & open lyrics"),
        Triple(NowPlayingStyle.CLASSIC, "Classic", "Original taped poster & side stage"),
        Triple(NowPlayingStyle.ROOM, "Room", "Dark room CRT TV, VHS sleeve & desk HUD"),
        Triple(NowPlayingStyle.DECK, "Deck", "Floating vinyl, sculpted tonearm & groove scrub"),
        Triple(NowPlayingStyle.BEDSIDE, "Bedside", "True-black OLED clock, dimmer & sleep"),
        Triple(NowPlayingStyle.DRIVE, "Drive", "High-contrast oversized controls for glance"),
    )

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val columns = when {
            maxWidth >= 600.dp -> 3
            maxWidth >= 380.dp -> 2
            else -> 1
        }
        if (columns == 1) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.step3), modifier = Modifier.fillMaxWidth()) {
                cards.forEach { (style, title, subtitle) ->
                    StagePreviewCard(
                        title = title,
                        subtitle = subtitle,
                        selected = selected == style,
                        style = style,
                        onClick = { onSelect(style) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(Space.step3), modifier = Modifier.fillMaxWidth()) {
                cards.chunked(columns).forEach { row ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(Space.step3),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        row.forEach { (style, title, subtitle) ->
                            StagePreviewCard(
                                title = title,
                                subtitle = subtitle,
                                selected = selected == style,
                                style = style,
                                onClick = { onSelect(style) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(columns - row.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StagePreviewCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    style: NowPlayingStyle,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg = when (style) {
        NowPlayingStyle.ROOM -> RoomColors.Backdrop
        NowPlayingStyle.DECK -> Color(0xFF09090C)
        NowPlayingStyle.BEDSIDE -> Color.Black
        NowPlayingStyle.DRIVE -> ValenColors.Background
        else -> ValenColors.Surface2
    }
    PreviewGalleryCard(
        title = title,
        subtitle = subtitle,
        selected = selected,
        onClick = onClick,
        subtitleMaxLines = 2,
        badgePadding = Space.step2,
        footerPaddingH = Space.step3,
        previewBg = bg,
        modifier = modifier,
    ) { alpha ->
        Image(
            painter = painterResource(style.previewDrawable()),
            contentDescription = "$title stage preview",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { this.alpha = alpha },
        )
    }
}

@Composable
private fun PreviewGalleryCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    subtitleMaxLines: Int,
    badgePadding: androidx.compose.ui.unit.Dp,
    footerPaddingH: androidx.compose.ui.unit.Dp,
    previewBg: Color,
    modifier: Modifier = Modifier,
    preview: @Composable (alpha: Float) -> Unit,
) {
    val reduced = LocalReducedMotion.current
    val src = rememberInteraction()
    val hovered by src.collectIsHoveredAsState()
    val cardScale by animateFloatAsState(
        targetValue = if (hovered && !reduced) 1.015f else 1f,
        animationSpec = Motion.lean(),
        label = "galleryCardScale",
    )
    val previewAlpha by animateFloatAsState(
        targetValue = if (selected || hovered) 1f else 0.88f,
        animationSpec = Motion.standard(),
        label = "galleryPreviewAlpha",
    )
    val borderColor = when {
        selected -> ValenColors.Primary.copy(alpha = 0.85f)
        hovered -> Color.White.copy(alpha = 0.22f)
        else -> ValenColors.Hairline
    }

    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = cardScale
                scaleY = cardScale
            }
            .clip(Radii.cardShape)
            .background(if (selected) ValenColors.Container.copy(alpha = 0.24f) else ValenColors.Surface)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = borderColor,
                shape = Radii.cardShape,
            )
            .pressScale(src)
            .clickable(interactionSource = src, indication = null, onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(previewBg),
        ) {
            preview(previewAlpha)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.32f)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.34f),
                        ),
                    ),
            )
            androidx.compose.animation.AnimatedVisibility(
                visible = selected,
                enter = fadeIn(Motion.fade()) + scaleIn(Motion.liquid(), initialScale = 0.82f),
                exit = fadeOut(Motion.fade()) + scaleOut(Motion.exit(), targetScale = 0.82f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(badgePadding),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .clip(Radii.pillShape)
                        .background(ValenColors.Primary)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = ValenColors.OnPrimary,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = "Active",
                        style = MaterialTheme.typography.labelSmall,
                        color = ValenColors.OnPrimary,
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(ValenColors.Hairline),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = footerPaddingH, vertical = Space.step3),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = ValenColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text2,
                maxLines = subtitleMaxLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Interactive lyrics pen-frequency preview and toggle group.
 * Draws animated marker strokes on a pair of sample lines whenever [frequency] or [marksEnabled] changes.
 */
@Composable
fun LyricsPenPicker(
    lyricsShown: Boolean,
    marksEnabled: Boolean,
    frequency: PenFrequency,
    onLyricsShown: (Boolean) -> Unit,
    onMarksEnabled: (Boolean) -> Unit,
    onFrequency: (PenFrequency) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val drawProgress = remember { Animatable(if (marksEnabled) 1f else 0f) }

    LaunchedEffect(frequency, marksEnabled, reduced) {
        if (!marksEnabled) {
            if (reduced) drawProgress.snapTo(0f) else drawProgress.animateTo(0f, Motion.exit())
        } else {
            if (reduced) {
                drawProgress.snapTo(1f)
            } else {
                drawProgress.snapTo(0f)
                drawProgress.animateTo(1f, Motion.pour())
            }
        }
    }

    val primary = ValenColors.Primary
    val inkColor = if (marksEnabled) primary else Color.Transparent

    Column(
        verticalArrangement = Arrangement.spacedBy(Space.step4),
        modifier = modifier.fillMaxWidth(),
    ) {
        // Live handwritten pen-mark preview stage.
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .clip(Radii.cardShape)
                .background(ValenColors.Surface2)
                .border(1.dp, ValenColors.Hairline, Radii.cardShape)
                .background(
                    Brush.radialGradient(
                        0f to primary.copy(alpha = if (marksEnabled) 0.14f else 0.04f),
                        1f to Color.Transparent,
                    ),
                )
                .padding(horizontal = Space.step6, vertical = Space.step6),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(Space.step4),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth(),
            ) {
                PenPreviewLine(
                    words = listOf("chase", "the", "static", "down", "the", "hall"),
                    marked = when {
                        !marksEnabled -> emptyMap()
                        frequency == PenFrequency.SPARSE -> mapOf(2 to MarkerKind.Underline)
                        frequency == PenFrequency.STANDARD -> mapOf(2 to MarkerKind.Circle)
                        else -> mapOf(0 to MarkerKind.Slash, 2 to MarkerKind.Circle)
                    },
                    progress = drawProgress.value,
                    ink = inkColor,
                )
                PenPreviewLine(
                    words = listOf("paint", "the", "chorus", "on", "the", "wall"),
                    marked = when {
                        !marksEnabled -> emptyMap()
                        frequency == PenFrequency.SPARSE -> emptyMap()
                        frequency == PenFrequency.STANDARD -> mapOf(2 to MarkerKind.Underline)
                        else -> mapOf(2 to MarkerKind.Underline, 5 to MarkerKind.Burst)
                    },
                    progress = drawProgress.value,
                    ink = inkColor,
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(Space.step2)) {
            SegmentedFilter(
                options = PenFrequency.entries,
                selected = frequency,
                onSelect = onFrequency,
                label = { f ->
                    when (f) {
                        PenFrequency.SPARSE -> "Sparse"
                        PenFrequency.STANDARD -> "Standard"
                        PenFrequency.FREQUENT -> "Frequent"
                    }
                },
            )
            Text(
                text = when (frequency) {
                    PenFrequency.SPARSE -> "About one word in nine gets marked."
                    PenFrequency.STANDARD -> "About one word in five, the usual balance."
                    PenFrequency.FREQUENT -> "About one word in three bursts with ink."
                },
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text2,
            )
        }

        Group(
            listOf(
                {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onLyricsShown(!lyricsShown) }
                            .padding(horizontal = Space.step4, vertical = Space.step3),
                    ) {
                        Column(Modifier.weight(1f).padding(end = Space.step3)) {
                            Text("Lyrics on stage", style = MaterialTheme.typography.bodyLarge, color = ValenColors.Text)
                            Text("Show synced words beside the cover.", style = MaterialTheme.typography.bodySmall, color = ValenColors.Text2)
                        }
                        Toggle(checked = lyricsShown, onChange = onLyricsShown, label = "Lyrics on stage")
                    }
                },
                {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onMarksEnabled(!marksEnabled) }
                            .padding(horizontal = Space.step4, vertical = Space.step3),
                    ) {
                        Column(Modifier.weight(1f).padding(end = Space.step3)) {
                            Text("Pen marks", style = MaterialTheme.typography.bodyLarge, color = ValenColors.Text)
                            Text("Circle, strike, and underline timed lyrics.", style = MaterialTheme.typography.bodySmall, color = ValenColors.Text2)
                        }
                        Toggle(checked = marksEnabled, onChange = onMarksEnabled, label = "Pen marks")
                    }
                },
            ),
        )
    }
}

private enum class MarkerKind { Underline, Circle, Slash, Burst }

@Composable
private fun PenPreviewLine(
    words: List<String>,
    marked: Map<Int, MarkerKind>,
    progress: Float,
    ink: Color,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        words.forEachIndexed { idx, word ->
            val kind = marked[idx]
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = word,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = if (kind != null) FontWeight.Bold else FontWeight.Medium,
                    ),
                    color = if (kind != null) ValenColors.Text else ValenColors.Text2.copy(alpha = 0.78f),
                )
                if (kind != null && progress > 0.01f) {
                    Canvas(modifier = Modifier.matchParentSize()) {
                        val p = progress.coerceIn(0f, 1f)
                        val stroke = Stroke(
                            width = 2.6.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        )
                        val full = Path()
                        when (kind) {
                            MarkerKind.Underline -> {
                                val y = size.height + 2.dp.toPx()
                                full.moveTo(-2.dp.toPx(), y)
                                full.quadraticTo(size.width * 0.35f, y + 3.dp.toPx(), size.width * 0.65f, y - 1.dp.toPx())
                                full.quadraticTo(size.width * 0.85f, y - 2.dp.toPx(), size.width + 4.dp.toPx(), y + 1.dp.toPx())
                            }
                            MarkerKind.Circle -> {
                                val padX = 7.dp.toPx()
                                val padY = 4.dp.toPx()
                                val oval = Rect(
                                    offset = Offset(-padX, -padY),
                                    size = Size(size.width + padX * 2f, size.height + padY * 2f),
                                )
                                full.addOval(oval)
                            }
                            MarkerKind.Slash -> {
                                full.moveTo(-3.dp.toPx(), size.height * 0.78f)
                                full.quadraticTo(size.width * 0.5f, size.height * 0.42f, size.width + 4.dp.toPx(), size.height * 0.25f)
                            }
                            MarkerKind.Burst -> {
                                val y = size.height + 2.dp.toPx()
                                full.moveTo(-2.dp.toPx(), y)
                                full.lineTo(size.width + 2.dp.toPx(), y - 1.dp.toPx())
                                full.moveTo(size.width + 4.dp.toPx(), -2.dp.toPx())
                                full.lineTo(size.width + 9.dp.toPx(), -6.dp.toPx())
                                full.moveTo(size.width + 6.dp.toPx(), 4.dp.toPx())
                                full.lineTo(size.width + 12.dp.toPx(), 3.dp.toPx())
                            }
                        }
                        val measure = PathMeasure().apply { setPath(full, false) }
                        val segment = Path()
                        measure.getSegment(0f, measure.length * p, segment, true)
                        drawPath(segment, ink.copy(alpha = 0.22f), style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round))
                        drawPath(segment, ink.copy(alpha = 0.94f), style = stroke)
                    }
                }
            }
        }
    }
}
