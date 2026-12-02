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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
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
import kotlinx.coroutines.launch
import kotlin.math.abs

/** The places the panel lists, in order; playlists fill the middle, profile and settings sit at the foot. */
private val Places = listOf(Route.Home, Route.Search, Route.Playlists)

/** The gap between two places in the list. */
private val ItemGap = 2.dp

/**
 * Navigation for wide layouts, as a pane of liquid glass that floats over the page rather than a
 * column fixed to its edge: a screen's wash runs underneath it and shows through, blurred. With
 * labels at full width; [condensed] to an icon rail in between phone and desktop. The tag signs
 * the top; the middle holds a gooey scrollable shelf of playlists; the profile (with private mode
 * tucked at its trailing end) and Settings sit cleanly at the foot.
 *
 * Where you are is a droplet of brighter glass behind the item. It pours from one place to the
 * next — pinching at its waist as it stretches, glowing at its leading edge, bridging toward an
 * adjacent hovered tab, and settling with a soft jelly bulge.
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
) {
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
            )

            if (playlists.isNotEmpty()) {
                Spacer(Modifier.height(Space.step3))
                SidebarDivider(condensed = condensed)
                Spacer(Modifier.height(Space.step2))
                SidebarPlaylists(
                    playlists = playlists,
                    activeKey = if (current == Route.Playlists) activePlaylistKey else null,
                    condensed = condensed,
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
                )
                Spacer(Modifier.height(Space.step1))
                PrivateModeEye(checked = privateMode, onChange = onPrivateMode)
                Spacer(Modifier.height(Space.step1))
                SidebarItem(
                    route = Route.Settings,
                    selected = current == Route.Settings,
                    condensed = true,
                    onClick = { onNavigate(Route.Settings) },
                    droplet = true,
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
                )
                Spacer(Modifier.height(Space.step1))
                SidebarItem(
                    route = Route.Settings,
                    selected = current == Route.Settings,
                    condensed = false,
                    onClick = { onNavigate(Route.Settings) },
                    droplet = true,
                )
            }
        }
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

/**
 * The places, over the droplet that marks the current one and a fainter lens that follows the
 * pointer from place to place. The droplet's two ends travel on different springs — the end
 * heading for the new place quick, the other slow — pinching at its waist and bridging toward
 * an adjacent hovered item before landing with a gentle jelly squash.
 */
@Composable
private fun PlaceList(
    current: Route,
    condensed: Boolean,
    activeOverride: Boolean,
    onNavigate: (Route) -> Unit,
) {
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current
    val item = with(density) { Layout.hitTarget.toPx() }
    val step = with(density) { (Layout.hitTarget + ItemGap).toPx() }
    val selected = if (activeOverride) -1 else Places.indexOf(current)
    val top = remember { Animatable(maxOf(selected, 0) * step) }
    val bottom = remember { Animatable(maxOf(selected, 0) * step + item) }
    val bulge = remember { Animatable(0f) }
    var travelDir by remember { mutableFloatStateOf(1f) }
    var settledSelected by remember { mutableIntStateOf(selected) }

    val shown by animateFloatAsState(
        targetValue = if (selected >= 0) 1f else 0f,
        animationSpec = Motion.standard(),
        label = "dropletShown",
    )
    LaunchedEffect(selected, step, reduced) {
        if (selected < 0) {
            settledSelected = -1
            return@LaunchedEffect
        }
        val to = selected * step
        val first = settledSelected < 0
        settledSelected = selected
        if (reduced || first || top.value == to) {
            top.snapTo(to)
            bottom.snapTo(to + item)
            return@LaunchedEffect
        }
        val down = to > top.value
        travelDir = if (down) 1f else -1f
        bulge.snapTo(0f)
        coroutineScope {
            launch { top.animateTo(to, if (down) Motion.liquidTrail() else Motion.liquidLead()) }
            launch { bottom.animateTo(to + item, if (down) Motion.liquidLead() else Motion.liquidTrail()) }
        }
        bulge.snapTo(1f)
        bulge.animateTo(0f, Motion.jelly())
    }

    // The hover lens and pointer glint: which place the pointer is over, eased between places.
    var hover by remember { mutableIntStateOf(-1) }
    var pointer by remember { mutableStateOf<Offset?>(null) }
    val lensY = remember { Animatable(0f) }
    val lensShown by animateFloatAsState(
        targetValue = if (hover >= 0 && hover != selected && !reduced) 1f else 0f,
        animationSpec = Motion.standard(),
        label = "lensShown",
    )
    LaunchedEffect(hover) {
        if (hover < 0) return@LaunchedEffect
        if (lensShown == 0f) lensY.snapTo(hover * step) else lensY.animateTo(hover * step, Motion.liquid())
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(ItemGap),
        horizontalAlignment = if (condensed) Alignment.CenterHorizontally else Alignment.Start,
        modifier = Modifier
            .pointerInput(step) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull() ?: continue
                        if (change.type != PointerType.Mouse) continue
                        if (event.type == PointerEventType.Exit) {
                            hover = -1
                            pointer = null
                        } else {
                            pointer = change.position
                            hover = (change.position.y / step).toInt().takeIf { it in Places.indices } ?: -1
                        }
                    }
                }
            }
            .drawBehind {
                val width = if (condensed) item else size.width
                val left = (size.width - width) / 2f
                val activeRect = Rect(left, top.value, left + width, bottom.value)
                val hoverRect = Rect(Offset(left, lensY.value), Size(width, item))
                if (lensShown > 0f) {
                    drawDroplet(
                        rect = hoverRect,
                        alpha = lensShown * 0.4f,
                    )
                }
                val elongation = if (item > 0f) (((bottom.value - top.value) - item) / item).coerceAtLeast(0f) else 0f
                val pinch = (elongation * 0.16f).coerceIn(0f, Motion.DropletPinchMax)
                val leadBias = travelDir * (elongation * 1.2f).coerceIn(0f, 1f)
                drawDroplet(
                    rect = activeRect,
                    vertical = true,
                    alpha = shown,
                    pinch = pinch,
                    bulge = bulge.value,
                    leadBias = leadBias,
                    glint = pointer,
                )
            },
    ) {
        Places.forEach { route ->
            SidebarItem(
                route = route,
                selected = current == route && !activeOverride,
                accented = activeOverride && route == Route.Playlists,
                condensed = condensed,
                onClick = { onNavigate(route) },
                droplet = false,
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
    /** Draws its own droplet when selected; the place list draws one that travels instead. */
    droplet: Boolean,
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
    val own by animateFloatAsState(
        targetValue = if (droplet && selected) 1f else 0f,
        animationSpec = Motion.standard(),
        label = "ownDroplet",
    )
    var pointer by remember { mutableStateOf<Offset?>(null) }
    val source = rememberInteraction()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (condensed) Arrangement.Center else Arrangement.spacedBy(Space.step3),
        modifier = Modifier
            .then(if (condensed) Modifier.size(Layout.hitTarget) else Modifier.fillMaxWidth().height(Layout.hitTarget))
            .then(
                if (!droplet) {
                    Modifier
                } else {
                    Modifier.pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull() ?: continue
                                if (change.type != PointerType.Mouse) continue
                                pointer = if (event.type == PointerEventType.Exit) null else change.position
                            }
                        }
                    }
                },
            )
            .drawBehind { if (own > 0f) drawDroplet(Rect(Offset.Zero, size), alpha = own, glint = pointer) }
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
private fun PrivateModeEye(checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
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
            hovered -> ValenColors.Text2
            else -> ValenColors.Text3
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
) {
    val own by animateFloatAsState(if (selected) 1f else 0f, Motion.standard(), label = "profileDroplet")
    val source = rememberInteraction()
    if (condensed) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(Layout.hitTarget + Space.step1)
                .drawBehind { if (own > 0f) drawDroplet(Rect(Offset.Zero, size), alpha = own) }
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
                .drawBehind { if (own > 0f) drawDroplet(Rect(Offset.Zero, size), alpha = own) }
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
private fun ProfileAvatar(avatar: String?, condensed: Boolean) {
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
