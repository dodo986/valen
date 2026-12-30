/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected as semanticsSelected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.valen.ui.Route
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import app.valen.ui.util.HapticCue
import app.valen.ui.util.LocalHaptics
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Phone navigation: a capsule of liquid glass floating at the bottom, as wide as its places need
 * and no wider. The place you are in sits in a droplet of brighter glass and is the only one that
 * spells its name.
 *
 * The droplet's two ends travel on different springs — the leading end quick, the trailing end
 * slower — so moving between places it stretches toward the new one and then gathers itself
 * there, like a drop pulled across glass.
 */
@Composable
fun BottomNav(
    current: Route,
    onNavigate: (Route) -> Unit,
    modifier: Modifier = Modifier,
    onRetap: ((Route) -> Unit)? = null,
) {
    GlassSurface(
        shape = Radii.pillShape,
        modifier = modifier.heightIn(min = Layout.bottomNavHeight),
    ) {
        BottomNavRow(current = current, onNavigate = onNavigate, onRetap = onRetap)
    }
}

private val NavItems = listOf(Route.Home, Route.Search, Route.Playlists, Route.NowPlaying)

/**
 * The phone tab row and its stretching container droplet, shared by [BottomNav] and [BottomIsland].
 *
 * The droplet uses all of [drawDroplet]'s liquid physics: waist pinch as its leading and trailing
 * springs separate, directional meniscus glow, volume-preserving landing bulge, and a live lifted
 * sheen + rim glint while scrubbing across tabs with a finger.
 */
@Composable
internal fun BottomNavRow(
    current: Route,
    onNavigate: (Route) -> Unit,
    modifier: Modifier = Modifier,
    onRetap: ((Route) -> Unit)? = null,
) {
    val items = NavItems
    val selected = items.indexOfFirst { it == current || (it == Route.NowPlaying && current == Route.Queue) }
    val bounds = remember { HashMap<Int, Rect>(items.size) }
    var boundsVersion by remember { mutableIntStateOf(0) }
    val reduced = LocalReducedMotion.current
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val left = remember { Animatable(0f) }
    val right = remember { Animatable(0f) }
    val bulge = remember { Animatable(0f) }
    val lift = remember { Animatable(0f) }
    var dragGlintX by remember { mutableFloatStateOf(Float.NaN) }
    var previousSelected by remember { mutableStateOf(selected) }
    var travelDir by remember { mutableFloatStateOf(0f) }
    var targetWidth by remember { mutableFloatStateOf(0f) }
    val dropletAlpha by animateFloatAsState(
        targetValue = if (selected >= 0) 1f else 0f,
        animationSpec = if (reduced) Motion.fade() else Motion.standard(),
        label = "dropletAlpha",
    )
    LaunchedEffect(selected, reduced) {
        if (selected < 0) return@LaunchedEffect
        val dirForward = if (selected != previousSelected && previousSelected >= 0) {
            selected > previousSelected
        } else {
            null
        }
        if (dirForward != null) travelDir = if (dirForward) 1f else -1f
        previousSelected = selected
        var leftJob: Job? = null
        var rightJob: Job? = null
        var targetLeft = Float.NaN
        var targetRight = Float.NaN
        snapshotFlow {
            @Suppress("UNUSED_EXPRESSION")
            boundsVersion
            bounds[selected]
        }.collect { target ->
            if (target == null) return@collect
            targetWidth = target.width.coerceAtLeast(1f)
            val first = left.value == 0f && right.value == 0f
            if (first || reduced) {
                leftJob?.cancel()
                rightJob?.cancel()
                targetLeft = target.left
                targetRight = target.right
                left.snapTo(target.left)
                right.snapTo(target.right)
                bulge.snapTo(0f)
                return@collect
            }
            val forward = dirForward ?: (target.left > left.value)
            travelDir = if (forward) 1f else -1f
            val moved = targetLeft.isNaN() || abs(target.left - targetLeft) >= 2f || abs(target.right - targetRight) >= 2f
            if (targetLeft.isNaN() || abs(target.left - targetLeft) >= 2f) {
                targetLeft = target.left
                leftJob?.cancel()
                leftJob = launch { left.animateTo(target.left, if (forward) Motion.liquidTrail() else Motion.liquidLead()) }
            }
            if (targetRight.isNaN() || abs(target.right - targetRight) >= 2f) {
                targetRight = target.right
                rightJob?.cancel()
                rightJob = launch {
                    right.animateTo(target.right, if (forward) Motion.liquidLead() else Motion.liquidTrail())
                }
            }
            if (moved && dirForward != null) {
                launch {
                    bulge.snapTo(1f)
                    bulge.animateTo(0f, Motion.jelly())
                }
            }
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = Layout.bottomNavHeight)
            .padding(horizontal = Space.step2, vertical = 6.dp)
            .pointerInput(items, current) {
                var activeIndex = selected
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragGlintX = offset.x
                        if (!reduced) scope.launch { lift.animateTo(1f, Motion.squish()) }
                        val hit = bounds.entries.firstOrNull { offset.x in it.value.left..it.value.right }?.key
                        if (hit != null && hit != activeIndex) {
                            activeIndex = hit
                            haptics.play(HapticCue.GlassTap)
                            onNavigate(items[hit])
                        }
                    },
                    onDragEnd = {
                        dragGlintX = Float.NaN
                        if (!reduced) scope.launch { lift.animateTo(0f, Motion.liquid()) }
                    },
                    onDragCancel = {
                        dragGlintX = Float.NaN
                        if (!reduced) scope.launch { lift.animateTo(0f, Motion.liquid()) }
                    },
                ) { change, _ ->
                    val px = change.position.x
                    dragGlintX = px
                    val hit = bounds.entries.firstOrNull { px in it.value.left..it.value.right }?.key
                        ?: bounds.entries.minByOrNull { abs((it.value.left + it.value.right) * 0.5f - px) }?.key
                    if (hit != null && hit != activeIndex) {
                        activeIndex = hit
                        haptics.play(HapticCue.GlassTap)
                        onNavigate(items[hit])
                    }
                }
            }
            .drawBehind {
                if (dropletAlpha > 0.005f && right.value > left.value) {
                    val span = right.value - left.value
                    val baseW = targetWidth.coerceAtLeast(1f)
                    val overStretch = ((span - baseW) / baseW).coerceIn(0f, 1.4f)
                    val pinch = if (reduced) 0f else (overStretch * 0.16f).coerceIn(0f, Motion.DropletPinchMax)
                    val leadBias = if (reduced) 0f else travelDir * (overStretch * 1.4f).coerceIn(0f, 1f)
                    val glint = if (!dragGlintX.isNaN()) Offset(dragGlintX, size.height * 0.5f) else null
                    drawDroplet(
                        rect = Rect(left.value, 0f, right.value, size.height),
                        vertical = false,
                        alpha = dropletAlpha,
                        pinch = pinch,
                        bulge = if (reduced) 0f else bulge.value * 0.85f,
                        leadBias = leadBias,
                        glint = glint,
                        lift = if (reduced) 0f else lift.value,
                    )
                }
            },
    ) {
        items.forEachIndexed { index, route ->
            BottomNavItem(
                route = route,
                selected = index == selected,
                onClick = {
                    if (index == selected) {
                        haptics.play(HapticCue.GlassTap)
                        onRetap?.invoke(route)
                    } else {
                        haptics.play(HapticCue.GlassTap)
                        onNavigate(route)
                    }
                },
                // In the row's own coordinates, which are the ones its droplet is drawn in.
                modifier = Modifier
                    .weight(1f)
                    .onPlaced {
                        val rect = it.boundsInParent()
                        val prev = bounds[index]
                        if (prev == null || abs(prev.left - rect.left) >= 1f || abs(prev.right - rect.right) >= 1f) {
                            bounds[index] = rect
                            if (index == selected) boundsVersion++
                        }
                    },
            )
        }
    }
}


@Composable
private fun BottomNavItem(
    route: Route,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val ink by animateColorAsState(
        targetValue = if (selected) ValenColors.OnContainer else ValenColors.Text2,
        animationSpec = Motion.standard(),
        label = "tabInk",
    )
    val iconPop = remember { Animatable(1f) }
    var wasSelected by remember { mutableStateOf(selected) }
    LaunchedEffect(selected, reduced) {
        val justSelected = selected && !wasSelected
        wasSelected = selected
        if (justSelected && !reduced) {
            iconPop.snapTo(0.84f)
            iconPop.animateTo(1f, Motion.squish())
        } else if (reduced) {
            iconPop.snapTo(1f)
        }
    }
    val source = rememberInteraction()
    val shortLabel = if (route == Route.NowPlaying) "Playing" else route.label
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .heightIn(min = 48.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = route.label
                semanticsSelected = selected
            }
            .pressScale(source)
            .tap(
                onClick = onClick,
                shape = Radii.pillShape,
                rest = Color.Transparent,
                role = Role.Tab,
                source = source,
            )
            .padding(horizontal = Space.step1, vertical = Space.step2),
    ) {
        Icon(
            imageVector = route.icon,
            contentDescription = null,
            tint = ink,
            modifier = Modifier
                .size(21.dp)
                .graphicsLayer {
                    val s = iconPop.value
                    scaleX = s
                    scaleY = s
                },
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = shortLabel,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Box(
            modifier = Modifier
                .width(14.dp)
                .height(2.dp)
                .background(
                    color = if (selected) ValenColors.Primary else Color.Transparent,
                    shape = Radii.pillShape,
                ),
        )
    }
}
