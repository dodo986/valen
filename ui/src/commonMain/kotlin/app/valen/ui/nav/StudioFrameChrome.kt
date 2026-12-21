/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.nav

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.valen.ui.Route
import app.valen.ui.components.GlassBackdrop
import app.valen.ui.components.GlassBlur
import app.valen.ui.components.LocalBackdrop
import app.valen.ui.components.PrivateModeEye
import app.valen.ui.components.SidebarGeometry
import app.valen.ui.components.SidebarPlaylistRowGap
import app.valen.ui.components.SidebarPlaylists
import app.valen.ui.components.SidebarSlot
import app.valen.ui.components.Tag
import app.valen.ui.components.drawGlassLight
import app.valen.ui.components.drawSidebarDroplet
import app.valen.ui.components.pressScale
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.tap
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalElementBlur
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * A single continuous L-shaped silhouette joining the top ribbon and the slim left playlist rail
 * with a smooth concave inner fillet. Drawn once so the light rim traces the entire perimeter
 * without any seam at the junction.
 */
private class StudioLFrameShape(
    private val railWidth: Dp,
    private val ribbonHeight: Dp,
    private val outerRadius: Dp,
    private val innerFillet: Dp,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val w = size.width
        val h = size.height
        val rw = with(density) { railWidth.toPx() }.coerceIn(1f, w)
        val rh = with(density) { ribbonHeight.toPx() }.coerceIn(1f, h)
        val rTL = with(density) { outerRadius.toPx() }.coerceIn(0f, minOf(rw, rh) * 0.5f)
        val rRight = (rh * 0.5f).coerceAtMost((w - rw) * 0.5f).coerceAtLeast(0f)
        val rBot = with(density) { outerRadius.toPx() }.coerceIn(0f, minOf(rw * 0.5f, (h - rh) * 0.5f))
        val fi = with(density) { innerFillet.toPx() }.coerceIn(
            0f,
            minOf((w - rw - rRight).coerceAtLeast(0f), (h - rh - rBot).coerceAtLeast(0f)),
        )

        val path = Path().apply {
            moveTo(rTL, 0f)
            lineTo(w - rRight, 0f)
            if (rRight > 0f) {
                arcTo(Rect(w - rRight * 2f, 0f, w, rh), -90f, 180f, false)
            } else {
                lineTo(w, 0f)
                lineTo(w, rh)
            }
            lineTo(rw + fi, rh)
            if (fi > 0f) {
                arcTo(Rect(rw, rh, rw + fi * 2f, rh + fi * 2f), -90f, -90f, false)
            } else {
                lineTo(rw, rh)
            }
            lineTo(rw, h - rBot)
            if (rBot > 0f) {
                arcTo(Rect(rw - rBot * 2f, h - rBot * 2f, rw, h), 0f, 90f, false)
            } else {
                lineTo(rw, h)
            }
            lineTo(rBot, h)
            if (rBot > 0f) {
                arcTo(Rect(0f, h - rBot * 2f, rBot * 2f, h), 90f, 90f, false)
            } else {
                lineTo(0f, h)
            }
            lineTo(0f, rTL)
            if (rTL > 0f) {
                arcTo(Rect(0f, 0f, rTL * 2f, rTL * 2f), 180f, 90f, false)
            }
            close()
        }
        return Outline.Generic(path)
    }
}

private val StudioInnerFillet = 24.dp
private val StudioOuterRadius = 28.dp

/**
 * Variation 3 — "Studio Frame": a single unified L-shaped liquid-glass frame fusing the 56dp top
 * ribbon and slim 68dp left playlist rail with a smooth concave inner fillet.
 *
 * Both arms use Sidebar-identical liquid droplet physics:
 * - Top ribbon runs [HorizontalBarTrack] so the hover lens & active droplet glide across every item.
 * - Left rail reuses `SidebarPlaylists(condensed = true)` + `SidebarGeometry` + `drawSidebarDroplet`
 *   with gooey wave scroll, rubber-band overscroll, soft edge melt, and cursor-following hover lens.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun StudioFrameChrome(
    model: WideNavModel,
    modifier: Modifier = Modifier,
) {
    val backdrop = LocalBackdrop.current
    val reduced = LocalReducedMotion.current
    val elementBlur = LocalElementBlur.current
    val clear = backdrop != null && GlassBlur.supported && !reduced && elementBlur

    val frameShape = remember {
        StudioLFrameShape(
            railWidth = Layout.railWidth,
            ribbonHeight = Layout.studioRibbonHeight,
            outerRadius = StudioOuterRadius,
            innerFillet = StudioInnerFillet,
        )
    }

    var frameOrigin by remember { mutableStateOf(Offset.Zero) }
    var topStripOrigin by remember { mutableStateOf(Offset.Zero) }
    var leftStripOrigin by remember { mutableStateOf(Offset.Zero) }
    var hoveredTop by remember { mutableStateOf(false) }
    var hoveredLeft by remember { mutableStateOf(false) }
    var glintPos by remember { mutableStateOf(Offset.Zero) }

    val glintStrength by animateFloatAsState(
        targetValue = if (!reduced && (hoveredTop || hoveredLeft)) 1f else 0f,
        animationSpec = Motion.standard(),
        label = "studioFrameGlint",
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(Layout.chromeInset)
            .onGloballyPositioned { frameOrigin = it.positionInRoot() },
    ) {
        // Non-interactive unified L-shaped glass layer (clipped once, continuous outer + concave rim).
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(frameShape),
        ) {
            if (clear) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        .height(Layout.studioRibbonHeight)
                        .onGloballyPositioned { topStripOrigin = it.positionInRoot() },
                ) {
                    GlassBackdrop(
                        backdrop = backdrop,
                        position = { topStripOrigin },
                        corner = null,
                        veil = Color.Transparent,
                        refract = false,
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(top = Layout.studioRibbonHeight)
                        .width(Layout.railWidth + StudioInnerFillet)
                        .fillMaxHeight()
                        .onGloballyPositioned { leftStripOrigin = it.positionInRoot() },
                ) {
                    GlassBackdrop(
                        backdrop = backdrop,
                        position = { leftStripOrigin },
                        corner = null,
                        veil = Color.Transparent,
                        refract = false,
                    )
                }
                Spacer(
                    Modifier
                        .fillMaxSize()
                        .drawBehind { drawRect(ValenColors.GlassVeil) },
                )
            } else {
                Spacer(
                    Modifier
                        .fillMaxSize()
                        .background(ValenColors.GlassFill),
                )
            }

            Spacer(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer()
                    .drawWithCache {
                        val outline = frameShape.createOutline(size, layoutDirection, this)
                        val h = size.height
                        val reach = (64.dp.toPx() / h).coerceIn(0.08f, 0.5f)
                        val rim = Brush.verticalGradient(
                            0f to ValenColors.GlassSpecular,
                            reach to Color.Transparent,
                            1f - reach to Color.Transparent,
                            1f to ValenColors.GlassSpecular.copy(alpha = 0.32f),
                        )
                        val sheenDepth = minOf(h * 0.55f, 120.dp.toPx())
                        val sheen = Brush.verticalGradient(
                            0f to ValenColors.GlassSheen,
                            1f to Color.Transparent,
                            startY = 0f,
                            endY = sheenDepth,
                        )
                        onDrawBehind {
                            drawGlassLight(
                                outline = outline,
                                glint = if (glintStrength > 0f) glintPos else null,
                                glintStrength = glintStrength,
                                cachedRim = rim,
                                cachedSheen = sheen,
                            )
                        }
                    },
            )
        }

        // Interactive Top Ribbon arm with unified horizontal droplet & cursor-follow hover lens.
        StudioTopRibbonContent(
            model = model,
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .height(Layout.studioRibbonHeight)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull() ?: continue
                            if (change.type != PointerType.Mouse) continue
                            if (event.type == PointerEventType.Exit) {
                                hoveredTop = false
                            } else {
                                hoveredTop = true
                                glintPos = (topStripOrigin - frameOrigin) + change.position
                            }
                        }
                    }
                },
        )

        // Interactive Left Rail arm reusing Sidebar's exact gooey playlist shelf & vertical droplet physics.
        StudioPlaylistRailContent(
            model = model,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(top = Layout.studioRibbonHeight)
                .width(Layout.railWidth)
                .fillMaxHeight()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull() ?: continue
                            if (change.type != PointerType.Mouse) continue
                            if (event.type == PointerEventType.Exit) {
                                hoveredLeft = false
                            } else {
                                hoveredLeft = true
                                glintPos = (leftStripOrigin - frameOrigin) + change.position
                            }
                        }
                    }
                },
        )
    }
}

@Composable
private fun StudioTopRibbonContent(
    model: WideNavModel,
    modifier: Modifier = Modifier,
) {
    val playlistOpen = model.current == Route.Playlists && model.activePlaylistKey != null
    val activeId = barActiveIdOf(model.current, playlistOpen)
    var replay by remember { mutableIntStateOf(0) }
    val tagSource = rememberInteraction()

    HorizontalBarTrack(
        activeId = activeId,
        modifier = modifier.padding(end = Space.step3),
    ) { bar ->
        // Junction hub: small V monogram centered directly above the playlist rail.
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .width(Layout.railWidth)
                .fillMaxHeight(),
        ) {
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
        }

        Box(Modifier.width(1.dp).height(20.dp).background(ValenColors.Hairline))
        Spacer(Modifier.width(Space.step2))

        NavHistoryButtons(
            canGoBack = model.canGoBack,
            canGoForward = model.canGoForward,
            onBack = model.onBack,
            onForward = model.onForward,
            geometry = bar,
        )

        Spacer(Modifier.width(Space.step2))

        HorizontalNavTabItems(
            current = model.current,
            geometry = bar,
            onNavigate = model.onNavigate,
            showLabels = !model.compactWidth,
            playlistsAccented = playlistOpen,
        )

        Spacer(Modifier.weight(1f))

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

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun StudioPlaylistRailContent(
    model: WideNavModel,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current
    val geometry = remember { SidebarGeometry() }

    val playlistGapPx = with(density) { SidebarPlaylistRowGap.toPx() }
    val tabGapPx = with(density) { Space.step1.toPx() }
    val footerGapPx = with(density) { Space.step1.toPx() }
    val fadePx = with(density) { 20.dp.toPx() }

    val activeSlot: SidebarSlot? = if (model.current == Route.Playlists && model.activePlaylistKey != null) {
        SidebarSlot.Playlist(model.activePlaylistKey)
    } else {
        null
    }

    var hoveredSlot by remember { mutableStateOf<SidebarSlot?>(null) }
    val pointerRef = remember { arrayOf<Offset?>(null) }
    var pointerInsidePlaylists by remember { mutableStateOf(false) }
    var inGap by remember { mutableStateOf(false) }

    LaunchedEffect(inGap) {
        if (!inGap) return@LaunchedEffect
        delay(160L)
        hoveredSlot = null
        inGap = false
    }

    // Re-hit-test when the playlist rail scrolls underneath a stationary cursor.
    LaunchedEffect(model.playlists) {
        snapshotFlow {
            val vp = geometry.viewportLocal()
            val layout = geometry.playlistListState?.layoutInfo
            Triple(vp, layout?.visibleItemsInfo?.firstOrNull()?.let { it.index to it.offset }, layout?.beforeContentPadding)
        }.collect { (vp, _, _) ->
            val pos = pointerRef[0] ?: return@collect
            if (vp != null && pos.x in vp.left..vp.right && pos.y in vp.top..vp.bottom) {
                hoveredSlot = geometry.hitTest(pos, playlistGapPx, tabGapPx, footerGapPx)
            }
        }
    }

    // Active droplet edges & settle bulge.
    val activeLeft = remember { Animatable(0f) }
    val activeTop = remember { Animatable(0f) }
    val activeRight = remember { Animatable(0f) }
    val activeBottom = remember { Animatable(0f) }
    val activeBulge = remember { Animatable(0f) }
    var activeTravelDir by remember { mutableFloatStateOf(1f) }
    var activeRestHeight by remember { mutableFloatStateOf(with(density) { Layout.hitTarget.toPx() }) }
    var activeVisible by remember { mutableStateOf(false) }
    var settledActiveSlot by remember { mutableStateOf<SidebarSlot?>(null) }
    val activeAlphaState = animateFloatAsState(
        targetValue = if (activeVisible) 1f else 0f,
        animationSpec = Motion.standard(),
        label = "studioRailDropletAlpha",
    )

    LaunchedEffect(activeSlot, reduced) {
        if (activeSlot == null) {
            activeVisible = false
            settledActiveSlot = null
            return@LaunchedEffect
        }
        snapshotFlow { geometry.baseRectOf(activeSlot) }.collectLatest { rect ->
            if (rect == null) {
                activeVisible = false
                return@collectLatest
            }
            val switching = settledActiveSlot != null &&
                settledActiveSlot != activeSlot &&
                activeVisible &&
                !reduced &&
                activeBottom.value > activeTop.value
            settledActiveSlot = activeSlot
            activeVisible = true
            activeRestHeight = rect.height.coerceAtLeast(1f)
            if (!switching) {
                activeLeft.snapTo(rect.left)
                activeTop.snapTo(rect.top)
                activeRight.snapTo(rect.right)
                activeBottom.snapTo(rect.bottom)
                return@collectLatest
            }
            val down = rect.center.y > (activeTop.value + activeBottom.value) * 0.5f
            activeTravelDir = if (down) 1f else -1f
            activeBulge.snapTo(0f)
            coroutineScope {
                launch { activeLeft.animateTo(rect.left, Motion.liquid()) }
                launch { activeRight.animateTo(rect.right, Motion.liquid()) }
                launch { activeTop.animateTo(rect.top, if (down) Motion.liquidTrail() else Motion.liquidLead()) }
                launch { activeBottom.animateTo(rect.bottom, if (down) Motion.liquidLead() else Motion.liquidTrail()) }
            }
            activeBulge.snapTo(1f)
            activeBulge.animateTo(0f, Motion.jelly())
        }
    }

    // Hover lens edges & liquid morph across every playlist cover.
    val lensLeft = remember { Animatable(0f) }
    val lensTop = remember { Animatable(0f) }
    val lensRight = remember { Animatable(0f) }
    val lensBottom = remember { Animatable(0f) }
    var lensTravelDir by remember { mutableFloatStateOf(1f) }
    var lensRestHeight by remember { mutableFloatStateOf(with(density) { Layout.hitTarget.toPx() }) }
    var lastLensSlot by remember { mutableStateOf<SidebarSlot?>(null) }
    val lensAlphaState = animateFloatAsState(
        targetValue = if (hoveredSlot != null && hoveredSlot != activeSlot && !reduced) 1f else 0f,
        animationSpec = Motion.standard(),
        label = "studioRailLensAlpha",
    )

    LaunchedEffect(hoveredSlot, reduced) {
        val target = hoveredSlot
        if (target == null || reduced) {
            if (!reduced) {
                snapshotFlow { lensAlphaState.value <= 0.01f }.first { it }
            }
            lastLensSlot = null
            return@LaunchedEffect
        }
        snapshotFlow { geometry.baseRectOf(target) }.collectLatest { rect ->
            if (rect == null) return@collectLatest
            val prev = lastLensSlot
            val switched = prev != null && prev != target
            val shouldAnimate = switched && (lensAlphaState.value > 0.01f || prev == activeSlot)
            lastLensSlot = target
            lensRestHeight = rect.height.coerceAtLeast(1f)
            if (!shouldAnimate) {
                lensLeft.snapTo(rect.left)
                lensTop.snapTo(rect.top)
                lensRight.snapTo(rect.right)
                lensBottom.snapTo(rect.bottom)
                return@collectLatest
            }
            val down = rect.center.y > (lensTop.value + lensBottom.value) * 0.5f
            lensTravelDir = if (down) 1f else -1f
            coroutineScope {
                launch { lensLeft.animateTo(rect.left, Motion.liquid()) }
                launch { lensRight.animateTo(rect.right, Motion.liquid()) }
                launch { lensTop.animateTo(rect.top, if (down) Motion.liquidTrail() else Motion.liquidLead()) }
                launch { lensBottom.animateTo(rect.bottom, if (down) Motion.liquidLead() else Motion.liquidTrail()) }
            }
        }
    }

    val hoveredPlaylistKey = (hoveredSlot as? SidebarSlot.Playlist)?.key

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .onGloballyPositioned { geometry.hostOrigin = it.positionInRoot() }
            .pointerInput(model.playlists) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull() ?: continue
                        if (change.type != PointerType.Mouse && change.type != PointerType.Touch) continue
                        if (event.type == PointerEventType.Exit || (change.type == PointerType.Touch && !change.pressed)) {
                            pointerRef[0] = null
                            pointerInsidePlaylists = false
                            hoveredSlot = null
                            inGap = false
                        } else {
                            val pos = change.position
                            pointerRef[0] = pos
                            pointerInsidePlaylists = geometry.viewportLocal()?.let { vp ->
                                pos.x in vp.left..vp.right && pos.y in vp.top..vp.bottom
                            } == true
                            val hit = geometry.hitTest(pos, playlistGapPx, tabGapPx, footerGapPx)
                            if (hit != null) {
                                hoveredSlot = hit
                                inGap = false
                            } else if (hoveredSlot != null && geometry.isInDividerGap(pos, playlistGapPx, tabGapPx)) {
                                inGap = true
                            } else {
                                hoveredSlot = null
                                inGap = false
                            }
                        }
                    }
                }
            }
            .drawBehind {
                val lensAlpha = lensAlphaState.value
                if (lensAlpha > 0.005f && lensBottom.value > lensTop.value) {
                    val shift = geometry.gooeyShiftOf(lastLensSlot, reduced)
                    val rect = Rect(
                        left = lensLeft.value,
                        top = lensTop.value + shift,
                        right = lensRight.value,
                        bottom = lensBottom.value + shift,
                    )
                    val edgeAlpha = geometry.edgeAlphaOf(rect, lastLensSlot, fadePx)
                    val elongation = if (lensRestHeight > 0f) ((rect.height - lensRestHeight) / lensRestHeight).coerceAtLeast(0f) else 0f
                    drawSidebarDroplet(
                        rect = rect,
                        alpha = lensAlpha * edgeAlpha * 0.36f,
                        pinch = (elongation * 0.14f).coerceIn(0f, Motion.DropletPinchMax),
                        bulge = 0f,
                        leadBias = lensTravelDir * (elongation * 1.1f).coerceIn(0f, 1f),
                        glint = null,
                        clipViewport = if (lastLensSlot is SidebarSlot.Playlist) geometry.viewportLocal() else null,
                    )
                }

                val activeAlpha = activeAlphaState.value
                if (activeAlpha > 0.005f && activeBottom.value > activeTop.value) {
                    val shift = geometry.gooeyShiftOf(settledActiveSlot, reduced)
                    val rect = Rect(
                        left = activeLeft.value,
                        top = activeTop.value + shift,
                        right = activeRight.value,
                        bottom = activeBottom.value + shift,
                    )
                    val edgeAlpha = geometry.edgeAlphaOf(rect, settledActiveSlot, fadePx)
                    val elongation = if (activeRestHeight > 0f) ((rect.height - activeRestHeight) / activeRestHeight).coerceAtLeast(0f) else 0f
                    drawSidebarDroplet(
                        rect = rect,
                        alpha = activeAlpha * edgeAlpha,
                        pinch = (elongation * 0.16f).coerceIn(0f, Motion.DropletPinchMax),
                        bulge = activeBulge.value,
                        leadBias = activeTravelDir * (elongation * 1.2f).coerceIn(0f, 1f),
                        glint = pointerRef[0],
                        clipViewport = if (settledActiveSlot is SidebarSlot.Playlist) geometry.viewportLocal() else null,
                    )
                }
            }
            .padding(vertical = Space.step2),
    ) {
        Box(Modifier.width(24.dp).height(1.dp).background(ValenColors.Hairline))
        Spacer(Modifier.height(Space.step2))

        if (model.showPlaylists && model.playlists.isNotEmpty()) {
            SidebarPlaylists(
                playlists = model.playlists,
                activeKey = if (model.current == Route.Playlists) model.activePlaylistKey else null,
                hoveredKey = hoveredPlaylistKey,
                pointerInside = pointerInsidePlaylists,
                condensed = true,
                geometry = geometry,
                onOpen = model.onOpenPlaylist,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        } else {
            Spacer(Modifier.weight(1f))
        }

        Spacer(Modifier.height(Space.step2))
        Box(Modifier.width(24.dp).height(1.dp).background(ValenColors.Hairline))
        Spacer(Modifier.height(Space.step2))

        val addSrc = rememberInteraction()
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(40.dp)
                .pressScale(addSrc)
                .tap(
                    onClick = model.onCreatePlaylist,
                    shape = CircleShape,
                    rest = Color.White.copy(alpha = 0.08f),
                    source = addSrc,
                )
                .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                .semantics { contentDescription = "New playlist" },
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null, tint = ValenColors.Text.copy(alpha = 0.86f), modifier = Modifier.size(20.dp))
        }

        Spacer(Modifier.height(Space.step1))
        PrivateModeEye(checked = model.privateMode, onChange = model.onPrivateMode)
    }
}
