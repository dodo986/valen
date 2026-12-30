/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.nav

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.valen.ui.components.Artwork
import app.valen.ui.components.GlassSurface
import app.valen.ui.components.KineticText
import app.valen.ui.components.PlaylistCover
import app.valen.ui.components.ShelfArrowButton
import app.valen.ui.components.SidebarPlaylist
import app.valen.ui.components.gooeyShift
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
import app.valen.ui.typing
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** State hoisted in `WideApp` for the Unified Dock's "Quick lists" popout. */
@Stable
internal class CrateState {
    var open by mutableStateOf(false)
    var anchor by mutableStateOf<Rect?>(null)

    fun toggle() {
        open = !open
    }

    fun dismiss() {
        open = false
    }
}

/**
 * "Quick lists" popout anchored above the Unified Dock console.
 *
 * Pours upward and outward from the Quick lists button on Valen's two droplet springs with a
 * glass light sweep and intact Squircle corner light outlines. Horizontal scrolling uses the exact
 * same liquid-gooey physics as the Sidebar's playlist shelf: viscous cascade lag, area-preserving
 * stretch/squash, rubber-band overscroll with a glowing meniscus pool, soft edge melt, and an
 * auto-fading pill scroll indicator.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun QuickListsPopout(
    state: CrateState,
    model: WideNavModel,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    var mounted by remember { mutableStateOf(state.open) }
    var filterOpen by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("") }
    var openGen by remember { mutableIntStateOf(0) }
    val across = remember { Animatable(0f) }
    val down = remember { Animatable(0f) }
    val sweepTrigger = remember { mutableIntStateOf(0) }
    val filterFocus = remember { FocusRequester() }

    LaunchedEffect(state.open) {
        if (state.open) {
            mounted = true
            openGen++
            if (reduced) {
                across.snapTo(1f)
                down.snapTo(1f)
            } else {
                across.snapTo(0f)
                down.snapTo(0f)
                coroutineScope {
                    launch { across.animateTo(1f, Motion.menuPourAcross()) }
                    launch {
                        delay(Motion.MenuPourStaggerMs)
                        down.animateTo(1f, Motion.menuPourDown())
                    }
                    launch {
                        delay(90L)
                        sweepTrigger.intValue++
                    }
                }
            }
        } else if (mounted) {
            coroutineScope {
                launch { across.animateTo(0f, if (reduced) Motion.fade() else Motion.menuRetract()) }
                launch { down.animateTo(0f, if (reduced) Motion.fade() else Motion.menuRetract()) }
            }
            mounted = false
            filterOpen = false
            filter = ""
        }
    }

    LaunchedEffect(filterOpen) {
        if (filterOpen) {
            delay(50L)
            runCatching { filterFocus.requestFocus() }
        }
    }

    if (!mounted) return

    val filtered = remember(model.playlists, filter) {
        val q = filter.trim()
        if (q.isEmpty()) model.playlists
        else model.playlists.filter { it.title.contains(q, ignoreCase = true) }
    }

    val listState = rememberLazyListState()
    val velocity = remember { Animatable(0f) }
    val overscroll = remember { Animatable(0f) }
    val maxOverPx = with(density) { Motion.GooeyOverscrollMax.toPx() }
    val crateLagPx = with(density) { 16.dp.toPx() }
    val itemWidthPx = with(density) { 126.dp.toPx() }
    val edgeZonePx = with(density) { 26.dp.toPx() }
    var scrollTick by remember { mutableIntStateOf(0) }
    var scrolling by remember { mutableStateOf(false) }
    var pointerInsideShelf by remember { mutableStateOf(false) }
    var pendingScrollPx by remember { mutableFloatStateOf(0f) }
    var inertiaActive by remember { mutableStateOf(false) }

    LaunchedEffect(inertiaActive, reduced) {
        if (!inertiaActive) return@LaunchedEffect
        var lastNanos = 0L
        while (abs(pendingScrollPx) >= 0.6f) {
            val now = withFrameNanos { it }
            val dtSec = if (lastNanos == 0L) 1f / 60f else ((now - lastNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
            lastNanos = now
            val factor = 1f - exp(-11.5f * dtSec)
            val step = if (abs(pendingScrollPx) < 1.2f) pendingScrollPx else pendingScrollPx * factor
            pendingScrollPx -= step
            val consumed = listState.scrollBy(step)
            val remaining = step - consumed
            scrollTick++
            scrolling = true
            if (!reduced) {
                val targetV = (-consumed / (dtSec * 1450f)).coerceIn(-1.25f, 1.25f)
                val blended = lerp(velocity.value, targetV, 1f - exp(-15f * dtSec)).coerceIn(-1.25f, 1.25f)
                velocity.snapTo(blended)
                if (abs(remaining) > 0.35f) {
                    val resistance = 1f - (abs(overscroll.value) / maxOverPx).coerceIn(0f, 0.85f)
                    val next = (overscroll.value - remaining * 0.42f * resistance).coerceIn(-maxOverPx, maxOverPx)
                    overscroll.snapTo(next)
                    pendingScrollPx *= 0.45f
                }
            }
        }
        pendingScrollPx = 0f
        inertiaActive = false
    }

    val connection = remember(reduced, maxOverPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.x == 0f) return Offset.Zero
                scrollTick++
                scrolling = true
                if (!reduced && overscroll.value != 0f && (available.x * overscroll.value) < 0f) {
                    val prev = overscroll.value
                    val next = if (abs(available.x) >= abs(prev)) 0f else prev + available.x
                    val consumedX = next - prev
                    scope.launch { overscroll.snapTo(next) }
                    return Offset(consumedX, 0f)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (consumed.x != 0f) {
                    scrollTick++
                    scrolling = true
                    if (!reduced) {
                        val targetV = (consumed.x / 65f).coerceIn(-1f, 1f)
                        val blended = (velocity.value * 0.45f + targetV * 0.55f).coerceIn(-1f, 1f)
                        scope.launch { velocity.snapTo(blended) }
                    }
                }
                if (available.x != 0f && !reduced) {
                    scrollTick++
                    scrolling = true
                    val resistance = 1f - (abs(overscroll.value) / maxOverPx).coerceIn(0f, 0.85f)
                    val damped = available.x * 0.35f * resistance
                    val next = (overscroll.value + damped).coerceIn(-maxOverPx, maxOverPx)
                    scope.launch { overscroll.snapTo(next) }
                    return Offset(available.x, 0f)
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
        delay(110L)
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

    val leftFadeState = animateFloatAsState(
        targetValue = if (listState.canScrollBackward) 1f else 0f,
        animationSpec = Motion.standard(),
        label = "qlLeftFade",
    )
    val rightFadeState = animateFloatAsState(
        targetValue = if (listState.canScrollForward) 1f else 0f,
        animationSpec = Motion.standard(),
        label = "qlRightFade",
    )
    val canScrollLeft by remember { derivedStateOf { listState.canScrollBackward } }
    val canScrollRight by remember { derivedStateOf { listState.canScrollForward } }
    val barAlpha by animateFloatAsState(
        targetValue = if ((canScrollLeft || canScrollRight) && (scrolling || pointerInsideShelf)) 0.65f else 0f,
        animationSpec = Motion.standard(),
        label = "qlBarAlpha",
    )
    val barColor by animateColorAsState(
        targetValue = if (scrolling) ValenColors.Primary else ValenColors.Text3,
        animationSpec = Motion.standard(),
        label = "qlBarTint",
    )
    val filterMorph = remember { Animatable(0f) }
    LaunchedEffect(filterOpen, reduced) {
        if (filterOpen) {
            filterMorph.animateTo(1f, if (reduced) Motion.fade() else Motion.liquid())
            delay(40L)
            runCatching { filterFocus.requestFocus() }
        } else {
            filterMorph.animateTo(0f, if (reduced) Motion.fade() else Motion.menuRetract())
        }
    }
    val mp = filterMorph.value.coerceIn(0f, 1f)
    val morphWidth = (34.dp + (220.dp - 34.dp) * mp).coerceAtLeast(34.dp)
    val morphPadH = (10.dp * mp).coerceAtLeast(0.dp)
    val morphBorderColor = Color.White.copy(alpha = lerp(0.08f, 0.16f, mp))
    val morphBg = Color.White.copy(alpha = lerp(0.06f, 0.10f, mp))
    val morphVel = if (reduced) 0f else abs(filterMorph.velocity).coerceAtMost(3.5f)
    val searchTint by animateColorAsState(
        targetValue = if (filterOpen) ValenColors.Primary else ValenColors.Text2,
        animationSpec = Motion.standard(),
        label = "qlSearchTint",
    )

    var hostOrigin by remember { mutableStateOf(Offset.Zero) }
    var originXInPanel by remember { mutableStateOf(120f) }
    val revealPath = remember { Path() }
    val fadeWidthPx = with(density) { 28.dp.toPx() }
    val stepScrollPx = with(density) { 396.dp.toPx() }

    val pAcross = across.value.coerceIn(0f, 1f)
    val pDown = down.value.coerceIn(0f, 1f)
    val fullyRevealed = pAcross >= 0.999f && pDown >= 0.999f
    val contentAlpha = ((min(pAcross, pDown) - 0.16f) / 0.84f).coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { hostOrigin = it.positionInRoot() },
    ) {
        if (state.open) {
            Box(
                Modifier
                    .fillMaxSize()
                    .clickable(interactionSource = rememberInteraction(), indication = null) { state.dismiss() }
                    .semantics { contentDescription = "Dismiss quick lists" },
            )
        }
        Layout(
            modifier = Modifier.fillMaxSize(),
            content = {
                Box(
                    modifier = Modifier
                        .shadow(
                            elevation = 24.dp,
                            shape = Radii.cardShape,
                            ambientColor = Color.Black.copy(alpha = 0.56f),
                            spotColor = Color.Black.copy(alpha = 0.64f),
                        )
                        .graphicsLayer {
                            alpha = min(pAcross, pDown).coerceIn(0f, 1f)
                        }
                        .drawWithContent {
                            // Once poured open, draw unclipped so GlassSurface's Squircle corner light outlines stay 100% intact.
                            if (fullyRevealed) {
                                drawContent()
                                return@drawWithContent
                            }
                            val halfStartW = 28.dp.toPx()
                            val startH = 20.dp.toPx()
                            val cx = originXInPanel.coerceIn(halfStartW, (size.width - halfStartW).coerceAtLeast(halfStartW))
                            val left = lerp(cx - halfStartW, 0f, pAcross).coerceIn(0f, size.width)
                            val right = lerp(cx + halfStartW, size.width, pAcross).coerceIn(left, size.width)
                            val top = lerp(size.height - startH, 0f, pDown).coerceIn(0f, size.height)
                            val r = minOf(Radii.card.toPx() * 0.65f, (right - left) * 0.5f, (size.height - top) * 0.5f).coerceAtLeast(0f)
                            revealPath.reset()
                            revealPath.addRoundRect(RoundRect(Rect(left, top, right, size.height), CornerRadius(r, r)))
                            clipPath(revealPath) {
                                this@drawWithContent.drawContent()
                            }
                        },
                ) {
                    GlassSurface(
                        shape = Radii.cardShape,
                        corner = Radii.card,
                        sweepKey = sweepTrigger.intValue,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(Space.step4),
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    alpha = contentAlpha
                                    translationY = (1f - pDown) * 10.dp.toPx()
                                }
                                .padding(top = Space.step4, bottom = Space.step4),
                        ) {
                            // Header: kinetic Bricolage title + marker underline, count pill, inline filter, + New, close.
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = Space.step4),
                            ) {
                                KineticText(
                                    text = "Quick lists",
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = ValenColors.Text,
                                    underline = ValenColors.Primary,
                                    animate = !reduced,
                                )
                                Spacer(Modifier.width(Space.step2))
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .height(22.dp)
                                        .clip(Radii.pillShape)
                                        .background(Color.White.copy(alpha = 0.08f))
                                        .padding(horizontal = 8.dp),
                                ) {
                                    Text(
                                        text = "${filtered.size}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ValenColors.Text2,
                                    )
                                }

                                Spacer(Modifier.weight(1f))

                                // Single morphing filter button → search pill with inline "×" close/clear button.
                                val searchSrc = rememberInteraction()
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = if (mp < 0.05f) Arrangement.Center else Arrangement.Start,
                                    modifier = Modifier
                                        .width(morphWidth)
                                        .height(34.dp)
                                        .graphicsLayer {
                                            scaleY = (1f - morphVel * 0.012f).coerceIn(0.94f, 1f)
                                        }
                                        .then(if (!filterOpen) Modifier.pressScale(searchSrc) else Modifier)
                                        .clip(Radii.pillShape)
                                        .background(morphBg)
                                        .border(1.dp, morphBorderColor, Radii.pillShape)
                                        .then(
                                            if (!filterOpen) {
                                                Modifier
                                                    .clickable(interactionSource = searchSrc, indication = null) { filterOpen = true }
                                                    .semantics { contentDescription = "Filter quick lists" }
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .padding(horizontal = morphPadH),
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = if (mp >= 0.05f) {
                                            Modifier.tap(
                                                onClick = { runCatching { filterFocus.requestFocus() } },
                                                shape = CircleShape,
                                            )
                                        } else {
                                            Modifier
                                        },
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Search,
                                            contentDescription = if (mp >= 0.05f) "Filter playlists" else null,
                                            tint = searchTint,
                                            modifier = Modifier.size(if (mp < 0.05f) 18.dp else 17.dp),
                                        )
                                    }
                                    if (mp > 0.2f) {
                                        Spacer(Modifier.width((6.dp * mp).coerceAtLeast(0.dp)))
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .graphicsLayer { alpha = ((mp - 0.2f) / 0.8f).coerceIn(0f, 1f) },
                                        ) {
                                            BasicTextField(
                                                value = filter,
                                                onValueChange = { filter = it },
                                                singleLine = true,
                                                textStyle = MaterialTheme.typography.bodySmall.copy(color = ValenColors.Text),
                                                cursorBrush = SolidColor(ValenColors.Primary),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .typing()
                                                    .focusRequester(filterFocus)
                                                    .onPreviewKeyEvent {
                                                        if (it.key == Key.Escape && it.type == KeyEventType.KeyDown) {
                                                            filter = ""
                                                            filterOpen = false
                                                            true
                                                        } else {
                                                            false
                                                        }
                                                    },
                                                decorationBox = { inner ->
                                                    if (filter.isEmpty()) {
                                                        Text(
                                                            text = "Filter lists…",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = ValenColors.Text3,
                                                            maxLines = 1,
                                                        )
                                                    }
                                                    inner()
                                                },
                                            )
                                        }
                                    }
                                    if (mp > 0.25f) {
                                        Spacer(Modifier.width(4.dp))
                                        val clearSrc = rememberInteraction()
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier
                                                .size(22.dp)
                                                .graphicsLayer { alpha = ((mp - 0.25f) / 0.75f).coerceIn(0f, 1f) }
                                                .pressScale(clearSrc)
                                                .tap(
                                                    onClick = {
                                                        filter = ""
                                                        filterOpen = false
                                                    },
                                                    shape = CircleShape,
                                                    rest = Color.White.copy(alpha = 0.08f),
                                                    source = clearSrc,
                                                )
                                                .semantics { contentDescription = "Close filter" },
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

                                Spacer(Modifier.width(Space.step2))
                                val newSrc = rememberInteraction()
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier
                                        .height(34.dp)
                                        .pressScale(newSrc)
                                        .tap(
                                            onClick = {
                                                state.dismiss()
                                                model.onCreatePlaylist()
                                            },
                                            shape = Radii.pillShape,
                                            rest = ValenColors.Container,
                                            source = newSrc,
                                        )
                                        .padding(horizontal = 12.dp),
                                ) {
                                    Icon(Icons.Rounded.Add, contentDescription = null, tint = ValenColors.OnContainer, modifier = Modifier.size(16.dp))
                                    Text("New", style = MaterialTheme.typography.labelLarge, color = ValenColors.OnContainer)
                                }
                                Spacer(Modifier.width(Space.step2))
                                val closeSrc = rememberInteraction()
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(34.dp)
                                        .pressScale(closeSrc)
                                        .tap(onClick = { state.dismiss() }, shape = CircleShape, rest = Color.Transparent, source = closeSrc)
                                        .semantics { contentDescription = "Close quick lists" },
                                ) {
                                    Icon(Icons.Rounded.Close, contentDescription = null, tint = ValenColors.Text2, modifier = Modifier.size(18.dp))
                                }
                            }

                            // Horizontal pasted-sleeve shelf with Sidebar-identical gooey physics.
                            if (filtered.isEmpty()) {
                                Text(
                                    text = "No lists match \"$filter\".",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = ValenColors.Text2,
                                    modifier = Modifier.padding(horizontal = Space.step4, vertical = Space.step4),
                                )
                            } else {
                                val lf = leftFadeState.value
                                val rf = rightFadeState.value
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .nestedScroll(connection)
                                        .pointerInput(listState, reduced) {
                                            awaitPointerEventScope {
                                                while (true) {
                                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                                    when (event.type) {
                                                        PointerEventType.Enter -> pointerInsideShelf = true
                                                        PointerEventType.Exit -> pointerInsideShelf = false
                                                        PointerEventType.Scroll -> {
                                                            val change = event.changes.firstOrNull() ?: continue
                                                            val raw = if (abs(change.scrollDelta.x) > abs(change.scrollDelta.y)) {
                                                                change.scrollDelta.x
                                                            } else {
                                                                change.scrollDelta.y
                                                            }
                                                            if (raw != 0f) {
                                                                if (reduced) {
                                                                    scope.launch { listState.scrollBy(raw * 100f) }
                                                                } else {
                                                                    pendingScrollPx = (pendingScrollPx + raw * 118f).coerceIn(-2200f, 2200f)
                                                                    scrollTick++
                                                                    scrolling = true
                                                                    inertiaActive = true
                                                                }
                                                                change.consume()
                                                            }
                                                        }
                                                        else -> Unit
                                                    }
                                                }
                                            }
                                        },
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .then(
                                                if (lf > 0.005f || rf > 0.005f) {
                                                    Modifier
                                                        .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                                                        .drawWithContent {
                                                            drawContent()
                                                            val fw = fadeWidthPx.coerceAtMost(size.width * 0.15f)
                                                            if (fw > 1f) {
                                                                if (lf > 0.005f) {
                                                                    drawRect(
                                                                        brush = Brush.horizontalGradient(
                                                                            0f to Color.Black.copy(alpha = 1f - lf),
                                                                            1f to Color.Black,
                                                                            startX = 0f,
                                                                            endX = fw,
                                                                        ),
                                                                        size = Size(fw, size.height),
                                                                        blendMode = BlendMode.DstIn,
                                                                    )
                                                                }
                                                                if (rf > 0.005f) {
                                                                    drawRect(
                                                                        brush = Brush.horizontalGradient(
                                                                            0f to Color.Black,
                                                                            1f to Color.Black.copy(alpha = 1f - rf),
                                                                            startX = size.width - fw,
                                                                            endX = size.width,
                                                                        ),
                                                                        topLeft = Offset(size.width - fw, 0f),
                                                                        size = Size(fw, size.height),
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
                                        val gooeyCardMod: (Int) -> Modifier = { idx ->
                                            Modifier.graphicsLayer {
                                                if (reduced) return@graphicsLayer
                                                val info = listState.layoutInfo
                                                val pad = info.beforeContentPadding
                                                val me = info.visibleItemsInfo.firstOrNull { it.index == idx }
                                                val v = velocity.value
                                                val over = overscroll.value
                                                val maxPx = maxOverPx.coerceAtLeast(1f)
                                                val w = (me?.size?.toFloat() ?: itemWidthPx).coerceAtLeast(1f)
                                                val viewportW = info.viewportSize.width.toFloat().coerceAtLeast(1f)
                                                val offsetPx = me?.let { (it.offset + pad).toFloat() } ?: 0f
                                                val speed = (abs(v) + abs(over / maxPx) * 0.85f).coerceIn(0f, 1.25f)
                                                translationX = gooeyShift(offsetPx, w, viewportW, v, over, maxPx, crateLagPx)
                                                scaleX *= (1f + 0.068f * speed)
                                                scaleY *= (1f - 0.030f * speed)
                                                rotationZ += (v * 2.4f).coerceIn(-2.8f, 2.8f)
                                                val lfv = leftFadeState.value
                                                val rfv = rightFadeState.value
                                                if (me != null && (lfv > 0.05f || rfv > 0.05f)) {
                                                    val centerX = offsetPx + w * 0.5f
                                                    val distLeft = if (lfv > 0.05f) centerX else edgeZonePx
                                                    val distRight = if (rfv > 0.05f) viewportW - centerX else edgeZonePx
                                                    val nearEdge = (minOf(distLeft, distRight) / edgeZonePx).coerceIn(0f, 1f)
                                                    val edgeScale = 0.94f + 0.06f * nearEdge
                                                    scaleX *= edgeScale
                                                    scaleY *= edgeScale
                                                }
                                            }
                                        }
                                        LazyRow(
                                            state = listState,
                                            contentPadding = PaddingValues(start = Space.step4, end = Space.step4, top = 4.dp, bottom = 10.dp),
                                            horizontalArrangement = Arrangement.spacedBy(Space.step3),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .touchDragScroll(listState, Orientation.Horizontal),
                                        ) {
                                            itemsIndexed(filtered, key = { _, it -> it.key }) { idx, item ->
                                                QuickListSleeveCard(
                                                    item = item,
                                                    index = idx,
                                                    openGen = openGen,
                                                    active = model.activePlaylistKey == item.key,
                                                    taped = (model.activePlaylistKey == item.key) || (model.activePlaylistKey == null && idx == 0),
                                                    onOpen = {
                                                        state.dismiss()
                                                        model.onOpenPlaylist(item)
                                                    },
                                                    onPlay = {
                                                        state.dismiss()
                                                        model.onPlayPlaylist(item)
                                                    },
                                                    modifier = gooeyCardMod(idx),
                                                )
                                            }
                                            item(key = "__new__") {
                                                val src = rememberInteraction()
                                                Column(
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    modifier = Modifier
                                                        .width(114.dp)
                                                        .then(gooeyCardMod(filtered.size))
                                                        .pressScale(src)
                                                        .tap(
                                                            onClick = {
                                                                state.dismiss()
                                                                model.onCreatePlaylist()
                                                            },
                                                            shape = Radii.rowShape,
                                                            rest = Color.Transparent,
                                                            source = src,
                                                        ),
                                                ) {
                                                    Box(
                                                        contentAlignment = Alignment.Center,
                                                        modifier = Modifier
                                                            .size(108.dp)
                                                            .clip(Radii.rowShape)
                                                            .background(Color.White.copy(alpha = 0.06f))
                                                            .border(1.dp, ValenColors.Hairline, Radii.rowShape),
                                                    ) {
                                                        Icon(Icons.Rounded.Add, contentDescription = "New playlist", tint = ValenColors.Text2, modifier = Modifier.size(28.dp))
                                                    }
                                                    Spacer(Modifier.height(6.dp))
                                                    Text("New playlist", style = MaterialTheme.typography.titleSmall, color = ValenColors.Text2, maxLines = 1)
                                                }
                                            }
                                        }
                                    }

                                    // Overscroll meniscus pool + thin horizontal pill scrollbar (outside the DstIn mask).
                                    Spacer(
                                        modifier = Modifier
                                            .matchParentSize()
                                            .drawBehind {
                                                val over = overscroll.value
                                                if (!reduced && abs(over) > 0.5f) {
                                                    val ratio = (abs(over) / maxOverPx).coerceIn(0f, 1f)
                                                    val atLeft = over > 0f
                                                    val cx = if (atLeft) 0f else size.width
                                                    val poolR = maxOf(size.height * 0.55f, 44.dp.toPx()) * (0.65f + 0.35f * ratio)
                                                    drawCircle(
                                                        brush = Brush.radialGradient(
                                                            0f to ValenColors.Primary.copy(alpha = 0.18f * ratio),
                                                            1f to Color.Transparent,
                                                            center = Offset(cx, size.height * 0.5f),
                                                            radius = poolR,
                                                        ),
                                                        radius = poolR,
                                                        center = Offset(cx, size.height * 0.5f),
                                                    )
                                                }
                                                if (barAlpha > 0.005f) {
                                                    val info = listState.layoutInfo
                                                    val total = info.totalItemsCount
                                                    val visible = info.visibleItemsInfo
                                                    if (total > 0 && visible.isNotEmpty()) {
                                                        val first = visible.first()
                                                        val avgSize = visible.sumOf { it.size }.toFloat() / visible.size
                                                        val totalPx = (total * avgSize).coerceAtLeast(1f)
                                                        val viewportW = info.viewportSize.width.toFloat().coerceAtLeast(1f)
                                                        if (totalPx > viewportW) {
                                                            val scrollPx = (first.index * avgSize - first.offset).coerceIn(0f, totalPx - viewportW)
                                                            val frac = (viewportW / totalPx).coerceIn(0.12f, 0.85f)
                                                            val padX = Space.step4.toPx()
                                                            val trackW = (size.width - padX * 2f).coerceAtLeast(1f)
                                                            val thumbW = (trackW * frac).coerceAtLeast(24.dp.toPx())
                                                            val travel = (trackW - thumbW).coerceAtLeast(0f)
                                                            val progress = (scrollPx / (totalPx - viewportW)).coerceIn(0f, 1f)
                                                            val x = padX + travel * progress
                                                            val h = 3.dp.toPx()
                                                            val y = size.height - h
                                                            drawRoundRect(
                                                                color = barColor.copy(alpha = barAlpha),
                                                                topLeft = Offset(x, y),
                                                                size = Size(thumbW, h),
                                                                cornerRadius = CornerRadius(h / 2f, h / 2f),
                                                            )
                                                        }
                                                    }
                                                }
                                            },
                                    )

                                    // Reuse Valen's existing floating shelf arrow buttons for horizontal scrolling.
                                    val arrowSlidePx = with(density) { Motion.ShelfArrowSlide.roundToPx() }
                                    val scrollShelf: (Int) -> Unit = { dir ->
                                        if (reduced) {
                                            scope.launch { listState.scrollBy(stepScrollPx * dir) }
                                        } else {
                                            pendingScrollPx = (pendingScrollPx + stepScrollPx * dir).coerceIn(-2200f, 2200f)
                                            scrollTick++
                                            scrolling = true
                                            inertiaActive = true
                                        }
                                    }
                                    androidx.compose.animation.AnimatedVisibility(
                                        visible = canScrollLeft,
                                        enter = if (reduced) fadeIn(Motion.fade()) else fadeIn(Motion.enter()) + slideInHorizontally(Motion.liquid()) { -arrowSlidePx } + scaleIn(Motion.liquid(), initialScale = 0.78f),
                                        exit = if (reduced) fadeOut(Motion.fade()) else fadeOut(Motion.exit()) + slideOutHorizontally(Motion.exit()) { -arrowSlidePx } + scaleOut(Motion.exit(), targetScale = 0.78f),
                                        modifier = Modifier
                                            .align(Alignment.CenterStart)
                                            .padding(start = 12.dp, bottom = 36.dp),
                                    ) {
                                        ShelfArrowButton(
                                            direction = -1,
                                            arrowSize = 40.dp,
                                            shelfHovered = pointerInsideShelf,
                                            contentDescription = "Scroll quick lists left",
                                            onClick = { scrollShelf(-1) },
                                        )
                                    }
                                    androidx.compose.animation.AnimatedVisibility(
                                        visible = canScrollRight,
                                        enter = if (reduced) fadeIn(Motion.fade()) else fadeIn(Motion.enter()) + slideInHorizontally(Motion.liquid()) { arrowSlidePx } + scaleIn(Motion.liquid(), initialScale = 0.78f),
                                        exit = if (reduced) fadeOut(Motion.fade()) else fadeOut(Motion.exit()) + slideOutHorizontally(Motion.exit()) { arrowSlidePx } + scaleOut(Motion.exit(), targetScale = 0.78f),
                                        modifier = Modifier
                                            .align(Alignment.CenterEnd)
                                            .padding(end = 12.dp, bottom = 36.dp),
                                    ) {
                                        ShelfArrowButton(
                                            direction = 1,
                                            arrowSize = 40.dp,
                                            shelfHovered = pointerInsideShelf,
                                            contentDescription = "Scroll quick lists right",
                                            onClick = { scrollShelf(1) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
        ) { measurables, constraints ->
            val margin = Space.step4.roundToPx()
            val maxW = min(960.dp.roundToPx(), constraints.maxWidth - margin * 2).coerceAtLeast(300)
            val panel = measurables.first().measure(Constraints(minWidth = maxW, maxWidth = maxW, maxHeight = constraints.maxHeight))
            val spot = state.anchor?.translate(-hostOrigin)
            val targetX = if (spot != null) {
                (spot.center.x.toInt() - panel.width / 2).coerceIn(margin, max(margin, constraints.maxWidth - panel.width - margin))
            } else {
                (constraints.maxWidth - panel.width) / 2
            }
            val bottomOffset = (Layout.dockHeight + Space.step6).roundToPx()
            val targetY = (constraints.maxHeight - bottomOffset - panel.height).coerceAtLeast(margin)
            originXInPanel = if (spot != null) (spot.center.x - targetX) else panel.width * 0.5f
            layout(constraints.maxWidth, constraints.maxHeight) { panel.place(targetX, targetY) }
        }
    }
}

@Composable
private fun QuickListSleeveCard(
    item: SidebarPlaylist,
    index: Int,
    openGen: Int,
    active: Boolean,
    taped: Boolean,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val src = rememberInteraction()
    val hovered by src.collectIsHoveredAsState()

    val enter = remember(openGen) { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(openGen, reduced) {
        if (reduced) {
            enter.snapTo(1f)
        } else {
            delay(index.coerceAtMost(7) * 26L)
            enter.animateTo(1f, Motion.enter())
        }
    }

    val baseTilt = remember(item.key) {
        val h = abs(item.key.hashCode()) % 7
        (h - 3) * 0.5f
    }
    val tilt by animateFloatAsState(if (hovered) 0f else baseTilt, Motion.lean(), label = "qlTilt")
    val scale by animateFloatAsState(if (hovered) 1.05f else 1f, Motion.lean(), label = "qlScale")
    val playScale by animateFloatAsState(if (hovered) 1f else 0.55f, Motion.squish(), label = "qlPlayScale")
    val playAlpha by animateFloatAsState(if (hovered) 1f else 0f, Motion.fade(), label = "qlPlayAlpha")

    val menuMod = when (item) {
        is SidebarPlaylist.Saved -> Modifier.playlistMenuOnRightClick(item.playlist)
        is SidebarPlaylist.Account -> Modifier.playlistMenuOnRightClick(item.ref)
    }

    Column(
        modifier = modifier
            .width(114.dp)
            .graphicsLayer {
                val p = enter.value.coerceIn(0f, 1f)
                alpha = p
                translationY = (1f - p) * 14.dp.toPx()
                val s = lerp(0.92f, 1f, p)
                scaleX = s
                scaleY = s
            }
            .then(menuMod)
            .pressScale(src)
            .tap(onClick = onOpen, shape = Radii.rowShape, rest = Color.Transparent, source = src),
    ) {
        Box(
            modifier = Modifier
                .size(108.dp)
                .graphicsLayer {
                    rotationZ = tilt
                    scaleX = scale
                    scaleY = scale
                },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        when {
                            active -> Modifier.border(2.dp, ValenColors.Primary, Radii.rowShape)
                            hovered -> Modifier.border(1.dp, Color.White.copy(alpha = 0.28f), Radii.rowShape)
                            else -> Modifier.border(1.dp, Color.White.copy(alpha = 0.12f), Radii.rowShape)
                        },
                    ),
            ) {
                CrateCoverArt(item, 108.dp, Radii.rowShape)
            }

            if (taped) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .offset(y = (-4).dp)
                        .width(34.dp)
                        .height(10.dp)
                        .graphicsLayer { rotationZ = -2.2f }
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFFEDE4D3).copy(alpha = 0.42f)),
                )
            }

            if (playAlpha > 0.01f) {
                val playSrc = rememberInteraction()
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .size(34.dp)
                        .graphicsLayer {
                            alpha = playAlpha
                            scaleX = playScale
                            scaleY = playScale
                        }
                        .shadow(8.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.45f))
                        .pressScale(playSrc)
                        .tap(onClick = onPlay, shape = CircleShape, rest = ValenColors.Primary, source = playSrc),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Play ${item.title}",
                        tint = ValenColors.OnPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleSmall,
            color = if (active) ValenColors.Primary else ValenColors.Text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = item.detail,
            style = MaterialTheme.typography.bodySmall,
            color = ValenColors.Text2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun CrateCoverArt(
    item: SidebarPlaylist,
    size: Dp,
    shape: Shape,
    modifier: Modifier = Modifier,
) {
    val iconSize = (size * 0.5f).coerceIn(12.dp, 32.dp)
    when (item) {
        is SidebarPlaylist.Saved -> PlaylistCover(playlist = item.playlist, size = size, shape = shape, iconSize = iconSize, modifier = modifier)
        is SidebarPlaylist.Account -> Artwork(url = item.ref.artworkUrl, shape = shape, modifier = modifier.size(size))
    }
}
