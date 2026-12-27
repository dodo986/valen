/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import app.valen.core.Playlist
import app.valen.core.PlaylistRef
import app.valen.ui.menu.playlistMenuOnRightClick
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * A playlist shown inside the sidebar's middle shelf: either a list kept in Valen's library
 * (including Liked songs and Offline) or an account playlist from a connected service.
 */
sealed interface SidebarPlaylist {
    val key: String
    val title: String
    val detail: String

    data class Saved(val playlist: Playlist) : SidebarPlaylist {
        override val key: String get() = "saved:${playlist.id}"
        override val title: String get() = playlist.name
        override val detail: String get() = if (playlist.tracks.size == 1) "1 song" else "${playlist.tracks.size} songs"
    }

    data class Account(val ref: PlaylistRef) : SidebarPlaylist {
        override val key: String get() = "account:${ref.sourceKey}"
        override val title: String get() = ref.name
        override val detail: String get() = ref.link.provider.short
    }
}

internal val SidebarPlaylistRowGap = 4.dp

/**
 * Scrollable playlist shelf filling the sidebar's middle space with liquid-gooey physics:
 * viscous cascade lag, area-preserving stretch/squash while moving, rubber-band overscroll with
 * a glowing meniscus pool, top/bottom edge melt, and auto-fading scroll thumb.
 *
 * The active droplet and hover lens are drawn on the enclosing [Sidebar] via [geometry] so they
 * morph seamlessly across the shelf dividers and top/bottom navigation tabs.
 */
@Composable
internal fun SidebarPlaylists(
    playlists: List<SidebarPlaylist>,
    activeKey: String?,
    hoveredKey: String?,
    pointerInside: Boolean,
    condensed: Boolean,
    geometry: SidebarGeometry,
    onOpen: (SidebarPlaylist) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val listState = rememberPageList("sidebar.playlists")

    val velocity = remember { Animatable(0f) }
    val overscroll = remember { Animatable(0f) }
    val maxOverPx = with(density) { Motion.GooeyOverscrollMax.toPx() }
    var scrollTick by remember { mutableIntStateOf(0) }
    var scrolling by remember { mutableStateOf(false) }

    val connection = remember(reduced, maxOverPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y == 0f) return Offset.Zero
                scrollTick++
                scrolling = true
                if (!reduced && overscroll.value != 0f && (available.y * overscroll.value) < 0f) {
                    val prev = overscroll.value
                    val next = if (abs(available.y) >= abs(prev)) 0f else prev + available.y
                    val consumedY = next - prev
                    scope.launch { overscroll.snapTo(next) }
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (consumed.y != 0f) {
                    scrollTick++
                    scrolling = true
                    if (!reduced) {
                        val targetV = (consumed.y / 65f).coerceIn(-1f, 1f)
                        val blended = (velocity.value * 0.45f + targetV * 0.55f).coerceIn(-1f, 1f)
                        scope.launch { velocity.snapTo(blended) }
                    }
                }
                if (available.y != 0f && !reduced) {
                    scrollTick++
                    scrolling = true
                    val resistance = 1f - (abs(overscroll.value) / maxOverPx).coerceIn(0f, 0.85f)
                    val damped = available.y * 0.35f * resistance
                    val next = (overscroll.value + damped).coerceIn(-maxOverPx, maxOverPx)
                    scope.launch { overscroll.snapTo(next) }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (!reduced) {
                    scope.launch { velocity.animateTo(0f, Motion.liquid()) }
                    scope.launch { overscroll.animateTo(0f, Motion.jelly()) }
                } else {
                    velocity.snapTo(0f)
                    overscroll.snapTo(0f)
                }
                return Velocity.Zero
            }
        }
    }

    LaunchedEffect(scrollTick, reduced) {
        if (scrollTick == 0) return@LaunchedEffect
        delay(Motion.GooeySettleMs)
        if (!reduced) {
            coroutineScope {
                launch { velocity.animateTo(0f, Motion.liquid()) }
                launch { overscroll.animateTo(0f, Motion.jelly()) }
            }
        } else {
            velocity.snapTo(0f)
            overscroll.snapTo(0f)
        }
        delay(Motion.SidebarScrollbarFadeMs)
        scrolling = false
    }

    val topFadeState = animateFloatAsState(
        targetValue = if (listState.canScrollBackward) 1f else 0f,
        animationSpec = Motion.standard(),
        label = "playlistTopFade",
    )
    val bottomFadeState = animateFloatAsState(
        targetValue = if (listState.canScrollForward) 1f else 0f,
        animationSpec = Motion.standard(),
        label = "playlistBottomFade",
    )
    val barAlpha by animateFloatAsState(
        targetValue = if ((listState.canScrollBackward || listState.canScrollForward) && (scrolling || pointerInside)) 0.65f else 0f,
        animationSpec = Motion.standard(),
        label = "playlistBarAlpha",
    )
    val barColor by animateColorAsState(
        targetValue = if (scrolling) ValenColors.Primary else ValenColors.Text3,
        animationSpec = Motion.standard(),
        label = "playlistBarTint",
    )

    val lagPx = with(density) { Motion.GooeyScrollLag.toPx() }
    val edgeZonePx = with(density) { 18.dp.toPx() }

    BoxWithConstraints(
        modifier = modifier
            .clipToBounds()
            .nestedScroll(connection)
            .onGloballyPositioned { geometry.updatePlaylistViewport(it.boundsInRoot()) },
    ) {
        val rowHeight = if (condensed) {
            (maxHeight / 7.5f).coerceIn(46.dp, 50.dp)
        } else {
            (maxHeight / 6.8f).coerceIn(52.dp, 64.dp)
        }
        val coverSize = if (condensed) {
            (rowHeight - 14.dp).coerceIn(32.dp, 36.dp)
        } else {
            (rowHeight - 16.dp).coerceIn(36.dp, 46.dp)
        }
        val itemHeightPx = with(density) { rowHeight.toPx() }

        SideEffect {
            geometry.playlistCondensed = condensed
            geometry.playlistItemHeightPx = itemHeightPx
            geometry.playlistListState = listState
            geometry.playlistVelocity = { velocity.value }
            geometry.playlistOverscroll = { overscroll.value }
            geometry.playlistMaxOverPx = maxOverPx
            geometry.playlistLagPx = lagPx
            geometry.playlistTopFade = { topFadeState.value }
            geometry.playlistBottomFade = { bottomFadeState.value }
        }
        DisposableEffect(geometry) {
            onDispose {
                geometry.playlistViewportRoot = null
                geometry.playlistListState = null
                geometry.playlistVelocity = null
                geometry.playlistOverscroll = null
                geometry.playlistTopFade = null
                geometry.playlistBottomFade = null
            }
        }

        // Edge-melted viewport containing the gooey playlist rows.
        val topFade = topFadeState.value
        val bottomFade = bottomFadeState.value
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (topFade > 0.005f || bottomFade > 0.005f) {
                        Modifier
                            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                            .drawWithContent {
                                drawContent()
                                val fadePx = 20.dp.toPx().coerceAtMost(size.height * 0.25f)
                                if (fadePx > 1f) {
                                    if (topFade > 0.005f) {
                                        drawRect(
                                            brush = Brush.verticalGradient(
                                                0f to Color.Black.copy(alpha = 1f - topFade),
                                                1f to Color.Black,
                                                startY = 0f,
                                                endY = fadePx,
                                            ),
                                            size = Size(size.width, fadePx),
                                            blendMode = BlendMode.DstIn,
                                        )
                                    }
                                    if (bottomFade > 0.005f) {
                                        drawRect(
                                            brush = Brush.verticalGradient(
                                                0f to Color.Black,
                                                1f to Color.Black.copy(alpha = 1f - bottomFade),
                                                startY = size.height - fadePx,
                                                endY = size.height,
                                            ),
                                            topLeft = Offset(0f, size.height - fadePx),
                                            size = Size(size.width, fadePx),
                                            blendMode = BlendMode.DstIn,
                                        )
                                    }
                                }
                            }
                    } else {
                        Modifier
                    },
                ),
        ) {
            LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(SidebarPlaylistRowGap),
                horizontalAlignment = if (condensed) Alignment.CenterHorizontally else Alignment.Start,
                contentPadding = PaddingValues(vertical = Space.step1),
                modifier = Modifier.fillMaxSize(),
            ) {
                itemsIndexed(playlists, key = { _, item -> item.key }, contentType = { _, _ -> "sidebar-playlist" }) { index, item ->
                    val selected = item.key == activeKey
                    SidebarPlaylistRow(
                        item = item,
                        selected = selected,
                        hovered = item.key == hoveredKey,
                        condensed = condensed,
                        rowHeight = rowHeight,
                        coverSize = coverSize,
                        onClick = { onOpen(item) },
                        modifier = Modifier.graphicsLayer {
                            if (reduced) return@graphicsLayer
                            val info = listState.layoutInfo
                            val pad = info.beforeContentPadding
                            val me = info.visibleItemsInfo.firstOrNull { it.index == index }
                            val v = velocity.value
                            val over = overscroll.value
                            val maxPx = maxOverPx.coerceAtLeast(1f)
                            val rowH = (me?.size?.toFloat() ?: itemHeightPx).coerceAtLeast(1f)
                            val viewportH = info.viewportSize.height.toFloat().coerceAtLeast(1f)
                            val offsetPx = me?.let { (it.offset + pad).toFloat() } ?: 0f
                            val speed = (abs(v) + abs(over / maxPx) * 0.8f).coerceIn(0f, 1.1f)
                            translationY = gooeyShift(offsetPx, rowH, viewportH, v, over, maxPx, lagPx)
                            scaleY = 1f + Motion.GooeyScrollStretchY * speed
                            scaleX = 1f - Motion.GooeyScrollSquashX * speed
                            val tf = topFadeState.value
                            val bf = bottomFadeState.value
                            if (me != null && (tf > 0.05f || bf > 0.05f)) {
                                val centerY = offsetPx + rowH * 0.5f
                                val distTop = if (tf > 0.05f) centerY else edgeZonePx
                                val distBot = if (bf > 0.05f) viewportH - centerY else edgeZonePx
                                val nearEdge = (minOf(distTop, distBot) / edgeZonePx).coerceIn(0f, 1f)
                                val edgeScale = 0.95f + 0.05f * nearEdge
                                scaleX *= edgeScale
                                scaleY *= edgeScale
                            }
                        },
                    )
                }
            }
        }

        // Overscroll meniscus pool + thin pill scroll indicator (outside the DstIn edge-melt mask).
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    val over = overscroll.value
                    if (!reduced && abs(over) > 0.5f) {
                        val ratio = (abs(over) / maxOverPx).coerceIn(0f, 1f)
                        val atTop = over > 0f
                        val cy = if (atTop) 0f else size.height
                        val poolR = maxOf(size.width * 0.55f, 44.dp.toPx()) * (0.65f + 0.35f * ratio)
                        drawCircle(
                            brush = Brush.radialGradient(
                                0f to ValenColors.Primary.copy(alpha = 0.18f * ratio),
                                1f to Color.Transparent,
                                center = Offset(size.width * 0.5f, cy),
                                radius = poolR,
                            ),
                            radius = poolR,
                            center = Offset(size.width * 0.5f, cy),
                        )
                    }
                    if (!condensed && barAlpha > 0.005f) {
                        val info = listState.layoutInfo
                        val total = info.totalItemsCount
                        val visible = info.visibleItemsInfo
                        if (total > 0 && visible.isNotEmpty()) {
                            val first = visible.first()
                            val avgSize = visible.sumOf { it.size }.toFloat() / visible.size
                            val totalPx = (total * avgSize).coerceAtLeast(1f)
                            val viewportH = info.viewportSize.height.toFloat().coerceAtLeast(1f)
                            if (totalPx > viewportH) {
                                val scrollPx = (first.index * avgSize - first.offset).coerceIn(0f, totalPx - viewportH)
                                val frac = (viewportH / totalPx).coerceIn(0.12f, 0.85f)
                                val padY = 6.dp.toPx()
                                val trackH = (size.height - padY * 2f).coerceAtLeast(1f)
                                val thumbH = (trackH * frac).coerceAtLeast(18.dp.toPx())
                                val travel = (trackH - thumbH).coerceAtLeast(0f)
                                val progress = (scrollPx / (totalPx - viewportH)).coerceIn(0f, 1f)
                                val y = padY + travel * progress
                                val w = 3.dp.toPx()
                                val x = size.width - w - 1.dp.toPx()
                                drawRoundRect(
                                    color = barColor.copy(alpha = barAlpha),
                                    topLeft = Offset(x, y),
                                    size = Size(w, thumbH),
                                    cornerRadius = CornerRadius(w / 2f, w / 2f),
                                )
                            }
                        }
                    }
                },
        )
    }
}

@Composable
private fun SidebarPlaylistRow(
    item: SidebarPlaylist,
    selected: Boolean,
    hovered: Boolean,
    condensed: Boolean,
    rowHeight: Dp,
    coverSize: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val source = rememberInteraction()
    val rowHovered by source.collectIsHoveredAsState()
    val activeHover = hovered || rowHovered
    val ink by animateColorAsState(
        targetValue = when {
            selected -> ValenColors.OnContainer
            activeHover -> ValenColors.Text
            else -> ValenColors.Text2
        },
        animationSpec = Motion.standard(),
        label = "sidebarPlaylistInk",
    )
    val detailInk by animateColorAsState(
        targetValue = when {
            selected -> ValenColors.OnContainer.copy(alpha = 0.72f)
            activeHover -> ValenColors.Text2
            else -> ValenColors.Text3
        },
        animationSpec = Motion.standard(),
        label = "sidebarPlaylistDetailInk",
    )
    val coverScale by animateFloatAsState(
        targetValue = if ((activeHover || selected) && !reduced) 1.07f else 1f,
        animationSpec = Motion.lean(),
        label = "sidebarPlaylistCoverScale",
    )
    val coverTilt by animateFloatAsState(
        targetValue = if (activeHover && !reduced) Motion.DockCoverHoverDegrees else 0f,
        animationSpec = Motion.lean(),
        label = "sidebarPlaylistCoverTilt",
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (condensed) Arrangement.Center else Arrangement.spacedBy(10.dp),
        modifier = modifier
            .then(
                if (condensed) {
                    Modifier.size(rowHeight)
                } else {
                    Modifier.fillMaxWidth().height(rowHeight)
                },
            )
            .then(
                when (item) {
                    is SidebarPlaylist.Saved -> Modifier.playlistMenuOnRightClick(item.playlist)
                    is SidebarPlaylist.Account -> Modifier.playlistMenuOnRightClick(item.ref)
                },
            )
            .pressScale(source)
            .tap(
                onClick = onClick,
                shape = Radii.pillShape,
                rest = Color.Transparent,
                role = Role.Tab,
                source = source,
            )
            .padding(horizontal = if (condensed) 0.dp else 10.dp),
    ) {
        val coverMod = Modifier.graphicsLayer {
            scaleX = coverScale
            scaleY = coverScale
            rotationZ = coverTilt
        }
        when (item) {
            is SidebarPlaylist.Saved -> PlaylistCover(
                playlist = item.playlist,
                size = coverSize,
                shape = Radii.coverShape,
                iconSize = 18.dp,
                modifier = coverMod,
            )
            is SidebarPlaylist.Account -> Artwork(
                url = item.ref.artworkUrl,
                shape = Radii.coverShape,
                iconSize = 18.dp,
                contentDescription = if (condensed) item.title else null,
                modifier = coverMod.size(coverSize),
            )
        }
        if (!condensed) {
            Column(
                verticalArrangement = Arrangement.spacedBy(1.dp),
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.labelLarge,
                    color = ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (rowHeight >= 52.dp) {
                    Text(
                        text = item.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = detailInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

internal fun gooeyShift(
    offsetPx: Float,
    rowH: Float,
    viewportH: Float,
    v: Float,
    over: Float,
    maxPx: Float,
    lagPx: Float,
): Float {
    val rowIndexFromTop = (offsetPx / rowH).coerceAtLeast(0f)
    val visibleRows = (viewportH / rowH).coerceAtLeast(1f)
    val distFromLead = if (v < 0f) {
        (visibleRows - rowIndexFromTop).coerceIn(0f, 7f)
    } else {
        rowIndexFromTop.coerceIn(0f, 7f)
    }
    val lagY = v * distFromLead * (lagPx / 5f)
    val anchorDist = if (over > 0f) rowIndexFromTop else (visibleRows - rowIndexFromTop).coerceAtLeast(0f)
    val overPullY = over * (0.45f + 0.55f * (anchorDist / 6f).coerceIn(0f, 1f))
    return lagY + overPullY
}
