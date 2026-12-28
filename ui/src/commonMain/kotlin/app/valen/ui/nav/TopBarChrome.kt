/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.nav

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.valen.ui.Route
import app.valen.ui.components.GlassSurface
import app.valen.ui.components.PrivateModeEye
import app.valen.ui.components.SidebarPlaylist
import app.valen.ui.components.Tag
import app.valen.ui.components.pressScale
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.tap
import app.valen.ui.components.touchDragScroll
import app.valen.ui.menu.playlistMenuOnRightClick
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp

/**
 * Variation 2 — "Top Bar": a clean single 58dp floating liquid-glass bar across the top edge.
 * Uses [HorizontalBarTrack] so the active droplet and cursor-following hover lens glide seamlessly
 * across every item in the bar.
 *
 * When [expanded] is true (on the Now Playing stage), the bar smoothly expands edge-to-edge on
 * `Motion.liquid()` — zero insets, flattened corners, and an integrated `Close the player` chevron.
 */
@Composable
internal fun TopBarChrome(
    model: WideNavModel,
    expanded: Boolean = false,
    onCloseStage: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var replay by remember { mutableIntStateOf(0) }
    val tagSource = rememberInteraction()
    val playlistOpen = model.current == Route.Playlists && model.activePlaylistKey != null
    val showPlaylistStrip = !model.compactWidth && model.playlists.isNotEmpty()
    val activeId = if (playlistOpen && showPlaylistStrip && model.activePlaylistKey != null) {
        playlistSlotId(model.activePlaylistKey)
    } else {
        barActiveIdOf(model.current, playlistOpen)
    }

    val reduced = LocalReducedMotion.current
    val spread = remember { Animatable(if (expanded) 1f else 0f) }
    val melt = remember { Animatable(if (expanded) 1f else 0f) }
    val gulp = remember { Animatable(0f) }
    var sweepGen by remember { mutableIntStateOf(0) }
    var lastExpanded by remember { mutableStateOf(expanded) }

    LaunchedEffect(expanded, reduced) {
        if (expanded == lastExpanded) return@LaunchedEffect
        lastExpanded = expanded
        val target = if (expanded) 1f else 0f
        if (reduced) {
            coroutineScope {
                launch { spread.animateTo(target, Motion.fade()) }
                launch { melt.animateTo(target, Motion.fade()) }
            }
            gulp.snapTo(0f)
        } else {
            sweepGen++
            if (expanded) {
                coroutineScope {
                    launch { spread.animateTo(1f, Motion.menuPourAcross()) }
                    launch {
                        delay(Motion.MenuPourStaggerMs)
                        melt.animateTo(1f, Motion.menuPourDown())
                    }
                    launch {
                        delay(95L)
                        gulp.snapTo(1f)
                        gulp.animateTo(0f, Motion.jelly())
                    }
                }
            } else {
                coroutineScope {
                    launch { melt.animateTo(0f, Motion.liquid()) }
                    launch {
                        delay(28L)
                        spread.animateTo(0f, Motion.menuPourAcross())
                    }
                    launch {
                        delay(90L)
                        gulp.snapTo(-0.85f)
                        gulp.animateTo(0f, Motion.jelly())
                    }
                }
            }
        }
    }

    val pSpread = spread.value.coerceIn(0f, 1f)
    val pMelt = melt.value.coerceIn(0f, 1f)
    val safeHPad = (Layout.chromeInset * (1f - pSpread)).coerceAtLeast(0.dp)
    val safeTPad = (Layout.chromeInset * (1f - pMelt)).coerceAtLeast(0.dp)
    val topCorner = ((Layout.topBarHeight / 2f) * (1f - pMelt)).coerceAtLeast(0.dp)
    val bottomCorner = ((Layout.topBarHeight / 2f) * (1f - ((pMelt - 0.14f) / 0.86f).coerceIn(0f, 1f))).coerceAtLeast(0.dp)
    val glassCorner = ((topCorner + bottomCorner) * 0.5f).coerceAtLeast(0.dp)

    BoxWithConstraints(
        contentAlignment = Alignment.TopCenter,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = safeHPad, end = safeHPad, top = safeTPad),
    ) {
        val pillWidth = minOf(maxWidth, 1480.dp)
        val safeWidth = (pillWidth + (maxWidth - pillWidth) * pSpread).coerceIn(1.dp, maxWidth.coerceAtLeast(1.dp))
        val barShape = RoundedCornerShape(
            topStart = topCorner,
            topEnd = topCorner,
            bottomStart = bottomCorner,
            bottomEnd = bottomCorner,
        )
        val innerPadH = (Space.step3 + (Space.step4 - Space.step3) * pSpread).coerceAtLeast(0.dp)

        GlassSurface(
            shape = barShape,
            corner = glassCorner,
            sweepKey = sweepGen,
            modifier = Modifier
                .width(safeWidth)
                .height(Layout.topBarHeight)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0.5f, 0f)
                    if (!reduced) {
                        val lag = (spread.value - melt.value).coerceIn(-0.45f, 0.45f)
                        val g = gulp.value.coerceIn(-1.2f, 1.2f)
                        scaleX = (1f + lag * 0.022f + g * 0.010f).coerceIn(0.96f, 1.04f)
                        scaleY = (1f - lag * 0.042f - g * 0.032f).coerceIn(0.92f, 1.06f)
                    }
                },
        ) {
            HorizontalBarTrack(
                activeId = activeId,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(Layout.topBarHeight)
                    .padding(horizontal = innerPadH),
            ) { bar ->
                AnimatedVisibility(
                    visible = expanded && onCloseStage != null,
                    enter = fadeIn(Motion.fade()) + expandHorizontally(Motion.liquid(), expandFrom = Alignment.Start),
                    exit = fadeOut(Motion.fade()) + shrinkHorizontally(Motion.standard(), shrinkTowards = Alignment.Start),
                ) {
                    val closeSrc = rememberInteraction()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(38.dp)
                                .barSlot(bar, "close")
                                .pressScale(closeSrc)
                                .tap(
                                    onClick = { onCloseStage?.invoke() },
                                    shape = CircleShape,
                                    rest = Color.Transparent,
                                    source = closeSrc,
                                )
                                .semantics { contentDescription = "Close the player" },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = null,
                                tint = ValenColors.Text,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                        Spacer(Modifier.width(Space.step1))
                    }
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .barSlot(bar, "v")
                        .tap(
                            onClick = {
                                replay++
                                model.onNavigate(Route.Home)
                            },
                            shape = CircleShape,
                            rest = Color.Transparent,
                            source = tagSource,
                        )
                        .semantics { contentDescription = "Home" },
                ) {
                    Tag(
                        ink = ValenColors.Primary,
                        mist = ValenColors.Primary,
                        initial = true,
                        replay = replay,
                        source = tagSource,
                        modifier = Modifier.height(22.dp),
                    )
                }

                if (!model.compactWidth || model.canGoBack || model.canGoForward) {
                    Spacer(Modifier.width(Space.step1))
                    NavHistoryButtons(
                        canGoBack = model.canGoBack,
                        canGoForward = model.canGoForward,
                        onBack = model.onBack,
                        onForward = model.onForward,
                        geometry = bar,
                    )
                }

                Spacer(Modifier.width(Space.step2))

                HorizontalNavTabItems(
                    current = model.current,
                    geometry = bar,
                    onNavigate = model.onNavigate,
                    showLabels = !model.compactWidth,
                    playlistsAccented = playlistOpen,
                )

                if (showPlaylistStrip) {
                    Spacer(Modifier.width(Space.step3))
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(22.dp)
                            .clip(Radii.pillShape)
                            .background(Color.White.copy(alpha = 0.14f)),
                    )
                    Spacer(Modifier.width(Space.step2))
                    TopBarPlaylistStrip(
                        playlists = model.playlists,
                        activePlaylistKey = if (model.current == Route.Playlists) model.activePlaylistKey else null,
                        geometry = bar,
                        onOpen = model.onOpenPlaylist,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(Space.step2))
                } else {
                    Spacer(Modifier.weight(1f))
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    PrivateModeEye(
                        checked = model.privateMode,
                        onChange = model.onPrivateMode,
                        modifier = Modifier.barSlot(bar, "private").padding(end = 2.dp),
                    )
                    NavSettingsButton(
                        selected = model.current == Route.Settings,
                        onClick = { model.onNavigate(Route.Settings) },
                        modifier = Modifier.barSlot(bar, "settings"),
                    )
                    Spacer(Modifier.width(2.dp))
                    NavProfilePill(
                        name = model.profileName,
                        avatar = model.avatar,
                        selected = model.current == Route.Profile,
                        showName = !model.compactWidth,
                        onClick = { model.onNavigate(Route.Profile) },
                        modifier = Modifier.barSlot(bar, "profile"),
                    )
                }
            }
        }
    }
}

@Composable
private fun TopBarPlaylistStrip(
    playlists: List<SidebarPlaylist>,
    activePlaylistKey: String?,
    geometry: HorizontalBarGeometry,
    onOpen: (SidebarPlaylist) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var pendingScrollPx by remember { mutableFloatStateOf(0f) }
    var inertiaActive by remember { mutableStateOf(false) }
    var stripHovered by remember { mutableStateOf(false) }

    LaunchedEffect(inertiaActive, reduced) {
        if (!inertiaActive) return@LaunchedEffect
        var lastNanos = 0L
        while (abs(pendingScrollPx) >= 0.6f) {
            val now = withFrameNanos { it }
            val dtSec = if (lastNanos == 0L) 1f / 60f else ((now - lastNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
            lastNanos = now
            val factor = 1f - exp(-12f * dtSec)
            val step = if (abs(pendingScrollPx) < 1.2f) pendingScrollPx else pendingScrollPx * factor
            pendingScrollPx -= step
            listState.scrollBy(step)
        }
        pendingScrollPx = 0f
        inertiaActive = false
    }

    val stripAlpha by animateFloatAsState(
        targetValue = if (stripHovered || activePlaylistKey != null) 1f else 0.82f,
        animationSpec = Motion.standard(),
        label = "tbPlStripAlpha",
    )
    val leftFadeState = animateFloatAsState(
        targetValue = if (listState.canScrollBackward) 1f else 0.45f,
        animationSpec = Motion.standard(),
        label = "tbPlLeftFade",
    )
    val rightFadeState = animateFloatAsState(
        targetValue = if (listState.canScrollForward) 1f else 0f,
        animationSpec = Motion.standard(),
        label = "tbPlRightFade",
    )
    val leftFade = leftFadeState.value
    val rightFade = rightFadeState.value
    val fadeWidthPx = with(density) { 52.dp.toPx() }
    val leftFeatherPx = with(density) { 28.dp.toPx() }
    val itemHeightPx = with(density) { 38.dp.toPx() }

    SideEffect {
        geometry.playlistListState = listState
        geometry.playlistItemHeightPx = itemHeightPx
        geometry.playlistLeftFade = { leftFadeState.value }
        geometry.playlistRightFade = { rightFadeState.value }
    }
    DisposableEffect(geometry) {
        onDispose {
            geometry.playlistViewportRoot = null
            geometry.playlistListState = null
            geometry.playlistLeftFade = null
            geometry.playlistRightFade = null
        }
    }

    val hoveredPlaylistKey = geometry.hoveredId
        ?.takeIf { it.startsWith(PlaylistSlotPrefix) }
        ?.removePrefix(PlaylistSlotPrefix)

    Box(
        modifier = modifier
            .onGloballyPositioned { geometry.updatePlaylistViewport(it.boundsInRoot()) }
            .pointerInput(listState, reduced) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        when (event.type) {
                            PointerEventType.Enter -> stripHovered = true
                            PointerEventType.Exit -> stripHovered = false
                            PointerEventType.Scroll -> {
                                val change = event.changes.firstOrNull() ?: continue
                                val raw = if (abs(change.scrollDelta.x) > abs(change.scrollDelta.y)) {
                                    change.scrollDelta.x
                                } else {
                                    change.scrollDelta.y
                                }
                                if (raw != 0f) {
                                    if (reduced) {
                                        scope.launch { listState.scrollBy(raw * 96f) }
                                    } else {
                                        pendingScrollPx = (pendingScrollPx + raw * 108f).coerceIn(-1800f, 1800f)
                                        inertiaActive = true
                                    }
                                    change.consume()
                                }
                            }
                            else -> Unit
                        }
                    }
                }
            }
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.Offscreen
                alpha = stripAlpha
            }
            .drawWithContent {
                drawContent()
                val lfw = leftFeatherPx.coerceAtMost(size.width * 0.14f)
                if (lfw > 1f) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0f to Color.Black.copy(alpha = 1f - leftFade),
                            1f to Color.Black,
                            startX = 0f,
                            endX = lfw,
                        ),
                        size = Size(lfw, size.height),
                        blendMode = BlendMode.DstIn,
                    )
                }
                val rfw = fadeWidthPx.coerceAtMost(size.width * 0.22f)
                if (rightFade > 0.005f && rfw > 1f) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0f to Color.Black,
                            0.35f to Color.Black.copy(alpha = lerpAlpha(1f, 0.86f, rightFade)),
                            0.72f to Color.Black.copy(alpha = lerpAlpha(1f, 0.28f, rightFade)),
                            1f to Color.Black.copy(alpha = 1f - rightFade),
                            startX = size.width - rfw,
                            endX = size.width,
                        ),
                        topLeft = Offset(size.width - rfw, 0f),
                        size = Size(rfw, size.height),
                        blendMode = BlendMode.DstIn,
                    )
                }
            },
    ) {
        LazyRow(
            state = listState,
            horizontalArrangement = Arrangement.spacedBy(Space.step2),
            contentPadding = PaddingValues(start = Space.step3, end = Space.step8),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .touchDragScroll(listState, Orientation.Horizontal),
        ) {
            items(playlists, key = { it.key }) { item ->
                val active = activePlaylistKey == item.key
                val src = rememberInteraction()
                val rowHovered by src.collectIsHoveredAsState()
                val hovered = rowHovered || hoveredPlaylistKey == item.key
                val ink by animateColorAsState(
                    targetValue = when {
                        active -> ValenColors.OnContainer
                        hovered -> ValenColors.Text
                        else -> ValenColors.Text2
                    },
                    animationSpec = Motion.standard(),
                    label = "tbPlInk",
                )
                val coverScale by animateFloatAsState(
                    targetValue = if ((active || hovered) && !reduced) 1.07f else 1f,
                    animationSpec = Motion.lean(),
                    label = "tbPlCoverScale",
                )
                val coverTilt by animateFloatAsState(
                    targetValue = if (hovered && !reduced) Motion.DockCoverHoverDegrees else 0f,
                    animationSpec = Motion.lean(),
                    label = "tbPlCoverTilt",
                )
                val menuMod = when (item) {
                    is SidebarPlaylist.Saved -> Modifier.playlistMenuOnRightClick(item.playlist)
                    is SidebarPlaylist.Account -> Modifier.playlistMenuOnRightClick(item.ref)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = Modifier
                        .height(38.dp)
                        .then(menuMod)
                        .pressScale(src)
                        .tap(
                            onClick = { onOpen(item) },
                            shape = Radii.pillShape,
                            rest = Color.Transparent,
                            role = Role.Tab,
                            source = src,
                        )
                        .padding(start = 6.dp, end = 12.dp),
                ) {
                    Box(
                        modifier = Modifier.graphicsLayer {
                            scaleX = coverScale
                            scaleY = coverScale
                            rotationZ = coverTilt
                        },
                    ) {
                        CrateCoverArt(item, 26.dp, RoundedCornerShape(7.dp))
                    }
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.labelMedium,
                        color = ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 116.dp),
                    )
                }
            }
        }
    }
}

private fun lerpAlpha(from: Float, to: Float, fraction: Float): Float =
    (from + (to - from) * fraction.coerceIn(0f, 1f)).coerceIn(0f, 1f)
