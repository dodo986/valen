/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Whatshot
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.valen.core.ExploreGenre
import app.valen.core.HomeEngine
import app.valen.core.HomeMixKind
import app.valen.core.HomeMixRecipe
import app.valen.core.HomeMood
import app.valen.core.HomePulse
import app.valen.core.ProviderId
import app.valen.core.QuickAccessItem
import app.valen.core.Taste
import app.valen.core.Track
import app.valen.ui.components.Artwork
import app.valen.ui.components.ContentColumn
import app.valen.ui.components.FilterPill
import app.valen.ui.components.IconTap
import app.valen.ui.components.LiquidWait
import app.valen.ui.components.PlayingBars
import app.valen.ui.components.PlaylistCover
import app.valen.ui.components.PrimaryButton
import app.valen.ui.components.QuietButton
import app.valen.ui.components.SectionHeader
import app.valen.ui.components.ShelfCard
import app.valen.ui.components.Tag
import app.valen.ui.components.bleed
import app.valen.ui.components.cardTransform
import app.valen.ui.components.glyph
import app.valen.ui.components.pressScale
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.tap
import app.valen.ui.components.taped
import app.valen.ui.menu.playlistMenuOnRightClick
import app.valen.ui.menu.rememberPlaylistMenuOpener
import app.valen.ui.recap.listenedFor
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import app.valen.ui.theme.timeStyle
import app.valen.ui.typing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Horizontal filter pills with a single liquid sliding pill indicator across the rail. */
@Composable
fun HomeFilterRail(
    selected: HomeFilter,
    onSelect: (HomeFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    val chrome = LocalChrome.current
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current
    val scrollState = rememberScrollState()
    val bounds = remember { mutableStateMapOf<HomeFilter, Pair<Float, Float>>() }
    var viewportWidth by remember { mutableIntStateOf(0) }

    val pillLeft = remember { Animatable(0f) }
    val pillRight = remember { Animatable(0f) }
    val pillBulge = remember { Animatable(0f) }
    var restWidth by remember { mutableFloatStateOf(0f) }
    var initialized by remember { mutableStateOf(false) }

    val targetBounds = bounds[selected]
    LaunchedEffect(selected, targetBounds, reduced) {
        val (targetLeft, targetRight) = targetBounds ?: return@LaunchedEffect
        val targetWidth = (targetRight - targetLeft).coerceAtLeast(1f)
        restWidth = targetWidth
        if (!initialized || reduced) {
            initialized = true
            pillLeft.snapTo(targetLeft)
            pillRight.snapTo(targetRight)
            pillBulge.snapTo(0f)
            return@LaunchedEffect
        }
        val movingRight = targetLeft >= pillLeft.value
        coroutineScope {
            launch { pillLeft.animateTo(targetLeft, if (movingRight) Motion.liquidTrail() else Motion.liquidLead()) }
            launch { pillRight.animateTo(targetRight, if (movingRight) Motion.liquidLead() else Motion.liquidTrail()) }
            launch {
                delay(110L)
                pillBulge.snapTo(1f)
                pillBulge.animateTo(0f, Motion.jelly())
            }
            if (viewportWidth > 0) {
                launch {
                    val padPx = with(density) { chrome.gutter.toPx() }
                    val minScroll = (targetLeft - padPx).roundToInt().coerceAtLeast(0)
                    val maxScroll = (targetRight + padPx - viewportWidth).roundToInt().coerceIn(0, scrollState.maxValue)
                    val desired = when {
                        targetLeft - padPx < scrollState.value -> minScroll
                        targetRight + padPx > scrollState.value + viewportWidth -> maxScroll
                        else -> scrollState.value
                    }
                    if (desired != scrollState.value) {
                        scrollState.animateScrollTo(desired, Motion.standard())
                    }
                }
            }
        }
    }

    val primary = ValenColors.Primary
    val sheen = ValenColors.GlassSpecular.copy(alpha = 0.24f)
    ContentColumn(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .bleed(chrome.gutter)
                .onSizeChanged { viewportWidth = it.width }
                .horizontalScroll(scrollState),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Space.step2),
                modifier = Modifier
                    .padding(horizontal = chrome.gutter)
                    .drawBehind {
                        if (!initialized) return@drawBehind
                        val l = pillLeft.value
                        val r = pillRight.value
                        val w = (r - l).coerceAtLeast(1f)
                        val stretch = ((w - restWidth) / restWidth.coerceAtLeast(1f)).coerceIn(0f, 1.5f)
                        val baseH = 36.dp.toPx()
                        val h = (baseH * (1f - 0.11f * stretch.coerceAtMost(1f) + 0.045f * pillBulge.value))
                            .coerceIn(baseH * 0.72f, size.height)
                        val top = (size.height - h) / 2f
                        val cr = CornerRadius(h / 2f, h / 2f)
                        drawRoundRect(
                            color = primary,
                            topLeft = Offset(l, top),
                            size = Size(w, h),
                            cornerRadius = cr,
                        )
                        drawRoundRect(
                            brush = Brush.verticalGradient(
                                0f to sheen,
                                0.55f to Color.Transparent,
                                startY = top,
                                endY = top + h,
                            ),
                            topLeft = Offset(l, top),
                            size = Size(w, h),
                            cornerRadius = cr,
                        )
                    },
            ) {
                HomeFilter.entries.forEach { filter ->
                    HomeFilterChip(
                        label = filter.label,
                        selected = filter == selected,
                        compact = chrome.compact,
                        reduced = reduced,
                        onClick = { onSelect(filter) },
                        modifier = Modifier.onGloballyPositioned { coords ->
                            val x = coords.positionInParent().x
                            val next = x to (x + coords.size.width.toFloat())
                            if (bounds[filter] != next) bounds[filter] = next
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeFilterChip(
    label: String,
    selected: Boolean,
    compact: Boolean,
    reduced: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = rememberInteraction()
    val hovered = if (compact) false else source.collectIsHoveredAsState().value
    val fill by animateColorAsState(
        targetValue = when {
            selected -> Color.Transparent
            hovered -> ValenColors.FillStrong
            else -> ValenColors.Fill
        },
        animationSpec = Motion.press(),
        label = "homeChipFill",
    )
    val ink by animateColorAsState(
        targetValue = if (selected) ValenColors.OnPrimary else ValenColors.Text,
        animationSpec = Motion.standard(),
        label = "homeChipInk",
    )
    val lens = animateFloatAsState(
        targetValue = if (selected && !reduced) 1.04f else 1f,
        animationSpec = Motion.liquid(),
        label = "homeChipLens",
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(Layout.hitTarget)
            .pressScale(source)
            .clickable(interactionSource = source, indication = null, role = Role.Checkbox, onClick = onClick),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .height(36.dp)
                .clip(Radii.pillShape)
                .drawBehind {
                    val c = fill
                    if (c.alpha > 0.005f) {
                        val cr = CornerRadius(size.height / 2f, size.height / 2f)
                        drawRoundRect(color = c, cornerRadius = cr)
                    }
                }
                .padding(horizontal = Space.step4),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = ink,
                maxLines = 1,
                modifier = Modifier.graphicsLayer {
                    val s = lens.value
                    scaleX = s
                    scaleY = s
                },
            )
        }
    }
}

/**
 * Three covers fanned like pasted flyers on the wall. The front cover carries warm paper tape and
 * fans out slightly wider under a desktop pointer.
 */
@Composable
fun FannedPosters(
    urls: List<String>,
    coverSize: Dp,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val source = rememberInteraction()
    val spreadAnim = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(urls.firstOrNull(), reduced) {
        if (reduced) {
            spreadAnim.snapTo(1f)
        } else {
            spreadAnim.snapTo(0f)
            spreadAnim.animateTo(1f, tween(Motion.KineticMs + Motion.FanStepMs * 2, easing = Motion.Kinetic))
        }
    }
    val hovered = if (compact || reduced) false else source.collectIsHoveredAsState().value
    val hoverFan = animateFloatAsState(
        targetValue = if (hovered) 1f else 0f,
        animationSpec = Motion.lean(),
        label = "fannedHover",
    )
    val step = if (compact) 14.dp else 32.dp
    val totalW = coverSize + step * 2
    val totalH = coverSize + (if (compact) 12.dp else 20.dp)
    val slots = remember(urls) {
        listOf(
            urls.getOrNull(2),
            urls.getOrNull(1),
            urls.getOrNull(0),
        )
    }
    val angles = floatArrayOf(-8.5f, 7.5f, 1.4f)
    val shifts = floatArrayOf(-1f, 1f, 0f)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .then(if (compact) Modifier else Modifier.hoverable(source))
            .size(width = totalW, height = totalH),
    ) {
        slots.forEachIndexed { i, url ->
            val targetAngle = angles[i]
            val baseX = step * shifts[i]
            val mod = Modifier
                .size(coverSize)
                .graphicsLayer {
                    val p = spreadAnim.value
                    val h = hoverFan.value
                    val s = 1.08f - 0.08f * p
                    scaleX = s
                    scaleY = s
                    translationX = (baseX + (if (compact) 0.dp else 8.dp * shifts[i]) * h).toPx() * p
                    translationY = (if (i == 2) -2.dp - 3.dp * h else 4.dp).toPx() * p
                    rotationZ = (targetAngle + shifts[i] * 3f * h) * p
                    alpha = (p * 3f).coerceIn(0f, 1f)
                }
            if (url != null) {
                Artwork(
                    url = url,
                    shape = Radii.cardShape,
                    decodeSize = coverSize,
                    iconSize = if (compact) 20.dp else 36.dp,
                    modifier = if (i == 2) mod.taped("idle-fan-$url", already = true) else mod,
                )
            } else {
                val sleeveTone = when (i) {
                    0 -> ValenColors.Surface2
                    1 -> ValenColors.Container.copy(alpha = 0.65f)
                    else -> ValenColors.Container
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = mod
                        .then(if (i == 2) Modifier.taped("idle-fan-sleeve", already = true) else Modifier)
                        .clip(Radii.cardShape)
                        .background(sleeveTone)
                        .border(1.dp, ValenColors.Hairline, Radii.cardShape),
                ) {
                    if (i == 2) {
                        Tag(
                            ink = ValenColors.Primary,
                            mist = ValenColors.Primary,
                            initial = true,
                            animate = false,
                            modifier = Modifier.width(coverSize * 0.42f),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = null,
                            tint = ValenColors.Text3,
                            modifier = Modifier.size(coverSize * 0.34f),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Rich, alive idle hero when nothing is playing. Shows a personalized jump-back-in mix with
 * fanned flyers for existing listeners, or a welcoming starter launchpad for brand-new users.
 */
@Composable
fun WideIdleHero(
    hasTaste: Boolean,
    leadMix: HomeMixRecipe?,
    periodWord: String,
    buildingId: String?,
    connectedCount: Int,
    onPlayLead: () -> Unit,
    onSurprise: () -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val building = leadMix != null && buildingId == leadMix.id || buildingId == "surprise"
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = Space.step8),
        ) {
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(color = ValenColors.Text2)) {
                        append(if (hasTaste) "Ready for your $periodWord  ·  " else "One search  ·  ")
                    }
                    append(
                        when {
                            hasTaste -> leadMix?.seeds?.firstOrNull() ?: "Valen mix"
                            connectedCount == 0 -> "No account needed"
                            else -> "All three services"
                        },
                    )
                },
                style = MaterialTheme.typography.titleMedium,
                color = ValenColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(Space.step2))
            Text(
                text = if (hasTaste && leadMix != null) leadMix.title else "Press play on something new",
                style = MaterialTheme.typography.displaySmall,
                color = ValenColors.Text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(Space.step2))
            Text(
                text = if (hasTaste && leadMix != null) {
                    leadMix.subtitle
                } else {
                    "YouTube Music and SoundCloud play out of the box, or pick a mix below."
                },
                style = MaterialTheme.typography.bodyLarge,
                color = ValenColors.Text2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 520.dp),
            )
            Spacer(Modifier.height(Space.step6))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step2),
            ) {
                if (hasTaste) {
                    PrimaryButton(
                        label = if (building) "Making mix" else "Play mix",
                        icon = if (building) null else Icons.Rounded.PlayArrow,
                        enabled = !building,
                        onClick = onPlayLead,
                    )
                    QuietButton(
                        label = "Surprise me",
                        icon = Icons.Rounded.AutoAwesome,
                        enabled = !building,
                        onClick = onSurprise,
                    )
                    IconTap(
                        icon = Icons.Rounded.Search,
                        label = "Search every service",
                        onClick = onSearch,
                        tint = ValenColors.Text,
                    )
                } else {
                    PrimaryButton(
                        label = "Search every service",
                        icon = Icons.Rounded.Search,
                        onClick = onSearch,
                    )
                    QuietButton(
                        label = if (building) "Making mix" else "Start a mix",
                        icon = if (building) null else Icons.Rounded.AutoAwesome,
                        enabled = !building,
                        onClick = onPlayLead,
                    )
                }
                if (building) {
                    LiquidWait(modifier = Modifier.size(20.dp))
                }
            }
        }
        FannedPosters(
            urls = leadMix?.artworkUrls.orEmpty(),
            coverSize = 168.dp,
            compact = false,
        )
    }
}

/**
 * Compact phone idle hero card: raised [Radii.cardShape] poster card with subtle tonal accent
 * gradient, fanned flyers, and instant Play / Surprise / Search controls without GPU blur overhead.
 */
@Composable
fun PhoneIdleHero(
    hasTaste: Boolean,
    leadMix: HomeMixRecipe?,
    periodWord: String,
    buildingId: String?,
    onPlayLead: () -> Unit,
    onSurprise: () -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val building = (leadMix != null && buildingId == leadMix.id) || buildingId == "surprise"
    val surface = ValenColors.Surface
    val glow = ValenColors.Container.copy(alpha = 0.55f)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(Radii.cardShape)
            .background(
                Brush.linearGradient(
                    0f to surface,
                    0.65f to surface,
                    1f to glow,
                    start = Offset(0f, 360f),
                    end = Offset(720f, 0f),
                ),
            )
            .border(1.dp, ValenColors.Hairline, Radii.cardShape)
            .padding(Space.step4),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = Space.step3),
                ) {
                    Text(
                        text = buildAnnotatedString {
                            withStyle(SpanStyle(color = ValenColors.Text2)) {
                                append(if (hasTaste) "For your $periodWord  ·  " else "One search  ·  ")
                            }
                            append(if (hasTaste) leadMix?.seeds?.firstOrNull() ?: "Mix" else "All services")
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = ValenColors.Text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(Space.step1))
                    Text(
                        text = if (hasTaste && leadMix != null) leadMix.title else "Press play on something new",
                        style = MaterialTheme.typography.headlineMedium,
                        color = ValenColors.Text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(Space.step1))
                    Text(
                        text = if (hasTaste && leadMix != null) {
                            leadMix.subtitle
                        } else {
                            "Search or jump straight into a mix."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = ValenColors.Text2,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FannedPosters(
                    urls = leadMix?.artworkUrls.orEmpty(),
                    coverSize = 72.dp,
                    compact = true,
                )
            }
            Spacer(Modifier.height(Space.step4))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step2),
            ) {
                if (hasTaste) {
                    PrimaryButton(
                        label = if (building) "Making" else "Play mix",
                        icon = if (building) null else Icons.Rounded.PlayArrow,
                        small = true,
                        enabled = !building,
                        onClick = onPlayLead,
                    )
                    QuietButton(
                        label = "Surprise me",
                        icon = Icons.Rounded.AutoAwesome,
                        small = true,
                        enabled = !building,
                        onClick = onSurprise,
                    )
                    Spacer(Modifier.weight(1f))
                    if (building) {
                        LiquidWait(modifier = Modifier.size(18.dp))
                    } else {
                        IconTap(
                            icon = Icons.Rounded.Search,
                            label = "Search every service",
                            onClick = onSearch,
                            tint = ValenColors.Text,
                        )
                    }
                } else {
                    PrimaryButton(
                        label = "Search",
                        icon = Icons.Rounded.Search,
                        small = true,
                        onClick = onSearch,
                    )
                    QuietButton(
                        label = if (building) "Making" else "Start a mix",
                        icon = if (building) null else Icons.Rounded.AutoAwesome,
                        small = true,
                        enabled = !building,
                        onClick = onPlayLead,
                    )
                    if (building) {
                        Spacer(Modifier.weight(1f))
                        LiquidWait(modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

/**
 * Responsive 2 / 3 / 4-column quick-access grid using plain rows and columns (zero nested lazy
 * subcomposition) with cover-flush [Radii.rowShape] tiles.
 */
@Composable
fun HomeQuickGrid(
    items: List<QuickAccessItem>,
    rail: Boolean,
    activeSourceName: String?,
    isPlaying: Boolean,
    buildingId: String?,
    onClick: (QuickAccessItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val compact = LocalChrome.current.compact
    val cols = when {
        compact -> 2
        rail -> 3
        else -> 4
    }
    val visible = items.take(cols * 2)
    val rows = remember(visible, cols) { visible.chunked(cols) }
    Column(
        verticalArrangement = Arrangement.spacedBy(Space.step2),
        modifier = modifier.fillMaxWidth(),
    ) {
        rows.forEach { row ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(Space.step2),
                modifier = Modifier.fillMaxWidth(),
            ) {
                row.forEach { item ->
                    val active = when (item) {
                        is QuickAccessItem.SavedPlaylist -> activeSourceName != null && item.playlist.name == activeSourceName
                        is QuickAccessItem.AccountPlaylist -> activeSourceName != null && item.ref.name == activeSourceName
                        is QuickAccessItem.Mix -> activeSourceName != null && item.recipe.title == activeSourceName
                        else -> false
                    }
                    val building = item is QuickAccessItem.Mix && buildingId == item.recipe.id
                    QuickAccessTile(
                        item = item,
                        compact = compact,
                        active = active,
                        playing = isPlaying && active,
                        building = building,
                        onClick = { onClick(item) },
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

@Composable
private fun QuickAccessTile(
    item: QuickAccessItem,
    compact: Boolean,
    active: Boolean,
    playing: Boolean,
    building: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tileHeight = if (compact) 56.dp else 60.dp
    val rest = if (active) ValenColors.Container.copy(alpha = 0.72f) else ValenColors.Surface
    val title = when (item) {
        is QuickAccessItem.SavedPlaylist -> item.playlist.name
        is QuickAccessItem.AccountPlaylist -> item.ref.name
        is QuickAccessItem.Mix -> item.recipe.title
        is QuickAccessItem.Artist -> item.name
        is QuickAccessItem.Action -> item.title
    }
    val subtitle = when (item) {
        is QuickAccessItem.Action -> item.subtitle
        is QuickAccessItem.Mix -> item.recipe.seeds.firstOrNull() ?: "Mix"
        is QuickAccessItem.Artist -> "Artist"
        else -> null
    }
    val menuMod = when (item) {
        is QuickAccessItem.SavedPlaylist -> Modifier
            .playlistMenuOnRightClick(item.playlist)
            .tap(
                onClick = onClick,
                shape = Radii.rowShape,
                rest = rest,
                onLongClick = rememberPlaylistMenuOpener(item.playlist),
            )
        is QuickAccessItem.AccountPlaylist -> Modifier
            .playlistMenuOnRightClick(item.ref)
            .tap(
                onClick = onClick,
                shape = Radii.rowShape,
                rest = rest,
                onLongClick = rememberPlaylistMenuOpener(item.ref),
            )
        else -> Modifier.tap(onClick = onClick, shape = Radii.rowShape, rest = rest)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .height(tileHeight)
            .then(menuMod),
    ) {
        when (item) {
            is QuickAccessItem.SavedPlaylist -> PlaylistCover(
                playlist = item.playlist,
                size = tileHeight,
                shape = RectangleShape,
                iconSize = 22.dp,
            )
            is QuickAccessItem.AccountPlaylist -> Artwork(
                url = item.ref.artworkUrl,
                shape = RectangleShape,
                decodeSize = tileHeight,
                iconSize = 22.dp,
                modifier = Modifier.size(tileHeight),
            )
            is QuickAccessItem.Mix -> MixThumbnail(recipe = item.recipe, size = tileHeight)
            is QuickAccessItem.Artist -> Artwork(
                url = item.artworkUrl,
                shape = RectangleShape,
                decodeSize = tileHeight,
                iconSize = 22.dp,
                modifier = Modifier.size(tileHeight),
            )
            is QuickAccessItem.Action -> Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(tileHeight)
                    .background(ValenColors.Container),
            ) {
                Icon(
                    imageVector = when (item.actionId) {
                        "new-mix" -> Icons.Rounded.AutoAwesome
                        "import" -> Icons.Rounded.LibraryAdd
                        else -> Icons.Rounded.Search
                    },
                    contentDescription = null,
                    tint = ValenColors.Primary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = Space.step3),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = ValenColors.Text,
                maxLines = if (compact || subtitle == null) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!compact && subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Text2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (building) {
            LiquidWait(modifier = Modifier.padding(end = Space.step3).size(16.dp))
        } else if (active) {
            PlayingBars(
                playing = playing,
                tint = ValenColors.Primary,
                modifier = Modifier.padding(end = Space.step3),
            )
        }
    }
}

@Composable
private fun MixThumbnail(recipe: HomeMixRecipe, size: Dp) {
    val urls = recipe.artworkUrls
    when {
        urls.size >= 4 -> Column(modifier = Modifier.size(size).background(ValenColors.Skeleton)) {
            for (r in 0..1) {
                Row(Modifier.weight(1f)) {
                    for (c in 0..1) {
                        Artwork(
                            url = urls[r * 2 + c],
                            shape = RectangleShape,
                            decodeSize = size / 2,
                            iconSize = 12.dp,
                            modifier = Modifier.weight(1f).fillMaxSize(),
                        )
                    }
                }
            }
        }
        urls.isNotEmpty() -> Artwork(
            url = urls.first(),
            shape = RectangleShape,
            decodeSize = size,
            iconSize = 22.dp,
            modifier = Modifier.size(size),
        )
        else -> Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(size).background(ValenColors.Container),
        ) {
            Tag(
                ink = ValenColors.Primary,
                mist = ValenColors.Primary,
                initial = true,
                animate = false,
                modifier = Modifier.width(size * 0.44f),
            )
        }
    }
}

/**
 * Bento widget strip: Listening Pulse (or Tune your taste for new listeners), Mood Tuner, and
 * Quick Studio. Horizontal peekable shelf on phone; uniform-height row on desktop.
 */
@Composable
fun HomeWidgetsStrip(
    pulse: HomePulse?,
    moods: List<HomeMood>,
    favouriteArtists: List<String>,
    showTasteStarter: Boolean,
    buildingId: String?,
    soundLabel: String,
    soundActive: Boolean,
    todayEpochDay: Long,
    onOpenProfile: () -> Unit,
    onToggleStarterArtist: (String) -> Unit,
    onPickMood: (HomeMood) -> Unit,
    onOpenSound: () -> Unit,
    onOpenMix: () -> Unit,
    onOpenImport: () -> Unit,
    modifier: Modifier = Modifier,
    followedByService: Map<ProviderId, List<String>> = emptyMap(),
    connectedServices: Set<ProviderId> = emptySet(),
    availableServices: List<ProviderId> = listOf(ProviderId.SPOTIFY, ProviderId.YOUTUBE_MUSIC, ProviderId.SOUNDCLOUD),
    loadingFollows: ProviderId? = null,
    onLoadFollows: (ProviderId) -> Unit = {},
    onConnectService: (ProviderId) -> Unit = {},
    onSearchArtists: suspend (String) -> List<String> = { emptyList() },
) {
    val chrome = LocalChrome.current
    val showPulse = pulse != null && pulse.totalPlays > 0 && !showTasteStarter
    val cardHeight = 276.dp

    if (chrome.compact) {
        val leadWidth by animateDpAsState(
            targetValue = if (showPulse) 296.dp else 316.dp,
            animationSpec = Motion.liquid(),
            label = "leadWidgetWidth",
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(Space.step3),
            contentPadding = PaddingValues(horizontal = chrome.gutter),
            modifier = modifier
                .fillMaxWidth()
                .bleed(chrome.gutter),
        ) {
            item(key = "w-lead") {
                LeadingHomeWidgetSlot(
                    showPulse = showPulse,
                    pulse = pulse,
                    favouriteArtists = favouriteArtists,
                    todayEpochDay = todayEpochDay,
                    followedByService = followedByService,
                    connectedServices = connectedServices,
                    availableServices = availableServices,
                    loadingFollows = loadingFollows,
                    onOpenProfile = onOpenProfile,
                    onToggleStarterArtist = onToggleStarterArtist,
                    onLoadFollows = onLoadFollows,
                    onConnectService = onConnectService,
                    onSearchArtists = onSearchArtists,
                    modifier = Modifier.width(leadWidth).height(cardHeight),
                )
            }
            item(key = "w-mood") {
                MoodTunerWidget(
                    moods = moods,
                    buildingId = buildingId,
                    onPick = onPickMood,
                    modifier = Modifier.width(296.dp).height(cardHeight),
                )
            }
            item(key = "w-studio") {
                QuickStudioWidget(
                    soundLabel = soundLabel,
                    soundActive = soundActive,
                    onSound = onOpenSound,
                    onMix = onOpenMix,
                    onImport = onOpenImport,
                    modifier = Modifier.width(280.dp).height(cardHeight),
                )
            }
        }
    } else {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Space.step3),
            modifier = modifier.fillMaxWidth(),
        ) {
            LeadingHomeWidgetSlot(
                showPulse = showPulse,
                pulse = pulse,
                favouriteArtists = favouriteArtists,
                todayEpochDay = todayEpochDay,
                followedByService = followedByService,
                connectedServices = connectedServices,
                availableServices = availableServices,
                loadingFollows = loadingFollows,
                onOpenProfile = onOpenProfile,
                onToggleStarterArtist = onToggleStarterArtist,
                onLoadFollows = onLoadFollows,
                onConnectService = onConnectService,
                onSearchArtists = onSearchArtists,
                modifier = Modifier.weight(1f).height(cardHeight),
            )
            MoodTunerWidget(
                moods = moods,
                buildingId = buildingId,
                onPick = onPickMood,
                modifier = Modifier.weight(1f).height(cardHeight),
            )
            QuickStudioWidget(
                soundLabel = soundLabel,
                soundActive = soundActive,
                onSound = onOpenSound,
                onMix = onOpenMix,
                onImport = onOpenImport,
                modifier = Modifier.weight(1f).height(cardHeight),
            )
        }
    }
}

@Composable
private fun LeadingHomeWidgetSlot(
    showPulse: Boolean,
    pulse: HomePulse?,
    favouriteArtists: List<String>,
    todayEpochDay: Long,
    followedByService: Map<ProviderId, List<String>>,
    connectedServices: Set<ProviderId>,
    availableServices: List<ProviderId>,
    loadingFollows: ProviderId?,
    onOpenProfile: () -> Unit,
    onToggleStarterArtist: (String) -> Unit,
    onLoadFollows: (ProviderId) -> Unit,
    onConnectService: (ProviderId) -> Unit,
    onSearchArtists: suspend (String) -> List<String>,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    AnimatedContent(
        targetState = showPulse && pulse != null,
        transitionSpec = {
            if (reduced) {
                fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
            } else {
                (fadeIn(Motion.enter()) + scaleIn(Motion.enter(), initialScale = 0.96f)) togetherWith
                    (fadeOut(Motion.exit()) + scaleOut(Motion.exit(), targetScale = 0.96f))
            } using SizeTransform(clip = false) { _, _ -> Motion.liquid() }
        },
        label = "leadingHomeWidget",
        modifier = modifier,
    ) { pulseVisible ->
        if (pulseVisible && pulse != null) {
            ListeningPulseWidget(
                pulse = pulse,
                todayEpochDay = todayEpochDay,
                onOpenProfile = onOpenProfile,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            TasteStarterWidget(
                picked = favouriteArtists,
                onToggle = onToggleStarterArtist,
                followedByService = followedByService,
                connectedServices = connectedServices,
                availableServices = availableServices,
                loadingFollows = loadingFollows,
                onLoadFollows = onLoadFollows,
                onConnectService = onConnectService,
                onSearchArtists = onSearchArtists,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** 7-day listening pulse with staggered paint bars, streak pill, and top artist note. */
@Composable
fun ListeningPulseWidget(
    pulse: HomePulse,
    todayEpochDay: Long,
    onOpenProfile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val grow = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(pulse.last7Days, reduced) {
        if (reduced) {
            grow.snapTo(1f)
        } else {
            grow.snapTo(0f)
            grow.animateTo(1f, tween(Motion.PulseBarMs, easing = Motion.Enter))
        }
    }
    val primary = ValenColors.Primary
    val pastBar = ValenColors.Container
    val emptyBar = ValenColors.FillStrong
    val maxDay = (pulse.last7Days.maxOrNull() ?: 0L).coerceAtLeast(1L)
    val dayLetters = remember(todayEpochDay) {
        // 1970-01-01 was a Thursday (index 3 in Mon=0..Sun=6).
        val letters = arrayOf("M", "T", "W", "T", "F", "S", "S")
        (6 downTo 0).map { offset ->
            val dow = Math.floorMod(todayEpochDay - offset + 3L, 7L).toInt()
            letters[dow]
        }
    }

    Column(
        modifier = modifier
            .tap(onClick = onOpenProfile, shape = Radii.cardShape, rest = ValenColors.Surface)
            .padding(Space.step4),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "Your pulse",
                style = MaterialTheme.typography.headlineSmall,
                color = ValenColors.Text,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            if (pulse.streakDays >= 2) {
                Text(
                    text = "${pulse.streakDays}d streak",
                    style = timeStyle().copy(color = ValenColors.OnContainer),
                    modifier = Modifier
                        .clip(Radii.pillShape)
                        .background(ValenColors.Container)
                        .padding(horizontal = Space.step2, vertical = 3.dp),
                )
            }
        }
        Spacer(Modifier.height(Space.step1))
        Text(
            text = if (pulse.weekMs >= 60_000L) listenedFor(pulse.weekMs) else "${pulse.totalPlays} plays",
            style = MaterialTheme.typography.headlineLarge.copy(fontFeatureSettings = "tnum"),
            color = primary,
            maxLines = 1,
        )
        Text(
            text = pulse.topArtist?.let { "this week  ·  $it on top" } ?: "this week in Valen",
            style = MaterialTheme.typography.bodySmall,
            color = ValenColors.Text2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.weight(1f))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
        ) {
            val count = 7
            val gap = 8.dp.toPx()
            val slotW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(4f)
            val barW = minOf(slotW, 14.dp.toPx())
            val minH = 6.dp.toPx()
            val p = grow.value
            val totalTime = Motion.PulseBarMs.toFloat()
            val stagger = Motion.PulseBarStaggerMs.toFloat()
            val barDur = (totalTime - stagger * 6f).coerceAtLeast(120f)
            for (i in 0 until count) {
                val local = (((p * totalTime) - i * stagger) / barDur).coerceIn(0f, 1f)
                val eased = Motion.Enter.transform(local)
                val ratio = (pulse.last7Days.getOrElse(i) { 0L }.toFloat() / maxDay).coerceIn(0f, 1f)
                val h = minH + (size.height - minH) * ratio * eased
                val x = i * (slotW + gap) + (slotW - barW) / 2f
                val y = size.height - h
                val isToday = i == count - 1
                val color = when {
                    ratio <= 0f -> emptyBar
                    isToday -> primary
                    else -> pastBar
                }
                val r = barW / 2f
                drawRoundRect(
                    color = color,
                    topLeft = Offset(x, y),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(r, r),
                )
            }
        }
        Spacer(Modifier.height(Space.step1))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            dayLetters.forEachIndexed { i, letter ->
                Text(
                    text = letter,
                    style = timeStyle(),
                    color = if (i == 6) ValenColors.Text else ValenColors.Text3,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/**
 * Interactive taste builder card: live artist search across services, followed-account filters
 * for Spotify / YouTube Music / SoundCloud, and a vertically scrollable chip picker.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TasteStarterWidget(
    picked: List<String>,
    onToggle: (String) -> Unit,
    modifier: Modifier = Modifier,
    followedByService: Map<ProviderId, List<String>> = emptyMap(),
    connectedServices: Set<ProviderId> = emptySet(),
    availableServices: List<ProviderId> = listOf(ProviderId.SPOTIFY, ProviderId.YOUTUBE_MUSIC, ProviderId.SOUNDCLOUD),
    loadingFollows: ProviderId? = null,
    onLoadFollows: (ProviderId) -> Unit = {},
    onConnectService: (ProviderId) -> Unit = {},
    onSearchArtists: suspend (String) -> List<String> = { emptyList() },
) {
    var query by remember { mutableStateOf("") }
    var remoteMatches by remember { mutableStateOf<List<String>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var selectedService by remember { mutableStateOf<ProviderId?>(null) }
    var pendingFollow by remember { mutableStateOf<ProviderId?>(null) }

    val focusManager = LocalFocusManager.current
    val searchSource = remember { MutableInteractionSource() }
    val searchFocused by searchSource.collectIsFocusedAsState()
    val listScroll = rememberScrollState()

    LaunchedEffect(connectedServices, pendingFollow) {
        val pending = pendingFollow
        if (pending != null && pending in connectedServices) {
            pendingFollow = null
            selectedService = pending
            if (pending !in followedByService) {
                onLoadFollows(pending)
            }
        }
        val active = selectedService
        if (active != null && active !in connectedServices) {
            selectedService = null
        }
    }

    LaunchedEffect(query) {
        val cleaned = query.trim()
        if (cleaned.isEmpty()) {
            remoteMatches = emptyList()
            searching = false
            return@LaunchedEffect
        }
        searching = true
        try {
            delay(300L)
            val hits = try {
                onSearchArtists(cleaned)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            if (query.trim() == cleaned) {
                remoteMatches = hits
            }
        } finally {
            if (query.trim() == cleaned) {
                searching = false
            }
        }
    }

    LaunchedEffect(selectedService, query.isBlank()) {
        if (listScroll.value > 0) listScroll.scrollTo(0)
    }

    val pickedKeys = remember(picked) { picked.mapTo(HashSet()) { Taste.artistKey(it) } }
    val displayed = remember(picked, query, remoteMatches, followedByService, selectedService) {
        val trimmed = query.trim()
        if (trimmed.isNotEmpty()) {
            val needle = trimmed.lowercase()
            val activeFollows = selectedService?.let { followedByService[it].orEmpty() }.orEmpty()
            val allFollows = followedByService.values.flatten()
            val localMatches = (picked + activeFollows + allFollows + HomeEngine.StarterArtists)
                .distinctBy { Taste.artistKey(it) }
                .filter { needle in it.lowercase() }
            (localMatches + remoteMatches).distinctBy { Taste.artistKey(it) }
        } else {
            val active = selectedService
            if (active != null) {
                followedByService[active].orEmpty().distinctBy { Taste.artistKey(it) }
            } else {
                (picked + HomeEngine.StarterArtists).distinctBy { Taste.artistKey(it) }
            }
        }
    }

    val activeService = selectedService
    val serviceLoading = activeService != null && loadingFollows == activeService
    val subtitle = when {
        query.isNotBlank() && searching -> "Searching artists..."
        query.isNotBlank() && displayed.isEmpty() -> "No matching artists"
        query.isNotBlank() -> "${displayed.size} match${if (displayed.size == 1) "" else "es"} · tap to add"
        activeService != null && serviceLoading -> "Loading ${activeService.short} follows..."
        activeService != null && displayed.isEmpty() -> "No followed accounts found on ${activeService.short}"
        activeService != null -> "${activeService.short} follows · ${displayed.size}"
        picked.isEmpty() -> "Pick artists to shape your mixes"
        else -> "${picked.size} selected · mixes updated"
    }

    Column(
        modifier = modifier
            .clip(Radii.cardShape)
            .background(ValenColors.Surface)
            .padding(Space.step4),
    ) {
        Text(
            text = "Tune your taste",
            style = MaterialTheme.typography.headlineSmall,
            color = ValenColors.Text,
            maxLines = 1,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = ValenColors.Text2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(Space.step2))

        val searchBorder by animateColorAsState(
            targetValue = if (searchFocused) ValenColors.Primary.copy(alpha = 0.55f) else Color.Transparent,
            animationSpec = Motion.standard(),
            label = "tasteSearchBorder",
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.step2),
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .clip(Radii.pillShape)
                .background(ValenColors.Fill)
                .border(1.dp, searchBorder, Radii.pillShape)
                .padding(horizontal = Space.step3),
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = if (searchFocused) ValenColors.Primary else ValenColors.Text3,
                modifier = Modifier.size(16.dp),
            )
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier.weight(1f),
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = "Search artists...",
                        style = MaterialTheme.typography.bodySmall,
                        color = ValenColors.Text3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    interactionSource = searchSource,
                    textStyle = MaterialTheme.typography.bodySmall.copy(color = ValenColors.Text),
                    cursorBrush = SolidColor(ValenColors.Primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                    modifier = Modifier.fillMaxWidth().typing(),
                )
            }
            if (searching) {
                LiquidWait(modifier = Modifier.size(14.dp))
            }
            if (query.isNotEmpty()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { query = "" }
                        .semantics { contentDescription = "Clear artist search" },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = null,
                        tint = ValenColors.Text2,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }

        if (availableServices.isNotEmpty()) {
            Spacer(Modifier.height(Space.step2))
            Row(
                horizontalArrangement = Arrangement.spacedBy(Space.step2),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
            ) {
                availableServices.forEach { provider ->
                    val connected = provider in connectedServices
                    val active = selectedService == provider
                    val loading = loadingFollows == provider
                    FollowedServiceChip(
                        provider = provider,
                        connected = connected,
                        active = active,
                        loading = loading,
                        onClick = {
                            if (connected) {
                                if (selectedService == provider) {
                                    selectedService = null
                                } else {
                                    selectedService = provider
                                    if (provider !in followedByService) {
                                        onLoadFollows(provider)
                                    }
                                }
                            } else {
                                pendingFollow = provider
                                onConnectService(provider)
                            }
                        },
                    )
                }
            }
        }

        Spacer(Modifier.height(Space.step2))
        val thumbColor = ValenColors.Text3.copy(alpha = 0.45f)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .drawWithContent {
                    drawContent()
                    val max = listScroll.maxValue
                    if (displayed.isNotEmpty() && max > 0) {
                        val viewport = size.height
                        val total = viewport + max
                        val thumbH = (viewport * (viewport / total)).coerceAtLeast(24.dp.toPx()).coerceAtMost(viewport)
                        val frac = (listScroll.value.toFloat() / max.toFloat()).coerceIn(0f, 1f)
                        val topY = frac * (viewport - thumbH)
                        val thumbW = 3.dp.toPx()
                        drawRoundRect(
                            color = thumbColor,
                            topLeft = Offset(size.width - thumbW, topY),
                            size = Size(thumbW, thumbH),
                            cornerRadius = CornerRadius(thumbW / 2f, thumbW / 2f),
                        )
                    }
                },
        ) {
            if (displayed.isEmpty()) {
                Box(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier.fillMaxSize().padding(vertical = Space.step2),
                ) {
                    Text(
                        text = when {
                            searching || serviceLoading -> "Fetching artists..."
                            activeService != null -> "No followed artists found on ${activeService.short}."
                            else -> "Try another artist name."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = ValenColors.Text3,
                    )
                }
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Space.step1),
                    verticalArrangement = Arrangement.spacedBy(Space.step1),
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(listScroll)
                        .padding(end = Space.step2),
                ) {
                    displayed.forEach { artist ->
                        val selected = Taste.artistKey(artist) in pickedKeys
                        TastePickChip(
                            label = artist,
                            selected = selected,
                            onClick = { onToggle(artist) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FollowedServiceChip(
    provider: ProviderId,
    connected: Boolean,
    active: Boolean,
    loading: Boolean,
    onClick: () -> Unit,
) {
    val fill by animateColorAsState(
        targetValue = if (active) ValenColors.Primary else ValenColors.Fill,
        animationSpec = Motion.standard(),
        label = "followServiceFill",
    )
    val ink by animateColorAsState(
        targetValue = when {
            active -> ValenColors.OnPrimary
            connected -> ValenColors.Text
            else -> ValenColors.Text3
        },
        animationSpec = Motion.standard(),
        label = "followServiceInk",
    )
    val source = rememberInteraction()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.step1),
        modifier = Modifier
            .height(30.dp)
            .pressScale(source)
            .tap(onClick = onClick, shape = Radii.pillShape, rest = fill, role = Role.Checkbox, source = source)
            .padding(horizontal = Space.step3),
    ) {
        if (loading) {
            LiquidWait(modifier = Modifier.size(13.dp))
        } else {
            Icon(
                imageVector = provider.glyph(),
                contentDescription = null,
                tint = ink,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text = provider.short,
            style = MaterialTheme.typography.labelMedium,
            color = ink,
            maxLines = 1,
        )
    }
}

@Composable
private fun TastePickChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val reduced = LocalReducedMotion.current
    val fill by animateColorAsState(
        targetValue = if (selected) ValenColors.Primary else ValenColors.Surface2,
        animationSpec = Motion.standard(),
        label = "tastePickFill",
    )
    val ink by animateColorAsState(
        targetValue = if (selected) ValenColors.OnPrimary else ValenColors.Text,
        animationSpec = Motion.standard(),
        label = "tastePickInk",
    )
    val jump = remember { Animatable(1f) }
    val first = remember { booleanArrayOf(true) }
    LaunchedEffect(selected) {
        if (first[0]) { first[0] = false; return@LaunchedEffect }
        if (!reduced) {
            jump.snapTo(if (selected) 1.12f else 0.92f)
            jump.animateTo(1f, Motion.squish())
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.step1),
        modifier = Modifier
            .graphicsLayer { scaleX = jump.value; scaleY = jump.value }
            .height(32.dp)
            .tap(onClick = onClick, shape = Radii.pillShape, rest = fill, role = Role.Checkbox)
            .padding(start = Space.step2 + 2.dp, end = Space.step3),
    ) {
        Icon(
            imageVector = if (selected) Icons.Rounded.Check else Icons.Rounded.Add,
            contentDescription = null,
            tint = ink,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 2×2 tactile mood pills that build and play a matching queue in one tap. */
@Composable
fun MoodTunerWidget(
    moods: List<HomeMood>,
    buildingId: String?,
    onPick: (HomeMood) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(Radii.cardShape)
            .background(ValenColors.Surface)
            .padding(Space.step4),
    ) {
        Text(
            text = "Set the mood",
            style = MaterialTheme.typography.headlineSmall,
            color = ValenColors.Text,
            maxLines = 1,
        )
        Text(
            text = "One-tap mixes for right now",
            style = MaterialTheme.typography.bodySmall,
            color = ValenColors.Text2,
            maxLines = 1,
        )
        Spacer(Modifier.height(Space.step3))
        val rows = remember(moods) { moods.take(4).chunked(2) }
        Column(
            verticalArrangement = Arrangement.spacedBy(Space.step2),
            modifier = Modifier.weight(1f),
        ) {
            rows.forEach { pair ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Space.step2),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    pair.forEach { mood ->
                        val building = buildingId == mood.id
                        val rest = if (building) ValenColors.Container else ValenColors.Surface2
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Space.step2),
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .tap(onClick = { onPick(mood) }, shape = Radii.rowShape, rest = rest)
                                .padding(horizontal = Space.step3),
                        ) {
                            if (building) {
                                LiquidWait(modifier = Modifier.size(18.dp))
                            } else {
                                Icon(
                                    imageVector = iconForKey(mood.iconKey),
                                    contentDescription = null,
                                    tint = ValenColors.Primary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = mood.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = ValenColors.Text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = mood.subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ValenColors.Text3,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Valen-exclusive studio shortcuts: live Sound notebook preset, New smart mix, Import. */
@Composable
fun QuickStudioWidget(
    soundLabel: String,
    soundActive: Boolean,
    onSound: () -> Unit,
    onMix: () -> Unit,
    onImport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(Radii.cardShape)
            .background(ValenColors.Surface)
            .padding(vertical = Space.step3),
    ) {
        Text(
            text = "Make it yours",
            style = MaterialTheme.typography.headlineSmall,
            color = ValenColors.Text,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = Space.step4),
        )
        Spacer(Modifier.height(Space.step2))
        StudioRow(
            icon = Icons.Rounded.Tune,
            title = "Sound notebook",
            detail = soundLabel,
            accent = soundActive,
            onClick = onSound,
            modifier = Modifier.weight(1f),
        )
        Box(Modifier.fillMaxWidth().padding(horizontal = Space.step4).height(1.dp).background(ValenColors.Hairline))
        StudioRow(
            icon = Icons.Rounded.AutoAwesome,
            title = "New smart mix",
            detail = "Build by seeds & discovery",
            accent = false,
            onClick = onMix,
            modifier = Modifier.weight(1f),
        )
        Box(Modifier.fillMaxWidth().padding(horizontal = Space.step4).height(1.dp).background(ValenColors.Hairline))
        StudioRow(
            icon = Icons.Rounded.LibraryAdd,
            title = "Import playlists",
            detail = "Spotify, YouTube Music, SoundCloud",
            accent = false,
            onClick = onImport,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun StudioRow(
    icon: ImageVector,
    title: String,
    detail: String,
    accent: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.step3),
        modifier = modifier
            .fillMaxWidth()
            .tap(onClick = onClick)
            .padding(horizontal = Space.step4),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (accent) ValenColors.Primary else ValenColors.Text2,
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = ValenColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = if (accent) ValenColors.Primary else ValenColors.Text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = ValenColors.Text3,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** "Made for you" shelf of Daily Mixes, Discovery Mix, and Time-of-Day Mix. */
@Composable
fun DailyMixShelf(
    mixes: List<HomeMixRecipe>,
    buildingId: String?,
    onPlay: (HomeMixRecipe) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (mixes.isEmpty()) return
    val chrome = LocalChrome.current
    val cardSize = if (chrome.compact) 156.dp else 184.dp
    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(title = "Made for you")
        Spacer(Modifier.height(Space.step2))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(Space.step4),
            contentPadding = PaddingValues(horizontal = chrome.gutter),
            modifier = Modifier
                .fillMaxWidth()
                .bleed(chrome.gutter),
        ) {
            items(mixes, key = { it.id }) { recipe ->
                DailyMixCard(
                    recipe = recipe,
                    size = cardSize,
                    building = buildingId == recipe.id,
                    onClick = { onPlay(recipe) },
                )
            }
        }
    }
}

@Composable
private fun DailyMixCard(
    recipe: HomeMixRecipe,
    size: Dp,
    building: Boolean,
    onClick: () -> Unit,
) {
    val source = rememberInteraction()
    Column(
        modifier = Modifier
            .width(size)
            .cardTransform(seed = recipe.id.hashCode(), source = source)
            .tap(
                onClick = onClick,
                shape = Radii.cardShape,
                source = source,
                rest = ValenColors.Background,
            ),
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(Radii.cardShape)
                .background(ValenColors.Container),
        ) {
            MixThumbnail(recipe = recipe, size = size)
            // Dark scrim at bottom edge so the street-layer stamp reads over any cover.
            Spacer(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(size * 0.42f)
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.86f),
                        ),
                    ),
            )
            // Street-layer stamp at bottom edge + Primary accent stripe.
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Space.step3, vertical = Space.step2),
                ) {
                    Text(
                        text = when (recipe.kind) {
                            HomeMixKind.Daily -> "Daily mix"
                            HomeMixKind.Discovery -> "Discovery"
                            HomeMixKind.TimeOfDay -> recipe.title
                            else -> recipe.title
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = ValenColors.Text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    val badge = recipe.number
                    if (badge != null) {
                        Text(
                            text = badge,
                            style = timeStyle().copy(color = ValenColors.OnPrimary),
                            modifier = Modifier
                                .clip(Radii.pillShape)
                                .background(ValenColors.Primary)
                                .padding(horizontal = Space.step2, vertical = 2.dp),
                        )
                    } else {
                        Icon(
                            imageVector = if (recipe.kind == HomeMixKind.Discovery) Icons.Rounded.AutoAwesome else Icons.Rounded.NightsStay,
                            contentDescription = null,
                            tint = ValenColors.Primary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                Spacer(
                    Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(ValenColors.Primary),
                )
            }
            if (building) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(Space.step2)
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(ValenColors.CoverScrim),
                ) {
                    LiquidWait(modifier = Modifier.size(16.dp))
                }
            }
        }
        Spacer(Modifier.height(Space.step3))
        Text(
            text = recipe.title,
            style = MaterialTheme.typography.titleMedium,
            color = ValenColors.Text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = Space.step1),
        )
        Text(
            text = recipe.subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = ValenColors.Text2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = Space.step1, end = Space.step1, bottom = Space.step2),
        )
    }
}

/** "Mixes for you": tall editorial artist mix posters with full-bleed backdrop, pasted cover, and play button. */
@Composable
fun FeaturedMixShelf(
    mixes: List<HomeMixRecipe>,
    buildingId: String?,
    onPlay: (HomeMixRecipe) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (mixes.isEmpty()) return
    val chrome = LocalChrome.current
    val width = if (chrome.compact) 256.dp else 300.dp
    val height = if (chrome.compact) 284.dp else 332.dp
    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(title = "Mixes for you")
        Spacer(Modifier.height(Space.step2))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(Space.step4),
            contentPadding = PaddingValues(horizontal = chrome.gutter),
            modifier = Modifier
                .fillMaxWidth()
                .bleed(chrome.gutter),
        ) {
            items(mixes, key = { it.id }) { recipe ->
                FeaturedMixPoster(
                    recipe = recipe,
                    width = width,
                    height = height,
                    building = buildingId == recipe.id,
                    onClick = { onPlay(recipe) },
                )
            }
        }
    }
}

@Composable
private fun FeaturedMixPoster(
    recipe: HomeMixRecipe,
    width: Dp,
    height: Dp,
    building: Boolean,
    onClick: () -> Unit,
) {
    val source = rememberInteraction()
    val coverUrl = recipe.artworkUrls.firstOrNull()
    Box(
        modifier = Modifier
            .size(width = width, height = height)
            .cardTransform(seed = recipe.id.hashCode(), source = source)
            .tap(onClick = onClick, shape = Radii.cardShape, source = source, rest = ValenColors.Surface)
            .border(1.dp, ValenColors.Hairline, Radii.cardShape),
    ) {
        if (coverUrl != null) {
            Artwork(
                url = coverUrl,
                shape = RectangleShape,
                decodeSize = width,
                iconSize = 48.dp,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxSize().background(ValenColors.Container),
            ) {
                Tag(
                    ink = ValenColors.Primary.copy(alpha = 0.28f),
                    mist = ValenColors.Primary.copy(alpha = 0.16f),
                    initial = true,
                    animate = false,
                    modifier = Modifier.width(width * 0.56f),
                )
            }
        }
        // Multi-stop dark scrim (no blur shader) for crisp white typography over any cover.
        Spacer(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to ValenColors.Background.copy(alpha = 0.42f),
                        0.38f to ValenColors.Background.copy(alpha = 0.60f),
                        0.72f to ValenColors.Background.copy(alpha = 0.84f),
                        1f to ValenColors.Background.copy(alpha = 0.96f),
                    ),
                ),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.step3),
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .padding(Space.step4),
        ) {
            Artwork(
                url = coverUrl,
                shape = Radii.coverShape,
                decodeSize = 52.dp,
                iconSize = 20.dp,
                modifier = Modifier
                    .size(52.dp)
                    .graphicsLayer { rotationZ = -2.2f },
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = recipe.title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = ValenColors.Text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "Valen mix",
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Text2,
                    maxLines = 1,
                )
            }
        }
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(Space.step3),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(Space.step4),
        ) {
            Text(
                text = recipe.subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = ValenColors.Text2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(ValenColors.Primary),
            ) {
                if (building) {
                    LiquidWait(modifier = Modifier.size(20.dp))
                } else {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Play ${recipe.title}",
                        tint = ValenColors.OnPrimary,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
    }
}

/** "More like {Artist}" shelf with the artist's circular portrait leading into the section header. */
@Composable
fun MoreLikeSection(
    artist: String,
    avatar: String?,
    tracks: List<Track>,
    onOpenArtist: () -> Unit,
    onPlay: (Track) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (tracks.isEmpty()) return
    val chrome = LocalChrome.current
    val cardSize = if (chrome.compact) 140.dp else 168.dp
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.step3),
            modifier = Modifier
                .tap(onClick = onOpenArtist, shape = Radii.pillShape)
                .padding(end = Space.step2, top = 4.dp, bottom = 4.dp),
        ) {
            Artwork(
                url = avatar,
                shape = CircleShape,
                decodeSize = 36.dp,
                iconSize = 16.dp,
                modifier = Modifier.size(36.dp),
            )
            Column {
                Text(
                    text = "More like",
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Text2,
                    maxLines = 1,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = artist,
                        style = MaterialTheme.typography.headlineMedium,
                        color = ValenColors.Text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = ValenColors.Text3,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(Space.step2))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(Space.step4),
            contentPadding = PaddingValues(horizontal = chrome.gutter),
            modifier = Modifier
                .fillMaxWidth()
                .bleed(chrome.gutter),
        ) {
            itemsIndexed(tracks, key = { _, it -> "ml-" + it.key }) { _, track ->
                ShelfCard(
                    track = track,
                    size = cardSize,
                    onClick = { onPlay(track) },
                )
            }
        }
    }
}

/** Tactile sound/genre stickers that launch 1-tap genre queues. */
@Composable
fun ExploreSoundsSection(
    genres: List<ExploreGenre>,
    buildingId: String?,
    grid: Boolean,
    rail: Boolean,
    onPick: (ExploreGenre) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (genres.isEmpty()) return
    val chrome = LocalChrome.current
    val reduced = LocalReducedMotion.current
    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(title = "Explore by sound")
        Spacer(Modifier.height(Space.step2))
        AnimatedContent(
            targetState = grid,
            transitionSpec = {
                if (reduced) {
                    fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
                } else {
                    (fadeIn(Motion.enter()) + scaleIn(Motion.enter(), initialScale = 0.98f)) togetherWith
                        (fadeOut(Motion.exit()) + scaleOut(Motion.exit(), targetScale = 0.98f))
                } using SizeTransform(clip = false) { _, _ -> Motion.liquid() }
            },
            label = "exploreSoundsLayout",
        ) { isGrid ->
            if (!isGrid) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(Space.step3),
                    contentPadding = PaddingValues(horizontal = chrome.gutter),
                    modifier = Modifier
                        .fillMaxWidth()
                        .bleed(chrome.gutter),
                ) {
                    items(genres, key = { it.name }) { genre ->
                        GenreSticker(
                            genre = genre,
                            building = buildingId == "genre:${genre.name}",
                            onClick = { onPick(genre) },
                            modifier = Modifier.width(if (chrome.compact) 196.dp else 216.dp),
                        )
                    }
                }
            } else {
                val cols = when {
                    chrome.compact -> 2
                    rail -> 3
                    else -> 4
                }
                val rows = remember(genres, cols) { genres.chunked(cols) }
                Column(verticalArrangement = Arrangement.spacedBy(Space.step3)) {
                    rows.forEach { row ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(Space.step3),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            row.forEach { genre ->
                                GenreSticker(
                                    genre = genre,
                                    building = buildingId == "genre:${genre.name}",
                                    onClick = { onPick(genre) },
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
    }
}

@Composable
private fun GenreSticker(
    genre: ExploreGenre,
    building: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = rememberInteraction()
    val rest = if (building) ValenColors.Container else ValenColors.Surface
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.step3),
        modifier = modifier
            .height(68.dp)
            .cardTransform(seed = genre.name.hashCode(), source = source)
            .tap(onClick = onClick, shape = Radii.rowShape, source = source, rest = rest)
            .border(1.dp, ValenColors.Hairline, Radii.rowShape)
            .padding(horizontal = Space.step3),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(ValenColors.Container),
        ) {
            if (building) {
                LiquidWait(modifier = Modifier.size(18.dp))
            } else {
                Icon(
                    imageVector = iconForKey(genre.iconKey),
                    contentDescription = null,
                    tint = ValenColors.Primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = genre.name,
                style = MaterialTheme.typography.titleMedium,
                color = ValenColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = genre.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun iconForKey(key: String): ImageVector = when (key) {
    "headphones" -> Icons.Rounded.Headphones
    "bolt" -> Icons.Rounded.Bolt
    "nightlight" -> Icons.Rounded.NightsStay
    "favorite" -> Icons.Rounded.Favorite
    "auto_awesome" -> Icons.Rounded.AutoAwesome
    "graphic_eq" -> Icons.Rounded.GraphicEq
    "blur_on" -> Icons.Rounded.BlurOn
    "album" -> Icons.Rounded.Album
    "spa" -> Icons.Rounded.Spa
    "whatshot" -> Icons.Rounded.Whatshot
    else -> Icons.Rounded.GraphicEq
}
