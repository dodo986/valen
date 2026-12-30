/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Nightlife
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.Piano
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.Whatshot
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.valen.core.HomeEngine
import app.valen.core.ProviderId
import app.valen.core.SearchCategory
import app.valen.core.ServicePlaylist
import app.valen.core.Track
import app.valen.ui.artist.BrowsePage
import app.valen.ui.artist.CoverCard
import app.valen.ui.components.ArtworkSquare
import app.valen.ui.components.EmptyState
import app.valen.ui.components.IconTap
import app.valen.ui.components.LiquidWait
import app.valen.ui.components.LocalFlights
import app.valen.ui.components.LocalPageEntrance
import app.valen.ui.components.LocalWarm
import app.valen.ui.components.KineticText
import app.valen.ui.components.PrimaryButton
import app.valen.ui.components.QuietButton
import app.valen.ui.components.ResultRow
import app.valen.ui.components.SectionHeader
import app.valen.ui.components.SkeletonRows
import app.valen.ui.components.StatefulCover
import app.valen.ui.components.bleed
import app.valen.ui.components.hoverLift
import app.valen.ui.components.markerSwipe
import app.valen.ui.components.pressScale
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.rise
import app.valen.ui.components.tap
import app.valen.ui.components.taped
import app.valen.ui.components.touchDragScroll
import app.valen.ui.menu.MenuOrigin
import app.valen.ui.menu.rememberSongMenuOpener
import app.valen.ui.menu.songMenuOnRightClick
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.Tonal
import app.valen.ui.theme.ValenColors
import app.valen.ui.theme.timeStyle
import kotlin.random.Random

/** Tracks and playlists loaded for an opened Mood or Genre category. */
@Immutable
data class CategoryBrowseData(
    val tracks: List<Track> = emptyList(),
    val playlists: List<ServicePlaylist> = emptyList(),
    val loading: Boolean = false,
    /** What it was asked with (the services and their order); another one makes it stale. */
    val asked: Any? = null,
    val error: String? = null,
)

/**
 * Responsive grid of Mood/Genre cards (3 columns on wide right pane, 2 columns otherwise) with
 * diagonal-wave arrival choreography.
 */
@Composable
fun SearchBrowseGrid(
    categories: List<SearchCategory>,
    artById: Map<String, List<String>>,
    buildingId: String?,
    baseIndex: Int,
    onOpen: (SearchCategory) -> Unit,
    modifier: Modifier = Modifier,
) {
    val compact = LocalChrome.current.compact
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val cols = if (!compact && maxWidth >= 660.dp) 3 else 2
        val rows = remember(categories, cols) { categories.chunked(cols) }
        Column(verticalArrangement = Arrangement.spacedBy(Space.step3)) {
            rows.forEachIndexed { rowIndex, row ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Space.step3),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    row.forEachIndexed { colIndex, category ->
                        SearchBrowseCard(
                            category = category,
                            artUrls = artById[category.id].orEmpty(),
                            building = buildingId == category.id,
                            index = baseIndex + rowIndex + colIndex,
                            onClick = { onOpen(category) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(cols - row.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/**
 * One Mochy-inspired tonal browse card with Valen's superellipse shape, dark OKLCH atmospheric
 * gradient, pointer-follow light glint, mini street-layer marker underline on hover, and two
 * overlapping fanned covers with parallax physics.
 */
@Composable
fun SearchBrowseCard(
    category: SearchCategory,
    artUrls: List<String>,
    building: Boolean,
    index: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val compact = LocalChrome.current.compact
    val reduced = LocalReducedMotion.current
    val entrance = LocalPageEntrance.current
    val shouldEnter = remember { !entrance.settled && !reduced }
    val enterProgress = remember { Animatable(if (shouldEnter) 0f else 1f) }
    val seed = remember(category.id) { category.id.hashCode() }
    val enterTilt = remember(seed) { (Random(seed).nextFloat() * 2f - 1f) * 3.5f }

    LaunchedEffect(Unit) {
        if (shouldEnter) {
            enterProgress.animateTo(
                1f,
                tween(
                    durationMillis = Motion.EnterMs + 140,
                    delayMillis = index.coerceIn(0, Motion.StaggerCap) * Motion.SearchCardStaggerMs,
                    easing = Motion.Enter,
                ),
            )
        }
    }

    val source = rememberInteraction()
    val hovered = if (compact) false else source.collectIsHoveredAsState().value
    val pressed by source.collectIsPressedAsState()

    val hoverProgress by animateFloatAsState(
        targetValue = if (hovered && !reduced) 1f else 0f,
        animationSpec = Motion.lean(),
        label = "searchCardHover",
    )
    val markerProgress by animateFloatAsState(
        targetValue = if (hovered && !reduced) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (hovered) Motion.SearchCardMarkerMs else Motion.ExitMs,
            easing = if (hovered) Motion.Standard else Motion.Exit,
        ),
        label = "searchCardMarker",
    )
    val borderColor by animateColorAsState(
        targetValue = if (hovered || building) {
            ValenColors.Primary.copy(alpha = 0.45f)
        } else {
            ValenColors.Hairline
        },
        animationSpec = Motion.standard(),
        label = "searchCardBorder",
    )

    // Pop in gently when real covers first hydrate into a card.
    val hasArt = artUrls.isNotEmpty()
    val artPop = remember { Animatable(if (hasArt) 1f else 0.96f) }
    val seenArt = remember { booleanArrayOf(hasArt) }
    LaunchedEffect(hasArt) {
        if (hasArt && !seenArt[0]) {
            seenArt[0] = true
            if (!reduced) {
                artPop.snapTo(0.92f)
                artPop.animateTo(1f, Motion.squish())
            } else {
                artPop.snapTo(1f)
            }
        }
    }

    // Track pointer position in a state slot read ONLY in draw/layer phase (zero recomposition).
    val pointerLocal = remember { mutableStateOf(Offset.Unspecified) }
    val pointerParallax = if (!compact && !reduced) {
        Modifier.pointerInput(category.id) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull() ?: continue
                    if (change.type != PointerType.Mouse) continue
                    if (event.type == PointerEventType.Exit) {
                        pointerLocal.value = Offset.Unspecified
                    } else {
                        pointerLocal.value = change.position
                    }
                }
            }
        }
    } else {
        Modifier
    }

    val baseSurface = ValenColors.Surface
    val (leadColor, tailColor) = remember(category.hueDegrees, category.chromaScale, baseSurface) {
        Tonal.cardWash(category.hueDegrees, category.chromaScale, baseSurface)
    }
    val primary = ValenColors.Primary
    val height = if (compact) Layout.searchCardCompactHeight else Layout.searchCardHeight
    val coverSize = if (compact) 36.dp else 54.dp
    val fanWidth = if (compact) 52.dp else 104.dp

    val enterLayer = if (shouldEnter) {
        Modifier.graphicsLayer {
            val p = enterProgress.value
            alpha = p.coerceIn(0f, 1f)
            translationY = (1f - p) * 16.dp.toPx()
            val s = 0.94f + 0.06f * p
            scaleX = s
            scaleY = s
            rotationZ = enterTilt * (1f - p)
        }
    } else {
        Modifier
    }

    val markerPath = remember { Path() }

    Box(
        modifier = modifier
            .zIndex(if (hovered) 1f else 0f)
            .then(enterLayer)
            .height(height)
            .pressScale(source)
            .hoverLift(source)
            .then(pointerParallax)
            .clip(Radii.rowShape)
            .drawWithCache {
                val hBrush = Brush.horizontalGradient(
                    0f to leadColor,
                    0.68f to lerp(leadColor, tailColor, 0.72f),
                    1f to tailColor,
                )
                val vBrush = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = 0.055f),
                    0.45f to Color.Transparent,
                )
                onDrawBehind {
                    drawRect(brush = hBrush)
                    drawRect(brush = vBrush)
                }
            }
            .then(
                if (compact || app.valen.ui.isAndroid || reduced) {
                    Modifier
                } else {
                    Modifier.drawWithContent {
                        drawContent()
                        val ptr = pointerLocal.value
                        if (ptr != Offset.Unspecified) {
                            drawRect(
                                brush = Brush.radialGradient(
                                    colors = listOf(Color.White.copy(alpha = 0.09f), Color.Transparent),
                                    center = ptr,
                                    radius = size.maxDimension * 0.65f,
                                ),
                            )
                        }
                    }
                },
            )
            .tap(onClick = onClick, shape = Radii.rowShape, source = source)
            .border(1.dp, borderColor, Radii.rowShape)
            .padding(
                start = if (compact) Space.step3 else Space.step4,
                end = if (compact) Space.step2 else Space.step3,
            ),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(
                verticalArrangement = Arrangement.Center,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = if (compact) Space.step1 else Space.step2)
                    .graphicsLayer {
                        val h = hoverProgress
                        translationX = Motion.SearchCardTitleShift.toPx() * h
                        translationY = -4.dp.toPx() * h
                    },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.step2),
                ) {
                    Text(
                        text = category.title,
                        style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleLarge,
                        color = ValenColors.Text,
                        maxLines = if (compact) 2 else 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .drawWithContent {
                                drawContent()
                                val m = markerProgress
                                if (m > 0.01f) {
                                    val w = (size.width * 0.85f).coerceAtMost(96.dp.toPx()) * m
                                    val y = size.height + 2.dp.toPx()
                                    markerPath.reset()
                                    markerPath.moveTo(0f, y)
                                    markerPath.quadraticTo(w * 0.5f, y + 1.8.dp.toPx(), w, y - 0.8.dp.toPx())
                                    drawPath(
                                        path = markerPath,
                                        color = primary,
                                        style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round),
                                    )
                                }
                            },
                    )
                    if (building) {
                        LiquidWait(modifier = Modifier.size(16.dp))
                    }
                }
                if (!compact && !reduced) {
                    Text(
                        text = category.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = ValenColors.Text2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(top = 5.dp)
                            .graphicsLayer {
                                val h = hoverProgress
                                alpha = h
                                translationY = (1f - h) * 6.dp.toPx()
                            },
                    )
                }
            }

            FannedCategoryCovers(
                urls = artUrls,
                iconKey = category.iconKey,
                leadColor = leadColor,
                coverSize = coverSize,
                containerWidth = fanWidth,
                seed = seed,
                hoverProgress = hoverProgress,
                pressed = pressed,
                artPop = artPop.value,
                pointerLocal = { pointerLocal.value },
            )
        }
    }
}

/** Two overlapping angled covers (or muted tonal icon sleeves) on the right side of a card. */
@Composable
private fun FannedCategoryCovers(
    urls: List<String>,
    iconKey: String,
    leadColor: Color,
    coverSize: Dp,
    containerWidth: Dp,
    seed: Int,
    hoverProgress: Float,
    pressed: Boolean,
    artPop: Float,
    pointerLocal: () -> Offset,
    tapedFront: Boolean = false,
) {
    val compact = LocalChrome.current.compact
    val reduced = LocalReducedMotion.current
    val backRestAngle = remember(seed) { -11f - (Random(seed + 11).nextFloat() * 4f) }
    val frontRestAngle = remember(seed) { -2f + (Random(seed + 23).nextFloat() * 6f) }
    val backUrl = urls.getOrNull(1)
    val frontUrl = urls.getOrNull(0)
    val pressFactor = if (pressed && !reduced) 0.96f else 1f
    val spreadFactor = if (pressed && !reduced) 0.72f else 1f
    val outlineColor = ValenColors.Background.copy(alpha = 0.55f)
    val sleeveTone = remember(leadColor) { lerp(leadColor, ValenColors.Surface2, 0.35f) }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .width(containerWidth)
            .height(coverSize + 18.dp),
    ) {
        // Back cover
        CategorySleeve(
            url = backUrl,
            fallbackIcon = Icons.Rounded.Album,
            sleeveTone = sleeveTone.copy(alpha = 0.85f),
            coverSize = coverSize,
            outlineColor = outlineColor,
            modifier = Modifier.graphicsLayer {
                val ptr = if (!compact && !reduced) pointerLocal() else Offset.Unspecified
                val px = if (ptr != Offset.Unspecified) ((ptr.x / 260f) - 0.5f).coerceIn(-0.5f, 0.5f) else 0f
                val py = if (ptr != Offset.Unspecified) ((ptr.y / 96f) - 0.5f).coerceIn(-0.5f, 0.5f) else 0f
                val h = hoverProgress
                translationX = (-coverSize.toPx() * 0.30f - Motion.SearchCardCoverShift.toPx() * h) * spreadFactor + px * 3.dp.toPx()
                translationY = (-3.dp.toPx() - Motion.SearchCardCoverLift.toPx() * h) + py * 2.dp.toPx()
                rotationZ = backRestAngle - Motion.SearchCardCoverFanDegrees * h
                val s = (1f + 0.05f * h) * pressFactor * artPop
                scaleX = s
                scaleY = s
            },
        )
        // Front cover
        CategorySleeve(
            url = frontUrl,
            fallbackIcon = searchCategoryIcon(iconKey),
            sleeveTone = sleeveTone,
            coverSize = coverSize,
            outlineColor = outlineColor,
            modifier = Modifier
                .graphicsLayer {
                    val ptr = if (!compact && !reduced) pointerLocal() else Offset.Unspecified
                    val px = if (ptr != Offset.Unspecified) ((ptr.x / 260f) - 0.5f).coerceIn(-0.5f, 0.5f) else 0f
                    val py = if (ptr != Offset.Unspecified) ((ptr.y / 96f) - 0.5f).coerceIn(-0.5f, 0.5f) else 0f
                    val h = hoverProgress
                    translationX = (coverSize.toPx() * 0.24f + Motion.SearchCardCoverShift.toPx() * 0.45f * h) * spreadFactor + px * 6.dp.toPx()
                    translationY = (5.dp.toPx() - Motion.SearchCardCoverLift.toPx() * 1.15f * h) + py * 4.dp.toPx()
                    rotationZ = frontRestAngle + Motion.SearchCardCoverFanDegrees * 0.65f * h
                    val s = (1f + (Motion.SearchCardCoverHoverScale - 1f) * h) * pressFactor * artPop
                    scaleX = s
                    scaleY = s
                }
                .then(if (tapedFront) Modifier.taped("cat-$seed", already = true) else Modifier),
        )
    }
}

@Composable
private fun CategorySleeve(
    url: String?,
    fallbackIcon: ImageVector,
    sleeveTone: Color,
    coverSize: Dp,
    outlineColor: Color,
    modifier: Modifier = Modifier,
) {
    if (!url.isNullOrBlank()) {
        ArtworkSquare(
            url = url,
            size = coverSize,
            shape = Radii.coverShape,
            modifier = modifier.border(1.dp, outlineColor, Radii.coverShape),
        )
    } else {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .size(coverSize)
                .clip(Radii.coverShape)
                .background(sleeveTone)
                .border(1.dp, ValenColors.Hairline, Radii.coverShape),
        ) {
            Icon(
                imageVector = fallbackIcon,
                contentDescription = null,
                tint = ValenColors.Text2.copy(alpha = 0.72f),
                modifier = Modifier.size(coverSize * 0.44f),
            )
        }
    }
}

/**
 * Compact 58dp track row for Search's left "Recommended for you" rail, keeping Mochy's tight
 * rhythm while supporting Valen's marker swipe, hover lift, queue flight, and song menu.
 */
@Composable
fun SearchRecommendedRow(
    track: Track,
    current: Boolean,
    playing: Boolean,
    queued: Boolean,
    onPlay: () -> Unit,
    onEnqueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val compact = LocalChrome.current.compact
    val flights = LocalFlights.current
    val reducedMotion = LocalReducedMotion.current
    val source = rememberInteraction()
    val hovered = if (compact) false else source.collectIsHoveredAsState().value
    val rowAt = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val density = LocalDensity.current

    val coverScale by animateFloatAsState(
        targetValue = if (hovered && !reducedMotion) 1.06f else 1f,
        animationSpec = Motion.lean(),
        label = "recCoverScale",
    )
    val actionAlpha by animateFloatAsState(
        targetValue = if (compact || hovered || queued) 1f else 0.35f,
        animationSpec = Motion.press(),
        label = "recActionAlpha",
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .height(58.dp)
            .onPlaced { rowAt[0] = it }
            .songMenuOnRightClick(track, MenuOrigin.Song)
            .tap(
                onClick = onPlay,
                shape = Radii.rowShape,
                source = source,
                onLongClick = rememberSongMenuOpener(track, MenuOrigin.Song),
                onIntent = LocalWarm.current.let { warm -> { warm(track) } },
            )
            .padding(start = Space.step2, end = Space.step1),
    ) {
        StatefulCover(
            url = track.artworkUrl,
            size = RecCoverSize,
            current = current,
            playing = playing,
            modifier = Modifier.graphicsLayer {
                scaleX = coverScale
                scaleY = coverScale
            },
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = Space.step3),
        ) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleMedium,
                color = ValenColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.markerSwipe(active = current, color = ValenColors.Container, seed = track.key.hashCode()),
            )
            Text(
                text = track.artist,
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconTap(
            icon = if (queued) Icons.Rounded.Check else Icons.Rounded.Add,
            label = if (queued) "In the queue" else "Add to queue",
            enabled = !queued,
            iconSize = 18.dp,
            size = 40.dp,
            onClick = {
                rowAt[0]?.takeIf { it.isAttached }?.let { row ->
                    val at = row.positionInRoot()
                    with(density) {
                        val side = RecCoverSize.toPx()
                        val left = at.x + Space.step2.toPx()
                        val top = at.y + (row.size.height - side) / 2f
                        flights.launch(Rect(left, top, left + side, top + side), track.artworkUrl, reducedMotion)
                    }
                }
                onEnqueue()
            },
            modifier = Modifier.graphicsLayer { alpha = actionAlpha },
        )
    }
}

private val RecCoverSize = 46.dp

/** Opened Mood/Genre detail view rendered in the right pane (wide) or full screen (compact). */
@Composable
fun SearchCategoryView(
    category: SearchCategory,
    artUrls: List<String>,
    data: CategoryBrowseData,
    building: Boolean,
    playingKey: String?,
    isCurrentlyPlaying: Boolean,
    queued: Set<String>,
    accent: Color,
    shelfBleed: Dp,
    onBack: () -> Unit,
    onPlayMix: (shuffle: Boolean) -> Unit,
    onPlayTrack: (Track, List<Track>) -> Unit,
    onEnqueue: (Track) -> Unit,
    onOpenPlaylist: (ServicePlaylist) -> Unit,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
) {
    val compact = LocalChrome.current.compact
    val baseSurface = ValenColors.Surface
    val (leadColor, tailColor) = remember(category.hueDegrees, category.chromaScale, baseSurface) {
        Tonal.cardWash(category.hueDegrees, category.chromaScale, baseSurface)
    }

    Column(modifier = modifier.fillMaxWidth()) {
        QuietButton(
            label = "All moods & genres",
            icon = Icons.AutoMirrored.Rounded.ArrowBack,
            onClick = onBack,
            small = true,
        )
        Spacer(Modifier.height(Space.step4))

        // Tonal header card
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .clip(Radii.cardShape)
                .background(
                    Brush.horizontalGradient(
                        0f to leadColor,
                        0.72f to lerp(leadColor, tailColor, 0.72f),
                        1f to tailColor,
                    ),
                )
                .border(1.dp, ValenColors.Hairline, Radii.cardShape)
                .padding(Space.step6),
        ) {
            val showArt = !compact && maxWidth >= 460.dp
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = if (showArt) Space.step4 else 0.dp)) {
                    KineticText(
                        text = category.title,
                        style = if (compact) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.displaySmall,
                        color = ValenColors.Text,
                        underline = ValenColors.Primary,
                    )
                    Spacer(Modifier.height(Space.step1))
                    Text(
                        text = category.subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = ValenColors.Text2,
                        maxLines = 2,
                    )
                    Spacer(Modifier.height(Space.step4))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(Space.step2),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PrimaryButton(
                            label = if (building) "Building…" else "Play mix",
                            icon = if (building) null else Icons.Rounded.PlayArrow,
                            onClick = { onPlayMix(false) },
                            enabled = !building,
                        )
                        QuietButton(
                            label = "Shuffle",
                            icon = Icons.Rounded.Shuffle,
                            onClick = { onPlayMix(true) },
                            enabled = !building,
                        )
                    }
                }
                if (showArt) {
                    FannedCategoryCovers(
                        urls = artUrls,
                        iconKey = category.iconKey,
                        leadColor = leadColor,
                        coverSize = 76.dp,
                        containerWidth = 136.dp,
                        seed = category.id.hashCode(),
                        hoverProgress = 0.25f,
                        pressed = false,
                        artPop = 1f,
                        pointerLocal = { Offset.Unspecified },
                        tapedFront = true,
                    )
                }
            }
        }

        Spacer(Modifier.height(Space.step6))

        when {
            data.loading && data.tracks.isEmpty() -> SkeletonRows(count = 6)

            data.error != null && data.tracks.isEmpty() && data.playlists.isEmpty() -> EmptyState(
                title = "Couldn't load ${category.title}",
                body = data.error,
                actionLabel = if (onRetry != null) "Try again" else null,
                onAction = onRetry,
            )

            data.tracks.isEmpty() && data.playlists.isEmpty() -> EmptyState(
                title = "Nothing loaded for ${category.title}",
                body = "Try playing a mix or searching a different term.",
                actionLabel = if (onRetry != null) "Try again" else null,
                onAction = onRetry,
            )

            else -> {
                if (data.tracks.isNotEmpty()) {
                    SectionHeader(title = "Songs")
                    Spacer(Modifier.height(Space.step2))
                    Column(modifier = Modifier.fillMaxWidth().bleed(Space.step2)) {
                        data.tracks.forEachIndexed { i, track ->
                            key(track.key) {
                                ResultRow(
                                    modifier = Modifier.rise(i),
                                    track = track,
                                    current = track.key == playingKey,
                                    playing = track.key == playingKey && isCurrentlyPlaying,
                                    queued = track.key in queued,
                                    accent = accent,
                                    onPlay = { onPlayTrack(track, data.tracks) },
                                    onEnqueue = { onEnqueue(track) },
                                    menu = MenuOrigin.Song,
                                )
                            }
                        }
                    }
                }

                if (data.playlists.isNotEmpty()) {
                    Spacer(Modifier.height(Space.step8))
                    // Deliberately titled "Featured playlists" so ShellSmokeTest's count for
                    // exact text "Playlists" stays strictly scoped to the sidebar + results shelf.
                    SectionHeader(title = "Featured playlists")
                    Spacer(Modifier.height(Space.step3))
                    val rowState = rememberLazyListState()
                    LazyRow(
                        state = rowState,
                        horizontalArrangement = Arrangement.spacedBy(Space.step4),
                        contentPadding = PaddingValues(horizontal = shelfBleed),
                        modifier = Modifier
                            .fillMaxWidth()
                            .bleed(shelfBleed)
                            .touchDragScroll(rowState, Orientation.Horizontal),
                    ) {
                        itemsIndexed(data.playlists, key = { _, it -> it.provider.name + it.id }) { _, list ->
                            CoverCard(
                                seed = list.id.hashCode(),
                                artwork = list.artworkUrl,
                                title = list.title,
                                detail = listOfNotNull(
                                    list.owner?.takeUnless { it.equals(list.provider.label, true) || it.equals(list.provider.short, true) },
                                    list.provider.short,
                                ).joinToString("  ·  "),
                                size = if (compact) 148.dp else 176.dp,
                                onClick = { if (list.link != null) onOpenPlaylist(list) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Fallback shown in Search's left rail for a brand-new user with no recommended tracks yet:
 * clickable starter artist queries + compact source-order indicator with "Change order".
 */
@Composable
fun SearchRailStarterPicks(
    order: List<ProviderId>,
    onPickQuery: (String) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val starters = remember { HomeEngine.StarterArtists.take(5) }
    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(title = "Try searching")
        Spacer(Modifier.height(Space.step1))
        starters.forEachIndexed { i, artist ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step3),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .rise(i)
                    .tap(onClick = { onPickQuery(artist) }, shape = Radii.rowShape)
                    .padding(horizontal = Space.step2),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(ValenColors.Fill),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = ValenColors.Text2,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Text(
                    text = artist,
                    style = MaterialTheme.typography.titleMedium,
                    color = ValenColors.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(Space.step6))
        Text(
            text = "Sources order",
            style = MaterialTheme.typography.titleSmall,
            color = ValenColors.Text2,
        )
        Spacer(Modifier.height(Space.step2))
        Column(verticalArrangement = Arrangement.spacedBy(Space.step1)) {
            order.forEachIndexed { index, provider ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.step2),
                    modifier = Modifier.height(30.dp),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(ValenColors.Fill),
                    ) {
                        Text(text = "${index + 1}", style = timeStyle(), color = ValenColors.Text)
                    }
                    Text(
                        text = provider.label,
                        style = MaterialTheme.typography.bodySmall,
                        color = ValenColors.Text,
                    )
                }
            }
        }
        Spacer(Modifier.height(Space.step3))
        QuietButton(label = "Change order", onClick = onOpenSettings, small = true)
    }
}

/** Material Symbols Rounded icon mapping for [SearchCategory.iconKey]. */
fun searchCategoryIcon(key: String): ImageVector = when (key) {
    "spa" -> Icons.Rounded.Spa
    "directions_car" -> Icons.Rounded.DirectionsCar
    "bolt" -> Icons.Rounded.Bolt
    "wb_sunny" -> Icons.Rounded.WbSunny
    "headphones" -> Icons.Rounded.Headphones
    "sports_esports" -> Icons.Rounded.SportsEsports
    "nightlife" -> Icons.Rounded.Nightlife
    "favorite" -> Icons.Rounded.Favorite
    "water_drop" -> Icons.Rounded.WaterDrop
    "bedtime" -> Icons.Rounded.Bedtime
    "fitness_center" -> Icons.Rounded.FitnessCenter
    "nights_stay" -> Icons.Rounded.NightsStay
    "nightlight" -> Icons.Rounded.NightsStay
    "graphic_eq" -> Icons.Rounded.GraphicEq
    "blur_on" -> Icons.Rounded.BlurOn
    "album" -> Icons.Rounded.Album
    "auto_awesome" -> Icons.Rounded.Explore
    "music_note" -> Icons.Rounded.MusicNote
    "piano" -> Icons.Rounded.Piano
    "whatshot" -> Icons.Rounded.Whatshot
    "queue_music" -> Icons.AutoMirrored.Rounded.QueueMusic
    "movie" -> Icons.Rounded.Movie
    else -> Icons.Rounded.GraphicEq
}
