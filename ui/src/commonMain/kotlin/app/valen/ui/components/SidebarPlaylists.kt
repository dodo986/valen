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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import app.valen.core.Playlist
import app.valen.core.PlaylistRef
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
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

private val PlaylistRowGap = 4.dp

/**
 * Scrollable playlist shelf filling the sidebar's middle space with liquid-gooey physics:
 * viscous cascade lag, area-preserving stretch/squash while moving, rubber-band overscroll with
 * a glowing meniscus pool, top/bottom edge melt, smooth hover lens, and a traveling active droplet.
 * Row height scales gently with the available sidebar height so playlists feel substantial and
 * begin scrolling sooner.
 */
@Composable
internal fun SidebarPlaylists(
    playlists: List<SidebarPlaylist>,
    activeKey: String?,
    condensed: Boolean,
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

    var hoveredKey by remember { mutableStateOf<String?>(null) }
    var pointer by remember { mutableStateOf<Offset?>(null) }

    val activeTop = remember { Animatable(0f) }
    val activeBottom = remember { Animatable(0f) }
    val activeBulge = remember { Animatable(0f) }
    var activeTravelDir by remember { mutableFloatStateOf(1f) }
    var settledKey by remember { mutableStateOf<String?>(null) }
    var activeVisible by remember { mutableStateOf(false) }

    LaunchedEffect(activeKey, reduced) {
        if (activeKey == null) {
            activeVisible = false
            settledKey = null
            return@LaunchedEffect
        }
        snapshotFlow {
            val layout = listState.layoutInfo
            val info = layout.visibleItemsInfo.firstOrNull { it.key == activeKey }
            info?.let { (it.offset + layout.beforeContentPadding).toFloat() to it.size.toFloat() }
        }.collectLatest { bounds ->
            if (bounds == null) {
                activeVisible = false
                return@collectLatest
            }
            val (toTop, sizePx) = bounds
            val toBot = toTop + sizePx
            val switching = settledKey != null && settledKey != activeKey && activeVisible && !reduced && activeBottom.value > activeTop.value
            activeVisible = true
            if (!switching) {
                settledKey = activeKey
                activeTop.snapTo(toTop)
                activeBottom.snapTo(toBot)
                return@collectLatest
            }
            settledKey = activeKey
            val down = toTop > activeTop.value
            activeTravelDir = if (down) 1f else -1f
            coroutineScope {
                launch { activeTop.animateTo(toTop, if (down) Motion.liquidTrail() else Motion.liquidLead()) }
                launch { activeBottom.animateTo(toBot, if (down) Motion.liquidLead() else Motion.liquidTrail()) }
            }
            activeBulge.snapTo(1f)
            activeBulge.animateTo(0f, Motion.jelly())
        }
    }

    val activeAlpha by animateFloatAsState(
        targetValue = if (activeVisible) 1f else 0f,
        animationSpec = Motion.standard(),
        label = "playlistDropletAlpha",
    )

    // The hover lens behaves like PlaceList's: fade alpha smoothly and only snap when invisible,
    // gliding with Motion.liquid() whenever the pointer moves from one playlist row to another.
    val lensY = remember { Animatable(0f) }
    var lastLensKey by remember { mutableStateOf<String?>(null) }
    val lensAlpha by animateFloatAsState(
        targetValue = if (hoveredKey != null && hoveredKey != activeKey && !reduced) 1f else 0f,
        animationSpec = Motion.standard(),
        label = "playlistLensAlpha",
    )
    LaunchedEffect(hoveredKey, reduced) {
        val key = hoveredKey
        if (key == null || reduced) {
            lastLensKey = null
            return@LaunchedEffect
        }
        snapshotFlow {
            val layout = listState.layoutInfo
            layout.visibleItemsInfo.firstOrNull { it.key == key }
                ?.let { (it.offset + layout.beforeContentPadding).toFloat() }
        }.collectLatest { target ->
            if (target == null) return@collectLatest
            val switchedRow = lastLensKey != key
            lastLensKey = key
            if (lensAlpha == 0f || !switchedRow) {
                lensY.snapTo(target)
            } else {
                lensY.animateTo(target, Motion.liquid())
            }
        }
    }

    val topFade by animateFloatAsState(
        targetValue = if (listState.canScrollBackward) 1f else 0f,
        animationSpec = Motion.standard(),
        label = "playlistTopFade",
    )
    val bottomFade by animateFloatAsState(
        targetValue = if (listState.canScrollForward) 1f else 0f,
        animationSpec = Motion.standard(),
        label = "playlistBottomFade",
    )
    val barAlpha by animateFloatAsState(
        targetValue = if ((listState.canScrollBackward || listState.canScrollForward) && (scrolling || pointer != null)) 0.65f else 0f,
        animationSpec = Motion.standard(),
        label = "playlistBarAlpha",
    )
    val barColor by animateColorAsState(
        targetValue = if (scrolling) ValenColors.Primary else ValenColors.Text3,
        animationSpec = Motion.standard(),
        label = "playlistBarTint",
    )

    val lagPx = with(density) { Motion.GooeyScrollLag.toPx() }
    val gapPx = with(density) { PlaylistRowGap.toPx() }
    val edgeZonePx = with(density) { 18.dp.toPx() }

    BoxWithConstraints(
        modifier = modifier
            .clipToBounds()
            .nestedScroll(connection)
            .pointerInput(playlists, gapPx) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull() ?: continue
                        if (change.type != PointerType.Mouse) continue
                        if (event.type == PointerEventType.Exit) {
                            pointer = null
                            hoveredKey = null
                        } else {
                            val pos = change.position
                            pointer = pos
                            val layout = listState.layoutInfo
                            val pad = layout.beforeContentPadding
                            val halfGap = gapPx * 0.5f
                            val hit = layout.visibleItemsInfo.firstOrNull {
                                val top = it.offset + pad - halfGap
                                val bot = it.offset + pad + it.size + halfGap
                                pos.y >= top && pos.y <= bot
                            }
                            hoveredKey = hit?.key as? String
                        }
                    }
                }
            },
    ) {
        val rowHeight = if (condensed) {
            (maxHeight / 7.2f).coerceIn(46.dp, 54.dp)
        } else {
            (maxHeight / 6.8f).coerceIn(52.dp, 64.dp)
        }
        val coverSize = if (condensed) {
            (rowHeight - 14.dp).coerceIn(34.dp, 40.dp)
        } else {
            (rowHeight - 16.dp).coerceIn(36.dp, 46.dp)
        }
        val itemHeightPx = with(density) { rowHeight.toPx() }

        // Edge-melted viewport containing the droplets and gooey playlist rows.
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
                )
                .drawBehind {
                    val width = if (condensed) itemHeightPx else size.width
                    val left = (size.width - width) / 2f
                    val info = listState.layoutInfo
                    val pad = info.beforeContentPadding
                    val visible = info.visibleItemsInfo
                    val viewportH = info.viewportSize.height.toFloat().coerceAtLeast(1f)
                    val v = if (reduced) 0f else velocity.value
                    val over = if (reduced) 0f else overscroll.value
                    val maxPx = maxOverPx.coerceAtLeast(1f)
                    val hoverInfo = if (hoveredKey != null) visible.firstOrNull { it.key == hoveredKey } else null
                    val hoverShift = if (hoverInfo != null && !reduced) {
                        gooeyShift((hoverInfo.offset + pad).toFloat(), hoverInfo.size.toFloat().coerceAtLeast(1f), viewportH, v, over, maxPx, lagPx)
                    } else 0f
                    val activeInfo = if (activeKey != null) visible.firstOrNull { it.key == activeKey } else null
                    val activeShift = if (activeInfo != null && !reduced) {
                        gooeyShift((activeInfo.offset + pad).toFloat(), activeInfo.size.toFloat().coerceAtLeast(1f), viewportH, v, over, maxPx, lagPx)
                    } else 0f
                    val hTop = lensY.value + hoverShift
                    val hoverRect = Rect(left, hTop, left + width, hTop + itemHeightPx)
                    val aTop = activeTop.value + activeShift
                    val aBot = activeBottom.value + activeShift
                    val activeRect = Rect(left, aTop, left + width, aBot)
                    if (lensAlpha > 0.005f) {
                        drawDroplet(rect = hoverRect, alpha = lensAlpha * 0.34f)
                    }
                    if (activeAlpha > 0.005f && aBot > aTop) {
                        val elongation = if (itemHeightPx > 0f) (((aBot - aTop) - itemHeightPx) / itemHeightPx).coerceAtLeast(0f) else 0f
                        val pinch = (elongation * 0.16f).coerceIn(0f, Motion.DropletPinchMax)
                        val leadBias = activeTravelDir * (elongation * 1.2f).coerceIn(0f, 1f)
                        drawDroplet(
                            rect = activeRect,
                            vertical = true,
                            alpha = activeAlpha,
                            pinch = pinch,
                            bulge = activeBulge.value,
                            leadBias = leadBias,
                            glint = pointer,
                        )
                    }
                },
        ) {
            LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(PlaylistRowGap),
                horizontalAlignment = if (condensed) Alignment.CenterHorizontally else Alignment.Start,
                contentPadding = PaddingValues(vertical = Space.step1),
                modifier = Modifier.fillMaxSize(),
            ) {
                itemsIndexed(playlists, key = { _, item -> item.key }) { index, item ->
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
                            if (me != null && (topFade > 0.05f || bottomFade > 0.05f)) {
                                val centerY = offsetPx + rowH * 0.5f
                                val distTop = if (topFade > 0.05f) centerY else edgeZonePx
                                val distBot = if (bottomFade > 0.05f) viewportH - centerY else edgeZonePx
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

private fun gooeyShift(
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
