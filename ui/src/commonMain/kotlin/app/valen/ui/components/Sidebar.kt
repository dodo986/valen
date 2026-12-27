/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.valen.ui.Route
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The places the panel lists, in order; playlists fill the middle, profile and settings sit at the foot. */
private val Places = listOf(Route.Home, Route.Search, Route.Playlists)

/** The gap between two places in the list. */
private val ItemGap = 2.dp

/** Every slot in the sidebar that the unified hover lens or active droplet can settle on. */
internal sealed interface SidebarSlot {
    data class Place(val route: Route) : SidebarSlot
    data class Playlist(val key: String) : SidebarSlot
}

/**
 * Shared geometry between the sidebar's top places, middle scrollable playlist shelf, and footer.
 * Coordinates are collected in root space and converted into the sidebar's inner column space so
 * one hover lens and one active droplet can morph seamlessly across every divider and section.
 */
@Stable
internal class SidebarGeometry {
    var hostOrigin by mutableStateOf(Offset.Zero)
    private val staticRoots = mutableStateMapOf<SidebarSlot.Place, Rect>()

    var playlistViewportRoot by mutableStateOf<Rect?>(null)
    var playlistCondensed by mutableStateOf(false)
    var playlistItemHeightPx by mutableFloatStateOf(0f)
    var playlistListState by mutableStateOf<LazyListState?>(null)
    var playlistVelocity: (() -> Float)? = null
    var playlistOverscroll: (() -> Float)? = null
    var playlistMaxOverPx by mutableFloatStateOf(1f)
    var playlistLagPx by mutableFloatStateOf(0f)
    var playlistTopFade: (() -> Float)? = null
    var playlistBottomFade: (() -> Float)? = null

    fun register(slot: SidebarSlot.Place, rect: Rect) {
        if (staticRoots[slot] != rect) staticRoots[slot] = rect
    }

    fun updatePlaylistViewport(rect: Rect) {
        if (playlistViewportRoot != rect) playlistViewportRoot = rect
    }

    fun viewportLocal(): Rect? = playlistViewportRoot?.translate(-hostOrigin)

    fun baseRectOf(slot: SidebarSlot): Rect? = when (slot) {
        is SidebarSlot.Place -> staticRoots[slot]?.translate(-hostOrigin)
        is SidebarSlot.Playlist -> {
            val vp = viewportLocal() ?: return null
            val listState = playlistListState ?: return null
            val layout = listState.layoutInfo
            val info = layout.visibleItemsInfo.firstOrNull { it.key == slot.key } ?: return null
            val pad = layout.beforeContentPadding
            val rowW = if (playlistCondensed) playlistItemHeightPx else vp.width
            if (rowW <= 0f) return null
            val left = vp.left + (vp.width - rowW) / 2f
            val top = vp.top + (info.offset + pad).toFloat()
            Rect(left, top, left + rowW, top + info.size.toFloat())
        }
    }

    fun gooeyShiftOf(slot: SidebarSlot?, reduced: Boolean): Float {
        if (reduced || slot !is SidebarSlot.Playlist) return 0f
        val layout = playlistListState?.layoutInfo ?: return 0f
        val pad = layout.beforeContentPadding
        val info = layout.visibleItemsInfo.firstOrNull { it.key == slot.key } ?: return 0f
        val viewportH = layout.viewportSize.height.toFloat().coerceAtLeast(1f)
        val v = playlistVelocity?.invoke() ?: 0f
        val over = playlistOverscroll?.invoke() ?: 0f
        return gooeyShift(
            offsetPx = (info.offset + pad).toFloat(),
            rowH = info.size.toFloat().coerceAtLeast(1f),
            viewportH = viewportH,
            v = v,
            over = over,
            maxPx = playlistMaxOverPx.coerceAtLeast(1f),
            lagPx = playlistLagPx,
        )
    }

    fun edgeAlphaOf(rect: Rect, slot: SidebarSlot?, fadePx: Float): Float {
        if (slot !is SidebarSlot.Playlist || fadePx <= 1f) return 1f
        val vp = viewportLocal() ?: return 1f
        val topFade = playlistTopFade?.invoke() ?: 0f
        val bottomFade = playlistBottomFade?.invoke() ?: 0f
        val topAlpha = if (topFade > 0.005f) {
            val t = ((rect.bottom - vp.top) / fadePx).coerceIn(0f, 1f)
            1f - topFade * (1f - t)
        } else 1f
        val botAlpha = if (bottomFade > 0.005f) {
            val t = ((vp.bottom - rect.top) / fadePx).coerceIn(0f, 1f)
            1f - bottomFade * (1f - t)
        } else 1f
        return minOf(topAlpha, botAlpha).coerceIn(0f, 1f)
    }

    fun hitTest(localPos: Offset, playlistGapPx: Float, tabGapPx: Float, footerGapPx: Float): SidebarSlot? {
        val vp = viewportLocal()
        if (vp != null && localPos.x in vp.left..vp.right && localPos.y in vp.top..vp.bottom) {
            val layout = playlistListState?.layoutInfo ?: return null
            val pad = layout.beforeContentPadding
            val localY = localPos.y - vp.top
            val halfGap = playlistGapPx * 0.5f
            val hit = layout.visibleItemsInfo.firstOrNull {
                val top = it.offset + pad - halfGap
                val bot = it.offset + pad + it.size + halfGap
                localY >= top && localY <= bot
            }
            return (hit?.key as? String)?.let { SidebarSlot.Playlist(it) }
        }
        val halfTabGap = tabGapPx * 0.5f
        for (route in Places) {
            val r = baseRectOf(SidebarSlot.Place(route)) ?: continue
            if (localPos.x in r.left..r.right && localPos.y in (r.top - halfTabGap)..(r.bottom + halfTabGap)) {
                return SidebarSlot.Place(route)
            }
        }
        val halfFooterGap = if (playlistCondensed) 0f else footerGapPx * 0.5f
        for (route in listOf(Route.Profile, Route.Settings)) {
            val r = baseRectOf(SidebarSlot.Place(route)) ?: continue
            if (localPos.x in r.left..r.right && localPos.y in (r.top - halfFooterGap)..(r.bottom + halfFooterGap)) {
                return SidebarSlot.Place(route)
            }
        }
        return null
    }

    fun isInDividerGap(localPos: Offset, playlistGapPx: Float, tabGapPx: Float): Boolean {
        val vp = viewportLocal()
        val playlistsRect = baseRectOf(SidebarSlot.Place(Route.Playlists))
        val profileRect = baseRectOf(SidebarSlot.Place(Route.Profile))
        val settingsRect = baseRectOf(SidebarSlot.Place(Route.Settings))
        val firstRowTop = vp?.let { v ->
            val layout = playlistListState?.layoutInfo
            val pad = layout?.beforeContentPadding ?: 0
            layout?.visibleItemsInfo?.firstOrNull()?.let { v.top + it.offset + pad - playlistGapPx * 0.5f } ?: v.top
        }
        val topGapBottom = firstRowTop ?: profileRect?.top ?: return false
        if (playlistsRect != null && localPos.y >= playlistsRect.bottom + tabGapPx * 0.5f && localPos.y <= topGapBottom) {
            return true
        }
        if (vp != null && profileRect != null && localPos.y >= vp.bottom && localPos.y <= profileRect.top) {
            return true
        }
        if (!playlistCondensed && profileRect != null && settingsRect != null &&
            localPos.y >= profileRect.bottom && localPos.y <= settingsRect.top
        ) {
            return true
        }
        return false
    }
}

/**
 * Navigation for wide layouts, as a pane of liquid glass that floats over the page rather than a
 * column fixed to its edge: a screen's wash runs underneath it and shows through, blurred. With
 * labels at full width; [condensed] to an icon rail in between phone and desktop. The tag signs
 * the top; the middle holds a gooey scrollable shelf of playlists; the profile (with private mode
 * tucked at its trailing end) and Settings sit cleanly at the foot.
 *
 * Where you are is a droplet of brighter glass behind the item. It pours seamlessly from place to
 * place — even between tabs, playlists and footer items — pinching at its waist as it stretches,
 * glowing at its leading edge, and settling with a soft jelly bulge, alongside a hover lens that
 * glides across sections with the same liquid physics.
 */
@Composable
fun Sidebar(
    current: Route,
    onNavigate: (Route) -> Unit,
    profileName: String,
    avatar: String?,
    privateMode: Boolean,
    onPrivateMode: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    condensed: Boolean = false,
    playlists: List<SidebarPlaylist> = emptyList(),
    activePlaylistKey: String? = null,
    onOpenPlaylist: (SidebarPlaylist) -> Unit = {},
    syncSlot: (@Composable () -> Unit)? = null,
) {
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current
    val geometry = remember { SidebarGeometry() }

    val playlistGapPx = with(density) { SidebarPlaylistRowGap.toPx() }
    val tabGapPx = with(density) { ItemGap.toPx() }
    val footerGapPx = with(density) { Space.step1.toPx() }
    val fadePx = with(density) { 20.dp.toPx() }

    val activeSlot: SidebarSlot? = when {
        current == Route.Playlists && activePlaylistKey != null -> SidebarSlot.Playlist(activePlaylistKey)
        current == Route.Home || current == Route.Search || current == Route.Playlists ||
            current == Route.Profile || current == Route.Settings -> SidebarSlot.Place(current)
        else -> null
    }

    var hoveredSlot by remember { mutableStateOf<SidebarSlot?>(null) }
    val pointerRef = remember { arrayOf<Offset?>(null) }
    var pointerInsidePlaylists by remember { mutableStateOf(false) }
    var inGap by remember { mutableStateOf(false) }

    // If the mouse parks over a divider between sections, hold the lens briefly while crossing, then fade out.
    LaunchedEffect(inGap) {
        if (!inGap) return@LaunchedEffect
        delay(160L)
        hoveredSlot = null
        inGap = false
    }

    // When the playlist shelf scrolls underneath a stationary cursor, re-hit-test so the lens glides to the row under it.
    LaunchedEffect(condensed, playlists) {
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
    var activeCrossing by remember { mutableStateOf(false) }
    var activeVisible by remember { mutableStateOf(false) }
    var settledActiveSlot by remember { mutableStateOf<SidebarSlot?>(null) }
    val activeAlphaState = animateFloatAsState(
        targetValue = if (activeVisible) 1f else 0f,
        animationSpec = Motion.standard(),
        label = "sidebarDropletAlpha",
    )

    LaunchedEffect(activeSlot, condensed, reduced) {
        if (activeSlot == null) {
            activeVisible = false
            settledActiveSlot = null
            activeCrossing = false
            return@LaunchedEffect
        }
        snapshotFlow { geometry.baseRectOf(activeSlot) }.collectLatest { rect ->
            if (rect == null) {
                activeVisible = false
                activeCrossing = false
                return@collectLatest
            }
            val switching = settledActiveSlot != null &&
                settledActiveSlot != activeSlot &&
                activeVisible &&
                !reduced &&
                activeBottom.value > activeTop.value
            val crossing = switching && ((settledActiveSlot is SidebarSlot.Playlist) != (activeSlot is SidebarSlot.Playlist))
            settledActiveSlot = activeSlot
            activeVisible = true
            activeRestHeight = rect.height.coerceAtLeast(1f)
            if (!switching) {
                activeCrossing = false
                activeLeft.snapTo(rect.left)
                activeTop.snapTo(rect.top)
                activeRight.snapTo(rect.right)
                activeBottom.snapTo(rect.bottom)
                return@collectLatest
            }
            activeCrossing = crossing
            val down = rect.center.y > (activeTop.value + activeBottom.value) * 0.5f
            activeTravelDir = if (down) 1f else -1f
            activeBulge.snapTo(0f)
            coroutineScope {
                launch { activeLeft.animateTo(rect.left, Motion.liquid()) }
                launch { activeRight.animateTo(rect.right, Motion.liquid()) }
                launch { activeTop.animateTo(rect.top, if (down) Motion.liquidTrail() else Motion.liquidLead()) }
                launch { activeBottom.animateTo(rect.bottom, if (down) Motion.liquidLead() else Motion.liquidTrail()) }
            }
            activeCrossing = false
            activeBulge.snapTo(1f)
            activeBulge.animateTo(0f, Motion.jelly())
        }
    }

    // Hover lens edges & liquid morph across every section.
    val lensLeft = remember { Animatable(0f) }
    val lensTop = remember { Animatable(0f) }
    val lensRight = remember { Animatable(0f) }
    val lensBottom = remember { Animatable(0f) }
    var lensTravelDir by remember { mutableFloatStateOf(1f) }
    var lensRestHeight by remember { mutableFloatStateOf(with(density) { Layout.hitTarget.toPx() }) }
    var lensCrossing by remember { mutableStateOf(false) }
    var lastLensSlot by remember { mutableStateOf<SidebarSlot?>(null) }
    val lensAlphaState = animateFloatAsState(
        targetValue = if (hoveredSlot != null && hoveredSlot != activeSlot && !reduced) 1f else 0f,
        animationSpec = Motion.standard(),
        label = "sidebarLensAlpha",
    )

    LaunchedEffect(hoveredSlot, condensed, reduced) {
        val target = hoveredSlot
        if (target == null || reduced) {
            if (!reduced) {
                snapshotFlow { lensAlphaState.value <= 0.01f }.first { it }
            }
            lastLensSlot = null
            lensCrossing = false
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
                lensCrossing = false
                lensLeft.snapTo(rect.left)
                lensTop.snapTo(rect.top)
                lensRight.snapTo(rect.right)
                lensBottom.snapTo(rect.bottom)
                return@collectLatest
            }
            lensCrossing = (prev is SidebarSlot.Playlist) != (target is SidebarSlot.Playlist)
            val down = rect.center.y > (lensTop.value + lensBottom.value) * 0.5f
            lensTravelDir = if (down) 1f else -1f
            coroutineScope {
                launch { lensLeft.animateTo(rect.left, Motion.liquid()) }
                launch { lensRight.animateTo(rect.right, Motion.liquid()) }
                launch { lensTop.animateTo(rect.top, if (down) Motion.liquidTrail() else Motion.liquidLead()) }
                launch { lensBottom.animateTo(rect.bottom, if (down) Motion.liquidLead() else Motion.liquidTrail()) }
            }
            lensCrossing = false
        }
    }

    val hoveredPlaylistKey = (hoveredSlot as? SidebarSlot.Playlist)?.key

    GlassSurface(
        shape = Radii.artworkShape,
        corner = Radii.artwork * 0.62f,
        modifier = modifier
            .width(if (condensed) Layout.railWidth else Layout.sidebarWidth)
            .fillMaxHeight(),
    ) {
        Column(
            horizontalAlignment = if (condensed) Alignment.CenterHorizontally else Alignment.Start,
            modifier = Modifier
                .fillMaxHeight()
                .onGloballyPositioned { geometry.hostOrigin = it.positionInRoot() }
                .pointerInput(condensed, playlists) {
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
                        val shift = if (lensCrossing) 0f else geometry.gooeyShiftOf(lastLensSlot, reduced)
                        val rect = Rect(
                            left = lensLeft.value,
                            top = lensTop.value + shift,
                            right = lensRight.value,
                            bottom = lensBottom.value + shift,
                        )
                        val edgeAlpha = if (lensCrossing) 1f else geometry.edgeAlphaOf(rect, lastLensSlot, fadePx)
                        val alpha = lensAlpha * edgeAlpha * if (lastLensSlot is SidebarSlot.Playlist) 0.34f else 0.4f
                        val elongation = if (lensRestHeight > 0f) ((rect.height - lensRestHeight) / lensRestHeight).coerceAtLeast(0f) else 0f
                        val pinch = (elongation * 0.14f).coerceIn(0f, Motion.DropletPinchMax)
                        val leadBias = lensTravelDir * (elongation * 1.1f).coerceIn(0f, 1f)
                        drawSidebarDroplet(
                            rect = rect,
                            alpha = alpha,
                            pinch = pinch,
                            bulge = 0f,
                            leadBias = leadBias,
                            glint = null,
                            clipViewport = if (lastLensSlot is SidebarSlot.Playlist && !lensCrossing) geometry.viewportLocal() else null,
                        )
                    }

                    val activeAlpha = activeAlphaState.value
                    if (activeAlpha > 0.005f && activeBottom.value > activeTop.value) {
                        val shift = if (activeCrossing) 0f else geometry.gooeyShiftOf(settledActiveSlot, reduced)
                        val rect = Rect(
                            left = activeLeft.value,
                            top = activeTop.value + shift,
                            right = activeRight.value,
                            bottom = activeBottom.value + shift,
                        )
                        val edgeAlpha = if (activeCrossing) 1f else geometry.edgeAlphaOf(rect, settledActiveSlot, fadePx)
                        val elongation = if (activeRestHeight > 0f) ((rect.height - activeRestHeight) / activeRestHeight).coerceAtLeast(0f) else 0f
                        val pinch = (elongation * 0.16f).coerceIn(0f, Motion.DropletPinchMax)
                        val leadBias = activeTravelDir * (elongation * 1.2f).coerceIn(0f, 1f)
                        drawSidebarDroplet(
                            rect = rect,
                            alpha = activeAlpha * edgeAlpha,
                            pinch = pinch,
                            bulge = activeBulge.value,
                            leadBias = leadBias,
                            glint = pointerRef[0],
                            clipViewport = if (settledActiveSlot is SidebarSlot.Playlist && !activeCrossing) geometry.viewportLocal() else null,
                        )
                    }
                }
                .padding(horizontal = Space.step3, vertical = Space.step4),
        ) {
            // The tag signs the panel. It writes itself when the app opens, and again when it is
            // pressed (it is also the way home).
            var replay by remember { mutableIntStateOf(0) }
            val tagSource = rememberInteraction()
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .tap(
                        onClick = {
                            replay++
                            onNavigate(Route.Home)
                        },
                        shape = Radii.rowShape,
                        source = tagSource,
                    )
                    .padding(horizontal = if (condensed) Space.step1 else Space.step2, vertical = Space.step1),
            ) {
                Tag(
                    ink = ValenColors.Primary,
                    mist = ValenColors.Primary,
                    initial = condensed,
                    replay = replay,
                    source = tagSource,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(Space.step4))

            val playlistOpen = current == Route.Playlists && activePlaylistKey != null
            PlaceList(
                current = current,
                condensed = condensed,
                activeOverride = playlistOpen,
                onNavigate = onNavigate,
                geometry = geometry,
            )

            if (playlists.isNotEmpty()) {
                Spacer(Modifier.height(Space.step3))
                SidebarDivider(condensed = condensed)
                Spacer(Modifier.height(Space.step2))
                SidebarPlaylists(
                    playlists = playlists,
                    activeKey = if (current == Route.Playlists) activePlaylistKey else null,
                    hoveredKey = hoveredPlaylistKey,
                    pointerInside = pointerInsidePlaylists,
                    condensed = condensed,
                    geometry = geometry,
                    onOpen = onOpenPlaylist,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
                Spacer(Modifier.height(Space.step2))
                SidebarDivider(condensed = condensed)
                Spacer(Modifier.height(Space.step3))
            } else {
                Spacer(Modifier.weight(1f))
            }

            if (condensed) {
                ProfileChip(
                    name = profileName,
                    avatar = avatar,
                    selected = current == Route.Profile,
                    condensed = true,
                    privateMode = privateMode,
                    onPrivateMode = onPrivateMode,
                    onClick = { onNavigate(Route.Profile) },
                    geometry = geometry,
                )
                Spacer(Modifier.height(Space.step1))
                PrivateModeEye(checked = privateMode, onChange = onPrivateMode)
                syncSlot?.let {
                    Spacer(Modifier.height(Space.step1))
                    it()
                }
                Spacer(Modifier.height(Space.step1))
                SidebarItem(
                    route = Route.Settings,
                    selected = current == Route.Settings,
                    condensed = true,
                    onClick = { onNavigate(Route.Settings) },
                    modifier = Modifier.onGloballyPositioned { geometry.register(SidebarSlot.Place(Route.Settings), it.boundsInRoot()) },
                )
            } else {
                ProfileChip(
                    name = profileName,
                    avatar = avatar,
                    selected = current == Route.Profile,
                    condensed = false,
                    privateMode = privateMode,
                    onPrivateMode = onPrivateMode,
                    onClick = { onNavigate(Route.Profile) },
                    geometry = geometry,
                )
                Spacer(Modifier.height(Space.step1))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    SidebarItem(
                        route = Route.Settings,
                        selected = current == Route.Settings,
                        condensed = false,
                        onClick = { onNavigate(Route.Settings) },
                        modifier = Modifier
                            .weight(1f)
                            .onGloballyPositioned { geometry.register(SidebarSlot.Place(Route.Settings), it.boundsInRoot()) },
                    )
                    syncSlot?.invoke()
                }
            }
        }
    }
}

internal fun DrawScope.drawSidebarDroplet(
    rect: Rect,
    alpha: Float,
    pinch: Float,
    bulge: Float,
    leadBias: Float,
    glint: Offset?,
    clipViewport: Rect?,
) {
    if (alpha <= 0.005f || rect.width <= 0f || rect.height <= 0f) return
    if (clipViewport != null) {
        clipRect(clipViewport.left, clipViewport.top, clipViewport.right, clipViewport.bottom) {
            drawDroplet(
                rect = rect,
                vertical = true,
                alpha = alpha,
                pinch = pinch,
                bulge = bulge,
                leadBias = leadBias,
                glint = glint,
            )
        }
    } else {
        drawDroplet(
            rect = rect,
            vertical = true,
            alpha = alpha,
            pinch = pinch,
            bulge = bulge,
            leadBias = leadBias,
            glint = glint,
        )
    }
}

@Composable
private fun SidebarDivider(condensed: Boolean) {
    Box(
        modifier = Modifier
            .then(if (condensed) Modifier.width(24.dp) else Modifier.fillMaxWidth().padding(horizontal = Space.step2))
            .height(1.dp)
            .background(ValenColors.Hairline),
    )
}

@Composable
private fun PlaceList(
    current: Route,
    condensed: Boolean,
    activeOverride: Boolean,
    onNavigate: (Route) -> Unit,
    geometry: SidebarGeometry,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(ItemGap),
        horizontalAlignment = if (condensed) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Places.forEach { route ->
            SidebarItem(
                route = route,
                selected = current == route && !activeOverride,
                accented = activeOverride && route == Route.Playlists,
                condensed = condensed,
                onClick = { onNavigate(route) },
                modifier = Modifier.onGloballyPositioned { geometry.register(SidebarSlot.Place(route), it.boundsInRoot()) },
            )
        }
    }
}

@Composable
private fun SidebarItem(
    route: Route,
    selected: Boolean,
    condensed: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accented: Boolean = false,
) {
    val ink by animateColorAsState(
        targetValue = when {
            selected -> ValenColors.OnContainer
            accented -> ValenColors.Primary
            else -> ValenColors.Text2
        },
        animationSpec = Motion.standard(),
        label = "sidebarInk",
    )
    val source = rememberInteraction()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (condensed) Arrangement.Center else Arrangement.spacedBy(Space.step3),
        modifier = modifier
            .then(if (condensed) Modifier.size(Layout.hitTarget) else Modifier.fillMaxWidth().height(Layout.hitTarget))
            .pressScale(source)
            .tap(
                onClick = onClick,
                shape = Radii.pillShape,
                rest = Color.Transparent,
                role = Role.Tab,
                source = source,
            )
            .padding(horizontal = if (condensed) 0.dp else Space.step3),
    ) {
        // The icon of the place you are in sits a touch larger, as if seen through the droplet.
        val lens by animateFloatAsState(if (selected) 1.08f else 1f, Motion.liquid(), label = "iconLens")
        Icon(
            imageVector = route.icon,
            contentDescription = if (condensed) route.label else null,
            tint = ink,
            modifier = Modifier
                .size(22.dp)
                .graphicsLayer {
                    scaleX = lens
                    scaleY = lens
                },
        )
        if (!condensed) {
            Text(
                text = route.label,
                style = MaterialTheme.typography.labelLarge,
                color = ink,
                maxLines = 1,
            )
        }
    }
}

/**
 * Private mode as a quiet eye icon: when switched on, a circular liquid ink drop blooms behind it
 * and the eye gives a brief tilt before settling in the primary colour.
 */
@Composable
internal fun PrivateModeEye(checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val reduced = LocalReducedMotion.current
    val source = rememberInteraction()
    val hovered by source.collectIsHoveredAsState()
    val inkDrop = remember { Animatable(if (checked) 1f else 0f) }
    val wiggle = remember { Animatable(0f) }
    var seen by remember { mutableStateOf(checked) }
    LaunchedEffect(checked, reduced) {
        if (checked == seen) {
            inkDrop.snapTo(if (checked) 1f else 0f)
            wiggle.snapTo(0f)
            return@LaunchedEffect
        }
        seen = checked
        if (reduced) {
            inkDrop.snapTo(if (checked) 1f else 0f)
            wiggle.snapTo(0f)
            return@LaunchedEffect
        }
        if (checked) {
            launch { inkDrop.animateTo(1f, Motion.jelly()) }
            launch {
                wiggle.snapTo(-14f)
                wiggle.animateTo(0f, Motion.squish())
            }
        } else {
            launch { inkDrop.animateTo(0f, Motion.standard()) }
            launch { wiggle.snapTo(0f) }
        }
    }
    val tint by animateColorAsState(
        targetValue = when {
            checked -> ValenColors.Primary
            hovered -> ValenColors.Text
            else -> ValenColors.Text2.copy(alpha = 0.85f)
        },
        animationSpec = Motion.standard(),
        label = "privateEyeTint",
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(Layout.hitTarget)
            .semantics {
                role = Role.Switch
                contentDescription = if (checked) "Private mode on" else "Private mode off"
            }
            .pressScale(source)
            .tap(onClick = { onChange(!checked) }, shape = CircleShape, source = source),
    ) {
        val drop = inkDrop.value.coerceAtLeast(0f)
        if (drop > 0.01f) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .graphicsLayer {
                        scaleX = drop
                        scaleY = drop
                        alpha = drop.coerceIn(0f, 1f)
                    }
                    .clip(CircleShape)
                    .background(ValenColors.Container)
                    .border(1.dp, ValenColors.Primary.copy(alpha = 0.55f), CircleShape),
            )
        }
        Icon(
            imageVector = Icons.Rounded.VisibilityOff,
            contentDescription = null,
            tint = tint,
            modifier = Modifier
                .size(20.dp)
                .graphicsLayer { rotationZ = wiggle.value },
        )
    }
}

/**
 * Who is listening, at the foot of the panel: the profile picture as a small round screen and
 * the name beside it, with the private mode eye tucked cleanly at its trailing end when expanded.
 */
@Composable
private fun ProfileChip(
    name: String,
    avatar: String?,
    selected: Boolean,
    condensed: Boolean,
    privateMode: Boolean,
    onPrivateMode: (Boolean) -> Unit,
    onClick: () -> Unit,
    geometry: SidebarGeometry,
) {
    val source = rememberInteraction()
    if (condensed) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(Layout.hitTarget + Space.step1)
                .onGloballyPositioned { geometry.register(SidebarSlot.Place(Route.Profile), it.boundsInRoot()) }
                .pressScale(source)
                .tap(onClick = onClick, shape = Radii.pillShape, role = Role.Tab, source = source),
        ) {
            ProfileAvatar(avatar = avatar, condensed = true)
        }
        return
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(Layout.hitTarget + Space.step1),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.step3),
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .onGloballyPositioned { geometry.register(SidebarSlot.Place(Route.Profile), it.boundsInRoot()) }
                .pressScale(source)
                .tap(onClick = onClick, shape = Radii.pillShape, role = Role.Tab, source = source)
                .padding(horizontal = Space.step1),
        ) {
            ProfileAvatar(avatar = avatar, condensed = false)
            Text(
                text = name.ifBlank { Route.Profile.label },
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) ValenColors.OnContainer else ValenColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        PrivateModeEye(checked = privateMode, onChange = onPrivateMode)
    }
}

@Composable
internal fun ProfileAvatar(avatar: String?, condensed: Boolean) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(ValenColors.Container),
    ) {
        if (avatar != null) {
            app.valen.ui.profile.PictureImage(uri = avatar, modifier = Modifier.fillMaxSize().clip(CircleShape))
        } else {
            Icon(
                imageVector = Route.Profile.icon,
                contentDescription = if (condensed) Route.Profile.label else null,
                tint = ValenColors.OnContainer,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}
