/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import app.valen.core.Track
import app.valen.ui.artwork.ArtworkTones
import app.valen.ui.menu.LiquidHeart
import app.valen.ui.menu.MenuOrigin
import app.valen.ui.menu.MoreButton
import app.valen.ui.menu.songMenuOnRightClick
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.launch

/**
 * The player on wide layouts: a capsule floating over the bottom of the content, warmed by the
 * cover of what is playing. One line: the song, the transport, the position, then quick tools,
 * queue, menu and volume, with shuffle and repeat either side of the transport. As the window
 * narrows it gives up volume first, then shuffle and repeat, then tools, then heart, then times,
 * then the rail.
 *
 * Cover and title open the stage; right click opens the song menu.
 */
@Composable
fun PlayerBar(
    track: Track,
    isPlaying: Boolean,
    isBuffering: Boolean,
    canSkipPrevious: Boolean,
    canSkipNext: Boolean,
    positionMs: () -> Long,
    durationMs: Long,
    volume: Float,
    tones: ArtworkTones,
    onOpen: () -> Unit,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onVolume: (Float) -> Unit,
    onQueue: () -> Unit,
    modifier: Modifier = Modifier,
    modes: PlayModes? = null,
    /** How many songs the queue holds, read where it is drawn: a song dropped in is swallowed. */
    queueSize: () -> Int = { 0 },
    liked: Boolean = false,
    onToggleLike: (() -> Unit)? = null,
    lyricsOn: Boolean = false,
    onLyrics: (() -> Unit)? = null,
    soundActive: Boolean = false,
    soundSupported: Boolean = true,
    onSound: (() -> Unit)? = null,
    miniPlayerOpen: Boolean = false,
    onMiniPlayer: (() -> Unit)? = null,
    syncRemotePlaying: Boolean = false,
    onSyncRemote: (() -> Unit)? = null,
    autoSkipSlot: (@Composable () -> Unit)? = null,
    /** Optional subtitle override (e.g. `"Pixel 9  ·  Artist"` when mirroring a synced peer). */
    detailOverride: String? = null,
) {
    val tint by animateColorAsState(tones.chrome, Motion.tint(), label = "dockTint")
    val reduced = LocalReducedMotion.current
    // The player is born as a drop the size of its own height and spreads into the capsule.
    val bloom = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) { if (!reduced) bloom.animateTo(1f, Motion.bloom()) }
    BoxWithConstraints(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .widthIn(max = Layout.dockMaxWidth)
            .fillMaxWidth()
            .height(Layout.dockHeight),
    ) {
    val full = maxWidth
    val density = LocalDensity.current
    GlassSurface(
        shape = Radii.pillShape,
        tint = tint,
        sweepKey = track.key,
        orbit = isPlaying,
        modifier = Modifier
            .shadow(
                elevation = 18.dp,
                shape = Radii.pillShape,
                ambientColor = Color.Black.copy(alpha = 0.48f),
                spotColor = Color.Black.copy(alpha = 0.58f),
            )
            .layout { measurable, constraints ->
                val spread = bloom.value.coerceIn(0f, 1f)
                val minW = with(density) { Layout.dockHeight.roundToPx() }
                val maxW = with(density) { full.roundToPx() }
                val w = (minW + (maxW - minW) * spread).roundToInt().coerceAtLeast(1)
                val placeable = measurable.measure(constraints.copy(minWidth = w, maxWidth = w))
                layout(w, placeable.height) { placeable.place(0, 0) }
            }
            .fillMaxHeight(),
    ) {
    BoxWithConstraints(
        modifier = Modifier
            .requiredWidth(full)
            .fillMaxHeight()
            .graphicsLayer { alpha = ((bloom.value - 0.45f) / 0.55f).coerceIn(0f, 1f) },
    ) {
        val showVolume = maxWidth >= 980.dp
        val showModes = maxWidth >= 880.dp
        val showTools = maxWidth >= 740.dp
        val showHeart = maxWidth >= 660.dp
        val showTimes = maxWidth >= 620.dp
        val showRail = maxWidth >= 500.dp
        val songSource = rememberInteraction()
        val songHovered by songSource.collectIsHoveredAsState()
        val cCanPrev by rememberUpdatedState(canSkipPrevious)
        val cCanNext by rememberUpdatedState(canSkipNext)
        val cOnPrev by rememberUpdatedState(onPrevious)
        val cOnNext by rememberUpdatedState(onNext)
        val cOnOpen by rememberUpdatedState(onOpen)
        val swipeThresholdPx = with(density) { 72.dp.toPx() }
        val openThresholdPx = with(density) { 44.dp.toPx() }
        val dragScope = rememberCoroutineScope()
        val dragX = remember { Animatable(0f) }
        val dragY = remember { Animatable(0f) }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .padding(start = Space.step3, end = Space.step4),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .weight(1.1f)
                    .graphicsLayer {
                        translationX = dragX.value
                        translationY = dragY.value
                        val pull = (kotlin.math.abs(dragX.value) / swipeThresholdPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
                        alpha = 1f - 0.28f * pull
                    }
                    .pointerInput(track.key, reduced) {
                        val slop = viewConfiguration.touchSlop
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
                            val isTouch = down.type == PointerType.Touch
                            val isPrimaryMouse = down.type == PointerType.Mouse && currentEvent.buttons.isPrimaryPressed
                            if (!isTouch && !isPrimaryMouse) return@awaitEachGesture
                            var totalX = 0f
                            var totalY = 0f
                            var lastPos = down.position
                            var axis = 0
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Main)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    if (axis == 1) {
                                        val commit = kotlin.math.abs(totalX) >= swipeThresholdPx
                                        if (commit) {
                                            if (totalX < 0f && cCanNext) cOnNext()
                                            else if (totalX > 0f && cCanPrev) cOnPrev()
                                        }
                                        dragScope.launch { dragX.animateTo(0f, if (reduced) Motion.fade() else Motion.liquid()) }
                                    } else if (axis == 2) {
                                        val open = totalY <= -openThresholdPx
                                        dragScope.launch { dragY.animateTo(0f, if (reduced) Motion.fade() else Motion.liquid()) }
                                        if (open) cOnOpen()
                                    }
                                    break
                                }
                                val dx = change.position.x - lastPos.x
                                val dy = change.position.y - lastPos.y
                                lastPos = change.position
                                totalX += dx
                                totalY += dy
                                if (axis == 0) {
                                    if (kotlin.math.abs(totalX) > slop && kotlin.math.abs(totalX) > kotlin.math.abs(totalY) * 1.3f) {
                                        axis = 1
                                    } else if (totalY < -slop && kotlin.math.abs(totalY) > kotlin.math.abs(totalX) * 1.3f) {
                                        axis = 2
                                    }
                                }
                                if (axis == 1) {
                                    change.consume()
                                    val allowed = (totalX < 0f && cCanNext) || (totalX > 0f && cCanPrev)
                                    val clamped = if (!allowed) {
                                        totalX * 0.14f
                                    } else if (kotlin.math.abs(totalX) <= swipeThresholdPx) {
                                        totalX * 0.65f
                                    } else {
                                        val sign = if (totalX < 0f) -1f else 1f
                                        sign * (swipeThresholdPx * 0.65f + (kotlin.math.abs(totalX) - swipeThresholdPx) * 0.25f)
                                    }
                                    if (!reduced) dragScope.launch { dragX.snapTo(clamped) }
                                } else if (axis == 2) {
                                    change.consume()
                                    val lift = totalY.coerceIn(-openThresholdPx * 1.2f, 0f) * 0.28f
                                    if (!reduced) dragScope.launch { dragY.snapTo(lift) }
                                }
                            }
                        }
                    }
                    .songMenuOnRightClick(track, MenuOrigin.Player)
                    .tap(onClick = onOpen, shape = Radii.pillShape, source = songSource)
                    .padding(end = Space.step3),
            ) {
                val artShape = RoundedCornerShape(14.dp)
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(artShape)
                        .border(1.dp, Color.White.copy(alpha = 0.12f), artShape),
                ) {
                    PlayerCover(
                        url = track.artworkUrl,
                        size = 48.dp,
                        playing = isPlaying,
                        hovered = songHovered,
                    )
                }
                SongLines(
                    track = track,
                    detail = detailOverride ?: "${track.artist}  ·  ${track.provider.short}",
                    modifier = Modifier.padding(start = Space.step3),
                )
            }
            TransportBar(
                isPlaying = isPlaying,
                isBuffering = isBuffering,
                canSkipPrevious = canSkipPrevious,
                canSkipNext = canSkipNext,
                onPrevious = onPrevious,
                onToggle = onToggle,
                onNext = onNext,
                playSize = 30.dp,
                skipSize = 26.dp,
                gap = 0.dp,
                modes = modes.takeIf { showModes },
            )
            if (showRail) {
                Spacer(Modifier.width(Space.step3))
                InlineSeekHost(
                    positionMs = positionMs,
                    durationMs = durationMs,
                    onSeek = onSeek,
                    showTimes = showTimes,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.width(Space.step2))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                if (showHeart && onToggleLike != null) {
                    key(track.key) {
                        LiquidHeart(liked = liked, onToggle = onToggleLike, iconSize = 20.dp)
                    }
                }
                if (showTools) {
                    if (onLyrics != null) {
                        DockTool(
                            icon = Icons.Rounded.Lyrics,
                            label = "Lyrics",
                            active = lyricsOn,
                            tint = if (lyricsOn) ValenColors.Primary else ValenColors.Text2,
                            onClick = onLyrics,
                        )
                    }
                    if (onSound != null) {
                        DockTool(
                            icon = Icons.Rounded.GraphicEq,
                            label = "Sound",
                            active = soundActive,
                            tint = when {
                                !soundSupported -> ValenColors.Text3
                                soundActive -> ValenColors.Primary
                                else -> ValenColors.Text2
                            },
                            onClick = onSound,
                        )
                    }
                    if (onMiniPlayer != null) {
                        DockTool(
                            icon = Icons.Rounded.PictureInPictureAlt,
                            label = if (miniPlayerOpen) "Close mini player" else "Mini player",
                            active = miniPlayerOpen,
                            tint = if (miniPlayerOpen) ValenColors.Primary else ValenColors.Text2,
                            onClick = onMiniPlayer,
                        )
                    }
                    if (onSyncRemote != null) {
                        DockTool(
                            icon = Icons.Rounded.Devices,
                            label = "Synced devices",
                            active = syncRemotePlaying,
                            tint = if (syncRemotePlaying) ValenColors.Primary else ValenColors.Text2,
                            onClick = onSyncRemote,
                        )
                    }
                    autoSkipSlot?.invoke()
                }
                QueueGlyph(count = queueSize(), song = track.key, onClick = onQueue)
                MoreButton(track = track, origin = MenuOrigin.Player)
                if (showVolume) {
                    Spacer(Modifier.width(Space.step2))
                    VolumeSlider(volume = volume, onVolume = onVolume, railWidth = 80.dp)
                }
            }
        }
    }
    }
    }
}

@Composable
private fun InlineSeekHost(
    positionMs: () -> Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    showTimes: Boolean,
    modifier: Modifier = Modifier,
) {
    InlineSeek(
        positionMs = positionMs,
        durationMs = durationMs,
        onSeek = onSeek,
        showTimes = showTimes,
        modifier = modifier,
    )
}

@Composable
private fun DockTool(
    icon: ImageVector,
    label: String,
    active: Boolean,
    tint: Color,
    onClick: () -> Unit,
    iconSize: Dp = 20.dp,
) {
    val reduced = LocalReducedMotion.current
    val animatedTint by animateColorAsState(tint, Motion.tint(), label = "dockToolTint")
    val dot by animateFloatAsState(
        targetValue = if (active) 1f else 0f,
        animationSpec = if (reduced) Motion.fade() else Motion.squish(),
        label = "dockToolDot",
    )
    Box(contentAlignment = Alignment.Center) {
        IconTap(icon = icon, label = label, onClick = onClick, tint = animatedTint, iconSize = iconSize)
        if (dot > 0.01f) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .offset(y = (-4).dp)
                    .size(4.dp)
                    .graphicsLayer {
                        val s = dot.coerceAtLeast(0f)
                        scaleX = s
                        scaleY = s
                        alpha = s.coerceIn(0f, 1f)
                    }
                    .background(ValenColors.Primary, CircleShape),
            )
        }
    }
}

/**
 * A song's two lines in the player. When the song changes, the new lines rise into place as the
 * old ones lift away, so the player says "next" rather than flickering.
 */
@Composable
internal fun SongLines(track: Track, detail: String, modifier: Modifier = Modifier) {
    val reduced = LocalReducedMotion.current
    AnimatedContent(
        targetState = track,
        contentKey = { it.key },
        transitionSpec = {
            if (reduced) {
                fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
            } else {
                (slideInVertically(Motion.enter()) { it / 2 } + fadeIn(Motion.enter())) togetherWith
                    (slideOutVertically(Motion.exit()) { -it / 2 } + fadeOut(Motion.exit()))
            }
        },
        modifier = modifier,
        label = "songLines",
    ) { shown ->
        Column {
            Text(
                text = shown.title,
                style = MaterialTheme.typography.titleMedium,
                color = ValenColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (shown.key == track.key) detail else shown.artist,
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * The player's cover. A new song's cover drops in with a little spring, and while the song plays
 * the cover sits full size; paused, it sinks back a step, so the player shows its state at a
 * glance even with the transport out of view.
 */
@Composable
internal fun PlayerCover(
    url: String?,
    size: Dp,
    playing: Boolean,
    modifier: Modifier = Modifier,
    hovered: Boolean = false,
) {
    val reduced = LocalReducedMotion.current
    val sink by animateFloatAsState(
        targetValue = if (playing || reduced) 1f else 0.86f,
        animationSpec = Motion.lean(),
        label = "coverSink",
    )
    val lift by animateFloatAsState(
        targetValue = if (hovered && !reduced) Motion.DockCoverHoverScale else 1f,
        animationSpec = Motion.lean(),
        label = "coverHoverScale",
    )
    val tilt by animateFloatAsState(
        targetValue = if (hovered && !reduced) Motion.DockCoverHoverDegrees else 0f,
        animationSpec = Motion.lean(),
        label = "coverHoverTilt",
    )
    val arrive = remember(url) { Animatable(if (reduced) 1f else 0.6f) }
    LaunchedEffect(url) { if (!reduced) arrive.animateTo(1f, Motion.squish()) }
    ArtworkSquare(
        url = url,
        size = size,
        measure = true,
        modifier = modifier.graphicsLayer {
            val s = sink * arrive.value * lift
            scaleX = s
            scaleY = s
            rotationZ = tilt
        },
    )
}

/**
 * The way to the queue, which swallows what is dropped into it: when a song is added (the queue
 * grows while the same song plays), the glyph swells and rings out on the jelly spring, taking
 * the one colour for a moment, so it is plain where "Add to queue" put it.
 */
@Composable
private fun QueueGlyph(count: Int, song: String, onClick: () -> Unit) {
    val reduced = LocalReducedMotion.current
    val flights = LocalFlights.current
    val swallow = remember { Animatable(0f) }
    val seen = remember { arrayOf<Any>(count, song, flights.landed) }
    // A drop landing, or (with none in the air, as from the song menu) the queue growing.
    LaunchedEffect(count, song, flights.landed) {
        val grew = count > seen[0] as Int && song == seen[1] && flights.inAir == 0
        val landed = flights.landed != seen[2]
        seen[0] = count
        seen[1] = song
        seen[2] = flights.landed
        if ((grew || landed) && !reduced) {
            swallow.animateTo(1f, androidx.compose.animation.core.tween(Motion.KickMs, easing = Motion.Exit))
            swallow.animateTo(0f, Motion.jelly())
        }
    }
    val inked = (swallow.value).coerceIn(0f, 1f)
    IconTap(
        icon = Icons.AutoMirrored.Rounded.QueueMusic,
        label = "Queue",
        onClick = onClick,
        tint = androidx.compose.ui.graphics.lerp(ValenColors.Text2, ValenColors.Primary, inked),
        modifier = Modifier.flightDoor(flights).graphicsLayer {
            val s = 1f + (Motion.SwallowScale - 1f) * swallow.value
            scaleX = s
            scaleY = s
        },
    )
}
