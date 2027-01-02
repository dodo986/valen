/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.update

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import app.valen.core.NowPlayingStyle
import app.valen.core.PlaybackCoordinator
import app.valen.core.SponsorCategory
import app.valen.core.SponsorSegment
import app.valen.core.ValenVersion
import app.valen.ui.artwork.LocalPlayingTones
import app.valen.ui.SystemBack
import app.valen.ui.components.ChipRow
import app.valen.ui.components.GlassSurface
import app.valen.ui.components.IconTap
import app.valen.ui.components.KineticText
import app.valen.ui.components.OdometerNumber
import app.valen.ui.components.PlayingBars
import app.valen.ui.components.PrimaryButton
import app.valen.ui.components.ProgressRail
import app.valen.ui.components.QuietButton
import app.valen.ui.components.Tag
import app.valen.ui.components.Toggle
import app.valen.ui.components.pressScale
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.taped
import app.valen.ui.modes.LiquidFluidStyle
import app.valen.ui.modes.LiquidGraffitiVisualizer
import app.valen.ui.sound.DemoSprayCan
import app.valen.ui.sound.MarginAt
import app.valen.ui.sound.RuleGap
import app.valen.ui.sound.ruledPage
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import app.valen.ui.theme.timeStyle
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import valen.ui.generated.resources.Res
import valen.ui.generated.resources.stage_preview_bedside
import valen.ui.generated.resources.stage_preview_deck
import valen.ui.generated.resources.stage_preview_drive
import valen.ui.generated.resources.widget_preview_madelyn
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

internal object WhatsNewRelease {
    const val VERSION = "1.0.0-beta.6"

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
    var jumpRequest by mutableStateOf<Pair<Int, Int>?>(null)
        private set

    fun show(page: Int = 0) {
        initialPage = page
        openKey++
        visible = true
    }

    fun jumpTo(page: Int) {
        jumpRequest = page to ((jumpRequest?.second ?: 0) + 1)
    }

    fun dismiss() {
        visible = false
    }
}

val LocalWhatsNew = staticCompositionLocalOf { WhatsNewState() }

private enum class Beta6Chapter(val label: String) {
    Stages("Stages"),
    SprayCan("Spray can"),
    LoopAndSkip("Loop & skip"),
    Library("Library"),
    Everywhere("Everywhere"),
}

private val WarmMaskingTape = Color(0xFFEDE4D3)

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
        state = state,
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
    state: WhatsNewState,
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
    val chapters = remember { Beta6Chapter.entries.toList() }

    var pageIndex by remember(openKey) { mutableIntStateOf(initialPage.coerceIn(0, chapters.lastIndex)) }
    LaunchedEffect(state.jumpRequest) {
        val req = state.jumpRequest ?: return@LaunchedEffect
        pageIndex = req.first.coerceIn(0, chapters.lastIndex)
    }

    val scrimAlpha = remember { Animatable(0f) }
    val auraBloom = remember { Animatable(0f) }
    val across = remember { Animatable(0f) }
    val down = remember { Animatable(0f) }
    val gulp = remember { Animatable(0f) }
    val stampAnim = remember { Animatable(0f) }
    var openedSweep by remember { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    val revealPath = remember { Path() }

    LaunchedEffect(open, openKey) {
        if (open) {
            pageIndex = initialPage.coerceIn(0, chapters.lastIndex)
            runCatching { focus.requestFocus() }
            if (reduced) {
                scrimAlpha.snapTo(1f)
                auraBloom.snapTo(1f)
                across.snapTo(1f)
                down.snapTo(1f)
                gulp.snapTo(0f)
                stampAnim.snapTo(1f)
            } else {
                across.snapTo(0f)
                down.snapTo(0f)
                auraBloom.snapTo(0f)
                gulp.snapTo(0f)
                stampAnim.snapTo(0f)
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
                        delay(260L)
                        stampAnim.animateTo(1f, tween(Motion.SlapMs, easing = Motion.Kinetic))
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
                        if (pageIndex < chapters.lastIndex) pageIndex++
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
                    drawRect(Color.Black.copy(alpha = 0.62f * s))
                }
                val b = auraBloom.value.coerceIn(0f, 1f)
                if (b > 0.005f) {
                    val radius = size.maxDimension * 0.46f * (0.72f + 0.28f * b)
                    drawCircle(
                        brush = Brush.radialGradient(
                            0f to primary.copy(alpha = 0.19f * b),
                            0.55f to primary.copy(alpha = 0.05f * b),
                            1f to Color.Transparent,
                            center = Offset(size.width * 0.5f, size.height * 0.48f),
                            radius = radius,
                        ),
                        radius = radius,
                        center = Offset(size.width * 0.5f, size.height * 0.48f),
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
        val maxBodyHeight = (maxHeight - if (compact) 196.dp else 224.dp).coerceAtLeast(240.dp)

        val modalBoxModifier = Modifier
            .widthIn(max = 920.dp)
            .fillMaxWidth()
            .graphicsLayer {
                val pAcross = across.value.coerceIn(0f, 1f)
                val pDown = down.value.coerceIn(0f, 1f)
                alpha = min(pAcross, pDown).coerceIn(0f, 1f)
                if (!reduced) {
                    val g = gulp.value.coerceIn(-1.2f, 1.2f)
                    scaleX = (1f + g * 0.014f).coerceIn(0.95f, 1.04f)
                    scaleY = (1f - g * 0.020f).coerceIn(0.94f, 1.04f)
                }
            }
            .drawWithContent {
                val pAcross = across.value.coerceIn(0f, 1f)
                val pDown = down.value.coerceIn(0f, 1f)
                if (pAcross >= 0.999f && pDown >= 0.999f) {
                    drawContent()
                    return@drawWithContent
                }
                val cx = size.width * 0.5f
                val cy = size.height * 0.5f
                val halfW = lerp(34.dp.toPx(), size.width * 0.5f, pAcross).coerceAtLeast(1f)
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
            )

        val modalBody: @Composable () -> Unit = {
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
                        modifier = Modifier.width(if (compact) 38.dp else 46.dp),
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Space.step3),
                        modifier = Modifier.weight(1f),
                    ) {
                        KineticText(
                            text = "What's new in Beta 6",
                            style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
                            color = ValenColors.Text,
                            underline = ValenColors.Primary,
                            animate = !reduced,
                            maxLines = 1,
                        )
                        if (!compact) {
                            Beta6InkStamp(
                                label = "beta 6",
                                progressProvider = { stampAnim.value },
                            )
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

                ChipRow(
                    options = chapters,
                    selected = chapters[pageIndex],
                    onSelect = { chosen ->
                        val idx = chapters.indexOf(chosen)
                        if (idx >= 0) pageIndex = idx
                    },
                    label = { it.label },
                    horizontalPadding = 0.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (compact) {
                                Modifier
                                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                                    .drawWithCache {
                                        val rightFade = Brush.horizontalGradient(
                                            0f to Color.Black,
                                            0.88f to Color.Black,
                                            1f to Color.Transparent,
                                        )
                                        onDrawWithContent {
                                            drawContent()
                                            drawRect(brush = rightFade, blendMode = BlendMode.DstIn)
                                        }
                                    }
                            } else {
                                Modifier
                            },
                        ),
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxBodyHeight)
                        .verticalScroll(rememberScrollState()),
                ) {
                    AnimatedContent(
                        targetState = chapters[pageIndex],
                        transitionSpec = {
                            val forward = chapters.indexOf(targetState) >= chapters.indexOf(initialState)
                            if (reduced) {
                                fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
                            } else {
                                // dump the old chapter fast or both lines ghost over each other mid-slide
                                (slideInHorizontally(tween(220, delayMillis = 85, easing = Motion.Enter)) { w -> if (forward) w / 9 else -w / 9 } +
                                    fadeIn(tween(200, delayMillis = 90, easing = Motion.Standard))) togetherWith
                                    (slideOutHorizontally(tween(105, easing = Motion.Exit)) { w -> if (forward) -w / 10 else w / 10 } +
                                        fadeOut(tween(95, easing = Motion.Exit)))
                            }
                        },
                        label = "beta6Chapter",
                    ) { chapter ->
                        when (chapter) {
                            Beta6Chapter.Stages -> Beta6StagesChapter(
                                coordinator = coordinator,
                                selectedStyle = settings.nowPlayingStyle,
                                visualizerOn = settings.nowPlayingVisualizer,
                                compact = compact,
                            )
                            Beta6Chapter.SprayCan -> Beta6SprayCanChapter(
                                compact = compact,
                            )
                            Beta6Chapter.LoopAndSkip -> Beta6LoopSkipChapter(
                                coordinator = coordinator,
                                sponsorEnabled = settings.sponsorBlock.enabled,
                                compact = compact,
                            )
                            Beta6Chapter.Library -> Beta6LibraryChapter(
                                coordinator = coordinator,
                                romanizeEnabled = settings.lyricsRomanize,
                                compact = compact,
                            )
                            Beta6Chapter.Everywhere -> Beta6EverywhereChapter(
                                compact = compact,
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
                        chapters.indices.forEach { idx ->
                            val selected = idx == pageIndex
                            val w by animateDpAsState(if (selected) 24.dp else 8.dp, Motion.lean(), label = "beta6DotW")
                            val col by animateColorAsState(
                                if (selected) ValenColors.Primary else Color.White.copy(alpha = 0.24f),
                                Motion.fade(),
                                label = "beta6DotCol",
                            )
                            Box(
                                modifier = Modifier
                                    .width(w)
                                    .height(8.dp)
                                    .clip(Radii.pillShape)
                                    .background(col)
                                    .clickable(
                                        interactionSource = rememberInteraction(),
                                        indication = null,
                                    ) { pageIndex = idx },
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(Space.step2)) {
                        if (pageIndex == 0) {
                            QuietButton(label = "Skip", onClick = onDismiss)
                        } else {
                            QuietButton(label = "Back", onClick = { pageIndex-- })
                        }
                        if (pageIndex < chapters.lastIndex) {
                            PrimaryButton(label = "Next", onClick = { pageIndex++ })
                        } else {
                            PrimaryButton(label = "Start listening", onClick = onDismiss)
                        }
                    }
                }
            }
        }

        Box(modifier = modalBoxModifier) {
            if (compact) {
                // stay opaque on phone, glass over FullScreenSheet looks awful
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Radii.cardShape)
                        .background(ValenColors.Surface)
                        .border(1.dp, ValenColors.Hairline, Radii.cardShape),
                ) {
                    modalBody()
                }
            } else {
                GlassSurface(
                    shape = Radii.cardShape,
                    corner = Radii.card,
                    sweepKey = openedSweep + pageIndex,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    modalBody()
                }
            }
        }
    }
}

/** Physical hand-inked rubber stamp ("beta 6") slamming down from 130% → 100% with ink specks. */
@Composable
private fun Beta6InkStamp(
    label: String,
    progressProvider: () -> Float,
    modifier: Modifier = Modifier,
) {
    val primary = ValenColors.Primary
    val specks = remember {
        val rng = Random(606)
        List(8) {
            Triple(
                rng.nextFloat(),
                rng.nextFloat(),
                0.7f + rng.nextFloat() * 0.9f,
            )
        }
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .graphicsLayer {
                val p = progressProvider().coerceIn(0f, 1f)
                val s = 1.34f - 0.34f * p
                scaleX = s
                scaleY = s
                rotationZ = -3.5f - 5f * (1f - p)
                alpha = (p * 1.6f).coerceIn(0f, 1f)
            }
            .drawBehind {
                val p = progressProvider().coerceIn(0f, 1f)
                val r = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                drawRoundRect(
                    color = primary.copy(alpha = 0.72f),
                    cornerRadius = r,
                    style = Stroke(width = 1.6.dp.toPx()),
                )
                specks.forEach { (fx, fy, dotDp) ->
                    drawCircle(
                        color = primary.copy(alpha = 0.34f * p),
                        radius = dotDp.dp.toPx(),
                        center = Offset(size.width * fx, size.height * fy),
                    )
                }
            }
            .padding(horizontal = 9.dp, vertical = 3.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = primary,
            maxLines = 1,
        )
    }
}

private data class StagePosterSpec(
    val style: NowPlayingStyle,
    val title: String,
    val note: String,
    val preview: DrawableResource,
    val tiltDeg: Float,
)

@Composable
private fun Beta6StagesChapter(
    coordinator: PlaybackCoordinator,
    selectedStyle: NowPlayingStyle,
    visualizerOn: Boolean,
    compact: Boolean,
) {
    val reduced = LocalReducedMotion.current
    val tones = LocalPlayingTones.current
    val posters = remember {
        listOf(
            StagePosterSpec(
                style = NowPlayingStyle.DECK,
                title = "Deck",
                note = "Floating vinyl, sculpted tonearm & curved stylus arc",
                preview = Res.drawable.stage_preview_deck,
                tiltDeg = -1.2f,
            ),
            StagePosterSpec(
                style = NowPlayingStyle.BEDSIDE,
                title = "Bedside",
                note = "Pure OLED black clock, drag dimmer & draining sleep ring",
                preview = Res.drawable.stage_preview_bedside,
                tiltDeg = 0.7f,
            ),
            StagePosterSpec(
                style = NowPlayingStyle.DRIVE,
                title = "Drive",
                note = "Dual-track swipe carousel & car-size bare controls",
                preview = Res.drawable.stage_preview_drive,
                tiltDeg = 1.1f,
            ),
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(Space.step4)) {
        Text(
            text = "Three new Now Playing worlds, each built around its own physical layout. Tap any poster to switch your stage live.",
            style = MaterialTheme.typography.bodyMedium,
            color = ValenColors.Text2,
        )

        if (compact) {
            Column(
                verticalArrangement = Arrangement.spacedBy(Space.step5),
                modifier = Modifier.fillMaxWidth().padding(horizontal = Space.step2, vertical = Space.step2),
            ) {
                posters.forEachIndexed { i, item ->
                    Beta6StagePoster(
                        spec = item,
                        index = i,
                        selected = selectedStyle == item.style,
                        onPick = { coordinator.setNowPlayingStyle(item.style) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        } else {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Space.step5),
                modifier = Modifier.fillMaxWidth().padding(horizontal = Space.step2, vertical = Space.step2),
            ) {
                posters.forEachIndexed { i, item ->
                    Beta6StagePoster(
                        spec = item,
                        index = i,
                        selected = selectedStyle == item.style,
                        onPick = { coordinator.setNowPlayingStyle(item.style) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(Radii.cardShape)
                .background(ValenColors.Background)
                .border(1.dp, ValenColors.Hairline, Radii.cardShape),
        ) {
            if (visualizerOn) {
                LiquidGraffitiVisualizer(
                    trackKey = "beta6-showcase-liquid",
                    tones = tones,
                    playing = !reduced,
                    positionMs = { 0L },
                    style = LiquidFluidStyle.Drive,
                    modifier = Modifier.matchParentSize(),
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step4),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.horizontalGradient(
                            0f to ValenColors.Background.copy(alpha = 0.72f),
                            0.65f to ValenColors.Background.copy(alpha = 0.36f),
                            1f to ValenColors.Background.copy(alpha = 0.68f),
                        ),
                    )
                    .padding(horizontal = Space.step4, vertical = Space.step3),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Liquid graffiti background",
                        style = MaterialTheme.typography.titleSmall,
                        color = ValenColors.Text,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "Heavily blurred cel-stepped street paint in your album's tones, reacting directly to beats on Deck and Drive.",
                        style = MaterialTheme.typography.bodySmall,
                        color = ValenColors.Text2,
                    )
                }
                Toggle(
                    checked = visualizerOn,
                    onChange = coordinator::setNowPlayingVisualizer,
                    label = "Liquid graffiti background",
                )
            }
        }
    }
}

@Composable
private fun Beta6StagePoster(
    spec: StagePosterSpec,
    index: Int,
    selected: Boolean,
    onPick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val slap = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(reduced) {
        if (!reduced) {
            delay(index * 85L)
            slap.animateTo(1f, tween(Motion.SlapMs, easing = Motion.Kinetic))
        }
    }
    val src = rememberInteraction()
    val hovered by src.collectIsHoveredAsState()
    val liftState = animateFloatAsState(
        targetValue = if (hovered && !reduced) 1f else 0f,
        animationSpec = Motion.lean(),
        label = "posterHover",
    )
    val primary = ValenColors.Primary

    Column(
        modifier = modifier
            .graphicsLayer {
                val p = slap.value.coerceIn(0f, 1f)
                val h = liftState.value
                val s = (1.10f - 0.10f * p) * (1f + 0.02f * h)
                scaleX = s
                scaleY = s
                rotationZ = if (reduced) 0f else spec.tiltDeg * (1f - h * 0.65f) + 3.5f * (1f - p)
                alpha = (p * 1.9f).coerceIn(0f, 1f)
            }
            .pressScale(src)
            .hoverable(src)
            .clickable(
                interactionSource = src,
                indication = null,
                role = Role.Button,
                onClick = onPick,
            )
            .semantics {
                role = Role.Button
                contentDescription = "${spec.title} stage mode${if (selected) ", active" else ""}"
            },
    ) {
        // one centered piece of tape so neighboring posters don't cross in the gutter
        val tapeAngle = remember(index) { when (index % 3) { 0 -> -2.8f; 1 -> 1.9f; else -> -1.6f } }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .drawWithContent {
                    drawContent()
                    val tw = 44.dp.toPx()
                    val th = 14.dp.toPx()
                    val cx = size.width * 0.5f
                    val cy = 1.dp.toPx()
                    rotate(tapeAngle, Offset(cx, cy)) {
                        drawRoundRect(
                            color = WarmMaskingTape.copy(alpha = 0.62f),
                            topLeft = Offset(cx - tw * 0.5f, cy - th * 0.5f),
                            size = Size(tw, th),
                            cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx()),
                        )
                    }
                },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(Radii.rowShape)
                    .background(Color.Black)
                    .border(
                        width = if (selected) 2.dp else 1.dp,
                        color = if (selected) primary else Color.White.copy(alpha = 0.12f),
                        shape = Radii.rowShape,
                    ),
            ) {
                Image(
                    painter = painterResource(spec.preview),
                    contentDescription = "${spec.title} preview",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                if (selected) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(Space.step2)
                            .clip(Radii.pillShape)
                            .background(primary)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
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
        }
        Spacer(Modifier.height(Space.step2))
        Text(
            text = spec.title,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = if (selected) primary else ValenColors.Text,
            maxLines = 1,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = spec.note,
            style = MaterialTheme.typography.bodySmall,
            color = ValenColors.Text2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Beta6SprayCanChapter(
    compact: Boolean,
) {
    val reduced = LocalReducedMotion.current
    val scope = rememberCoroutineScope()

    val shakeAngle = remember { Animatable(0f) }
    val nozzleDepress = remember { Animatable(0f) }
    val puff = remember { Animatable(0f) }
    val unroll = remember { Animatable(if (reduced) 1f else 0f) }
    val stamp = remember { Animatable(if (reduced) 1f else 0f) }
    val pen = remember { Animatable(if (reduced) 1f else 0f) }
    var puffing by remember { mutableStateOf(false) }
    var replayNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(replayNonce, reduced) {
        if (reduced) {
            unroll.snapTo(1f)
            stamp.snapTo(1f)
            pen.snapTo(1f)
            return@LaunchedEffect
        }
        unroll.snapTo(0f)
        stamp.snapTo(0f)
        pen.snapTo(0f)
        puff.snapTo(0f)
        if (replayNonce == 0) delay(60L)
        // linear tween back to 0 or the spring tail stalls the unroll
        repeat(2) {
            shakeAngle.animateTo(-5f, tween(45, easing = Motion.Standard))
            shakeAngle.animateTo(5f, tween(50, easing = Motion.Standard))
        }
        shakeAngle.animateTo(0f, tween(55, easing = Motion.Standard))
        puffing = true
        coroutineScope {
            launch {
                nozzleDepress.animateTo(1f, tween(60, easing = Motion.Standard))
                delay(90L)
                nozzleDepress.animateTo(0f, tween(90, easing = Motion.Standard))
            }
            launch {
                puff.animateTo(1f, tween(440, easing = FastOutSlowInEasing))
                puffing = false
            }
            launch {
                delay(55L)
                unroll.animateTo(1f, tween(400, easing = Motion.Enter))
                coroutineScope {
                    launch { stamp.animateTo(1f, tween(Motion.SlapMs, easing = Motion.Kinetic)) }
                    launch {
                        delay(50L)
                        pen.animateTo(1f, tween(360, easing = FastOutSlowInEasing))
                    }
                }
            }
        }
    }

    val primary = ValenColors.Primary
    val surface = ValenColors.Surface
    val showTape by remember(reduced) { derivedStateOf { reduced || unroll.value > 0.78f } }
    val markerPath = remember { Path() }

    val canView: @Composable () -> Unit = {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .width(if (compact) 110.dp else 134.dp)
                .height(if (compact) 176.dp else 224.dp),
        ) {
            DemoSprayCan(
                codec = "FLAC",
                rateLine = "96 kHz · 24b",
                bitrateLine = "lossless",
                verdictWord = "Bit-perfect",
                shakeAngle = { shakeAngle.value },
                nozzleDepress = { nozzleDepress.value },
                puffProgress = { puff.value },
                puffActive = { puffing },
                compact = compact,
                onTap = { scope.launch { replayNonce++ } },
            )
        }
    }

    val paperHeader: @Composable (Modifier) -> Unit = { mod ->
        Column(
            verticalArrangement = Arrangement.spacedBy(Space.step2),
            modifier = mod,
        ) {
            Text("Signal path", style = MaterialTheme.typography.labelMedium, color = ValenColors.Text3)
            Text(
                text = "FLAC",
                style = MaterialTheme.typography.displaySmall.copy(
                    fontSize = if (compact) 28.sp else 36.sp,
                    lineHeight = if (compact) 30.sp else 38.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = ValenColors.Text,
            )
            Text("96 kHz · 24-bit · lossless", style = timeStyle(), color = ValenColors.Text2)
            Spacer(Modifier.height(Space.step1))
            Beta6InkStamp(label = "Bit-perfect", progressProvider = { stamp.value })
        }
    }

    val paperStations: @Composable (Modifier) -> Unit = { mod ->
        Row(
            horizontalArrangement = Arrangement.spacedBy(Space.step3),
            modifier = mod,
        ) {
            Canvas(modifier = Modifier.width(18.dp).height(136.dp)) {
                val p = pen.value.coerceIn(0f, 1f)
                if (p <= 0.01f) return@Canvas
                val cx = size.width * 0.5f
                val topY = 10.dp.toPx()
                val endY = topY + (size.height - 20.dp.toPx()) * p
                markerPath.reset()
                markerPath.moveTo(cx, topY)
                for (i in 1..10) {
                    val f = i / 10f
                    val y = topY + (endY - topY) * f
                    markerPath.lineTo(cx + sin(f * PI * 3.0).toFloat() * 0.9.dp.toPx(), y)
                }
                drawPath(markerPath, primary.copy(alpha = 0.90f), style = Stroke(2.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                if (p > 0.92f) {
                    val drip = ((p - 0.92f) / 0.08f).coerceIn(0f, 1f) * 8.dp.toPx()
                    drawLine(primary, Offset(cx, endY), Offset(cx, endY + drip), strokeWidth = 1.8.dp.toPx(), cap = StrokeCap.Round)
                    drawCircle(primary, 2.dp.toPx(), Offset(cx, endY + drip))
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(Space.step3), modifier = Modifier.weight(1f)) {
                DemoStationWrite("From", "Local FLAC file", threshold = 0.05f, penProvider = { pen.value })
                DemoStationWrite("Decoded", "FLAC to 32-bit float", threshold = 0.40f, penProvider = { pen.value })
                DemoStationWrite("Out", "Bit-perfect speakers", threshold = 0.72f, penProvider = { pen.value }, accent = true)
            }
        }
    }

    val paperView: @Composable (Modifier) -> Unit = { mod ->
        Box(
            modifier = mod
                .padding(horizontal = if (compact) Space.step1 else Space.step2, vertical = Space.step2)
                .graphicsLayer { rotationZ = if (reduced) 0f else -0.8f }
                .then(
                    if (!showTape) Modifier
                    else if (compact) {
                        Modifier.drawWithContent {
                            drawContent()
                            val tw = 48.dp.toPx()
                            val th = 14.dp.toPx()
                            val cx = size.width * 0.5f
                            val cy = 1.dp.toPx()
                            rotate(-2.2f, Offset(cx, cy)) {
                                drawRoundRect(
                                    color = WarmMaskingTape.copy(alpha = 0.62f),
                                    topLeft = Offset(cx - tw * 0.5f, cy - th * 0.5f),
                                    size = Size(tw, th),
                                    cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx()),
                                )
                            }
                        }
                    } else {
                        Modifier.taped("beta6-can-strip", already = reduced)
                    },
                )
                .drawWithContent {
                    val u = unroll.value.coerceIn(0f, 1f)
                    if (u <= 0.005f) return@drawWithContent
                    val edgeX = size.width * u
                    clipRect(0f, 0f, edgeX, size.height) {
                        this@drawWithContent.drawContent()
                    }
                    if (u < 0.992f) {
                        val curlW = (24.dp.toPx() * (1f - u * 0.4f)).coerceAtLeast(8.dp.toPx())
                        drawRect(
                            brush = Brush.horizontalGradient(
                                0f to Color.Transparent,
                                1f to Color.Black.copy(alpha = 0.44f),
                                startX = (edgeX - curlW * 1.4f).coerceAtLeast(0f),
                                endX = edgeX,
                            ),
                            topLeft = Offset((edgeX - curlW * 1.4f).coerceAtLeast(0f), 0f),
                            size = Size(curlW * 1.4f, size.height),
                        )
                        drawRect(
                            brush = Brush.horizontalGradient(
                                0f to Color.Black.copy(alpha = 0.42f),
                                0.35f to surface.copy(alpha = 0.98f),
                                0.68f to Color.White.copy(alpha = 0.14f),
                                1f to Color.Black.copy(alpha = 0.52f),
                                startX = edgeX - curlW * 0.3f,
                                endX = edgeX + curlW * 0.7f,
                            ),
                            topLeft = Offset(edgeX - curlW * 0.3f, 0f),
                            size = Size(curlW, size.height),
                        )
                    }
                }
                .ruledPage(top = RuleGap)
                .padding(start = MarginAt + Space.step3, end = Space.step4, top = Space.step4, bottom = Space.step4),
        ) {
            if (compact) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(Space.step4),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    paperHeader(Modifier.fillMaxWidth())
                    paperStations(Modifier.fillMaxWidth())
                }
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Space.step5),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    paperHeader(Modifier.weight(0.82f))
                    paperStations(Modifier.weight(1.18f))
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(Space.step4)) {
        Text(
            text = "A real 3D aerosol paint can now sits in the corner of every active stage, carrying your live stream quality on its label. Tap the can below to spray and unroll the signal path.",
            style = MaterialTheme.typography.bodyMedium,
            color = ValenColors.Text2,
        )

        if (compact) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Space.step3),
                modifier = Modifier.fillMaxWidth(),
            ) {
                canView()
                paperView(Modifier.fillMaxWidth())
            }
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step4),
                modifier = Modifier.fillMaxWidth().padding(vertical = Space.step2),
            ) {
                canView()
                paperView(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun DemoStationWrite(
    label: String,
    value: String,
    threshold: Float,
    penProvider: () -> Float,
    accent: Boolean = false,
) {
    val primary = ValenColors.Primary
    val ink = if (accent) primary else ValenColors.Text
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = ValenColors.Text3)
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.drawWithContent {
                val p = ((penProvider() - threshold) / 0.28f).coerceIn(0f, 1f)
                if (p <= 0.01f) return@drawWithContent
                val edgeX = size.width * p
                clipRect(0f, 0f, edgeX, size.height) {
                    this@drawWithContent.drawContent()
                }
                if (p < 0.98f) {
                    drawCircle(ink, 2.2.dp.toPx(), Offset(edgeX, size.height * 0.52f))
                }
            },
        )
    }
}

@Composable
private fun Beta6LoopSkipChapter(
    coordinator: PlaybackCoordinator,
    sponsorEnabled: Boolean,
    compact: Boolean,
) {
    val reduced = LocalReducedMotion.current
    val primary = ValenColors.Primary
    val ink = ValenColors.Text2
    val faint = ValenColors.Text3
    val tapeMeasurer = rememberTextMeasurer()
    val tapeMarkStyle = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold)
    val tapeLabelA = remember(tapeMeasurer, tapeMarkStyle) { tapeMeasurer.measure("A", tapeMarkStyle) }
    val tapeLabelB = remember(tapeMeasurer, tapeMarkStyle) { tapeMeasurer.measure("B", tapeMarkStyle) }

    // runs at 2.4x so nobody sits through 10s just to see it rewind
    val aMs = 12_000f
    val bMs = 22_000f
    val tapeMsState = remember { mutableFloatStateOf(15_500f) }
    val rewindAnim = remember { Animatable(15_500f) }
    var loopCount by remember { mutableIntStateOf(1) }

    LaunchedEffect(reduced) {
        if (reduced) {
            tapeMsState.floatValue = 16_000f
            return@LaunchedEffect
        }
        var lastNs = -1L
        while (true) {
            val wrapped = withFrameNanos { now ->
                if (lastNs < 0L) {
                    lastNs = now
                    return@withFrameNanos false
                }
                val dtMs = ((now - lastNs) / 1_000_000f).coerceIn(0f, 60f)
                lastNs = now
                val next = tapeMsState.floatValue + dtMs * 2.4f // gentle demo pace so user sees rewind quickly
                if (next >= bMs) {
                    tapeMsState.floatValue = bMs
                    true
                } else {
                    tapeMsState.floatValue = next
                    false
                }
            }
            if (wrapped) {
                loopCount = (loopCount % 9) + 1
                rewindAnim.snapTo(bMs)
                rewindAnim.animateTo(aMs, Motion.run()) {
                    tapeMsState.floatValue = value
                }
                lastNs = -1L
            }
        }
    }

    val demoSegments = remember {
        listOf(
            SponsorSegment("s1", SponsorCategory.INTRO, 0L, 16_000L),
            SponsorSegment("s2", SponsorCategory.SPONSOR, 68_000L, 102_000L),
            SponsorSegment("s3", SponsorCategory.OUTRO, 186_000L, 210_000L),
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(Space.step4)) {
        Text(
            text = "Loop any section on a live measuring tape, skip YouTube sponsors with pencil-hatched rail markers and one-tap Undo, and switch to dedicated podcast controls automatically.",
            style = MaterialTheme.typography.bodyMedium,
            color = ValenColors.Text2,
        )

        Column(
            verticalArrangement = Arrangement.spacedBy(Space.step2),
            modifier = Modifier
                .fillMaxWidth()
                .clip(Radii.cardShape)
                .background(ValenColors.Surface2.copy(alpha = 0.65f))
                .border(1.dp, ValenColors.Hairline, Radii.cardShape)
                .padding(horizontal = Space.step4, vertical = Space.step3),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("A–B loop", style = MaterialTheme.typography.titleSmall, color = ValenColors.Text)
                    Text(" · ", style = timeStyle(), color = ValenColors.Text3)
                    Text("0:12 – 0:22", style = timeStyle(), color = primary)
                    Text(" · ", style = timeStyle(), color = ValenColors.Text3)
                    OdometerNumber(value = "$loopCount", style = timeStyle(), color = ValenColors.Text2)
                    Text(if (loopCount == 1) " loop" else " loops", style = timeStyle(), color = ValenColors.Text2)
                }
                Text("Press B on stage", style = MaterialTheme.typography.labelSmall, color = ValenColors.Text3)
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(78.dp)
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithCache {
                        val fade = Brush.horizontalGradient(
                            0f to Color.Transparent,
                            0.14f to Color.Black,
                            0.86f to Color.Black,
                            1f to Color.Transparent,
                        )
                        onDrawWithContent {
                            drawContent()
                            drawRect(brush = fade, blendMode = BlendMode.DstIn)
                        }
                    },
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val centerMs = tapeMsState.floatValue
                    val windowMs = 16_000f
                    val pxPerMs = size.width / windowMs
                    val cx = size.width * 0.5f
                    val baseY = size.height - 14.dp.toPx()
                    val topY = 12.dp.toPx()
                    fun xOf(ms: Float) = cx + (ms - centerMs) * pxPerMs

                    val xA = xOf(aMs).coerceIn(-20f, size.width + 20f)
                    val xB = xOf(bMs).coerceIn(-20f, size.width + 20f)
                    if (xB > xA) {
                        drawRect(primary.copy(alpha = 0.18f), Offset(xA, topY), Size(xB - xA, baseY - topY))
                    }

                    drawLine(faint.copy(alpha = 0.25f), Offset(0f, baseY), Offset(size.width, baseY), 1.dp.toPx())
                    val firstSec = floor((centerMs - windowMs * 0.55f) / 1000f).toInt().coerceAtLeast(0)
                    val lastSec = ((centerMs + windowMs * 0.55f) / 1000f).toInt().coerceAtMost(40)
                    for (sec in firstSec..lastSec) {
                        val x = xOf(sec * 1000f)
                        if (x < -8f || x > size.width + 8f) continue
                        val h = when {
                            sec % 10 == 0 -> 24.dp.toPx()
                            sec % 5 == 0 -> 15.dp.toPx()
                            else -> 9.dp.toPx()
                        }
                        drawLine(
                            color = if (sec % 10 == 0) ink else faint.copy(alpha = 0.5f),
                            start = Offset(x, baseY - h),
                            end = Offset(x, baseY),
                            strokeWidth = if (sec % 10 == 0) 1.5.dp.toPx() else 1.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }

                    listOf(Triple(aMs, -2.2f, tapeLabelA), Triple(bMs, 2.0f, tapeLabelB)).forEach { (ms, tilt, tag) ->
                        val tx = xOf(ms)
                        if (tx > -24f && tx < size.width + 24f) {
                            rotate(tilt, Offset(tx, (topY + baseY) * 0.5f)) {
                                drawRoundRect(
                                    color = WarmMaskingTape.copy(alpha = 0.62f),
                                    topLeft = Offset(tx - 9.dp.toPx(), topY - 2.dp.toPx()),
                                    size = Size(18.dp.toPx(), baseY - topY + 4.dp.toPx()),
                                    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                                )
                                drawText(
                                    textLayoutResult = tag,
                                    color = Color(0xFF1A1614).copy(alpha = 0.88f),
                                    topLeft = Offset(tx - tag.size.width * 0.5f, topY + 3.dp.toPx()),
                                )
                            }
                        }
                    }

                    drawLine(primary, Offset(cx, 6.dp.toPx()), Offset(cx, baseY + 2.dp.toPx()), 2.4.dp.toPx(), StrokeCap.Round)
                    drawCircle(primary, 4.dp.toPx(), Offset(cx, 6.dp.toPx()))
                }
            }
        }

        Column(
            verticalArrangement = Arrangement.spacedBy(Space.step3),
            modifier = Modifier
                .fillMaxWidth()
                .clip(Radii.cardShape)
                .background(ValenColors.Surface2.copy(alpha = 0.55f))
                .border(1.dp, ValenColors.Hairline, Radii.cardShape)
                .padding(horizontal = Space.step4, vertical = Space.step3),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step3),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("SponsorBlock on YouTube Music", style = MaterialTheme.typography.titleSmall, color = ValenColors.Text)
                    Text(
                        text = "Skips intros, sponsors, and outros with 45° pencil hatching on the rail and an Undo toast.",
                        style = MaterialTheme.typography.bodySmall,
                        color = ValenColors.Text2,
                    )
                }
                Toggle(
                    checked = sponsorEnabled,
                    onChange = { on -> coordinator.setSponsorBlock { it.copy(enabled = on) } },
                    label = "SponsorBlock",
                )
            }
            ProgressRail(
                valueProvider = { 0.42f },
                enabled = false,
                onScrub = {},
                onCommit = {},
                height = 24.dp,
                rest = 6.dp,
                active = 6.dp,
                sponsorSegments = if (sponsorEnabled) demoSegments else emptyList(),
                durationMs = 210_000L,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step2),
            ) {
                Icon(Icons.Rounded.Replay10, contentDescription = null, tint = primary, modifier = Modifier.size(18.dp))
                Text(
                    text = if (compact) "Podcasts: 15s/30s skips, speed Ruler & bookmarks."
                    else "Podcast controls: 15s/30s skip glyphs on stage, 0.5–3× speed Ruler, voice boost, and rail bookmarks.",
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Text2,
                )
            }
        }
    }
}

@Composable
private fun Beta6LibraryChapter(
    coordinator: PlaybackCoordinator,
    romanizeEnabled: Boolean,
    compact: Boolean,
) {
    val reduced = LocalReducedMotion.current
    val primary = ValenColors.Primary

    val strikeOld = remember { Animatable(if (reduced) 1f else 0f) }
    val rewriteNew = remember { Animatable(if (reduced) 1f else 0f) }
    var ruleCount by remember { mutableIntStateOf(if (reduced) 42 else 18) }
    var demoReplay by remember { mutableIntStateOf(0) }

    LaunchedEffect(demoReplay, reduced) {
        if (reduced) {
            strikeOld.snapTo(1f)
            rewriteNew.snapTo(1f)
            ruleCount = 42
            return@LaunchedEffect
        }
        strikeOld.snapTo(0f)
        rewriteNew.snapTo(0f)
        ruleCount = 18
        delay(260L)
        strikeOld.animateTo(1f, tween(Motion.StrikeMs, easing = Motion.Standard))
        delay(120L)
        coroutineScope {
            launch { rewriteNew.animateTo(1f, tween(520, easing = LinearEasing)) }
            launch {
                delay(180L)
                ruleCount = 42
            }
        }
    }

    var folderScanned by remember { mutableStateOf(true) }
    val folderStrike = remember { Animatable(0f) }
    LaunchedEffect(folderScanned, reduced) {
        val target = if (folderScanned) 0f else 1f
        if (reduced) folderStrike.snapTo(target)
        else folderStrike.animateTo(target, tween(Motion.StrikeMs, easing = Motion.Standard))
    }
    val folderStrikePath = remember { Path() }

    val notebookCol: @Composable (Modifier) -> Unit = { mod ->
        Column(
            verticalArrangement = Arrangement.spacedBy(Space.step3),
            modifier = mod
                .padding(horizontal = Space.step2, vertical = Space.step2)
                .graphicsLayer { rotationZ = if (reduced) 0f else -0.7f }
                .taped("beta6-library-note", already = reduced)
                .ruledPage(top = RuleGap)
                .clickable(interactionSource = rememberInteraction(), indication = null) { demoReplay++ }
                .padding(start = MarginAt + Space.step3, end = Space.step4, top = Space.step4, bottom = Space.step4),
        ) {
            Text("Tag editor & MusicBrainz", style = MaterialTheme.typography.labelMedium, color = ValenColors.Text3)
            Text(
                text = "01_madelyn_rip_final.flac",
                style = MaterialTheme.typography.bodyMedium,
                color = ValenColors.Text3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.drawWithContent {
                    drawContent()
                    val s = strikeOld.value.coerceIn(0f, 1f)
                    if (s > 0.01f) {
                        drawLine(
                            color = primary,
                            start = Offset(0f, size.height * 0.62f),
                            end = Offset(size.width * s, size.height * 0.36f),
                            strokeWidth = 2.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                },
            )
            Text(
                text = "Madelyn · Nafeesisboujee",
                style = MaterialTheme.typography.titleMedium,
                color = ValenColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.drawWithContent {
                    val p = rewriteNew.value.coerceIn(0f, 1f)
                    if (p <= 0.01f) return@drawWithContent
                    val edgeX = size.width * p
                    clipRect(0f, 0f, edgeX, size.height) { this@drawWithContent.drawContent() }
                    if (p < 0.98f) {
                        drawCircle(primary, 2.4.dp.toPx(), Offset(edgeX, size.height * 0.52f))
                    }
                },
            )

            Spacer(Modifier.height(Space.step1))
            Box(Modifier.fillMaxWidth().height(1.dp).background(ValenColors.Hairline))
            Spacer(Modifier.height(Space.step1))

            Text("Rule-based smart mixes", style = MaterialTheme.typography.labelMedium, color = ValenColors.Text3)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step1),
            ) {
                Text("Songs where", style = MaterialTheme.typography.bodySmall, color = ValenColors.Text2)
                Box(
                    modifier = Modifier
                        .clip(Radii.pillShape)
                        .background(ValenColors.Container)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text("play count", style = MaterialTheme.typography.labelSmall, color = ValenColors.OnContainer)
                }
                Text("more than", style = MaterialTheme.typography.bodySmall, color = ValenColors.Text2)
                Box(
                    modifier = Modifier
                        .clip(Radii.pillShape)
                        .background(primary.copy(alpha = 0.20f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text("3", style = timeStyle(), color = primary)
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step2),
            ) {
                OdometerNumber(
                    value = "$ruleCount",
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                    color = primary,
                )
                Text("matching songs · live multi-field sort", style = MaterialTheme.typography.bodySmall, color = ValenColors.Text2)
            }
        }
    }

    val craftCol: @Composable (Modifier) -> Unit = { mod ->
        Column(
            verticalArrangement = Arrangement.spacedBy(Space.step3),
            modifier = mod,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step3),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Radii.rowShape)
                    .background(ValenColors.Surface2.copy(alpha = 0.65f))
                    .padding(horizontal = Space.step3, vertical = Space.step3),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(Radii.coverShape)
                        .background(ValenColors.Container),
                ) {
                    Icon(Icons.Rounded.Radio, contentDescription = null, tint = ValenColors.OnContainer, modifier = Modifier.size(20.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("Live internet radio", style = MaterialTheme.typography.titleSmall, color = ValenColors.Text)
                    Text("Browse genres, paste any stream link, save favorites.", style = MaterialTheme.typography.bodySmall, color = ValenColors.Text2, maxLines = 2)
                }
                PlayingBars(playing = !reduced, tint = primary, modifier = Modifier.size(18.dp))
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step3),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Radii.rowShape)
                    .background(ValenColors.Surface2.copy(alpha = 0.65f))
                    .padding(horizontal = Space.step3, vertical = Space.step3),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(Radii.coverShape)
                        .background(ValenColors.Container),
                ) {
                    Icon(Icons.Rounded.Folder, contentDescription = null, tint = ValenColors.OnContainer, modifier = Modifier.size(20.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Local folder browser",
                        style = MaterialTheme.typography.titleSmall,
                        color = ValenColors.Text.copy(alpha = if (folderScanned) 1f else 0.56f),
                        modifier = Modifier.drawWithContent {
                            drawContent()
                            val s = folderStrike.value
                            if (s > 0.005f) {
                                val endX = size.width * s
                                val y0 = size.height * 0.58f
                                val y1 = size.height * 0.44f
                                val endY = y0 + (y1 - y0) * s
                                folderStrikePath.reset()
                                folderStrikePath.moveTo(0f, y0)
                                folderStrikePath.quadraticTo(endX * 0.52f, (y0 + endY) * 0.5f - 1.2.dp.toPx() * s, endX, endY)
                                drawPath(folderStrikePath, primary, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round))
                            }
                        },
                    )
                    Text(
                        text = if (folderScanned) "Exclude folders with a marker strike-through." else "Excluded from library · strike-through active.",
                        style = MaterialTheme.typography.bodySmall,
                        color = ValenColors.Text2,
                    )
                }
                Toggle(
                    checked = folderScanned,
                    onChange = { folderScanned = it },
                    label = "Demo folder scanned toggle",
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step3),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Radii.rowShape)
                    .background(ValenColors.Surface2.copy(alpha = 0.65f))
                    .padding(horizontal = Space.step3, vertical = Space.step3),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("夜に駆ける", style = MaterialTheme.typography.titleSmall, color = ValenColors.Text)
                    Text(
                        text = if (romanizeEnabled) "yoru ni kakeru · Romanized lyrics on" else "Romanized lyrics under non-Latin lines",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (romanizeEnabled) primary else ValenColors.Text2,
                    )
                }
                Toggle(
                    checked = romanizeEnabled,
                    onChange = coordinator::setLyricsRomanize,
                    label = "Romanize lyrics",
                )
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(Space.step4)) {
        Text(
            text = "Edit local tags straight on ruled paper, build sentence-based smart mixes, browse folders & live radio, and read romanized lyrics.",
            style = MaterialTheme.typography.bodyMedium,
            color = ValenColors.Text2,
        )
        if (compact) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.step3)) {
                notebookCol(Modifier.fillMaxWidth())
                craftCol(Modifier.fillMaxWidth())
            }
        } else {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Space.step5),
                verticalAlignment = Alignment.Top,
                modifier = Modifier.fillMaxWidth(),
            ) {
                notebookCol(Modifier.weight(1.02f))
                craftCol(Modifier.weight(0.98f))
            }
        }
    }
}

@Composable
private fun Beta6EverywhereChapter(
    compact: Boolean,
) {
    val reduced = LocalReducedMotion.current
    val primary = ValenColors.Primary
    val widgetSlap = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(reduced) {
        if (!reduced) widgetSlap.animateTo(1f, tween(Motion.SlapMs, easing = Motion.Kinetic))
    }

    val widgetCard: @Composable (Modifier) -> Unit = { mod ->
        Column(
            verticalArrangement = Arrangement.spacedBy(Space.step2),
            modifier = mod.padding(horizontal = Space.step2, vertical = Space.step2),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        val p = widgetSlap.value.coerceIn(0f, 1f)
                        val s = 1.09f - 0.09f * p
                        scaleX = s
                        scaleY = s
                        rotationZ = if (reduced) 0f else -1.4f + 2.8f * (1f - p)
                        alpha = (p * 1.8f).coerceIn(0f, 1f)
                    }
                    .taped("beta6-widget-card", already = reduced)
                    .clip(Radii.cardShape)
                    .background(Color.Black)
                    .border(1.dp, ValenColors.Hairline, Radii.cardShape)
                    .height(if (compact) 168.dp else 198.dp),
            ) {
                Image(
                    painter = painterResource(Res.drawable.widget_preview_madelyn),
                    contentDescription = "Android Cover Card widget preview",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                0.45f to Color.Black.copy(alpha = 0.22f),
                                1f to Color.Black.copy(alpha = 0.86f),
                            ),
                        ),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.step2),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(Space.step4),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Madelyn", style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Nafeesisboujee", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.78f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(34.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.16f)),
                    ) {
                        Icon(Icons.Rounded.Favorite, contentDescription = null, tint = primary, modifier = Modifier.size(16.dp))
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(36.dp).clip(CircleShape).background(primary),
                    ) {
                        Icon(Icons.Rounded.Pause, contentDescription = null, tint = ValenColors.OnPrimary, modifier = Modifier.size(18.dp))
                    }
                }
            }
            Column(modifier = Modifier.padding(horizontal = Space.step1)) {
                Text("Home screen widgets", style = MaterialTheme.typography.titleSmall, color = ValenColors.Text)
                Text(
                    text = "Compact, Medium, Expanded & taped Cover Card sizes.",
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Text2,
                    maxLines = 2,
                )
            }
        }
    }

    val rightPoints: @Composable (Modifier) -> Unit = { mod ->
        Column(
            verticalArrangement = Arrangement.spacedBy(Space.step3),
            modifier = mod,
        ) {
            EverywhereNoteRow(
                icon = Icons.Rounded.DirectionsCar,
                title = "Android Auto",
                body = "Browse Liked songs, Playlists, Offline, Radio, and Queue straight from your car display.",
            )
            EverywhereNoteRow(
                icon = Icons.Rounded.Sync,
                title = "ListenBrainz & Maloja scrobbling",
                body = "Scrobble natively alongside Last.fm and Libre.fm with an offline 50-track retry queue.",
            )
            EverywhereNoteRow(
                icon = Icons.Rounded.Speed,
                title = "Built to stay effortless",
                body = "Reworked under the hood for lower battery use, smoother animations on phones and laptops, and instant scrolling through large folders.",
            )
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(Space.step4)) {
        Text(
            text = "Beyond the desktop stage: rich Android widgets, full Android Auto browsing, open-source scrobblers, and a deep performance pass across every new screen.",
            style = MaterialTheme.typography.bodyMedium,
            color = ValenColors.Text2,
        )
        if (compact) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.step3)) {
                widgetCard(Modifier.fillMaxWidth())
                rightPoints(Modifier.fillMaxWidth())
            }
        } else {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Space.step4),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(vertical = Space.step1),
            ) {
                widgetCard(Modifier.weight(0.92f))
                rightPoints(Modifier.weight(1.08f))
            }
        }
    }
}

@Composable
private fun EverywhereNoteRow(
    icon: ImageVector,
    title: String,
    body: String,
) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(Space.step3),
        modifier = Modifier
            .fillMaxWidth()
            .clip(Radii.rowShape)
            .background(ValenColors.Surface2.copy(alpha = 0.55f))
            .padding(horizontal = Space.step3, vertical = Space.step3),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = ValenColors.Primary,
            modifier = Modifier.padding(top = 2.dp).size(20.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = ValenColors.Text)
            Spacer(Modifier.height(2.dp))
            Text(body, style = MaterialTheme.typography.bodySmall, color = ValenColors.Text2)
        }
    }
}
