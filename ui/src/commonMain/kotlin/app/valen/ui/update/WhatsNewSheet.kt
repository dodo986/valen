/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.update

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.ViewQuilt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.valen.core.PlaybackCoordinator
import app.valen.core.ValenVersion
import app.valen.ui.SystemBack
import app.valen.ui.components.GlassSurface
import app.valen.ui.components.Group
import app.valen.ui.components.IconTap
import app.valen.ui.components.KineticText
import app.valen.ui.components.LyricsPenPicker
import app.valen.ui.components.NavigationStyleGallery
import app.valen.ui.components.PrimaryButton
import app.valen.ui.components.QuietButton
import app.valen.ui.components.StageStyleGallery
import app.valen.ui.components.Tag
import app.valen.ui.components.Toggle
import app.valen.ui.components.pressScale
import app.valen.ui.components.rememberInteraction
import app.valen.ui.screens.CrossfadeSettingsSection
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.min

internal object WhatsNewRelease {
    const val VERSION = "1.0.0-beta.4"

    fun shouldAutoShow(currentVersion: String, lastSeenVersion: String?): Boolean {
        if (lastSeenVersion == VERSION) return false
        val target = ValenVersion.parse(VERSION)?.code ?: return false
        val current = ValenVersion.parse(currentVersion)?.code ?: return false
        return current >= target
    }
}

@Stable
class WhatsNewState {
    var visible by mutableStateOf(false)
        private set
    var initialPage by mutableIntStateOf(0)
        private set
    var openKey by mutableIntStateOf(0)
        private set

    fun show(page: Int = 0) {
        initialPage = page
        openKey++
        visible = true
    }

    fun dismiss() {
        visible = false
    }
}

val LocalWhatsNew = staticCompositionLocalOf { WhatsNewState() }

private enum class ShowcasePage(val label: String) {
    Overview("Overview"),
    Navigation("Navigation"),
    Stage("Stage"),
    Crossfade("Crossfade"),
    LyricsPen("Lyrics pen"),
}

@Composable
fun WhatsNewHost(
    coordinator: PlaybackCoordinator,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val state = LocalWhatsNew.current
    var mounted by remember { mutableStateOf(false) }
    if (state.visible) mounted = true
    if (!mounted) return

    val dismissAndSave = {
        coordinator.markVersionSeen(WhatsNewRelease.VERSION)
        state.dismiss()
    }

    SystemBack(enabled = state.visible, onBack = dismissAndSave)

    WhatsNewModal(
        coordinator = coordinator,
        open = state.visible,
        openKey = state.openKey,
        initialPage = state.initialPage,
        compact = compact,
        onDismiss = dismissAndSave,
        onGone = { if (!state.visible) mounted = false },
        modifier = modifier,
    )
}

@Composable
private fun WhatsNewModal(
    coordinator: PlaybackCoordinator,
    open: Boolean,
    openKey: Int,
    initialPage: Int,
    compact: Boolean,
    onDismiss: () -> Unit,
    onGone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val settings by coordinator.settings.collectAsState()
    val pages = remember(compact) {
        if (compact) {
            listOf(ShowcasePage.Overview, ShowcasePage.Stage, ShowcasePage.Crossfade, ShowcasePage.LyricsPen)
        } else {
            ShowcasePage.entries
        }
    }

    var pageIndex by remember(openKey, pages) { mutableIntStateOf(initialPage.coerceIn(0, pages.lastIndex)) }
    val scrimAlpha = remember { Animatable(0f) }
    val auraBloom = remember { Animatable(0f) }
    val across = remember { Animatable(0f) }
    val down = remember { Animatable(0f) }
    val gulp = remember { Animatable(0f) }
    var openedSweep by remember { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    val revealPath = remember { Path() }

    LaunchedEffect(open, openKey) {
        if (open) {
            pageIndex = initialPage.coerceIn(0, pages.lastIndex)
            runCatching { focus.requestFocus() }
            if (reduced) {
                scrimAlpha.snapTo(1f)
                auraBloom.snapTo(1f)
                across.snapTo(1f)
                down.snapTo(1f)
                gulp.snapTo(0f)
            } else {
                across.snapTo(0f)
                down.snapTo(0f)
                auraBloom.snapTo(0f)
                gulp.snapTo(0f)
                coroutineScope {
                    launch { scrimAlpha.animateTo(1f, Motion.fade()) }
                    launch { auraBloom.animateTo(1f, Motion.bloom()) }
                    launch { across.animateTo(1f, Motion.menuPourAcross()) }
                    launch {
                        delay(Motion.MenuPourStaggerMs)
                        down.animateTo(1f, Motion.menuPourDown())
                    }
                    launch {
                        delay(115L)
                        gulp.snapTo(1f)
                        gulp.animateTo(0f, Motion.jelly())
                    }
                    launch {
                        delay(85L)
                        openedSweep++
                    }
                }
            }
        } else {
            coroutineScope {
                launch { scrimAlpha.animateTo(0f, Motion.fade()) }
                launch { auraBloom.animateTo(0f, Motion.exit()) }
                launch { across.animateTo(0f, if (reduced) Motion.fade() else Motion.menuRetract()) }
                launch { down.animateTo(0f, if (reduced) Motion.fade() else Motion.menuRetract()) }
                launch { gulp.snapTo(0f) }
            }
            onGone()
        }
    }

    val pAcross = across.value.coerceIn(0f, 1f)
    val pDown = down.value.coerceIn(0f, 1f)
    val fullyRevealed = pAcross >= 0.999f && pDown >= 0.999f
    val primary = ValenColors.Primary

    BoxWithConstraints(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (ev.key) {
                    Key.Escape -> { onDismiss(); true }
                    Key.DirectionRight -> {
                        if (pageIndex < pages.lastIndex) pageIndex++
                        true
                    }
                    Key.DirectionLeft -> {
                        if (pageIndex > 0) pageIndex--
                        true
                    }
                    else -> false
                }
            }
            .drawBehind {
                val s = scrimAlpha.value.coerceIn(0f, 1f)
                if (s > 0.005f) {
                    drawRect(Color.Black.copy(alpha = 0.58f * s))
                }
                val b = auraBloom.value.coerceIn(0f, 1f)
                if (b > 0.005f) {
                    val radius = size.maxDimension * 0.42f * (0.72f + 0.28f * b)
                    drawCircle(
                        brush = Brush.radialGradient(
                            0f to primary.copy(alpha = 0.20f * b),
                            0.55f to primary.copy(alpha = 0.06f * b),
                            1f to Color.Transparent,
                            center = Offset(size.width * 0.5f, size.height * 0.5f),
                            radius = radius,
                        ),
                        radius = radius,
                        center = Offset(size.width * 0.5f, size.height * 0.5f),
                    )
                }
            }
            .clickable(
                interactionSource = rememberInteraction(),
                indication = null,
                onClick = onDismiss,
            )
            .padding(if (compact) Space.step3 else Space.step6),
    ) {
        val maxBodyHeight = (maxHeight - if (compact) 180.dp else 210.dp).coerceAtLeast(220.dp)

        Box(
            modifier = Modifier
                .widthIn(max = 880.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    alpha = min(pAcross, pDown).coerceIn(0f, 1f)
                    if (!reduced) {
                        val g = gulp.value.coerceIn(-1.2f, 1.2f)
                        scaleX = (1f + g * 0.014f).coerceIn(0.95f, 1.04f)
                        scaleY = (1f - g * 0.020f).coerceIn(0.94f, 1.04f)
                    }
                }
                .drawWithContent {
                    if (fullyRevealed) {
                        drawContent()
                        return@drawWithContent
                    }
                    val cx = size.width * 0.5f
                    val cy = size.height * 0.5f
                    val halfW = lerp(32.dp.toPx(), size.width * 0.5f, pAcross).coerceAtLeast(1f)
                    val halfH = lerp(24.dp.toPx(), size.height * 0.5f, pDown).coerceAtLeast(1f)
                    val r = minOf(Radii.card.toPx(), halfW, halfH).coerceAtLeast(0f)
                    revealPath.reset()
                    revealPath.addRoundRect(
                        RoundRect(Rect(cx - halfW, cy - halfH, cx + halfW, cy + halfH), CornerRadius(r, r)),
                    )
                    clipPath(revealPath) {
                        this@drawWithContent.drawContent()
                    }
                }
                .clickable(
                    interactionSource = rememberInteraction(),
                    indication = null,
                    onClick = {},
                ),
        ) {
            GlassSurface(
                shape = Radii.cardShape,
                corner = Radii.card,
                sweepKey = openedSweep + pageIndex,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(if (compact) Space.step3 else Space.step4),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(if (compact) Space.step4 else Space.step6),
                ) {
                    // Header: animated Tag + Kinetic title + version pill + close button
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Space.step3),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Tag(
                            ink = ValenColors.Primary,
                            mist = ValenColors.Primary,
                            animate = !reduced,
                            modifier = Modifier.width(if (compact) 40.dp else 46.dp),
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Space.step2),
                            modifier = Modifier.weight(1f),
                        ) {
                            KineticText(
                                text = "What's new in Beta 4",
                                style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
                                color = ValenColors.Text,
                                underline = ValenColors.Primary,
                                animate = !reduced,
                                maxLines = 1,
                            )
                            if (!compact) {
                                Box(
                                    modifier = Modifier
                                        .clip(Radii.pillShape)
                                        .background(ValenColors.Primary.copy(alpha = 0.16f))
                                        .border(1.dp, ValenColors.Primary.copy(alpha = 0.35f), Radii.pillShape)
                                        .padding(horizontal = 9.dp, vertical = 3.dp),
                                ) {
                                    Text(
                                        text = WhatsNewRelease.VERSION,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ValenColors.Primary,
                                    )
                                }
                            }
                        }
                        IconTap(
                            icon = Icons.Rounded.Close,
                            label = "Close what's new",
                            onClick = onDismiss,
                            tint = ValenColors.Text2,
                            iconSize = 22.dp,
                        )
                    }

                    // Clickable chapter pill strip for instant jumping between showcase sections.
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(Space.step2),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                    ) {
                        pages.forEachIndexed { idx, p ->
                            val selected = idx == pageIndex
                            val src = rememberInteraction()
                            val bg by animateColorAsState(
                                if (selected) ValenColors.Primary else Color.White.copy(alpha = 0.06f),
                                Motion.standard(),
                                label = "chapterBg",
                            )
                            val fg by animateColorAsState(
                                if (selected) ValenColors.OnPrimary else ValenColors.Text2,
                                Motion.standard(),
                                label = "chapterFg",
                            )
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .pressScale(src)
                                    .clip(Radii.pillShape)
                                    .background(bg)
                                    .border(
                                        width = 1.dp,
                                        color = if (selected) ValenColors.Primary else ValenColors.Hairline,
                                        shape = Radii.pillShape,
                                    )
                                    .clickable(interactionSource = src, indication = null) { pageIndex = idx }
                                    .padding(horizontal = 13.dp, vertical = 7.dp),
                            ) {
                                Text(
                                    text = p.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = fg,
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    // Scrollable interactive body while header & footer stay pinned.
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = maxBodyHeight)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        AnimatedContent(
                            targetState = pages[pageIndex],
                            transitionSpec = {
                                val forward = pages.indexOf(targetState) >= pages.indexOf(initialState)
                                if (reduced) {
                                    fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
                                } else {
                                    (slideInHorizontally(Motion.enter()) { w -> if (forward) w / 7 else -w / 7 } + fadeIn(Motion.enter())) togetherWith
                                        (slideOutHorizontally(Motion.exit()) { w -> if (forward) -w / 9 else w / 9 } + fadeOut(Motion.exit()))
                                }
                            },
                            label = "beta4ShowcasePage",
                        ) { shown ->
                            when (shown) {
                                ShowcasePage.Overview -> OverviewPage(compact = compact)
                                ShowcasePage.Navigation -> Column(verticalArrangement = Arrangement.spacedBy(Space.step3)) {
                                    Text(
                                        text = "Pick your navigation layout. It updates live behind this window.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = ValenColors.Text2,
                                    )
                                    NavigationStyleGallery(
                                        selected = settings.navigationStyle,
                                        onSelect = coordinator::setNavigationStyle,
                                    )
                                }
                                ShowcasePage.Stage -> Column(verticalArrangement = Arrangement.spacedBy(Space.step4)) {
                                    Text(
                                        text = "Choose how the Now Playing stage looks.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = ValenColors.Text2,
                                    )
                                    StageStyleGallery(
                                        selected = settings.nowPlayingStyle,
                                        onSelect = coordinator::setNowPlayingStyle,
                                    )
                                    Group(
                                        listOf {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { coordinator.setNowPlayingMusicVideo(!settings.nowPlayingMusicVideo) }
                                                    .padding(horizontal = Space.step4, vertical = Space.step3),
                                            ) {
                                                Column(Modifier.weight(1f).padding(end = Space.step3)) {
                                                    Text("Music videos on stage", style = MaterialTheme.typography.bodyLarge, color = ValenColors.Text)
                                                    Text("Play lightweight muted videos on Immersive and Room stages.", style = MaterialTheme.typography.bodySmall, color = ValenColors.Text2)
                                                }
                                                Toggle(
                                                    checked = settings.nowPlayingMusicVideo,
                                                    onChange = coordinator::setNowPlayingMusicVideo,
                                                    label = "Music videos on stage",
                                                )
                                            }
                                        },
                                    )
                                }
                                ShowcasePage.Crossfade -> Column(verticalArrangement = Arrangement.spacedBy(Space.step3)) {
                                    Text(
                                        text = "Crossmix is now on by default. Switch modes or adjust overlap live.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = ValenColors.Text2,
                                    )
                                    CrossfadeSettingsSection(coordinator)
                                }
                                ShowcasePage.LyricsPen -> Column(verticalArrangement = Arrangement.spacedBy(Space.step3)) {
                                    Text(
                                        text = "Preview how freely the pen marks word-timed lyrics.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = ValenColors.Text2,
                                    )
                                    LyricsPenPicker(
                                        lyricsShown = settings.lyrics,
                                        marksEnabled = settings.lyricsMarks,
                                        frequency = settings.lyricsPenFrequency,
                                        onLyricsShown = coordinator::setLyricsShown,
                                        onMarksEnabled = coordinator::setLyricsMarks,
                                        onFrequency = coordinator::setLyricsPenFrequency,
                                    )
                                }
                            }
                        }
                    }

                    // Footer: progress dots + actions
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth().padding(top = Space.step1),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.step1)) {
                            pages.indices.forEach { idx ->
                                val selected = idx == pageIndex
                                val w by animateDpAsState(if (selected) 24.dp else 8.dp, Motion.lean(), label = "pillW")
                                val col by animateColorAsState(
                                    if (selected) ValenColors.Primary else Color.White.copy(alpha = 0.24f),
                                    Motion.fade(),
                                    label = "pillCol",
                                )
                                Box(
                                    modifier = Modifier
                                        .width(w)
                                        .height(8.dp)
                                        .clip(Radii.pillShape)
                                        .background(col)
                                        .clickable { pageIndex = idx },
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(Space.step2)) {
                            if (pageIndex == 0) {
                                QuietButton(label = "Skip", onClick = onDismiss)
                            } else {
                                QuietButton(label = "Back", onClick = { pageIndex-- })
                            }
                            if (pageIndex < pages.lastIndex) {
                                PrimaryButton(label = "Next", onClick = { pageIndex++ })
                            } else {
                                PrimaryButton(label = "Start listening", onClick = onDismiss)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OverviewPage(compact: Boolean) {
    val highlights = listOf(
        Triple(
            Icons.Rounded.ViewQuilt,
            "Four navigation layouts",
            "Sidebar, Top bar with playlists, Studio frame, and Unified dock with Quick lists.",
        ),
        Triple(
            Icons.Rounded.Tv,
            "Room CRT stage",
            "Dark-room CRT television, VHS sleeve, and desk HUD beside Immersive and Classic.",
        ),
        Triple(
            Icons.Rounded.PowerSettingsNew,
            "Spotify Kill & Revive",
            "Stop Spotify's background browser to save resources while keeping playlists and profile data.",
        ),
        Triple(
            Icons.Rounded.GraphicEq,
            "Crossmix, Home & Search",
            "DJ Crossmix on by default, refreshed Home hero, Search browse wall, and Linux polish.",
        ),
    )

    Column(verticalArrangement = Arrangement.spacedBy(Space.step4)) {
        if (compact) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.step3)) {
                highlights.forEach { (icon, title, body) ->
                    HighlightCard(icon = icon, title = title, body = body, modifier = Modifier.fillMaxWidth())
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(Space.step3)) {
                highlights.chunked(2).forEach { pair ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(Space.step3),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        pair.forEach { (icon, title, body) ->
                            HighlightCard(icon = icon, title = title, body = body, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.step2),
            modifier = Modifier
                .fillMaxWidth()
                .clip(Radii.rowShape)
                .background(ValenColors.Primary.copy(alpha = 0.08f))
                .border(1.dp, ValenColors.Primary.copy(alpha = 0.22f), Radii.rowShape)
                .padding(horizontal = Space.step4, vertical = Space.step3),
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = ValenColors.Primary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = "Every choice on the next pages previews and applies live — you can change any of them in Settings later.",
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text,
            )
        }
    }
}

@Composable
private fun HighlightCard(
    icon: ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(Space.step2),
        modifier = modifier
            .clip(Radii.cardShape)
            .background(Color.White.copy(alpha = 0.045f))
            .border(1.dp, ValenColors.Hairline, Radii.cardShape)
            .padding(Space.step4),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(ValenColors.Primary.copy(alpha = 0.14f))
                .border(1.dp, ValenColors.Primary.copy(alpha = 0.28f), CircleShape),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = ValenColors.Primary,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = ValenColors.Text,
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodySmall,
            color = ValenColors.Text2,
        )
    }
}
