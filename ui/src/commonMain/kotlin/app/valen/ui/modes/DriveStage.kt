/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.modes

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.valen.core.PlaybackCoordinator
import app.valen.core.PlayerSnapshot
import app.valen.core.PodcastDetector
import app.valen.core.Track
import app.valen.ui.LocalAppScope
import app.valen.ui.LocalLoopTapeHost
import app.valen.ui.artwork.ArtworkTones
import app.valen.ui.components.AmbientWash
import app.valen.ui.components.Artwork
import app.valen.ui.components.EmptyState
import app.valen.ui.components.IconTap
import app.valen.ui.components.KineticText
import app.valen.ui.components.ProgressRail
import app.valen.ui.components.RepaintSpot
import app.valen.ui.components.TransportBar
import app.valen.ui.components.VolumeSlider
import app.valen.ui.components.breathe
import app.valen.ui.components.pasted
import app.valen.ui.components.pressScale
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.repaintFrom
import app.valen.ui.components.tap
import app.valen.ui.components.taped
import app.valen.ui.menu.AutoSkipButton
import app.valen.ui.menu.MoreButton
import app.valen.ui.menu.MenuOrigin
import app.valen.ui.sync.SyncDevicesIconButton
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.TrackType
import app.valen.ui.theme.ValenColors
import app.valen.ui.theme.timeStyle
import app.valen.ui.util.formatTime
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Drive mode (`NowPlayingStyle.DRIVE`): Valen's own stage enlarged for a single glance.
 *
 * - Full-bleed [AmbientWash] in the playing cover's colour (dimming gently on pause).
 * - Large pasted & taped album cover reacting to swipe-anywhere track skips.
 * - [KineticText] title rising letter by letter at 40/44 (30/34 on compact phones).
 * - Thick 14dp thumbless rail with warm-tape flags and SponsorBlock pencil hatching.
 * - Valen's bare transport glyphs at car size (play 112dp, skips 72dp; no boxes or borders).
 * - Three 56dp borderless pills at the foot: Like, Queue, Radio.
 */
@Composable
fun DriveStage(
    coordinator: PlaybackCoordinator,
    track: Track?,
    snapshot: PlayerSnapshot?,
    position: State<Long>,
    tones: ArtworkTones,
    liked: Boolean,
    onToggleLiked: (() -> Unit)?,
    onSeek: (Long) -> Unit,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onOpenQueue: () -> Unit,
    onStartRadio: (() -> Unit)?,
    onBrowse: () -> Unit,
    volume: Float = 1f,
    onVolume: ((Float) -> Unit)? = null,
    soundActive: Boolean = false,
    soundSupported: Boolean = true,
    castConnected: Boolean = false,
    onOpenSound: (() -> Unit)? = null,
    onOpenCast: () -> Unit = {},
    onOpenBedside: () -> Unit = {},
    topBarTop: Dp = Space.step2,
    topInset: Dp,
    leftChrome: Dp,
    bottomInset: Dp,
    visualizerEnabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val chrome = LocalChrome.current
    val scope = LocalAppScope.current
    val animScope = rememberCoroutineScope()
    val reduced = LocalReducedMotion.current
    val loopTapeHost = LocalLoopTapeHost.current
    val queue by coordinator.queue.collectAsState()
    val queueIndex by coordinator.index.collectAsState()
    val abLoop by coordinator.abLoop.collectAsState()
    val sponsorSegments by coordinator.sponsorSegments.collectAsState()
    val podcastPrefs by remember(coordinator) {
        coordinator.settings.map { it.podcasts }.distinctUntilChanged()
    }.collectAsState(coordinator.settings.value.podcasts)
    val isPodcast = remember(track?.key, podcastPrefs) { PodcastDetector.isPodcast(track, podcastPrefs) }
    val bookmarks = remember(track?.key, podcastPrefs.bookmarks) {
        if (track != null) podcastPrefs.bookmarks[track.key].orEmpty() else emptyList()
    }
    val prevTrack = if (queueIndex > 0) queue.getOrNull(queueIndex - 1) else null
    val nextTrack = if (queueIndex >= 0) queue.getOrNull(queueIndex + 1) else null
    val spot = remember { RepaintSpot() }

    val isPlaying = snapshot?.isPlaying == true
    val isBuffering = snapshot?.isBuffering == true
    val canSkip = snapshot?.canSkip != false
    val durationMs = (snapshot?.durationMs?.takeIf { it > 0L } ?: track?.durationMs ?: 0L).coerceAtLeast(0L)

        val washFade by animateFloatAsState(
        targetValue = if (isPlaying) 0.52f else 0.52f * Motion.PausedLight,
        animationSpec = tween(
            durationMillis = if (isPlaying) Motion.LightsUpMs else Motion.LightsDownMs,
            easing = Motion.Standard,
        ),
        label = "driveWash",
    )

                val dragX = remember { Animatable(0f) }
    var stageWidthPx by remember { mutableStateOf(920f) }
    var outgoingTrack by remember { mutableStateOf<Track?>(null) }
    var slideDir by remember { mutableStateOf(1) } // +1 = next (slide left), -1 = prev (slide right)
    val slideProgress = remember { Animatable(1f) }
    var pendingDragFrac by remember { mutableStateOf(0f) }

    var lastTrack by remember { mutableStateOf(track) }
    var lastIndex by remember { mutableStateOf(queueIndex) }

    LaunchedEffect(track?.key, reduced) {
        val prev = lastTrack
        val cur = track
        if (cur != null && prev != null && cur.key != prev.key) {
            if (!reduced) {
                val inferredDir = when {
                    pendingDragFrac > 0.01f -> slideDir
                    queueIndex >= 0 && lastIndex >= 0 && queueIndex < lastIndex -> -1
                    else -> 1
                }
                slideDir = inferredDir
                outgoingTrack = prev
                val startFrac = pendingDragFrac.coerceIn(0f, 0.92f)
                pendingDragFrac = 0f
                dragX.snapTo(0f)
                slideProgress.snapTo(startFrac)
                slideProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = ((1f - startFrac) * 460f).toInt().coerceIn(180, 460),
                        easing = Motion.Enter,
                    ),
                )
                outgoingTrack = null
            } else {
                outgoingTrack = null
                dragX.snapTo(0f)
                slideProgress.snapTo(1f)
            }
        }
        lastTrack = cur
        lastIndex = queueIndex
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ValenColors.Background)
            .pointerInput(canSkip, track?.key, nextTrack?.key, prevTrack?.key) {
                if (!canSkip) return@pointerInput
                var total = 0f
                detectHorizontalDragGestures(
                    onDragStart = { total = 0f },
                    onDragCancel = {
                        total = 0f
                        animScope.launch { dragX.animateTo(0f, Motion.liquid()) }
                    },
                    onDragEnd = {
                        val slotW = stageWidthPx.coerceAtLeast(320f)
                        val threshold = (slotW * 0.22f).coerceIn(72f, 180f)
                        when {
                            total <= -threshold -> {
                                slideDir = 1
                                pendingDragFrac = (abs(dragX.value) / slotW).coerceIn(0.05f, 0.90f)
                                onNext()
                            }
                            total >= threshold -> {
                                slideDir = -1
                                pendingDragFrac = (abs(dragX.value) / slotW).coerceIn(0.05f, 0.90f)
                                onPrevious()
                            }
                            else -> {
                                animScope.launch { dragX.animateTo(0f, Motion.liquid()) }
                            }
                        }
                        total = 0f
                    },
                ) { change, dragAmount ->
                    change.consume()
                    total += dragAmount
                    val slotW = stageWidthPx.coerceAtLeast(320f)
                    val clamped = total.coerceIn(-slotW * 0.92f, slotW * 0.92f)
                    animScope.launch { dragX.snapTo(clamped) }
                }
            },
    ) {
        AmbientWash(
            tones = tones,
            drift = isPlaying,
            fade = washFade,
            spot = spot,
            lit = isPlaying,
            modifier = Modifier.fillMaxSize(),
        )
        if (visualizerEnabled && track != null) {
            LiquidGraffitiVisualizer(
                trackKey = track.key,
                tones = tones,
                playing = isPlaying,
                positionMs = { position.value },
                style = LiquidFluidStyle.Drive,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (track == null) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = leftChrome + chrome.gutter, end = chrome.gutter),
            ) {
                EmptyState(
                    title = "Ready to drive",
                    body = "Start something playing for large glance controls.",
                    actionLabel = "Browse",
                    onAction = onBrowse,
                )
            }
            return
        }

        BoxWithConstraints(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = leftChrome + chrome.gutter,
                    end = chrome.gutter,
                    top = topInset,
                    bottom = bottomInset + Space.step5,
                ),
        ) {
            val wide = maxWidth >= 780.dp
            val coverSize = when {
                wide && maxWidth >= 1080.dp -> 212.dp
                wide -> 176.dp
                maxHeight >= 760.dp -> 148.dp
                else -> 124.dp
            }
            val titleStyle = if (wide) {
                TrackType.title.copy(fontSize = 40.sp, lineHeight = 44.sp, letterSpacing = (-0.038).em)
            } else {
                TrackType.headline.copy(fontSize = 30.sp, lineHeight = 34.sp, letterSpacing = (-0.035).em)
            }
            val playSize = if (wide) 112.dp else 88.dp
            val skipSize = if (wide) 72.dp else 56.dp
            val canSafeInset = if (!chrome.compact && wide) {
                val naturalSide = ((maxWidth - 920.dp) / 2).coerceAtLeast(0.dp)
                (108.dp - naturalSide).coerceAtLeast(0.dp)
            } else {
                0.dp
            }

            Column(
                modifier = Modifier
                    .widthIn(max = 920.dp)
                    .padding(horizontal = canSafeInset)
                    .fillMaxSize(),
            ) {
                                                BoxWithConstraints(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clipToBounds(),
                ) {
                    val slotW = with(LocalDensity.current) { maxWidth.toPx() }.coerceAtLeast(320f)
                    LaunchedEffect(slotW) { stageWidthPx = slotW }
                    val out = outgoingTrack
                                        // dragX stays in graphicsLayer so swiping doesn't recompose every frame
                    val dragPeekDir by remember {
                        derivedStateOf {
                            val d = dragX.value
                            when {
                                d < -2f -> -1
                                d > 2f -> 1
                                else -> 0
                            }
                        }
                    }

                    if (out != null) {
                        DriveTrackHeroCard(
                            coordinator = coordinator,
                            track = out,
                            coverSize = coverSize,
                            titleStyle = titleStyle,
                            wide = wide,
                            isPlaying = false,
                            isLive = false,
                            animateTitle = false,
                            showSourcePill = false,
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    val p = slideProgress.value.coerceIn(0f, 1f)
                                    translationX = -slideDir * slotW * p
                                    val s = 1f - 0.04f * p
                                    scaleX = s
                                    scaleY = s
                                    alpha = (1f - p * 0.35f).coerceIn(0f, 1f)
                                },
                        )
                        DriveTrackHeroCard(
                            coordinator = coordinator,
                            track = track,
                            coverSize = coverSize,
                            titleStyle = titleStyle,
                            wide = wide,
                            isPlaying = isPlaying,
                            isLive = snapshot?.isLive == true,
                            animateTitle = false,
                            showSourcePill = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .repaintFrom(spot)
                                .graphicsLayer {
                                    val p = slideProgress.value.coerceIn(0f, 1f)
                                    translationX = slideDir * slotW * (1f - p)
                                    val s = 0.96f + 0.04f * p
                                    scaleX = s
                                    scaleY = s
                                    alpha = (0.65f + 0.35f * p).coerceIn(0f, 1f)
                                },
                        )
                    } else {
                        DriveTrackHeroCard(
                            coordinator = coordinator,
                            track = track,
                            coverSize = coverSize,
                            titleStyle = titleStyle,
                            wide = wide,
                            isPlaying = isPlaying,
                            isLive = snapshot?.isLive == true,
                            animateTitle = dragPeekDir == 0,
                            showSourcePill = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .repaintFrom(spot)
                                .graphicsLayer {
                                    val curDrag = dragX.value
                                    val dragFrac = (abs(curDrag) / slotW).coerceIn(0f, 1f)
                                    translationX = curDrag
                                    val s = 1f - 0.04f * dragFrac
                                    scaleX = s
                                    scaleY = s
                                },
                        )
                        val peek = when (dragPeekDir) {
                            -1 -> nextTrack
                            1 -> prevTrack
                            else -> null
                        }
                        if (peek != null) {
                            val peekSign = if (dragPeekDir < 0) 1f else -1f
                            DriveTrackHeroCard(
                                coordinator = coordinator,
                                track = peek,
                                coverSize = coverSize,
                                titleStyle = titleStyle,
                                wide = wide,
                                isPlaying = false,
                                isLive = false,
                                animateTitle = false,
                                showSourcePill = false,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .graphicsLayer {
                                        val curDrag = dragX.value
                                        val dragFrac = (abs(curDrag) / slotW).coerceIn(0f, 1f)
                                        translationX = curDrag + peekSign * slotW
                                        val s = 0.96f + 0.04f * dragFrac
                                        scaleX = s
                                        scaleY = s
                                        alpha = (0.65f + 0.35f * dragFrac).coerceIn(0f, 1f)
                                    },
                            )
                        }
                    }
                }

                                DriveSeekRail(
                    positionMs = { position.value },
                    durationMs = durationMs,
                    enabled = snapshot?.isLive != true,
                    onSeek = onSeek,
                    abLoop = abLoop?.takeIf { it.trackKey == track.key },
                    sponsorSegments = sponsorSegments,
                    bookmarks = bookmarks,
                    onOpenAbLoop = { loopTapeHost.open() },
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(if (wide) Space.step6 else Space.step5))

                                TransportBar(
                    isPlaying = isPlaying,
                    isBuffering = isBuffering,
                    canSkipPrevious = canSkip,
                    canSkipNext = canSkip,
                    onPrevious = onPrevious,
                    onToggle = onToggle,
                    onNext = onNext,
                    playSize = playSize,
                    skipSize = skipSize,
                    gap = if (wide) Space.step12 else Space.step8,
                    podcastMode = isPodcast,
                    onPodcastBack = {
                        val back = coordinator.settings.value.podcasts.skipBackSec * 1_000L
                        onSeek((position.value - back).coerceAtLeast(0L))
                    },
                    onPodcastForward = {
                        val fwd = coordinator.settings.value.podcasts.skipForwardSec * 1_000L
                        val target = if (durationMs > 0L) (position.value + fwd).coerceAtMost(durationMs) else position.value + fwd
                        onSeek(target)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(if (wide) Space.step8 else Space.step6))

                                Row(
                    horizontalArrangement = Arrangement.spacedBy(Space.step3),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (onToggleLiked != null) {
                        DriveFootPill(
                            icon = if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            label = if (liked) "Liked" else "Like",
                            highlighted = liked,
                            onClick = onToggleLiked,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    DriveFootPill(
                        icon = Icons.AutoMirrored.Rounded.QueueMusic,
                        label = "Queue",
                        highlighted = false,
                        onClick = onOpenQueue,
                        modifier = Modifier.weight(1f),
                    )
                    DriveFootPill(
                        icon = Icons.Rounded.Radio,
                        label = "Radio",
                        highlighted = false,
                        onClick = {
                            if (onStartRadio != null) onStartRadio()
                            else scope.launch { coordinator.startRadio(track) }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // Glance-safe top-right bar: essential bare controls + single Tune overflow drawer + MoreButton
        var toolsOpen by remember(track.key) { mutableStateOf(false) }
        val sync = coordinator.sync
        val syncPeersFlow = remember(sync) { sync?.peers ?: kotlinx.coroutines.flow.flowOf(emptyList()) }
        val syncPeers by syncPeersFlow.collectAsState(initial = sync?.peers?.value ?: emptyList())
        val hasSyncedPeer = syncPeers.any { it.connected }
        val soundTint = when {
            !soundSupported -> ValenColors.Text3
            soundActive -> ValenColors.Primary
            else -> ValenColors.Text
        }

        Column(
            horizontalAlignment = Alignment.End,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = chrome.gutter - Space.step2, top = topBarTop),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step1),
            ) {
                if (!chrome.compact && onVolume != null) {
                    VolumeSlider(
                        volume = volume,
                        onVolume = onVolume,
                        railWidth = 104.dp,
                        modifier = Modifier.padding(end = Space.step2),
                    )
                }
                if (onOpenSound != null) {
                    IconTap(
                        icon = Icons.Rounded.GraphicEq,
                        label = "Sound",
                        onClick = onOpenSound,
                        tint = soundTint,
                        iconSize = 23.dp,
                    )
                }
                AutoSkipButton(
                    coordinator = coordinator,
                    currentTrack = track,
                    iconSize = 22.dp,
                    inactiveTint = ValenColors.Text,
                )
                if (!chrome.compact) {
                    if (hasSyncedPeer) {
                        SyncDevicesIconButton(
                            coordinator = coordinator,
                            iconSize = 22.dp,
                            tint = ValenColors.Text,
                        )
                    }
                    if (coordinator.cast != null) {
                        IconTap(
                            icon = Icons.Rounded.Cast,
                            label = "Devices & Cast",
                            onClick = onOpenCast,
                            tint = if (castConnected) ValenColors.Primary else ValenColors.Text,
                            iconSize = 22.dp,
                        )
                    }
                }
                IconTap(
                    icon = Icons.Rounded.Tune,
                    label = if (toolsOpen) "Hide drive tools" else "Drive tools",
                    onClick = { toolsOpen = !toolsOpen },
                    tint = if (toolsOpen || (chrome.compact && castConnected)) ValenColors.Primary else ValenColors.Text2,
                    iconSize = 22.dp,
                )
                MoreButton(track = track, origin = MenuOrigin.Player, tint = ValenColors.Text, iconSize = 24.dp)
            }
            StageOverflowDrawer(
                visible = toolsOpen,
                compact = chrome.compact,
                coordinator = coordinator,
                track = track,
                showAutoSkip = false,
                showCast = chrome.compact,
                castConnected = castConnected,
                showSync = chrome.compact,
                showMiniPlayer = !chrome.compact,
                showBedside = true,
                onDismiss = { toolsOpen = false },
                onCast = onOpenCast,
                onBedside = onOpenBedside,
                modifier = Modifier.padding(end = Space.step2),
            )
        }
    }
}

@Composable
private fun DriveSeekRail(
    positionMs: () -> Long,
    durationMs: Long,
    enabled: Boolean,
    onSeek: (Long) -> Unit,
    abLoop: app.valen.core.AbLoop?,
    sponsorSegments: List<app.valen.core.SponsorSegment>,
    bookmarks: List<app.valen.core.PodcastBookmark>,
    onOpenAbLoop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var scrub by remember { mutableStateOf<Float?>(null) }
    val fraction by remember(durationMs) {
        derivedStateOf {
            scrub ?: if (durationMs > 0L) (positionMs().toFloat() / durationMs).coerceIn(0f, 1f) else 0f
        }
    }
    val shownSecondMs by remember(durationMs) {
        derivedStateOf {
            val ms = scrub?.let { (it * durationMs).toLong() } ?: positionMs()
            (ms / 1000L) * 1000L
        }
    }

    Column(modifier = modifier) {
        ProgressRail(
            valueProvider = { fraction },
            enabled = enabled && durationMs > 0L,
            onScrub = { scrub = it },
            onCommit = { frac ->
                scrub = null
                if (durationMs > 0L) onSeek((frac * durationMs).toLong())
            },
            height = 38.dp,
            rest = 14.dp,
            active = 18.dp,
            drop = { frac -> formatTime((frac * durationMs).toLong()) },
            abLoop = abLoop,
            sponsorSegments = sponsorSegments,
            bookmarks = bookmarks,
            onOpenAbLoop = onOpenAbLoop,
            durationMs = durationMs,
        )
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = formatTime(shownSecondMs),
                style = timeStyle(large = true),
                color = ValenColors.Text2,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (durationMs > 0L) "-" + formatTime((durationMs - shownSecondMs).coerceAtLeast(0L)) else formatTime(0L),
                style = timeStyle(large = true),
                color = ValenColors.Text2,
            )
        }
    }
}

@Composable
private fun DriveFootPill(
    icon: ImageVector,
    label: String,
    highlighted: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val src = rememberInteraction()
    val tint = if (highlighted) ValenColors.Primary else ValenColors.Text
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(56.dp)
            .pressScale(src)
            .tap(
                onClick = onClick,
                shape = Radii.pillShape,
                source = src,
                rest = if (highlighted) ValenColors.Container else ValenColors.Fill,
            )
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = label
            },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = Space.step4),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(Space.step2))
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DriveTrackHeroCard(
    coordinator: PlaybackCoordinator,
    track: Track,
    coverSize: Dp,
    titleStyle: androidx.compose.ui.text.TextStyle,
    wide: Boolean,
    isPlaying: Boolean,
    isLive: Boolean,
    animateTitle: Boolean,
    showSourcePill: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (wide) Space.step8 else Space.step5),
        modifier = modifier,
    ) {
        Box(modifier = Modifier.size(coverSize)) {
            Artwork(
                url = track.artworkUrl,
                shape = Radii.cardShape,
                contentDescription = track.title,
                iconSize = 44.dp,
                modifier = Modifier
                    .fillMaxSize()
                    .breathe(isPlaying)
                    .pasted(seed = track.key.hashCode(), source = rememberInteraction())
                    .taped(track.key),
            )
        }
        Column(
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.weight(1f),
        ) {
            if (showSourcePill) {
                StageSourceSwitcher(
                    coordinator = coordinator,
                    track = track,
                    isPlaying = isPlaying,
                    isLive = isLive,
                    skin = SourceSkin.DriveGlancePill,
                )
                Spacer(Modifier.height(Space.step3))
            }
            if (animateTitle) {
                KineticText(
                    text = track.title,
                    style = titleStyle,
                    color = ValenColors.Text,
                    maxLines = 2,
                )
            } else {
                Text(
                    text = track.title,
                    style = titleStyle,
                    color = ValenColors.Text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(Space.step2))
            StageArtistCredits(
                coordinator = coordinator,
                track = track,
                style = MaterialTheme.typography.titleLarge.copy(
                    fontSize = if (wide) 22.sp else 18.sp,
                    lineHeight = if (wide) 26.sp else 22.sp,
                    fontWeight = FontWeight.Medium,
                ),
                includeAlbum = wide,
            )
        }
    }
}
