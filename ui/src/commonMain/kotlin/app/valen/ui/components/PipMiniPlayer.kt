/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.valen.core.PipBackdrop
import app.valen.core.PipConfig
import app.valen.core.PipSizePreset
import app.valen.core.PipState
import app.valen.core.PipStyle
import app.valen.core.Track
import app.valen.ui.artwork.ArtworkPalette
import app.valen.ui.artwork.ArtworkTones
import app.valen.ui.artwork.rememberSettledTones
import app.valen.ui.lyrics.PipLiveLyricCaption
import app.valen.ui.lyrics.PipLyricsStage
import app.valen.ui.lyrics.rememberPipPlaybackClock
import app.valen.ui.menu.LiquidHeart
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.Tonal
import app.valen.ui.theme.ValenColors
import app.valen.ui.theme.ValenTheme
import app.valen.ui.theme.timeStyle
import app.valen.ui.util.formatTime
import app.valen.ui.util.systemReducedMotion
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Desktop Picture-in-Picture mini player host hook exposed to `:ui`.
 * Null on platforms without a floating mini-player window (such as Android).
 */
@Immutable
data class MiniPlayerHost(
    val open: Boolean,
    val toggle: () -> Unit,
)

val LocalMiniPlayer = compositionLocalOf<MiniPlayerHost?> { null }

private val CHROMA_KEY_GREEN = Color(0xFF00FF00)

/**
 * Hardcore Valen-designed, streamer-grade Picture-in-Picture mini player for Linux and Windows.
 *
 * Supports four Valen styles ([PipStyle.STREET_POSTER], [PipStyle.VINYL_DECK],
 * [PipStyle.STREAM_HUD], [PipStyle.FULL_BLEED]), a full synced Valen Lyrics Stage (`Y`), three
 * backdrop modes including OBS Chroma Key (`#00FF00`), live Studio Customizer (`C`), and adaptive
 * horizontal banner layouts.
 */
@Composable
fun PipMiniPlayerContent(
    state: PipState,
    onToggle: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onSetVolume: (Float) -> Unit,
    onToggleLike: () -> Unit,
    onRetryLyrics: () -> Unit,
    onRestoreMain: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    config: PipConfig = PipConfig(),
    onUpdateConfig: (PipConfig) -> Unit = {},
    onApplySizePreset: (PipSizePreset) -> Unit = {},
    customizerOpen: Boolean = false,
    onToggleCustomizer: () -> Unit = {},
    onWindowDragStart: () -> Unit = {},
    onWindowDrag: () -> Unit = {},
    onWindowDragEnd: () -> Unit = {},
) {
    ValenTheme(reducedMotion = systemReducedMotion()) {
        val track = state.track
        val isPlaying = state.isPlaying
        val isBuffering = state.isBuffering
        val canSkip = state.canSkip
        val durationMs = state.durationMs.takeIf { it > 0L } ?: track?.durationMs ?: 0L
        val volume = state.volume

        val clock = rememberPipPlaybackClock(
            trackKey = track?.key,
            reportedPositionMs = state.positionMs,
            playing = isPlaying,
            buffering = isBuffering,
            rate = state.playbackRate,
            smooth = true,
        )

        val overridePreset = config.accentOverride
        val useCoverColor = overridePreset == null && state.followCover
        val effectiveSeed = overridePreset?.seedHex ?: state.colorPreset.seedHex
        ArtworkPalette.followCover = useCoverColor
        ArtworkPalette.seedColor = Color(effectiveSeed)
        val tones = rememberSettledTones(track?.artworkUrl)
        val scheme = remember(tones.accent, useCoverColor, effectiveSeed) {
            Tonal.scheme(if (useCoverColor) tones.accent else Color(effectiveSeed), black = !useCoverColor)
        }
        ValenColors.scheme = scheme

        val targetAccent = if (overridePreset != null) Color(overridePreset.seedHex) else tones.bright
        val accent by animateColorAsState(targetAccent, Motion.tint(), label = "pipAccent")

        val videoUrl = state.videoUrl?.takeIf { state.musicVideoEnabled }
        var preferCover by remember(track?.key) { mutableStateOf(false) }

        var hovered by remember { mutableStateOf(false) }
        var unmuteVolume by remember { mutableStateOf(0.6f) }
        var volumeHudNonce by remember { mutableIntStateOf(0) }
        var showVolumeHud by remember { mutableStateOf(false) }
        LaunchedEffect(volumeHudNonce) {
            if (volumeHudNonce > 0) {
                showVolumeHud = true
                delay(1200)
                showVolumeHud = false
            }
        }

        fun adjustVolume(delta: Float) {
            val next = ((volume + delta) / 0.05f).roundToInt() * 0.05f
            val clamped = next.coerceIn(0f, 1f)
            if (clamped > 0.001f) unmuteVolume = clamped
            volumeHudNonce++
            onSetVolume(clamped)
        }

        fun toggleMute() {
            if (volume > 0.001f) {
                unmuteVolume = volume
                volumeHudNonce++
                onSetVolume(0f)
            } else {
                volumeHudNonce++
                onSetVolume(unmuteVolume.coerceIn(0.1f, 1f))
            }
        }

        val reduced = LocalReducedMotion.current
        val pulseTime = rememberPipClock(running = isPlaying && track != null && !reduced)
        val isChroma = config.backdrop == PipBackdrop.CHROMA_GREEN

        // Outer host: in Chroma mode, pure #00FF00 wraps a floating rounded card for instant OBS keying.
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(if (isChroma) CHROMA_KEY_GREEN else Color.Black)
                .padding(if (isChroma) 8.dp else 0.dp)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            when (event.type) {
                                PointerEventType.Enter -> hovered = true
                                PointerEventType.Exit -> hovered = false
                                PointerEventType.Scroll -> {
                                    if (!customizerOpen) {
                                        val dy = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                        if (dy != 0f) {
                                            adjustVolume(if (dy < 0f) 0.05f else -0.05f)
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
        ) {
            val cardShape = if (isChroma) RoundedCornerShape(18.dp) else RectangleShape
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(cardShape)
                    .background(if (config.backdrop == PipBackdrop.OLED) Color.Black else ValenColors.Background)
                    .orbitingPipRim(
                        accent = accent,
                        playing = isPlaying && track != null,
                        timeState = pulseTime,
                        cornerRadius = if (isChroma) 18.dp else 0.dp,
                    ),
            ) {
                val compactStrip = maxHeight < 185.dp
                val showChrome = if (config.cleanObsMode) hovered else (hovered || !isPlaying)
                val toggleLyrics = { onUpdateConfig(config.copy(lyricsMode = !config.lyricsMode)) }

                if (track == null) {
                    EmptyPipBody(
                        tones = tones,
                        accent = accent,
                        backdrop = config.backdrop,
                        onOpenCustomizer = onToggleCustomizer,
                        onRestoreMain = onRestoreMain,
                        onClose = onClose,
                        onDragStart = onWindowDragStart,
                        onDrag = onWindowDrag,
                        onDragEnd = onWindowDragEnd,
                    )
                } else if (compactStrip) {
                    BannerStripPipBody(
                        state = state,
                        track = track,
                        clock = clock,
                        config = config,
                        tones = tones,
                        accent = accent,
                        pulseTime = pulseTime,
                        hovered = hovered,
                        isPlaying = isPlaying,
                        isBuffering = isBuffering,
                        canSkip = canSkip,
                        durationMs = durationMs,
                        onToggleLyrics = toggleLyrics,
                        onOpenCustomizer = onToggleCustomizer,
                        onToggleLike = onToggleLike,
                        onPrevious = onPrevious,
                        onToggle = onToggle,
                        onNext = onNext,
                        onRestoreMain = onRestoreMain,
                        onClose = onClose,
                        onDragStart = onWindowDragStart,
                        onDrag = onWindowDrag,
                        onDragEnd = onWindowDragEnd,
                    )
                } else if (config.lyricsMode) {
                    LyricsPipBody(
                        state = state,
                        track = track,
                        clock = clock,
                        config = config,
                        onRetryLyrics = onRetryLyrics,
                        isPlaying = isPlaying,
                        isBuffering = isBuffering,
                        canSkip = canSkip,
                        durationMs = durationMs,
                        volume = volume,
                        tones = tones,
                        accent = accent,
                        pulseTime = pulseTime,
                        hovered = hovered,
                        showDock = showChrome,
                        liked = state.liked,
                        onToggleLyricsMode = toggleLyrics,
                        onOpenCustomizer = onToggleCustomizer,
                        onToggleLike = onToggleLike,
                        onToggleMute = ::toggleMute,
                        onPrevious = onPrevious,
                        onToggle = onToggle,
                        onNext = onNext,
                        onSeek = onSeek,
                        onRestoreMain = onRestoreMain,
                        onClose = onClose,
                        onDragStart = onWindowDragStart,
                        onDrag = onWindowDrag,
                        onDragEnd = onWindowDragEnd,
                    )
                } else {
                    when (config.style) {
                        PipStyle.STREET_POSTER -> StreetPosterPipBody(
                            state = state,
                            track = track,
                            clock = clock,
                            config = config,
                            tones = tones,
                            accent = accent,
                            pulseTime = pulseTime,
                            showChrome = showChrome,
                            isPlaying = isPlaying,
                            isBuffering = isBuffering,
                            canSkip = canSkip,
                            durationMs = durationMs,
                            volume = volume,
                            liked = state.liked,
                            onToggleLyrics = toggleLyrics,
                            onOpenCustomizer = onToggleCustomizer,
                            onToggleLike = onToggleLike,
                            onToggleMute = ::toggleMute,
                            onPrevious = onPrevious,
                            onToggle = onToggle,
                            onNext = onNext,
                            onSeek = onSeek,
                            onRestoreMain = onRestoreMain,
                            onClose = onClose,
                            onDragStart = onWindowDragStart,
                            onDrag = onWindowDrag,
                            onDragEnd = onWindowDragEnd,
                        )
                        PipStyle.VINYL_DECK -> VinylDeckPipBody(
                            state = state,
                            track = track,
                            clock = clock,
                            config = config,
                            tones = tones,
                            accent = accent,
                            pulseTime = pulseTime,
                            showChrome = showChrome,
                            isPlaying = isPlaying,
                            isBuffering = isBuffering,
                            canSkip = canSkip,
                            durationMs = durationMs,
                            volume = volume,
                            liked = state.liked,
                            onToggleLyrics = toggleLyrics,
                            onOpenCustomizer = onToggleCustomizer,
                            onToggleLike = onToggleLike,
                            onToggleMute = ::toggleMute,
                            onPrevious = onPrevious,
                            onToggle = onToggle,
                            onNext = onNext,
                            onSeek = onSeek,
                            onRestoreMain = onRestoreMain,
                            onClose = onClose,
                            onDragStart = onWindowDragStart,
                            onDrag = onWindowDrag,
                            onDragEnd = onWindowDragEnd,
                        )
                        PipStyle.STREAM_HUD -> StreamHudPipBody(
                            state = state,
                            track = track,
                            clock = clock,
                            config = config,
                            tones = tones,
                            accent = accent,
                            pulseTime = pulseTime,
                            showChrome = showChrome,
                            isPlaying = isPlaying,
                            isBuffering = isBuffering,
                            canSkip = canSkip,
                            durationMs = durationMs,
                            volume = volume,
                            liked = state.liked,
                            onToggleLyrics = toggleLyrics,
                            onOpenCustomizer = onToggleCustomizer,
                            onToggleLike = onToggleLike,
                            onToggleMute = ::toggleMute,
                            onPrevious = onPrevious,
                            onToggle = onToggle,
                            onNext = onNext,
                            onSeek = onSeek,
                            onRestoreMain = onRestoreMain,
                            onClose = onClose,
                            onDragStart = onWindowDragStart,
                            onDrag = onWindowDrag,
                            onDragEnd = onWindowDragEnd,
                        )
                        PipStyle.FULL_BLEED -> FullBleedPipBody(
                            state = state,
                            track = track,
                            clock = clock,
                            config = config,
                            isPlaying = isPlaying,
                            isBuffering = isBuffering,
                            canSkip = canSkip,
                            durationMs = durationMs,
                            volume = volume,
                            tones = tones,
                            accent = accent,
                            pulseTime = pulseTime,
                            showChrome = showChrome,
                            liked = state.liked,
                            videoUrl = videoUrl,
                            preferCover = preferCover,
                            onToggleLyricsMode = toggleLyrics,
                            onOpenCustomizer = onToggleCustomizer,
                            onToggleVideo = { preferCover = !preferCover },
                            onToggleLike = onToggleLike,
                            onToggleMute = ::toggleMute,
                            onPrevious = onPrevious,
                            onToggle = onToggle,
                            onNext = onNext,
                            onSeek = onSeek,
                            onRestoreMain = onRestoreMain,
                            onClose = onClose,
                            onDragStart = onWindowDragStart,
                            onDrag = onWindowDrag,
                            onDragEnd = onWindowDragEnd,
                        )
                    }
                }

                // Transient volume HUD pill (Valen liquid glass)
                AnimatedVisibility(
                    visible = showVolumeHud && !customizerOpen,
                    enter = fadeIn(Motion.fade()),
                    exit = fadeOut(Motion.fade()),
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = Space.step3).zIndex(5f),
                ) {
                    GlassSurface(
                        shape = Radii.pillShape,
                        tint = tones.chrome,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        ) {
                            Icon(
                                imageVector = if (volume <= 0.001f) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "${(volume * 100f).roundToInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White,
                            )
                        }
                    }
                }

                // Studio Customizer Overlay (toggled via Tune button or `C`)
                PipCustomizerOverlay(
                    visible = customizerOpen,
                    config = config,
                    accent = accent,
                    onUpdateConfig = onUpdateConfig,
                    onApplySizePreset = onApplySizePreset,
                    onDismiss = onToggleCustomizer,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

/* ==============================================================================================
 * STYLE 1: STREET POSTER — Hardcore Valen (sprayed wall grain, animated graffiti tag, kinetic
 * tear-and-slap taped poster cover, spectrum bars, live karaoke lyrics, dripping progress ribbon)
 * ============================================================================================== */

@Composable
private fun StreetPosterPipBody(
    state: PipState,
    track: Track,
    clock: LongState,
    config: PipConfig,
    tones: ArtworkTones,
    accent: Color,
    pulseTime: FloatState,
    showChrome: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    canSkip: Boolean,
    durationMs: Long,
    volume: Float,
    liked: Boolean,
    onToggleLyrics: () -> Unit,
    onOpenCustomizer: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleMute: () -> Unit,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onRestoreMain: () -> Unit,
    onClose: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: () -> Unit,
    onDragEnd: () -> Unit,
) {
    val reduced = LocalReducedMotion.current
    val restAngle = remember(track.key) { (Random(track.key.hashCode()).nextFloat() * 2f - 1f) * 2.4f }
    val tilt by animateFloatAsState(
        targetValue = if (showChrome || reduced) 0f else restAngle,
        animationSpec = Motion.lean(),
        label = "streetTilt",
    )

    val backdrop = remember { Backdrop() }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .pipWindowDrag(onDragStart = onDragStart, onDrag = onDrag, onDragEnd = onDragEnd)
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { onRestoreMain() }) },
    ) {
        val wide = maxWidth >= 290.dp
        val posterSide = (minOf(maxWidth - 64.dp, maxHeight * 0.41f)).coerceIn(86.dp, 212.dp)

        CompositionLocalProvider(LocalBackdrop provides backdrop) {
            Box(Modifier.fillMaxSize().backdropSource(backdrop)) {
                PipWallBackdrop(tones = tones, backdrop = config.backdrop, isPlaying = isPlaying)

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = Space.step3 + 2.dp, end = Space.step3 + 2.dp, top = Space.step2 + 2.dp, bottom = Space.step3 + 4.dp),
                ) {
                    // Top editorial header: Valen street tag + rolling odometer timestamp
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth().height(26.dp),
                    ) {
                        if (config.showTag) {
                            Tag(
                                ink = accent,
                                mist = accent.copy(alpha = 0.42f),
                                replay = track.key,
                                modifier = Modifier.height(22.dp),
                            )
                        } else {
                            Spacer(Modifier.width(1.dp))
                        }
                        if (config.showTime) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .clip(Radii.pillShape)
                                    .background(Color.Black.copy(alpha = 0.38f))
                                    .border(1.dp, accent.copy(alpha = 0.28f), Radii.pillShape)
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(5.dp)
                                        .clip(CircleShape)
                                        .background(if (isPlaying) accent else Color.White.copy(alpha = 0.4f)),
                                )
                                OdometerNumber(
                                    value = formatTime((clock.longValue / 1000L) * 1000L),
                                    style = timeStyle().copy(fontWeight = FontWeight.SemiBold),
                                    color = Color.White.copy(alpha = 0.92f),
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    Spacer(Modifier.weight(1f))

                    // Taped kinetic street poster — tears & slaps on every track change!
                    // clip = false on shadow so the serrated corner tape cleanly overhangs onto the wall.
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(posterSide)
                            .graphicsLayer { rotationZ = tilt }
                            .shadow(
                                elevation = 20.dp,
                                shape = RoundedCornerShape(6.dp),
                                clip = false,
                                ambientColor = accent.copy(alpha = 0.42f),
                                spotColor = Color.Black.copy(alpha = 0.85f),
                            ),
                    ) {
                        Posters(
                            item = track,
                            key = { it.key },
                            back = false,
                            same = { a, b -> a.artworkUrl != null && a.artworkUrl == b.artworkUrl },
                            modifier = Modifier.fillMaxSize(),
                        ) { shown, entry, onReady ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .taped(key = shown.key, already = entry == PosterEntry.Returned)
                                    .clip(RoundedCornerShape(6.dp))
                                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(6.dp)),
                            ) {
                                Artwork(
                                    url = shown.artworkUrl,
                                    shape = RoundedCornerShape(6.dp),
                                    contentDescription = shown.title,
                                    measure = true,
                                    decodeSize = 420.dp,
                                    iconSize = 42.dp,
                                    onReady = onReady,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }

                    Spacer(Modifier.weight(1f))
                    Spacer(Modifier.height(6.dp))

                    // Beat-reactive graffiti visualizer + live Valen karaoke lyric + track identity
                    Column(
                        verticalArrangement = Arrangement.spacedBy(Space.step2),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (config.showVisualizer) {
                            GraffitiBeatVisualizer(
                                trackKey = track.key,
                                lyrics = state.lyrics,
                                clock = clock,
                                playing = isPlaying,
                                accent = accent,
                                intenseDrips = true,
                                modifier = Modifier.fillMaxWidth().height(46.dp),
                            )
                        }
                        if (config.showIdleLyrics) {
                            PipLiveLyricCaption(
                                state = state,
                                track = track,
                                clock = clock,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        PipTrackIdentity(track = track, accent = accent, editorial = true)
                    }
                }

                // Dripping paint progress ribbon along bottom
                LuminousProgressRibbon(
                    positionMs = { clock.longValue },
                    durationMs = durationMs,
                    accent = accent,
                    drips = true,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(14.dp),
                )
            }

            PipHoverControlOverlay(
                visible = showChrome,
                track = track,
                clock = clock,
                durationMs = durationMs,
                volume = volume,
                isPlaying = isPlaying,
                isBuffering = isBuffering,
                canSkip = canSkip,
                liked = liked,
                tones = tones,
                accent = accent,
                wide = wide,
                lyricsActive = false,
                videoToggle = null,
                onToggleLyrics = onToggleLyrics,
                onOpenCustomizer = onOpenCustomizer,
                onToggleLike = onToggleLike,
                onToggleMute = onToggleMute,
                onPrevious = onPrevious,
                onToggle = onToggle,
                onNext = onNext,
                onSeek = onSeek,
                onRestoreMain = onRestoreMain,
                onClose = onClose,
            )
        }
    }
}

/* ==============================================================================================
 * STYLE 2: VINYL DECK — Taped square record sleeve + spinning 33⅓ RPM micro-grooved vinyl disc
 * ============================================================================================== */

@Composable
private fun VinylDeckPipBody(
    state: PipState,
    track: Track,
    clock: LongState,
    config: PipConfig,
    tones: ArtworkTones,
    accent: Color,
    pulseTime: FloatState,
    showChrome: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    canSkip: Boolean,
    durationMs: Long,
    volume: Float,
    liked: Boolean,
    onToggleLyrics: () -> Unit,
    onOpenCustomizer: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleMute: () -> Unit,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onRestoreMain: () -> Unit,
    onClose: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: () -> Unit,
    onDragEnd: () -> Unit,
) {
    val reduced = LocalReducedMotion.current
    val slideOut by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0.35f,
        animationSpec = Motion.lean(),
        label = "vinylSlide",
    )

    val backdrop = remember { Backdrop() }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .pipWindowDrag(onDragStart = onDragStart, onDrag = onDrag, onDragEnd = onDragEnd)
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { onRestoreMain() }) },
    ) {
        val wide = maxWidth >= 290.dp
        val sleeveSide = (minOf(maxWidth * 0.48f, maxHeight * 0.40f)).coerceIn(86.dp, 192.dp)

        CompositionLocalProvider(LocalBackdrop provides backdrop) {
            Box(Modifier.fillMaxSize().backdropSource(backdrop)) {
                PipWallBackdrop(tones = tones, backdrop = config.backdrop, isPlaying = isPlaying)

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = Space.step3 + 2.dp, end = Space.step3 + 2.dp, top = Space.step2 + 2.dp, bottom = Space.step3 + 4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth().height(24.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (config.showTag) {
                                Tag(
                                    ink = accent,
                                    mist = accent.copy(alpha = 0.4f),
                                    initial = true,
                                    replay = track.key,
                                    modifier = Modifier.height(18.dp),
                                )
                            }
                            Text(
                                text = if (isPlaying) "33⅓ RPM" else "HOLD",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.sp,
                                    letterSpacing = 0.08.em,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                color = if (isPlaying) accent else Color.White.copy(alpha = 0.5f),
                            )
                        }
                        if (config.showTime) {
                            OdometerNumber(
                                value = "${formatTime((clock.longValue / 1000L) * 1000L)} / ${formatTime(durationMs)}",
                                style = timeStyle(),
                                color = Color.White.copy(alpha = 0.78f),
                            )
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    Spacer(Modifier.weight(1f))

                    // Record sleeve + spinning vinyl disc peeking out to the right
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.fillMaxWidth().height(sleeveSide + 12.dp),
                    ) {
                        // Spinning vinyl disc
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .offset(x = sleeveSide * (0.28f + 0.16f * slideOut))
                                .size(sleeveSide * 0.94f)
                                .graphicsLayer {
                                    rotationZ = if (reduced) 0f else (pulseTime.floatValue * 48f) % 360f
                                },
                        ) {
                            VinylDiscCanvas(accent = accent, modifier = Modifier.fillMaxSize())
                            Artwork(
                                url = track.artworkUrl,
                                shape = CircleShape,
                                contentDescription = null,
                                measure = false,
                                decodeSize = 140.dp,
                                iconSize = 14.dp,
                                modifier = Modifier
                                    .size(sleeveSide * 0.34f)
                                    .clip(CircleShape)
                                    .border(1.5.dp, accent.copy(alpha = 0.55f), CircleShape),
                            )
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF0A0A0D))
                                    .border(1.dp, Color.White.copy(alpha = 0.3f), CircleShape),
                            )
                        }

                        // Taped sleeve on left — clip = false on shadow so corner tape overhangs cleanly
                        Box(
                            modifier = Modifier
                                .offset(x = -sleeveSide * 0.18f)
                                .size(sleeveSide)
                                .shadow(18.dp, RoundedCornerShape(8.dp), clip = false, spotColor = Color.Black.copy(alpha = 0.9f))
                                .taped(key = track.key)
                                .clip(RoundedCornerShape(8.dp))
                                .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(8.dp)),
                        ) {
                            Artwork(
                                url = track.artworkUrl,
                                shape = RoundedCornerShape(8.dp),
                                contentDescription = track.title,
                                measure = true,
                                animate = true,
                                decodeSize = 360.dp,
                                iconSize = 38.dp,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }

                    Spacer(Modifier.weight(1f))
                    Spacer(Modifier.height(6.dp))

                    Column(
                        verticalArrangement = Arrangement.spacedBy(Space.step2),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (config.showVisualizer) {
                            GraffitiBeatVisualizer(
                                trackKey = track.key,
                                lyrics = state.lyrics,
                                clock = clock,
                                playing = isPlaying,
                                accent = accent,
                                intenseDrips = true,
                                modifier = Modifier.fillMaxWidth().height(38.dp),
                            )
                        }
                        if (config.showIdleLyrics) {
                            PipLiveLyricCaption(
                                state = state,
                                track = track,
                                clock = clock,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        PipTrackIdentity(track = track, accent = accent, editorial = true)
                    }
                }

                LuminousProgressRibbon(
                    positionMs = { clock.longValue },
                    durationMs = durationMs,
                    accent = accent,
                    drips = false,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(10.dp),
                )
            }

            PipHoverControlOverlay(
                visible = showChrome,
                track = track,
                clock = clock,
                durationMs = durationMs,
                volume = volume,
                isPlaying = isPlaying,
                isBuffering = isBuffering,
                canSkip = canSkip,
                liked = liked,
                tones = tones,
                accent = accent,
                wide = wide,
                lyricsActive = false,
                videoToggle = null,
                onToggleLyrics = onToggleLyrics,
                onOpenCustomizer = onOpenCustomizer,
                onToggleLike = onToggleLike,
                onToggleMute = onToggleMute,
                onPrevious = onPrevious,
                onToggle = onToggle,
                onNext = onNext,
                onSeek = onSeek,
                onRestoreMain = onRestoreMain,
                onClose = onClose,
            )
        }
    }
}

/* ==============================================================================================
 * STYLE 3: BROADCAST HUD — Built for Twitch / YouTube / OBS Streamers
 * ============================================================================================== */

@Composable
private fun StreamHudPipBody(
    state: PipState,
    track: Track,
    clock: LongState,
    config: PipConfig,
    tones: ArtworkTones,
    accent: Color,
    pulseTime: FloatState,
    showChrome: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    canSkip: Boolean,
    durationMs: Long,
    volume: Float,
    liked: Boolean,
    onToggleLyrics: () -> Unit,
    onOpenCustomizer: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleMute: () -> Unit,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onRestoreMain: () -> Unit,
    onClose: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: () -> Unit,
    onDragEnd: () -> Unit,
) {
    val backdrop = remember { Backdrop() }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .pipWindowDrag(onDragStart = onDragStart, onDrag = onDrag, onDragEnd = onDragEnd)
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { onRestoreMain() }) },
    ) {
        val wide = maxWidth >= 290.dp
        val artSide = (minOf(maxWidth * 0.34f, maxHeight * 0.38f)).coerceIn(72.dp, 120.dp)

        CompositionLocalProvider(LocalBackdrop provides backdrop) {
            Box(Modifier.fillMaxSize().backdropSource(backdrop)) {
                PipWallBackdrop(tones = tones, backdrop = config.backdrop, isPlaying = isPlaying)

                Column(
                    verticalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = Space.step3 + 2.dp, end = Space.step3 + 2.dp, top = Space.step3, bottom = Space.step3 + 4.dp),
                ) {
                    // Top broadcast strip: pulsing ON AIR badge + Valen monogram + rolling odometer
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(accent.copy(alpha = 0.16f))
                                .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            PulsingDot(playing = isPlaying, accent = accent, timeState = pulseTime)
                            Text(
                                text = if (isPlaying) "NOW PLAYING" else "PAUSED",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.1.em,
                                ),
                                color = Color.White,
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (config.showTime) {
                                OdometerNumber(
                                    value = formatTime((clock.longValue / 1000L) * 1000L),
                                    style = timeStyle().copy(fontWeight = FontWeight.SemiBold),
                                    color = Color.White.copy(alpha = 0.9f),
                                )
                            }
                            if (config.showTag) {
                                Tag(
                                    ink = accent,
                                    mist = accent.copy(alpha = 0.35f),
                                    initial = true,
                                    replay = track.key,
                                    modifier = Modifier.height(17.dp),
                                )
                            }
                        }
                    }

                    // Middle: Crisp framed album cover + high-contrast streamer track typography
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Space.step3),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(artSide)
                                .shadow(14.dp, RoundedCornerShape(14.dp), spotColor = accent.copy(alpha = 0.45f))
                                .clip(RoundedCornerShape(14.dp))
                                .border(1.5.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(14.dp)),
                        ) {
                            Artwork(
                                url = track.artworkUrl,
                                shape = RoundedCornerShape(14.dp),
                                contentDescription = track.title,
                                measure = true,
                                animate = true,
                                decodeSize = 260.dp,
                                iconSize = 30.dp,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = track.title,
                                style = MaterialTheme.typography.headlineSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 19.sp,
                                    lineHeight = 22.sp,
                                ),
                                color = Color.White,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = track.artist,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = track.provider.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.5f),
                                maxLines = 1,
                            )
                        }
                    }

                    // Bottom: Live karaoke lyric + beat-reactive graffiti visualizer
                    Column(
                        verticalArrangement = Arrangement.spacedBy(Space.step2),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (config.showIdleLyrics) {
                            PipLiveLyricCaption(
                                state = state,
                                track = track,
                                clock = clock,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (config.showVisualizer) {
                            GraffitiBeatVisualizer(
                                trackKey = track.key,
                                lyrics = state.lyrics,
                                clock = clock,
                                playing = isPlaying,
                                accent = accent,
                                intenseDrips = true,
                                modifier = Modifier.fillMaxWidth().height(44.dp),
                            )
                        }
                    }
                }

                LuminousProgressRibbon(
                    positionMs = { clock.longValue },
                    durationMs = durationMs,
                    accent = accent,
                    drips = false,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(10.dp),
                )
            }

            PipHoverControlOverlay(
                visible = showChrome,
                track = track,
                clock = clock,
                durationMs = durationMs,
                volume = volume,
                isPlaying = isPlaying,
                isBuffering = isBuffering,
                canSkip = canSkip,
                liked = liked,
                tones = tones,
                accent = accent,
                wide = wide,
                lyricsActive = false,
                videoToggle = null,
                onToggleLyrics = onToggleLyrics,
                onOpenCustomizer = onOpenCustomizer,
                onToggleLike = onToggleLike,
                onToggleMute = onToggleMute,
                onPrevious = onPrevious,
                onToggle = onToggle,
                onNext = onNext,
                onSeek = onSeek,
                onRestoreMain = onRestoreMain,
                onClose = onClose,
            )
        }
    }
}

/* ==============================================================================================
 * STYLE 4: FULL BLEED — Full-frame cinema cover / live music video + karaoke caption
 * ============================================================================================== */

@Composable
private fun FullBleedPipBody(
    state: PipState,
    track: Track,
    clock: LongState,
    config: PipConfig,
    isPlaying: Boolean,
    isBuffering: Boolean,
    canSkip: Boolean,
    durationMs: Long,
    volume: Float,
    tones: ArtworkTones,
    accent: Color,
    pulseTime: FloatState,
    showChrome: Boolean,
    liked: Boolean,
    videoUrl: String?,
    preferCover: Boolean,
    onToggleLyricsMode: () -> Unit,
    onOpenCustomizer: () -> Unit,
    onToggleVideo: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleMute: () -> Unit,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onRestoreMain: () -> Unit,
    onClose: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: () -> Unit,
    onDragEnd: () -> Unit,
) {
    val reduced = LocalReducedMotion.current
    val artScale by animateFloatAsState(
        targetValue = if (isPlaying && !reduced) 1.035f else 1f,
        animationSpec = tween(durationMillis = 650, easing = Motion.Standard),
        label = "pipArtBreath",
    )
    var videoReady by remember(track.key, preferCover, videoUrl) { mutableStateOf(false) }
    val videoAlpha by animateFloatAsState(
        targetValue = if (videoUrl != null && !preferCover && videoReady) 1f else 0f,
        animationSpec = Motion.fade(),
        label = "pipVideoAlpha",
    )
    val deepTint by animateColorAsState(tones.deep, Motion.tint(), label = "pipDeepTint")
    val backdrop = remember { Backdrop() }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .pipWindowDrag(onDragStart = onDragStart, onDrag = onDrag, onDragEnd = onDragEnd)
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { onRestoreMain() }) },
    ) {
        val wide = maxWidth >= 290.dp

        CompositionLocalProvider(LocalBackdrop provides backdrop) {
            Box(Modifier.fillMaxSize().backdropSource(backdrop)) {
                AmbientWash(
                    tones = tones,
                    drift = isPlaying,
                    fade = 0.2f,
                    strength = 1.2f,
                    lit = isPlaying,
                    modifier = Modifier.fillMaxSize(),
                )

                AnimatedContent(
                    targetState = track,
                    contentKey = { it.key },
                    transitionSpec = { fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade()) },
                    label = "pipArtwork",
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = artScale
                            scaleY = artScale
                        },
                ) { shown ->
                    Artwork(
                        url = shown.artworkUrl,
                        shape = RectangleShape,
                        contentDescription = shown.title,
                        measure = true,
                        animate = true,
                        decodeSize = 480.dp,
                        iconSize = 56.dp,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                if (videoUrl != null && !preferCover) {
                    StageVideoPlayer(
                        url = videoUrl,
                        playing = isPlaying,
                        positionMs = { clock.longValue },
                        onReady = { videoReady = true },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = videoAlpha },
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to deepTint.copy(alpha = 0.45f),
                                    0.24f to Color.Transparent,
                                    0.52f to deepTint.copy(alpha = 0.16f),
                                    0.78f to deepTint.copy(alpha = 0.72f),
                                    1.0f to Color.Black.copy(alpha = 0.92f),
                                ),
                            ),
                        ),
                )

                // Idle overlays
                if (!showChrome) {
                    Box(Modifier.fillMaxSize()) {
                        if (config.showVisualizer || config.showTime) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(Space.step3)
                                    .clip(Radii.pillShape)
                                    .background(Color.Black.copy(alpha = 0.45f))
                                    .border(1.dp, Color.White.copy(alpha = 0.14f), Radii.pillShape)
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            ) {
                                if (config.showVisualizer) {
                                    GraffitiMiniPulse(
                                        trackKey = track.key,
                                        clock = clock,
                                        playing = isPlaying,
                                        accent = accent,
                                        modifier = Modifier.size(width = 18.dp, height = 13.dp),
                                    )
                                }
                                if (config.showTime) {
                                    OdometerNumber(
                                        value = formatTime((clock.longValue / 1000L) * 1000L),
                                        style = timeStyle().copy(fontWeight = FontWeight.SemiBold),
                                        color = Color.White.copy(alpha = 0.92f),
                                    )
                                }
                            }
                        }
                        if (config.showTag) {
                            Tag(
                                ink = accent,
                                mist = accent.copy(alpha = 0.45f),
                                initial = true,
                                replay = track.key,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(Space.step3)
                                    .height(20.dp),
                            )
                        }

                        Column(
                            verticalArrangement = Arrangement.spacedBy(Space.step2),
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .padding(start = Space.step4, end = Space.step4, bottom = Space.step3 + 5.dp),
                        ) {
                            if (config.showIdleLyrics) {
                                PipLiveLyricCaption(
                                    state = state,
                                    track = track,
                                    clock = clock,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            PipTrackIdentity(track = track, accent = accent)
                        }

                        LuminousProgressRibbon(
                            positionMs = { clock.longValue },
                            durationMs = durationMs,
                            accent = accent,
                            drips = true,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .height(12.dp),
                        )
                    }
                }
            }

            PipHoverControlOverlay(
                visible = showChrome,
                track = track,
                clock = clock,
                durationMs = durationMs,
                volume = volume,
                isPlaying = isPlaying,
                isBuffering = isBuffering,
                canSkip = canSkip,
                liked = liked,
                tones = tones,
                accent = accent,
                wide = wide,
                lyricsActive = false,
                videoToggle = videoUrl?.let { preferCover to onToggleVideo },
                onToggleLyrics = onToggleLyricsMode,
                onOpenCustomizer = onOpenCustomizer,
                onToggleLike = onToggleLike,
                onToggleMute = onToggleMute,
                onPrevious = onPrevious,
                onToggle = onToggle,
                onNext = onNext,
                onSeek = onSeek,
                onRestoreMain = onRestoreMain,
                onClose = onClose,
            )
        }
    }
}

/* ==============================================================================================
 * FULL VALEN LYRICS STAGE (`Y` or Lyrics button)
 * ============================================================================================== */

@Composable
private fun LyricsPipBody(
    state: PipState,
    track: Track,
    clock: LongState,
    config: PipConfig,
    onRetryLyrics: () -> Unit,
    isPlaying: Boolean,
    isBuffering: Boolean,
    canSkip: Boolean,
    durationMs: Long,
    volume: Float,
    tones: ArtworkTones,
    accent: Color,
    pulseTime: FloatState,
    hovered: Boolean,
    showDock: Boolean,
    liked: Boolean,
    onToggleLyricsMode: () -> Unit,
    onOpenCustomizer: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleMute: () -> Unit,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onRestoreMain: () -> Unit,
    onClose: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: () -> Unit,
    onDragEnd: () -> Unit,
) {
    val backdrop = remember { Backdrop() }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .pipWindowDrag(onDragStart = onDragStart, onDrag = onDrag, onDragEnd = onDragEnd),
    ) {
        val wide = maxWidth >= 290.dp

        CompositionLocalProvider(LocalBackdrop provides backdrop) {
            // Backdrop source: wall + clipped lyrics stage (kept strictly below floating glass chrome)
            Box(Modifier.fillMaxSize().backdropSource(backdrop)) {
                if (config.backdrop == PipBackdrop.AMBIENT) {
                    Artwork(
                        url = track.artworkUrl,
                        shape = RectangleShape,
                        contentDescription = null,
                        measure = false,
                        decodeSize = 160.dp,
                        iconSize = 32.dp,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = 0.14f },
                    )
                }
                PipWallBackdrop(tones = tones, backdrop = config.backdrop, isPlaying = isPlaying)

                // Lyrics stage sits in its own clipped region beneath the 56.dp header bar so
                // scrolled rows can NEVER paint over or intercept clicks on top buttons.
                PipLyricsStage(
                    state = state,
                    track = track,
                    clock = clock,
                    onSeek = onSeek,
                    onRetry = onRetryLyrics,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 54.dp, bottom = 10.dp),
                )
            }

            // Top bar: pinned above lyrics (.zIndex(2f)) with tap shield so no click passes through.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .zIndex(2f)
                    .fillMaxWidth()
                    .height(54.dp)
                    .pointerInput(Unit) { detectTapGestures(onTap = {}, onDoubleTap = { onRestoreMain() }) }
                    .background(
                        Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.62f), Color.Transparent)),
                    )
                    .padding(horizontal = Space.step3, vertical = Space.step2),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.dp, accent.copy(alpha = 0.36f), RoundedCornerShape(8.dp)),
                ) {
                    Artwork(
                        url = track.artworkUrl,
                        shape = RoundedCornerShape(8.dp),
                        contentDescription = track.title,
                        measure = true,
                        decodeSize = 120.dp,
                        iconSize = 18.dp,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Spacer(Modifier.width(Space.step2 + 2.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = track.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.68f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(Space.step2))
                if (hovered) {
                    PipGlassPill(tint = tones.chrome, compact = true) {
                        PipGlyphButton(
                            icon = Icons.Rounded.Tune,
                            label = "Mini player studio (C)",
                            onClick = onOpenCustomizer,
                            accent = accent,
                            size = 28.dp,
                            iconSize = 15.dp,
                        )
                        PipGlyphButton(
                            icon = Icons.Rounded.Lyrics,
                            label = "Exit lyrics view (Y)",
                            onClick = onToggleLyricsMode,
                            active = true,
                            accent = accent,
                            size = 28.dp,
                            iconSize = 16.dp,
                        )
                        PipGlyphButton(
                            icon = Icons.Rounded.OpenInFull,
                            label = "Return to Valen",
                            onClick = onRestoreMain,
                            accent = accent,
                            size = 28.dp,
                            iconSize = 15.dp,
                        )
                        PipGlyphButton(
                            icon = Icons.Rounded.Close,
                            label = "Close mini player",
                            onClick = onClose,
                            accent = accent,
                            size = 28.dp,
                            iconSize = 16.dp,
                        )
                    }
                } else if (config.showVisualizer) {
                    PipGlassPill(tint = tones.chrome, compact = true) {
                        Box(Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
                            GraffitiMiniPulse(
                                trackKey = track.key,
                                clock = clock,
                                playing = isPlaying,
                                accent = accent,
                                modifier = Modifier.size(width = 16.dp, height = 12.dp),
                            )
                        }
                    }
                }
            }

            if (!showDock) {
                LuminousProgressRibbon(
                    positionMs = { clock.longValue },
                    durationMs = durationMs,
                    accent = accent,
                    drips = false,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .zIndex(2f)
                        .fillMaxWidth()
                        .height(10.dp),
                )
            }

            AnimatedVisibility(
                visible = showDock,
                enter = slideInVertically(Motion.enter()) { it / 2 } + fadeIn(Motion.fade()),
                exit = slideOutVertically(Motion.exit()) { it / 2 } + fadeOut(Motion.fade()),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .zIndex(3f)
                    .fillMaxWidth()
                    .padding(Space.step2 + 2.dp),
            ) {
                GlassSurface(
                    shape = RoundedCornerShape(22.dp),
                    corner = 22.dp,
                    tint = tones.chrome,
                    sweepKey = track.key,
                    modifier = Modifier
                        .fillMaxWidth()
                        .shadow(14.dp, RoundedCornerShape(22.dp), spotColor = Color.Black.copy(alpha = 0.55f))
                        .clickable(interactionSource = rememberInteraction(), indication = null, onClick = {}),
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Space.step3, vertical = Space.step2),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            key(track.key) {
                                LiquidHeart(liked = liked, onToggle = onToggleLike, iconSize = 18.dp)
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                SkipTap(
                                    icon = Icons.Rounded.SkipPrevious,
                                    label = "Previous",
                                    onClick = onPrevious,
                                    forward = false,
                                    enabled = canSkip,
                                    iconSize = 22.dp,
                                    size = 36.dp,
                                )
                                if (isBuffering) {
                                    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(40.dp)) {
                                        LiquidWait(modifier = Modifier.size(20.dp))
                                    }
                                } else {
                                    PlayToggle(
                                        isPlaying = isPlaying,
                                        onToggle = onToggle,
                                        iconSize = 28.dp,
                                        size = 40.dp,
                                    )
                                }
                                SkipTap(
                                    icon = Icons.Rounded.SkipNext,
                                    label = "Next",
                                    onClick = onNext,
                                    forward = true,
                                    enabled = canSkip,
                                    iconSize = 22.dp,
                                    size = 36.dp,
                                )
                            }
                            IconTap(
                                icon = if (volume <= 0.001f) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                label = if (volume <= 0.001f) "Unmute" else "Mute",
                                onClick = onToggleMute,
                                tint = Color.White.copy(alpha = 0.9f),
                                iconSize = 18.dp,
                                size = 34.dp,
                            )
                        }
                        InlineSeek(
                            positionMs = { clock.longValue },
                            durationMs = durationMs,
                            onSeek = onSeek,
                            showTimes = wide,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

/* ==============================================================================================
 * STREAMER BANNER / COMPACT STRIP (`height < 185dp`, e.g. OBS Lower-Third 460×136)
 * ============================================================================================== */

@Composable
private fun BannerStripPipBody(
    state: PipState,
    track: Track,
    clock: LongState,
    config: PipConfig,
    tones: ArtworkTones,
    accent: Color,
    pulseTime: FloatState,
    hovered: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    canSkip: Boolean,
    durationMs: Long,
    onToggleLyrics: () -> Unit,
    onOpenCustomizer: () -> Unit,
    onToggleLike: () -> Unit,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onRestoreMain: () -> Unit,
    onClose: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: () -> Unit,
    onDragEnd: () -> Unit,
) {
    val reduced = LocalReducedMotion.current
    val backdrop = remember { Backdrop() }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .pipWindowDrag(onDragStart = onDragStart, onDrag = onDrag, onDragEnd = onDragEnd)
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { onRestoreMain() }) },
    ) {
        val artSize = (maxHeight - 24.dp).coerceIn(54.dp, 96.dp)
        val showVinyl = config.style == PipStyle.VINYL_DECK && maxWidth >= 340.dp
        val showSpectrumRight = config.showVisualizer && !hovered && maxWidth >= 360.dp

        CompositionLocalProvider(LocalBackdrop provides backdrop) {
            Box(Modifier.fillMaxSize().backdropSource(backdrop)) {
                PipWallBackdrop(tones = tones, backdrop = config.backdrop, isPlaying = isPlaying)
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = Space.step3, end = Space.step3, top = Space.step2, bottom = Space.step2 + 5.dp),
            ) {
                // Artwork (with taped corners in Street Poster, or spinning vinyl peek in Vinyl mode)
                Box(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier.width(if (showVinyl) artSize + 24.dp else artSize).height(artSize),
                ) {
                    if (showVinyl) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .offset(x = 24.dp)
                                .size(artSize * 0.92f)
                                .graphicsLayer {
                                    rotationZ = if (reduced) 0f else (pulseTime.floatValue * 48f) % 360f
                                },
                        ) {
                            VinylDiscCanvas(accent = accent, modifier = Modifier.fillMaxSize())
                            Box(
                                modifier = Modifier
                                    .size(artSize * 0.28f)
                                    .clip(CircleShape)
                                    .background(accent.copy(alpha = 0.8f)),
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(artSize)
                            .then(if (config.style == PipStyle.STREET_POSTER) Modifier.taped(track.key) else Modifier)
                            .clip(RoundedCornerShape(10.dp))
                            .border(1.dp, accent.copy(alpha = 0.42f), RoundedCornerShape(10.dp)),
                    ) {
                        Artwork(
                            url = track.artworkUrl,
                            shape = RoundedCornerShape(10.dp),
                            contentDescription = track.title,
                            measure = true,
                            decodeSize = 200.dp,
                            iconSize = 24.dp,
                            modifier = Modifier.fillMaxSize(),
                        )
                        if (isPlaying && config.showVisualizer && !showSpectrumRight) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(4.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color.Black.copy(alpha = 0.65f))
                                    .padding(horizontal = 4.dp, vertical = 3.dp),
                            ) {
                                GraffitiMiniPulse(
                                    trackKey = track.key,
                                    clock = clock,
                                    playing = true,
                                    accent = accent,
                                    modifier = Modifier.size(width = 14.dp, height = 10.dp),
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.width(Space.step3))

                Column(
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            if (config.showTag) {
                                Tag(
                                    ink = accent,
                                    mist = accent.copy(alpha = 0.35f),
                                    initial = true,
                                    replay = track.key,
                                    modifier = Modifier.height(14.dp),
                                )
                            }
                            Text(
                                text = track.title,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (hovered) {
                            PipGlassPill(tint = tones.chrome, compact = true) {
                                PipGlyphButton(
                                    icon = Icons.Rounded.Tune,
                                    label = "Studio (C)",
                                    onClick = onOpenCustomizer,
                                    accent = accent,
                                    size = 26.dp,
                                    iconSize = 14.dp,
                                )
                                PipGlyphButton(
                                    icon = Icons.Rounded.Lyrics,
                                    label = "Lyrics (Y)",
                                    onClick = onToggleLyrics,
                                    active = config.lyricsMode,
                                    accent = accent,
                                    size = 26.dp,
                                    iconSize = 14.dp,
                                )
                                PipGlyphButton(
                                    icon = Icons.Rounded.OpenInFull,
                                    label = "Return to Valen",
                                    onClick = onRestoreMain,
                                    accent = accent,
                                    size = 26.dp,
                                    iconSize = 13.dp,
                                )
                                PipGlyphButton(
                                    icon = Icons.Rounded.Close,
                                    label = "Close",
                                    onClick = onClose,
                                    accent = accent,
                                    size = 26.dp,
                                    iconSize = 14.dp,
                                )
                            }
                        } else if (config.showTime) {
                            OdometerNumber(
                                value = formatTime((clock.longValue / 1000L) * 1000L),
                                style = timeStyle().copy(fontWeight = FontWeight.SemiBold),
                                color = accent,
                            )
                        }
                    }

                    if (config.lyricsMode || config.showIdleLyrics) {
                        PipLiveLyricCaption(
                            state = state,
                            track = track,
                            clock = clock,
                            compact = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (hovered) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                SkipTap(
                                    icon = Icons.Rounded.SkipPrevious,
                                    label = "Previous",
                                    onClick = onPrevious,
                                    forward = false,
                                    enabled = canSkip,
                                    iconSize = 20.dp,
                                    size = 30.dp,
                                )
                                if (isBuffering) {
                                    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(32.dp)) {
                                        LiquidWait(modifier = Modifier.size(16.dp))
                                    }
                                } else {
                                    PlayToggle(
                                        isPlaying = isPlaying,
                                        onToggle = onToggle,
                                        iconSize = 24.dp,
                                        size = 32.dp,
                                    )
                                }
                                SkipTap(
                                    icon = Icons.Rounded.SkipNext,
                                    label = "Next",
                                    onClick = onNext,
                                    forward = true,
                                    enabled = canSkip,
                                    iconSize = 20.dp,
                                    size = 30.dp,
                                )
                                key(track.key) {
                                    LiquidHeart(liked = state.liked, onToggle = onToggleLike, iconSize = 16.dp)
                                }
                            }
                        } else {
                            Text(
                                text = track.artist,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.72f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (showSpectrumRight) {
                                Spacer(Modifier.width(Space.step3))
                                GraffitiBeatVisualizer(
                                    trackKey = track.key,
                                    lyrics = state.lyrics,
                                    clock = clock,
                                    playing = isPlaying,
                                    accent = accent,
                                    intenseDrips = false,
                                    modifier = Modifier.width(96.dp).height(28.dp),
                                )
                            }
                        }
                    }
                }
            }

            LuminousProgressRibbon(
                positionMs = { clock.longValue },
                durationMs = durationMs,
                accent = accent,
                drips = config.style == PipStyle.STREET_POSTER,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(10.dp),
            )
        }
    }
}

/* ==============================================================================================
 * SHARED HOVER OVERLAY, WALL BACKDROP, VINYL CANVAS, SPECTRUM, DRIPPING PROGRESS & RIM
 * ============================================================================================== */

@Composable
private fun PipHoverControlOverlay(
    visible: Boolean,
    track: Track,
    clock: LongState,
    durationMs: Long,
    volume: Float,
    isPlaying: Boolean,
    isBuffering: Boolean,
    canSkip: Boolean,
    liked: Boolean,
    tones: ArtworkTones,
    accent: Color,
    wide: Boolean,
    lyricsActive: Boolean,
    videoToggle: Pair<Boolean, () -> Unit>?,
    onToggleLyrics: () -> Unit,
    onOpenCustomizer: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleMute: () -> Unit,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onRestoreMain: () -> Unit,
    onClose: () -> Unit,
) {
    val reduced = LocalReducedMotion.current
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = if (reduced) Motion.fade() else Motion.press(),
        label = "pipHoverChromeAlpha",
    )
    if (alpha <= 0.01f) return

    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(2f)
            .graphicsLayer { this.alpha = alpha }
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to Color.Black.copy(alpha = 0.68f),
                        0.36f to Color.Black.copy(alpha = 0.28f),
                        0.66f to Color.Black.copy(alpha = 0.42f),
                        1.0f to Color.Black.copy(alpha = 0.90f),
                    ),
                ),
            ),
    ) {
        // Top action pills — Valen liquid glass capsules with bare glyphs (no heavy black circles)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = Space.step2 + 2.dp, vertical = Space.step2 + 2.dp),
        ) {
            PipGlassPill(tint = tones.chrome) {
                Icon(
                    imageVector = Icons.Rounded.DragIndicator,
                    contentDescription = "Drag to move",
                    tint = Color.White.copy(alpha = 0.52f),
                    modifier = Modifier.padding(start = 4.dp, end = 1.dp).size(15.dp),
                )
                PipGlyphButton(
                    icon = Icons.Rounded.Tune,
                    label = "Mini player studio (C)",
                    onClick = onOpenCustomizer,
                    accent = accent,
                    size = 30.dp,
                    iconSize = 16.dp,
                )
                PipGlyphButton(
                    icon = Icons.Rounded.Lyrics,
                    label = "Full lyrics view (Y)",
                    onClick = onToggleLyrics,
                    active = lyricsActive,
                    accent = accent,
                    size = 30.dp,
                    iconSize = 17.dp,
                )
                if (videoToggle != null) {
                    val (preferCover, toggle) = videoToggle
                    PipGlyphButton(
                        icon = if (preferCover) Icons.Rounded.Videocam else Icons.Rounded.Album,
                        label = if (preferCover) "Show music video" else "Show cover art",
                        onClick = toggle,
                        accent = accent,
                        size = 30.dp,
                        iconSize = 16.dp,
                    )
                }
            }
            PipGlassPill(tint = tones.chrome) {
                PipGlyphButton(
                    icon = Icons.Rounded.OpenInFull,
                    label = "Return to Valen",
                    onClick = onRestoreMain,
                    accent = accent,
                    size = 30.dp,
                    iconSize = 16.dp,
                )
                PipGlyphButton(
                    icon = Icons.Rounded.Close,
                    label = "Close mini player",
                    onClick = onClose,
                    accent = accent,
                    size = 30.dp,
                    iconSize = 17.dp,
                )
            }
        }

        // Center Valen liquid glass transport capsule — bare glyphs, clean & cohesive
        GlassSurface(
            shape = Radii.pillShape,
            tint = tones.chrome,
            sweepKey = track.key,
            modifier = Modifier
                .align(Alignment.Center)
                .shadow(16.dp, Radii.pillShape, spotColor = Color.Black.copy(alpha = 0.65f)),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step1),
                modifier = Modifier.padding(horizontal = Space.step2 + 2.dp, vertical = 4.dp),
            ) {
                SkipTap(
                    icon = Icons.Rounded.SkipPrevious,
                    label = "Previous",
                    onClick = onPrevious,
                    forward = false,
                    enabled = canSkip,
                    iconSize = 24.dp,
                    size = 42.dp,
                )
                if (isBuffering) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(50.dp)) {
                        LiquidWait(modifier = Modifier.size(24.dp))
                    }
                } else {
                    PlayToggle(
                        isPlaying = isPlaying,
                        onToggle = onToggle,
                        iconSize = 32.dp,
                        size = 50.dp,
                    )
                }
                SkipTap(
                    icon = Icons.Rounded.SkipNext,
                    label = "Next",
                    onClick = onNext,
                    forward = true,
                    enabled = canSkip,
                    iconSize = 24.dp,
                    size = 42.dp,
                )
            }
        }

        // Bottom metadata + actions + seek bar
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = Space.step3, vertical = Space.step3),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                PipTrackIdentity(
                    track = track,
                    accent = accent,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(Space.step1))
                key(track.key) {
                    LiquidHeart(liked = liked, onToggle = onToggleLike, iconSize = 18.dp)
                }
                IconTap(
                    icon = if (volume <= 0.001f) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                    label = if (volume <= 0.001f) "Unmute" else "Mute",
                    onClick = onToggleMute,
                    tint = Color.White.copy(alpha = 0.9f),
                    iconSize = 18.dp,
                    size = 34.dp,
                )
            }
            Spacer(Modifier.height(Space.step1))
            InlineSeek(
                positionMs = { clock.longValue },
                durationMs = durationMs,
                onSeek = onSeek,
                showTimes = wide,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun PipWallBackdrop(
    tones: ArtworkTones,
    backdrop: PipBackdrop,
    isPlaying: Boolean,
) {
    when (backdrop) {
        PipBackdrop.AMBIENT -> {
            Box(Modifier.fillMaxSize().wallGrain()) {
                AmbientWash(
                    tones = tones,
                    drift = isPlaying,
                    fade = 0.15f,
                    strength = 1.35f,
                    lit = isPlaying,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        PipBackdrop.OLED -> {
            Box(Modifier.fillMaxSize().background(Color.Black))
        }
        PipBackdrop.CHROMA_GREEN -> {
            // Crisp dark-ink floating card over the #00FF00 chroma outer background (zero green tint inside card)
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xFF121218), Color(0xFF0A0A0F)),
                        ),
                    )
                    .wallGrain(),
            )
        }
    }
}

@Composable
private fun VinylDiscCanvas(
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val r = size.minDimension / 2f
        if (r <= 0f) return@Canvas
        val center = Offset(size.width / 2f, size.height / 2f)
        // Base vinyl record
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xFF1A1A20), Color(0xFF0B0B0F), Color(0xFF14141A), Color(0xFF08080B)),
                center = center,
                radius = r,
            ),
            radius = r,
            center = center,
        )
        // Specular vinyl reflection cone (rotates smoothly with the disc!)
        drawArc(
            color = Color.White.copy(alpha = 0.08f),
            startAngle = -55f,
            sweepAngle = 38f,
            useCenter = true,
            topLeft = Offset(center.x - r, center.y - r),
            size = Size(r * 2f, r * 2f),
        )
        drawArc(
            color = accent.copy(alpha = 0.10f),
            startAngle = 125f,
            sweepAngle = 34f,
            useCenter = true,
            topLeft = Offset(center.x - r, center.y - r),
            size = Size(r * 2f, r * 2f),
        )
        // Micro-grooves
        val grooveCount = 9
        for (i in 1..grooveCount) {
            val gr = r * (0.42f + (i / grooveCount.toFloat()) * 0.54f)
            drawCircle(
                color = Color.White.copy(alpha = if (i % 3 == 0) 0.10f else 0.045f),
                radius = gr,
                center = center,
                style = Stroke(width = 0.8.dp.toPx()),
            )
        }
        // Rim bevel
        drawCircle(
            color = Color.White.copy(alpha = 0.16f),
            radius = r - 0.5.dp.toPx(),
            center = center,
            style = Stroke(width = 1.dp.toPx()),
        )
    }
}

@Composable
private fun EmptyPipBody(
    tones: ArtworkTones,
    accent: Color,
    backdrop: PipBackdrop,
    onOpenCustomizer: () -> Unit,
    onRestoreMain: () -> Unit,
    onClose: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: () -> Unit,
    onDragEnd: () -> Unit,
) {
    val glassBackdrop = remember { Backdrop() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .pipWindowDrag(onDragStart = onDragStart, onDrag = onDrag, onDragEnd = onDragEnd)
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { onRestoreMain() }) },
    ) {
        CompositionLocalProvider(LocalBackdrop provides glassBackdrop) {
            Box(Modifier.fillMaxSize().backdropSource(glassBackdrop)) {
                PipWallBackdrop(tones = tones, backdrop = backdrop, isPlaying = false)
            }
            Box(Modifier.align(Alignment.TopEnd).padding(Space.step2 + 2.dp)) {
                PipGlassPill(tint = tones.chrome) {
                    PipGlyphButton(
                        icon = Icons.Rounded.Tune,
                        label = "Studio (C)",
                        onClick = onOpenCustomizer,
                        accent = accent,
                        size = 30.dp,
                        iconSize = 16.dp,
                    )
                    PipGlyphButton(
                        icon = Icons.Rounded.OpenInFull,
                        label = "Return to Valen",
                        onClick = onRestoreMain,
                        accent = accent,
                        size = 30.dp,
                        iconSize = 16.dp,
                    )
                    PipGlyphButton(
                        icon = Icons.Rounded.Close,
                        label = "Close mini player",
                        onClick = onClose,
                        accent = accent,
                        size = 30.dp,
                        iconSize = 17.dp,
                    )
                }
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Space.step2),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Tag(
                    ink = accent,
                    mist = accent.copy(alpha = 0.4f),
                    modifier = Modifier.height(34.dp),
                )
                Text(
                    text = "Nothing playing",
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                )
                Text(
                    text = "Double-click to open Valen  ·  C to customize",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.54f),
                )
            }
        }
    }
}

@Composable
private fun PipTrackIdentity(
    track: Track,
    accent: Color,
    modifier: Modifier = Modifier,
    editorial: Boolean = false,
) {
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
        label = "pipTrackIdentity",
        modifier = modifier,
    ) { shown ->
        Column {
            Text(
                text = shown.title,
                style = if (editorial) {
                    MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.5.sp,
                        letterSpacing = (-0.025).em,
                    )
                } else {
                    MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                },
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(accent),
                )
                Text(
                    text = shown.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Valen liquid glass floating pill container for bare mini-player glyphs.
 */
@Composable
private fun PipGlassPill(
    tint: Color,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    GlassSurface(
        shape = Radii.pillShape,
        tint = tint,
        modifier = modifier
            .shadow(10.dp, Radii.pillShape, spotColor = Color.Black.copy(alpha = 0.48f))
            .clickable(interactionSource = rememberInteraction(), indication = null, onClick = {}),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 1.dp else 2.dp),
            modifier = Modifier.padding(horizontal = if (compact) 3.dp else 4.dp, vertical = 2.dp),
            content = content,
        )
    }
}

/**
 * Bare Valen glyph button matching `PlayerBar.kt`'s `DockTool`: clean icon with elastic press,
 * tinted by [accent] and underlined by an animated `4.dp` dot when active.
 */
@Composable
private fun PipGlyphButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    accent: Color,
    active: Boolean = false,
    size: Dp = 30.dp,
    iconSize: Dp = 16.dp,
) {
    val reduced = LocalReducedMotion.current
    val tint by animateColorAsState(
        targetValue = if (active) accent else Color.White.copy(alpha = 0.90f),
        animationSpec = Motion.tint(),
        label = "pipGlyphTint",
    )
    val dot by animateFloatAsState(
        targetValue = if (active) 1f else 0f,
        animationSpec = if (reduced) Motion.fade() else Motion.squish(),
        label = "pipGlyphDot",
    )
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(size)) {
        IconTap(
            icon = icon,
            label = label,
            onClick = onClick,
            tint = tint,
            iconSize = iconSize,
            size = size,
        )
        if (dot > 0.01f) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .offset(y = (-2).dp)
                    .size(3.5.dp)
                    .graphicsLayer {
                        val s = dot.coerceAtLeast(0f)
                        scaleX = s
                        scaleY = s
                        alpha = s.coerceIn(0f, 1f)
                    }
                    .background(accent, CircleShape),
            )
        }
    }
}

@Composable
private fun PulsingDot(
    playing: Boolean,
    accent: Color,
    timeState: FloatState,
) {
    Canvas(modifier = Modifier.size(8.dp)) {
        val pulse = if (playing) 0.5f + 0.5f * sin(timeState.floatValue * 4.2f) else 0f
        if (playing) {
            drawCircle(
                color = accent.copy(alpha = 0.35f * (1f - pulse * 0.6f)),
                radius = size.minDimension * (0.45f + 0.35f * pulse),
            )
        }
        drawCircle(
            color = if (playing) accent else Color.White.copy(alpha = 0.45f),
            radius = size.minDimension * 0.32f,
        )
    }
}

@Composable
private fun LuminousProgressRibbon(
    positionMs: () -> Long,
    durationMs: Long,
    accent: Color,
    drips: Boolean,
    modifier: Modifier = Modifier,
) {
    val dripPath = remember { Path() }
    Canvas(modifier = modifier) {
        val fraction = if (durationMs > 0L) (positionMs().toFloat() / durationMs).coerceIn(0f, 1f) else 0f
        val barH = 3.5.dp.toPx()
        val y = size.height - barH
        drawRect(
            color = Color.White.copy(alpha = 0.16f),
            topLeft = Offset(0f, y),
            size = Size(size.width, barH),
        )
        val fillW = size.width * fraction
        if (fillW > 0.5f) {
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(accent.copy(alpha = 0.78f), accent, Color.White.copy(alpha = 0.96f)),
                    startX = 0f,
                    endX = fillW.coerceAtLeast(1f),
                ),
                topLeft = Offset(0f, y),
                size = Size(fillW, barH),
            )
            // Subtle upward paint bead/flare at the tip in Street Poster mode
            if (drips && fillW > 18.dp.toPx()) {
                val beadX = (fillW - 10.dp.toPx()).coerceAtLeast(8.dp.toPx())
                drawDrip(
                    from = Offset(beadX, y - 4.dp.toPx()),
                    length = 6.dp.toPx(),
                    width = 3.dp.toPx(),
                    color = accent.copy(alpha = 0.85f),
                    out = dripPath,
                )
            }
            val tipCenter = Offset(fillW, y + barH / 2f)
            val glowR = 14.dp.toPx()
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.65f), accent.copy(alpha = 0.34f), Color.Transparent),
                    center = tipCenter,
                    radius = glowR,
                ),
                radius = glowR,
                center = tipCenter,
            )
        }
    }
}

@Composable
private fun rememberPipClock(running: Boolean): FloatState {
    val state = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        var last = 0L
        while (true) {
            withFrameMillis { ms ->
                if (last != 0L) {
                    val dt = ((ms - last) / 1000f).coerceIn(0f, 0.1f)
                    state.floatValue += dt
                }
                last = ms
            }
        }
    }
    return state
}

private fun Modifier.orbitingPipRim(
    accent: Color,
    playing: Boolean,
    timeState: FloatState,
    cornerRadius: Dp = 0.dp,
): Modifier = drawWithContent {
    drawContent()
    val strokeW = 1.dp.toPx()
    val inset = strokeW / 2f
    val rectSize = Size((size.width - strokeW).coerceAtLeast(0f), (size.height - strokeW).coerceAtLeast(0f))
    val cr = CornerRadius(cornerRadius.toPx(), cornerRadius.toPx())

    drawRoundRect(
        brush = Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.24f),
                accent.copy(alpha = 0.18f),
                Color.White.copy(alpha = 0.08f),
            ),
        ),
        topLeft = Offset(inset, inset),
        size = rectSize,
        cornerRadius = cr,
        style = Stroke(width = strokeW),
    )

    if (playing && size.width > 0f && size.height > 0f) {
        val angle = (timeState.floatValue * 0.45f) % (2f * PI.toFloat())
        val cx = size.width * 0.5f + cos(angle) * size.width * 0.52f
        val cy = size.height * 0.5f + sin(angle) * size.height * 0.52f
        val radius = maxOf(size.width, size.height) * 0.45f
        drawRoundRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    accent.copy(alpha = 0.78f),
                    accent.copy(alpha = 0.22f),
                    Color.Transparent,
                ),
                center = Offset(cx, cy),
                radius = radius,
            ),
            topLeft = Offset(inset, inset),
            size = rectSize,
            cornerRadius = cr,
            style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

private fun Modifier.pipWindowDrag(
    onDragStart: () -> Unit,
    onDrag: () -> Unit,
    onDragEnd: () -> Unit,
): Modifier = pointerInput(onDragStart, onDrag, onDragEnd) {
    val slop = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = true, pass = PointerEventPass.Main)
        if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
        var dragging = false
        val start = down.position
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) {
                if (dragging) onDragEnd()
                break
            }
            if (!dragging) {
                if (change.isConsumed) break
                val dist = (change.position - start).getDistance()
                if (dist > slop) {
                    dragging = true
                    change.consume()
                    onDragStart()
                    onDrag()
                }
            } else {
                change.consume()
                onDrag()
            }
        }
    }
}
