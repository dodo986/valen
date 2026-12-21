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
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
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
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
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
import app.valen.ui.components.GlassSurface
import app.valen.ui.components.ProfileAvatar
import app.valen.ui.components.SidebarPlaylist
import app.valen.ui.components.Tag
import app.valen.ui.components.drawDroplet
import app.valen.ui.components.pressScale
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.tap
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

/** The three primary navigation destinations shared across every wide-window variation. */
internal val PrimaryNavPlaces = listOf(Route.Home, Route.Search, Route.Playlists)

/**
 * Everything a wide-window navigation variation needs to render and act, hoisted once in `WideApp`
 * so switching styles in Settings never drops state or duplicates wiring.
 */
@Immutable
internal data class WideNavModel(
    val current: Route,
    val playlists: List<SidebarPlaylist>,
    val activePlaylistKey: String?,
    val profileName: String,
    val avatar: String?,
    val privateMode: Boolean,
    val canGoBack: Boolean,
    val canGoForward: Boolean,
    val showQuickSearch: Boolean,
    val showPlaylists: Boolean,
    val compactWidth: Boolean,
    val onNavigate: (Route) -> Unit,
    val onOpenPlaylist: (SidebarPlaylist) -> Unit,
    val onPlayPlaylist: (SidebarPlaylist) -> Unit,
    val onCreatePlaylist: () -> Unit,
    val onBack: () -> Unit,
    val onForward: () -> Unit,
    val onPrivateMode: (Boolean) -> Unit,
    val onOpenSearchWithQuery: (String) -> Unit,
)

/**
 * Coordinate registry for a horizontal navigation bar, modeled directly on `SidebarGeometry` so
 * one liquid active droplet and one gliding hover lens travel seamlessly across every control.
 */
@Stable
internal class HorizontalBarGeometry {
    var hostOrigin by mutableStateOf(Offset.Zero)
    private val slotRoots = mutableStateMapOf<String, Rect>()

    fun register(id: String, boundsInRoot: Rect) {
        slotRoots[id] = boundsInRoot
    }

    fun rectOf(id: String): Rect? = slotRoots[id]?.translate(-hostOrigin)

    fun hitTest(localPos: Offset, padX: Float): String? {
        for ((id, raw) in slotRoots) {
            val r = raw.translate(-hostOrigin)
            if (localPos.x in (r.left - padX)..(r.right + padX) && localPos.y in r.top..r.bottom) {
                return id
            }
        }
        return null
    }

    fun isInBarBand(localPos: Offset): Boolean {
        val rects = slotRoots.values
        if (rects.isEmpty()) return false
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        for (raw in rects) {
            val r = raw.translate(-hostOrigin)
            if (r.top < minY) minY = r.top
            if (r.bottom > maxY) maxY = r.bottom
            if (r.left < minX) minX = r.left
            if (r.right > maxX) maxX = r.right
        }
        return localPos.y in minY..maxY && localPos.x in minX..maxX
    }
}

/** Registers a control as a liquid droplet / hover lens target inside [HorizontalBarTrack]. */
internal fun Modifier.barSlot(geometry: HorizontalBarGeometry, id: String): Modifier =
    this.onGloballyPositioned { geometry.register(id, it.boundsInRoot()) }

/**
 * Unified horizontal navigation track with Sidebar-identical liquid droplet physics:
 * - One active droplet riding `Motion.liquidLead()` / `Motion.liquidTrail()` with waist pinch & jelly settle.
 * - One cursor-following hover lens gliding across EVERY registered slot (`V`, `←`, `→`, `Home`, `Search`,
 *   `Playlists`, `Quick lists`, `Eye`, `Settings`, `Profile`) with a 180ms gap-crossing hold so
 *   moving across small gaps between buttons never cancels or snaps the spring.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun HorizontalBarTrack(
    activeId: String?,
    modifier: Modifier = Modifier,
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start,
    content: @Composable RowScope.(HorizontalBarGeometry) -> Unit,
) {
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current
    val geometry = remember { HorizontalBarGeometry() }
    val gapPadPx = with(density) { 4.dp.toPx() }

    var hoveredId by remember { mutableStateOf<String?>(null) }
    var inGap by remember { mutableStateOf(false) }
    val pointerRef = remember { arrayOf<Offset?>(null) }

    // Hold the lens briefly when crossing between two controls so the spring glides smoothly.
    LaunchedEffect(inGap) {
        if (!inGap) return@LaunchedEffect
        delay(180L)
        hoveredId = null
        inGap = false
    }

    // Active droplet edges & settle bulge.
    val activeLeft = remember { Animatable(0f) }
    val activeTop = remember { Animatable(0f) }
    val activeRight = remember { Animatable(0f) }
    val activeBottom = remember { Animatable(0f) }
    val activeBulge = remember { Animatable(0f) }
    var activeDir by remember { mutableFloatStateOf(1f) }
    var activeRestWidth by remember { mutableFloatStateOf(with(density) { 72.dp.toPx() }) }
    var activeVisible by remember { mutableStateOf(false) }
    var settledActive by remember { mutableStateOf<String?>(null) }
    val activeAlpha by animateFloatAsState(
        targetValue = if (activeVisible) 1f else 0f,
        animationSpec = Motion.standard(),
        label = "barDropletAlpha",
    )

    LaunchedEffect(activeId, reduced) {
        if (activeId == null) {
            activeVisible = false
            settledActive = null
            return@LaunchedEffect
        }
        snapshotFlow { geometry.rectOf(activeId) }.collectLatest { rect ->
            if (rect == null || rect.width <= 0f || rect.height <= 0f) {
                activeVisible = false
                return@collectLatest
            }
            val switching = settledActive != null &&
                settledActive != activeId &&
                activeVisible &&
                !reduced &&
                activeRight.value > activeLeft.value
            settledActive = activeId
            activeVisible = true
            activeRestWidth = rect.width.coerceAtLeast(1f)
            if (!switching) {
                activeLeft.snapTo(rect.left)
                activeTop.snapTo(rect.top)
                activeRight.snapTo(rect.right)
                activeBottom.snapTo(rect.bottom)
                return@collectLatest
            }
            val movingRight = rect.center.x > (activeLeft.value + activeRight.value) * 0.5f
            activeDir = if (movingRight) 1f else -1f
            activeBulge.snapTo(0f)
            coroutineScope {
                launch { activeTop.animateTo(rect.top, Motion.liquid()) }
                launch { activeBottom.animateTo(rect.bottom, Motion.liquid()) }
                launch { activeLeft.animateTo(rect.left, if (movingRight) Motion.liquidTrail() else Motion.liquidLead()) }
                launch { activeRight.animateTo(rect.right, if (movingRight) Motion.liquidLead() else Motion.liquidTrail()) }
            }
            activeBulge.snapTo(1f)
            activeBulge.animateTo(0f, Motion.jelly())
        }
    }

    // Hover lens edges & liquid morph across every slot in the bar.
    val lensLeft = remember { Animatable(0f) }
    val lensTop = remember { Animatable(0f) }
    val lensRight = remember { Animatable(0f) }
    val lensBottom = remember { Animatable(0f) }
    var lensDir by remember { mutableFloatStateOf(1f) }
    var lensRestWidth by remember { mutableFloatStateOf(with(density) { 44.dp.toPx() }) }
    var lastLens by remember { mutableStateOf<String?>(null) }
    val lensAlpha by animateFloatAsState(
        targetValue = if (hoveredId != null && hoveredId != activeId && !reduced) 1f else 0f,
        animationSpec = Motion.standard(),
        label = "barLensAlpha",
    )

    LaunchedEffect(hoveredId, reduced) {
        val target = hoveredId
        if (target == null || reduced) {
            if (!reduced) {
                snapshotFlow { lensAlpha <= 0.01f }.first { it }
            }
            lastLens = null
            return@LaunchedEffect
        }
        snapshotFlow { geometry.rectOf(target) }.collectLatest { rect ->
            if (rect == null || rect.width <= 0f || rect.height <= 0f) return@collectLatest
            val prev = lastLens
            val switched = prev != null && prev != target
            val shouldAnimate = switched && (lensAlpha > 0.01f || prev == activeId)
            lastLens = target
            lensRestWidth = rect.width.coerceAtLeast(1f)
            if (!shouldAnimate) {
                lensLeft.snapTo(rect.left)
                lensTop.snapTo(rect.top)
                lensRight.snapTo(rect.right)
                lensBottom.snapTo(rect.bottom)
                return@collectLatest
            }
            val movingRight = rect.center.x > (lensLeft.value + lensRight.value) * 0.5f
            lensDir = if (movingRight) 1f else -1f
            coroutineScope {
                launch { lensTop.animateTo(rect.top, Motion.liquid()) }
                launch { lensBottom.animateTo(rect.bottom, Motion.liquid()) }
                launch { lensLeft.animateTo(rect.left, if (movingRight) Motion.liquidTrail() else Motion.liquidLead()) }
                launch { lensRight.animateTo(rect.right, if (movingRight) Motion.liquidLead() else Motion.liquidTrail()) }
            }
        }
    }

    Row(
        verticalAlignment = verticalAlignment,
        horizontalArrangement = horizontalArrangement,
        modifier = modifier
            .onGloballyPositioned { geometry.hostOrigin = it.positionInRoot() }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull() ?: continue
                        if (change.type != PointerType.Mouse) continue
                        if (event.type == PointerEventType.Exit) {
                            pointerRef[0] = null
                            hoveredId = null
                            inGap = false
                        } else {
                            val pos = change.position
                            pointerRef[0] = pos
                            val hit = geometry.hitTest(pos, gapPadPx)
                            if (hit != null) {
                                hoveredId = hit
                                inGap = false
                            } else if (hoveredId != null && geometry.isInBarBand(pos)) {
                                inGap = true
                            } else {
                                hoveredId = null
                                inGap = false
                            }
                        }
                    }
                }
            }
            .drawBehind {
                if (lensAlpha > 0.005f && lensRight.value > lensLeft.value) {
                    val rect = Rect(lensLeft.value, lensTop.value, lensRight.value, lensBottom.value)
                    val elongation = ((rect.width - lensRestWidth) / lensRestWidth.coerceAtLeast(1f)).coerceAtLeast(0f)
                    drawDroplet(
                        rect = rect,
                        vertical = false,
                        alpha = lensAlpha * 0.42f,
                        pinch = (elongation * 0.14f).coerceIn(0f, Motion.DropletPinchMax),
                        bulge = 0f,
                        leadBias = lensDir * (elongation * 1.1f).coerceIn(0f, 1f),
                        glint = null,
                    )
                }
                if (activeAlpha > 0.005f && activeRight.value > activeLeft.value) {
                    val rect = Rect(activeLeft.value, activeTop.value, activeRight.value, activeBottom.value)
                    val elongation = ((rect.width - activeRestWidth) / activeRestWidth.coerceAtLeast(1f)).coerceAtLeast(0f)
                    drawDroplet(
                        rect = rect,
                        vertical = false,
                        alpha = activeAlpha,
                        pinch = (elongation * 0.16f).coerceIn(0f, Motion.DropletPinchMax),
                        bulge = activeBulge.value,
                        leadBias = activeDir * (elongation * 1.2f).coerceIn(0f, 1f),
                        glint = pointerRef[0],
                    )
                }
            },
    ) {
        content(geometry)
    }
}

/** Primary route slot ID used inside [HorizontalBarTrack]. */
internal fun barActiveIdOf(current: Route, playlistsAccented: Boolean, crateOpen: Boolean = false): String? = when {
    crateOpen -> "crate"
    current == Route.Playlists && playlistsAccented -> null
    current in PrimaryNavPlaces -> "route:${current.name}"
    current == Route.Settings -> "settings"
    current == Route.Profile -> "profile"
    else -> null
}

/** Renders the `Home`, `Search`, and `Playlists` tabs as participants inside a [HorizontalBarTrack]. */
@Composable
internal fun RowScope.HorizontalNavTabItems(
    current: Route,
    geometry: HorizontalBarGeometry,
    onNavigate: (Route) -> Unit,
    showLabels: Boolean = true,
    playlistsAccented: Boolean = false,
) {
    PrimaryNavPlaces.forEach { route ->
        val selected = current == route && !(playlistsAccented && route == Route.Playlists)
        val accented = playlistsAccented && route == Route.Playlists
        HorizontalNavTabItem(
            route = route,
            selected = selected,
            accented = accented,
            showLabel = showLabels,
            onClick = { onNavigate(route) },
            modifier = Modifier.barSlot(geometry, "route:${route.name}"),
        )
    }
}

@Composable
private fun HorizontalNavTabItem(
    route: Route,
    selected: Boolean,
    accented: Boolean,
    showLabel: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ink by animateColorAsState(
        targetValue = when {
            selected -> ValenColors.OnContainer
            accented -> ValenColors.Primary
            else -> ValenColors.Text2
        },
        animationSpec = Motion.standard(),
        label = "hNavInk",
    )
    val lens by animateFloatAsState(if (selected) 1.08f else 1f, Motion.liquid(), label = "hNavIconLens")
    val source = rememberInteraction()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .height(40.dp)
            .then(if (showLabel) Modifier else Modifier.width(42.dp))
            .pressScale(source)
            .tap(
                onClick = onClick,
                shape = Radii.pillShape,
                rest = Color.Transparent,
                role = Role.Tab,
                source = source,
            )
            .padding(horizontal = if (showLabel) 14.dp else 0.dp),
    ) {
        if (!showLabel) Spacer(Modifier.weight(1f))
        Icon(
            imageVector = route.icon,
            contentDescription = if (showLabel) null else route.label,
            tint = ink,
            modifier = Modifier
                .size(20.dp)
                .graphicsLayer {
                    scaleX = lens
                    scaleY = lens
                },
        )
        if (showLabel) {
            Text(
                text = route.label,
                style = MaterialTheme.typography.labelLarge,
                color = ink,
                maxLines = 1,
            )
        }
        if (!showLabel) Spacer(Modifier.weight(1f))
    }
}

/** Crisp back / forward history controls registering into [HorizontalBarGeometry]. */
@Composable
internal fun NavHistoryButtons(
    canGoBack: Boolean,
    canGoForward: Boolean,
    onBack: () -> Unit,
    onForward: () -> Unit,
    modifier: Modifier = Modifier,
    geometry: HorizontalBarGeometry? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier,
    ) {
        HistoryButton(
            icon = Icons.AutoMirrored.Rounded.ArrowBack,
            label = "Back",
            enabled = canGoBack,
            onClick = onBack,
            modifier = if (geometry != null && canGoBack) Modifier.barSlot(geometry, "back") else Modifier,
        )
        HistoryButton(
            icon = Icons.AutoMirrored.Rounded.ArrowForward,
            label = "Forward",
            enabled = canGoForward,
            onClick = onForward,
            modifier = if (geometry != null && canGoForward) Modifier.barSlot(geometry, "forward") else Modifier,
        )
    }
}

@Composable
private fun HistoryButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = rememberInteraction()
    val hovered by source.collectIsHoveredAsState()
    val tint by animateColorAsState(
        targetValue = when {
            !enabled -> ValenColors.Text3.copy(alpha = 0.35f)
            hovered -> ValenColors.Text
            else -> ValenColors.Text2
        },
        animationSpec = Motion.standard(),
        label = "navHistoryTint",
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(36.dp)
            .semantics {
                contentDescription = label
                role = Role.Button
            }
            .then(
                if (enabled) {
                    Modifier
                        .pressScale(source)
                        .tap(onClick = onClick, shape = CircleShape, rest = Color.Transparent, source = source)
                } else {
                    Modifier
                },
            ),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
    }
}

/** Compact profile pill for top bars and ribbons; rests transparent so the unified droplet shines through. */
@Composable
internal fun NavProfilePill(
    name: String,
    avatar: String?,
    selected: Boolean,
    showName: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = rememberInteraction()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .height(40.dp)
            .pressScale(source)
            .tap(
                onClick = onClick,
                shape = Radii.pillShape,
                rest = Color.Transparent,
                role = Role.Tab,
                source = source,
            )
            .padding(start = 3.dp, end = if (showName) 12.dp else 3.dp),
    ) {
        ProfileAvatar(avatar = avatar, condensed = !showName)
        if (showName) {
            Text(
                text = name.ifBlank { Route.Profile.label },
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) ValenColors.OnContainer else ValenColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 112.dp),
            )
        }
    }
}

/** Settings icon button with a quiet 4dp primary dot underneath when active. */
@Composable
internal fun NavSettingsButton(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = rememberInteraction()
    val hovered by source.collectIsHoveredAsState()
    val tint by animateColorAsState(
        targetValue = when {
            selected -> ValenColors.OnContainer
            hovered -> ValenColors.Text
            else -> ValenColors.Text2
        },
        animationSpec = Motion.standard(),
        label = "navSettingsTint",
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(40.dp)
            .semantics {
                contentDescription = Route.Settings.label
                role = Role.Tab
            }
            .pressScale(source)
            .tap(onClick = onClick, shape = CircleShape, rest = Color.Transparent, source = source),
    ) {
        Icon(imageVector = Route.Settings.icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
    }
}

/**
 * Floating minimal `V` pill used on the Now Playing stage when StageChromeMode is MINIMAL.
 * Hovering or clicking smoothly unfurls a compact horizontal capsule with places and settings.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun MinimalStagePill(
    model: WideNavModel,
    onOpenCrate: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    var inside by remember { mutableStateOf(false) }
    var replay by remember { mutableIntStateOf(0) }
    val tagSource = rememberInteraction()

    LaunchedEffect(inside) {
        if (!inside && expanded) {
            delay(280L)
            if (!inside) expanded = false
        }
    }

    Box(
        modifier = modifier
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        when (event.type) {
                            PointerEventType.Enter -> inside = true
                            PointerEventType.Exit -> inside = false
                            else -> Unit
                        }
                    }
                }
            },
    ) {
        GlassSurface(
            shape = Radii.pillShape,
            modifier = Modifier
                .height(44.dp)
                .border(1.dp, Color.White.copy(alpha = 0.14f), Radii.pillShape),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .background(Color.White.copy(alpha = 0.04f))
                    .padding(horizontal = 4.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(36.dp)
                        .pressScale(tagSource)
                        .tap(
                            onClick = {
                                if (expanded) {
                                    replay++
                                    model.onNavigate(Route.Home)
                                } else {
                                    expanded = true
                                    replay++
                                }
                            },
                            shape = CircleShape,
                            rest = Color.Transparent,
                            source = tagSource,
                        )
                        .semantics { contentDescription = "Open navigation" },
                ) {
                    Tag(
                        ink = ValenColors.Primary,
                        mist = ValenColors.Primary,
                        initial = true,
                        replay = replay,
                        source = tagSource,
                        modifier = Modifier.height(18.dp),
                    )
                }

                AnimatedVisibility(
                    visible = expanded,
                    enter = fadeIn(Motion.fade()) + expandHorizontally(Motion.liquid(), expandFrom = Alignment.Start),
                    exit = fadeOut(Motion.fade()) + shrinkHorizontally(Motion.standard(), shrinkTowards = Alignment.Start),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.padding(start = Space.step1),
                    ) {
                        PrimaryNavPlaces.forEach { route ->
                            val source = rememberInteraction()
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier
                                    .height(34.dp)
                                    .pressScale(source)
                                    .tap(
                                        onClick = {
                                            expanded = false
                                            model.onNavigate(route)
                                        },
                                        shape = Radii.pillShape,
                                        rest = if (model.current == route) ValenColors.Container.copy(alpha = 0.72f) else Color.Transparent,
                                        source = source,
                                    )
                                    .padding(horizontal = 10.dp),
                            ) {
                                Icon(
                                    imageVector = route.icon,
                                    contentDescription = null,
                                    tint = if (model.current == route) ValenColors.OnContainer else ValenColors.Text2,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = route.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (model.current == route) ValenColors.OnContainer else ValenColors.Text2,
                                    maxLines = 1,
                                )
                            }
                        }
                        if (onOpenCrate != null && model.showPlaylists && model.playlists.isNotEmpty()) {
                            val crateSource = rememberInteraction()
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(34.dp)
                                    .pressScale(crateSource)
                                    .tap(onClick = { expanded = false; onOpenCrate() }, shape = CircleShape, rest = Color.Transparent, source = crateSource)
                                    .semantics { contentDescription = "Open quick lists" },
                            ) {
                                Icon(Icons.Rounded.LibraryMusic, contentDescription = null, tint = ValenColors.Text2, modifier = Modifier.size(18.dp))
                            }
                        }
                        NavSettingsButton(
                            selected = model.current == Route.Settings,
                            onClick = {
                                expanded = false
                                model.onNavigate(Route.Settings)
                            },
                            modifier = Modifier.size(34.dp),
                        )
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .clickable { expanded = false }
                                .semantics { contentDescription = "Collapse navigation" },
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = null, tint = ValenColors.Text3, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }
}
