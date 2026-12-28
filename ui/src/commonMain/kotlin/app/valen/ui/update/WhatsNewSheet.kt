/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.update

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsHoveredAsState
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
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.valen.core.PipStyle
import app.valen.core.PlaybackCoordinator
import app.valen.core.ValenVersion
import app.valen.ui.LocalAppScope
import app.valen.ui.SystemBack
import app.valen.ui.components.GlassSurface
import app.valen.ui.components.Group
import app.valen.ui.components.IconTap
import app.valen.ui.components.KineticText
import app.valen.ui.components.LocalMiniPlayer
import app.valen.ui.components.LyricsPenPicker
import app.valen.ui.components.PrimaryButton
import app.valen.ui.components.QuietButton
import app.valen.ui.components.Tag
import app.valen.ui.components.Toggle
import app.valen.ui.components.pressScale
import app.valen.ui.components.rememberInteraction
import app.valen.ui.sync.DesktopQrPairingCard
import app.valen.ui.sync.LocalSyncRemoteSheet
import app.valen.ui.sync.LocalSyncScanner
import app.valen.ui.sync.supportsQrScanner
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import app.valen.ui.theme.timeStyle
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.min
import kotlin.math.roundToInt

internal object WhatsNewRelease {
    const val VERSION = "1.0.0-beta.5"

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
    Sync("Wi-Fi Sync"),
    MiniPlayer("Mini player"),
    Lyrics("Lyrics & pen"),
    Listening("Smart listening"),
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
    val hasMiniPlayer = LocalMiniPlayer.current != null
    val pages = remember(compact, hasMiniPlayer) {
        buildList {
            add(ShowcasePage.Overview)
            add(ShowcasePage.Sync)
            if (!compact && hasMiniPlayer) add(ShowcasePage.MiniPlayer)
            add(ShowcasePage.Lyrics)
            add(ShowcasePage.Listening)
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
                                text = "What's new in Beta 5",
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
                            label = "beta5ShowcasePage",
                        ) { shown ->
                            when (shown) {
                                ShowcasePage.Overview -> Beta5OverviewPage(
                                    compact = compact,
                                    hasMiniPlayer = hasMiniPlayer,
                                    onJump = { target ->
                                        val idx = pages.indexOf(target)
                                        if (idx >= 0) pageIndex = idx
                                    },
                                )
                                ShowcasePage.Sync -> Beta5SyncPage(
                                    coordinator = coordinator,
                                    onCloseModal = onDismiss,
                                )
                                ShowcasePage.MiniPlayer -> Beta5MiniPlayerPage()
                                ShowcasePage.Lyrics -> Beta5LyricsPage(
                                    coordinator = coordinator,
                                    settings = settings,
                                )
                                ShowcasePage.Listening -> Beta5ListeningPage(
                                    coordinator = coordinator,
                                    settings = settings,
                                )
                            }
                        }
                    }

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

private data class Beta5Highlight(
    val icon: ImageVector,
    val title: String,
    val body: String,
    val target: ShowcasePage,
)

@Composable
private fun Beta5OverviewPage(
    compact: Boolean,
    hasMiniPlayer: Boolean,
    onJump: (ShowcasePage) -> Unit,
) {
    val highlights = listOf(
        Beta5Highlight(
            icon = Icons.Rounded.Devices,
            title = "Wi-Fi Sync & remote control",
            body = "Encrypted LAN pairing between desktop and Android with QR setup, live remote playback, and instant queue handoff.",
            target = ShowcasePage.Sync,
        ),
        if (!compact && hasMiniPlayer) {
            Beta5Highlight(
                icon = Icons.Rounded.PictureInPictureAlt,
                title = "Floating Mini Player Studio",
                body = "Always on top desktop mini player with four Valen decks, synced lyrics mode, and OBS chroma key support.",
                target = ShowcasePage.MiniPlayer,
            )
        } else {
            Beta5Highlight(
                icon = Icons.Rounded.AutoAwesome,
                title = "Faster Android & haptics",
                body = "Background SmartMixer builds, tactile haptics across controls, and zero jank frosted chrome on phones.",
                target = ShowcasePage.Listening,
            )
        },
        Beta5Highlight(
            icon = Icons.Rounded.Lyrics,
            title = "Liquid lyrics & graffiti",
            body = "Letter shaped cinema halation, directional motion blur, top to bottom depth, and eight new street art pen marks.",
            target = ShowcasePage.Lyrics,
        ),
        Beta5Highlight(
            icon = Icons.Rounded.Tune,
            title = "Smart listening & polish",
            body = "AI slop filter, Auto Skip rules, Bedside OLED clock, top bar liquid playlist bubbles, and headphone crossfeed.",
            target = ShowcasePage.Listening,
        ),
    )

    Column(verticalArrangement = Arrangement.spacedBy(Space.step4)) {
        if (compact) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.step3)) {
                highlights.forEach { item ->
                    HighlightJumpCard(
                        item = item,
                        onClick = { onJump(item.target) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(Space.step3)) {
                highlights.chunked(2).forEach { pair ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(Space.step3),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        pair.forEach { item ->
                            HighlightJumpCard(
                                item = item,
                                onClick = { onJump(item.target) },
                                modifier = Modifier.weight(1f),
                            )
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
                .border(1.dp, ValenColors.Primary.copy(alpha = 0.20f), Radii.rowShape)
                .padding(horizontal = Space.step4, vertical = Space.step3),
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = ValenColors.Primary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = "Tap any card or chapter above to preview and configure new features live. Everything stays editable in Settings.",
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text,
            )
        }
    }
}

@Composable
private fun HighlightJumpCard(
    item: Beta5Highlight,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val src = rememberInteraction()
    val hovered by src.collectIsHoveredAsState()
    val bg by animateColorAsState(
        targetValue = if (hovered) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.045f),
        animationSpec = Motion.press(),
        label = "hlBg",
    )
    val border by animateColorAsState(
        targetValue = if (hovered) ValenColors.Primary.copy(alpha = 0.36f) else ValenColors.Hairline,
        animationSpec = Motion.press(),
        label = "hlBorder",
    )
    Column(
        verticalArrangement = Arrangement.spacedBy(Space.step2),
        modifier = modifier
            .pressScale(src)
            .clip(Radii.cardShape)
            .background(bg)
            .border(1.dp, border, Radii.cardShape)
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .padding(Space.step4),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step2),
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = item.icon,
                    contentDescription = null,
                    tint = ValenColors.Primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = ValenColors.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = if (hovered) ValenColors.Primary else ValenColors.Text3,
                modifier = Modifier.size(18.dp),
            )
        }
        Text(
            text = item.body,
            style = MaterialTheme.typography.bodySmall,
            color = ValenColors.Text2,
        )
    }
}

@Composable
private fun Beta5SyncPage(
    coordinator: PlaybackCoordinator,
    onCloseModal: () -> Unit,
) {
    val settings by coordinator.settings.collectAsState()
    val prefs = settings.sync
    val sync = coordinator.sync
    val scanner = LocalSyncScanner.current
    val remoteSheet = LocalSyncRemoteSheet.current
    val peersFlow = remember(sync) { sync?.peers ?: kotlinx.coroutines.flow.flowOf(emptyList()) }
    val peers by peersFlow.collectAsState(initial = sync?.peers?.value ?: emptyList())
    val connected = peers.filter { it.connected }
    var showQr by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(Space.step4)) {
        Text(
            text = "Keep playlists, taste, profile, and live playback synced between desktop and Android directly over your local Wi-Fi with no cloud account.",
            style = MaterialTheme.typography.bodyMedium,
            color = ValenColors.Text2,
        )

        if (sync != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step2),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (connected.isNotEmpty()) {
                    PrimaryButton(
                        label = "Open remote control",
                        icon = Icons.Rounded.PlayCircleOutline,
                        small = true,
                        onClick = {
                            onCloseModal()
                            remoteSheet.show(connected.first().deviceId)
                        },
                    )
                } else if (supportsQrScanner) {
                    PrimaryButton(
                        label = "Scan desktop QR code",
                        icon = Icons.Rounded.QrCodeScanner,
                        small = true,
                        onClick = {
                            onCloseModal()
                            scanner.show()
                        },
                    )
                } else {
                    PrimaryButton(
                        label = if (showQr) "Hide pairing QR" else "Pair with Android",
                        icon = Icons.Rounded.QrCode2,
                        small = true,
                        onClick = { showQr = !showQr },
                    )
                }
                Text(
                    text = when {
                        connected.isNotEmpty() -> "Connected to ${connected.first().name}"
                        peers.isNotEmpty() -> "Paired with ${peers.first().name} · offline"
                        else -> "Encrypted end to end over LAN"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Text2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }

            AnimatedVisibility(
                visible = showQr && !supportsQrScanner,
                enter = fadeIn(Motion.enter()) + expandVertically(Motion.enter()),
                exit = fadeOut(Motion.exit()) + shrinkVertically(Motion.exit()),
            ) {
                DesktopQrPairingCard(
                    sync = sync,
                    coordinator = coordinator,
                    autoStart = true,
                    onManualOpen = { scanner.show() },
                )
            }
        }

        Group(
            listOf(
                {
                    ShowcaseSwitchRow(
                        title = "Enable Wi-Fi Sync",
                        body = "Automatically connect paired devices on the same network.",
                        checked = prefs.enabled,
                        onChange = { on -> coordinator.updateSyncPrefs { it.copy(enabled = on) } },
                    )
                },
                {
                    ShowcaseSwitchRow(
                        title = "Pause other device when playing here",
                        body = "Starting music on this device pauses active playback on your paired device.",
                        checked = prefs.autoPausePeer,
                        onChange = { on -> coordinator.updateSyncPrefs { it.copy(autoPausePeer = on) } },
                    )
                },
                {
                    ShowcaseSwitchRow(
                        title = "Sync appearance & playback preferences",
                        body = "Share colour preset, stage style, crossfade, lyrics, and Auto Skip rules.",
                        checked = prefs.syncAppearance && prefs.syncPlaybackPrefs,
                        onChange = { on ->
                            coordinator.updateSyncPrefs { it.copy(syncAppearance = on, syncPlaybackPrefs = on) }
                        },
                    )
                },
            ),
        )
    }
}

@Composable
private fun Beta5MiniPlayerPage() {
    val miniPlayer = LocalMiniPlayer.current
    var previewStyle by remember { mutableStateOf(PipStyle.STREET_POSTER) }

    Column(verticalArrangement = Arrangement.spacedBy(Space.step4)) {
        Text(
            text = "Pop out an always on top floating player with four Valen styles, a synced lyrics stage, and OBS chroma key support for streams.",
            style = MaterialTheme.typography.bodyMedium,
            color = ValenColors.Text2,
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(Space.step4),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(Radii.cardShape)
                .background(Color.White.copy(alpha = 0.045f))
                .border(1.dp, ValenColors.Hairline, Radii.cardShape)
                .padding(Space.step4),
        ) {
            MiniPlayerLiveSketch(
                style = previewStyle,
                modifier = Modifier.size(width = 210.dp, height = 148.dp),
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(Space.step2),
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = previewStyle.label,
                    style = MaterialTheme.typography.titleMedium,
                    color = ValenColors.Text,
                )
                Text(
                    text = when (previewStyle) {
                        PipStyle.STREET_POSTER -> "Taped album cover with crisp title, running seek rail, and bare transport controls."
                        PipStyle.VINYL_DECK -> "Spinning grooved record beside the sleeve with tactile tonearm style playback."
                        PipStyle.STREAM_HUD -> "Compact horizontal broadcast banner designed for corners and OBS overlays."
                        PipStyle.FULL_BLEED -> "Edge to edge full artwork backdrop with frosted floating controls."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Text2,
                )
                Spacer(Modifier.height(Space.step1))
                Row(horizontalArrangement = Arrangement.spacedBy(Space.step1)) {
                    PipStyle.entries.forEach { st ->
                        val chosen = st == previewStyle
                        val src = rememberInteraction()
                        Box(
                            modifier = Modifier
                                .pressScale(src)
                                .clip(Radii.pillShape)
                                .background(if (chosen) ValenColors.Primary else Color.White.copy(alpha = 0.08f))
                                .clickable(interactionSource = src, indication = null) { previewStyle = st }
                                .padding(horizontal = 11.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = st.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (chosen) ValenColors.OnPrimary else ValenColors.Text2,
                            )
                        }
                    }
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step3),
            ) {
                MiniKeyHint("C", "Customizer")
                MiniKeyHint("Y", "Lyrics stage")
                MiniKeyHint("S", "Cycle style")
            }
            if (miniPlayer != null) {
                PrimaryButton(
                    label = if (miniPlayer.open) "Close mini player" else "Try mini player",
                    icon = Icons.Rounded.PictureInPictureAlt,
                    small = true,
                    onClick = miniPlayer.toggle,
                )
            }
        }
    }
}

@Composable
private fun MiniKeyHint(key: String, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(26.dp)
                .clip(Radii.coverShape)
                .background(Color.White.copy(alpha = 0.09f))
                .border(1.dp, ValenColors.Hairline, Radii.coverShape),
        ) {
            Text(text = key, style = MaterialTheme.typography.labelSmall, color = ValenColors.Text)
        }
        Text(text = label, style = MaterialTheme.typography.bodySmall, color = ValenColors.Text2)
    }
}

@Composable
private fun MiniPlayerLiveSketch(
    style: PipStyle,
    modifier: Modifier = Modifier,
) {
    val primary = ValenColors.Primary
    val surface = ValenColors.Surface2
    val container = ValenColors.Container
    val ink = ValenColors.Text
    val sub = ValenColors.Text2

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(Radii.rowShape)
            .background(Color.Black.copy(alpha = 0.36f))
            .border(1.dp, ValenColors.Hairline, Radii.rowShape)
            .padding(Space.step3),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            when (style) {
                PipStyle.STREET_POSTER -> {
                    val cardW = w * 0.72f
                    val cardH = h * 0.94f
                    val left = (w - cardW) * 0.5f
                    val top = (h - cardH) * 0.5f
                    drawRoundRect(surface, Offset(left, top), Size(cardW, cardH), CornerRadius(14.dp.toPx()))
                    val art = cardW * 0.56f
                    val artL = left + (cardW - art) * 0.5f
                    val artT = top + 10.dp.toPx()
                    drawRoundRect(container, Offset(artL, artT), Size(art, art), CornerRadius(10.dp.toPx()))
                    drawLine(Color(0xFFEDE4D3).copy(alpha = 0.55f), Offset(artL - 4.dp.toPx(), artT + 8.dp.toPx()), Offset(artL + 10.dp.toPx(), artT - 3.dp.toPx()), 4.dp.toPx(), StrokeCap.Round)
                    val barY = artT + art + 12.dp.toPx()
                    drawRoundRect(ink.copy(alpha = 0.78f), Offset(left + 16.dp.toPx(), barY), Size(cardW * 0.48f, 4.dp.toPx()), CornerRadius(2.dp.toPx()))
                    drawRoundRect(primary, Offset(left + 16.dp.toPx(), barY + 10.dp.toPx()), Size(cardW * 0.62f, 3.dp.toPx()), CornerRadius(2.dp.toPx()))
                }
                PipStyle.VINYL_DECK -> {
                    val cardW = w * 0.88f
                    val cardH = h * 0.78f
                    val left = (w - cardW) * 0.5f
                    val top = (h - cardH) * 0.5f
                    drawRoundRect(surface, Offset(left, top), Size(cardW, cardH), CornerRadius(14.dp.toPx()))
                    val cx = left + cardW * 0.58f
                    val cy = top + cardH * 0.5f
                    val r = cardH * 0.36f
                    drawCircle(Color.Black.copy(alpha = 0.8f), r, Offset(cx, cy))
                    drawCircle(ink.copy(alpha = 0.14f), r * 0.72f, Offset(cx, cy), style = Stroke(1.2.dp.toPx()))
                    drawCircle(primary, r * 0.32f, Offset(cx, cy))
                    val art = cardH * 0.70f
                    drawRoundRect(container, Offset(left + 12.dp.toPx(), top + (cardH - art) * 0.5f), Size(art, art), CornerRadius(9.dp.toPx()))
                }
                PipStyle.STREAM_HUD -> {
                    val cardW = w * 0.96f
                    val cardH = h * 0.48f
                    val left = (w - cardW) * 0.5f
                    val top = (h - cardH) * 0.5f
                    drawRoundRect(surface, Offset(left, top), Size(cardW, cardH), CornerRadius(16.dp.toPx()))
                    val art = cardH * 0.72f
                    val artL = left + 8.dp.toPx()
                    val artT = top + (cardH - art) * 0.5f
                    drawRoundRect(container, Offset(artL, artT), Size(art, art), CornerRadius(8.dp.toPx()))
                    val tx = artL + art + 10.dp.toPx()
                    drawRoundRect(ink.copy(alpha = 0.85f), Offset(tx, artT + 6.dp.toPx()), Size(cardW * 0.42f, 5.dp.toPx()), CornerRadius(3.dp.toPx()))
                    drawRoundRect(sub.copy(alpha = 0.5f), Offset(tx, artT + 16.dp.toPx()), Size(cardW * 0.28f, 3.5.dp.toPx()), CornerRadius(2.dp.toPx()))
                    drawRoundRect(primary, Offset(tx, artT + art - 5.dp.toPx()), Size(cardW * 0.52f, 3.dp.toPx()), CornerRadius(2.dp.toPx()))
                }
                PipStyle.FULL_BLEED -> {
                    val cardW = w * 0.76f
                    val cardH = h * 0.92f
                    val left = (w - cardW) * 0.5f
                    val top = (h - cardH) * 0.5f
                    drawRoundRect(
                        brush = Brush.linearGradient(listOf(container, primary.copy(alpha = 0.42f)), Offset(left, top), Offset(left + cardW, top + cardH)),
                        topLeft = Offset(left, top),
                        size = Size(cardW, cardH),
                        cornerRadius = CornerRadius(16.dp.toPx()),
                    )
                    drawRoundRect(Color.Black.copy(alpha = 0.48f), Offset(left, top + cardH * 0.58f), Size(cardW, cardH * 0.42f), CornerRadius(14.dp.toPx()))
                    drawRoundRect(ink.copy(alpha = 0.9f), Offset(left + 12.dp.toPx(), top + cardH * 0.68f), Size(cardW * 0.55f, 5.dp.toPx()), CornerRadius(3.dp.toPx()))
                    drawRoundRect(primary, Offset(left + 12.dp.toPx(), top + cardH * 0.82f), Size(cardW * 0.72f, 3.5.dp.toPx()), CornerRadius(2.dp.toPx()))
                }
            }
        }
    }
}

@Composable
private fun Beta5LyricsPage(
    coordinator: PlaybackCoordinator,
    settings: app.valen.core.AppSettings,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.step4)) {
        Text(
            text = "Lyrics now pour smoothly with letter shaped cinema halation, subtle vertical motion blur, top to bottom depth, and eight new street art pen marks.",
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

        Group(
            listOf(
                {
                    ShowcaseSwitchRow(
                        title = "Graffiti visualizer in background",
                        body = "Sprays a graffiti piece that moves to the beat across Now Playing backgrounds.",
                        checked = settings.nowPlayingVisualizer,
                        onChange = coordinator::setNowPlayingVisualizer,
                    )
                },
                {
                    ShowcaseSwitchRow(
                        title = "Element blur & motion depth",
                        body = "Soft depth blur and subtle vertical motion blur on inactive lyric lines.",
                        checked = settings.elementBlur,
                        onChange = coordinator::setElementBlur,
                    )
                },
            ),
        )
    }
}

@Composable
private fun Beta5ListeningPage(
    coordinator: PlaybackCoordinator,
    settings: app.valen.core.AppSettings,
) {
    val scope = LocalAppScope.current
    val sound = settings.sound

    Column(verticalArrangement = Arrangement.spacedBy(Space.step4)) {
        Text(
            text = "Fine tune your listening feed and audio right here. Changes apply immediately.",
            style = MaterialTheme.typography.bodyMedium,
            color = ValenColors.Text2,
        )

        Group(
            listOf(
                {
                    ShowcaseSwitchRow(
                        title = "Filter AI slop",
                        body = "Keeps AI generated tracks, Suno/Udio content farms, and spam releases out of mixes, radio, and Home.",
                        checked = settings.filterAiSlop,
                        onChange = coordinator::setFilterAiSlop,
                    )
                },
                {
                    ShowcaseSwitchRow(
                        title = "Smart Auto Skip",
                        body = "Automatically skip tracks, artists, or keywords you mark from the stage toolbar.",
                        checked = settings.autoSkip.enabled,
                        onChange = coordinator::setAutoSkipEnabled,
                    )
                },
                {
                    ShowcaseSwitchRow(
                        title = "Mono audio",
                        body = "Combines left and right channels for one ear listening.",
                        checked = sound.mono,
                        onChange = { on -> scope.launch { coordinator.setEffects(sound.copy(on = true, mono = on)) } },
                    )
                },
                {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(Space.step1),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Space.step4, vertical = Space.step3),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Headphone crossfeed", style = MaterialTheme.typography.bodyLarge, color = ValenColors.Text)
                                Text("Blends stereo slightly for a more open speaker stage.", style = MaterialTheme.typography.bodySmall, color = ValenColors.Text2)
                            }
                            Text(
                                text = "${(sound.crossfeed * 100f).roundToInt()}%",
                                style = timeStyle(),
                                color = if (sound.crossfeed > 0.01f) ValenColors.Primary else ValenColors.Text2,
                            )
                        }
                        Slider(
                            value = sound.crossfeed.coerceIn(0f, 1f),
                            onValueChange = { v -> scope.launch { coordinator.setEffects(sound.copy(on = true, crossfeed = v)) } },
                            colors = SliderDefaults.colors(
                                thumbColor = ValenColors.Primary,
                                activeTrackColor = ValenColors.Primary,
                                inactiveTrackColor = ValenColors.Fill,
                            ),
                        )
                    }
                },
            ),
        )
    }
}

@Composable
private fun ShowcaseSwitchRow(
    title: String,
    body: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(horizontal = Space.step4, vertical = Space.step3),
    ) {
        Column(Modifier.weight(1f).padding(end = Space.step3)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = ValenColors.Text)
            Text(body, style = MaterialTheme.typography.bodySmall, color = ValenColors.Text2)
        }
        Toggle(checked = checked, onChange = onChange, label = title)
    }
}
