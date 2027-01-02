/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.screens

import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import app.valen.core.artistsIn
import app.valen.core.artistKey
import app.valen.ui.artist.BrowsePage
import app.valen.ui.artist.LocalBrowser

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material.icons.rounded.Lyrics
import app.valen.ui.lyrics.LyricsPane
import app.valen.ui.lyrics.WhisperSungText
import app.valen.ui.lyrics.rememberLyricsClock
import app.valen.ui.lyrics.withAnimationTiming
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import app.valen.ui.lyrics.LyricsBlur
import app.valen.ui.theme.LocalElementBlur
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import app.valen.ui.components.StageGestureOverlay
import app.valen.ui.components.StageGestureState
import app.valen.ui.components.powerampStageGestures
import app.valen.ui.components.rememberPosition
import app.valen.ui.components.rememberStageGestureState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import app.valen.core.NowPlayingStyle
import app.valen.core.PlaybackCoordinator
import app.valen.core.PlayerSnapshot
import app.valen.core.ProviderId
import app.valen.core.RepeatMode
import app.valen.core.Track
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import app.valen.ui.LocalAppScope
import app.valen.ui.artwork.ArtworkPalette
import app.valen.ui.components.AmbientWash
import app.valen.ui.components.Artwork
import app.valen.ui.components.ArtworkSquare
import app.valen.ui.components.EmptyState
import app.valen.ui.components.IconTap
import app.valen.ui.components.KineticText
import app.valen.ui.components.StageVideoPlayer
import app.valen.ui.components.breathe
import app.valen.ui.components.taped
import app.valen.ui.components.pasted
import app.valen.ui.components.rememberInteraction
import androidx.compose.foundation.hoverable
import app.valen.ui.components.tilt
import app.valen.ui.components.StageSlideCover
import app.valen.ui.components.StageSlideState
import app.valen.ui.components.repaintFrom
import app.valen.ui.components.rememberStageSlide
import app.valen.ui.components.stageSlideGestures
import app.valen.ui.components.QuietButton
import app.valen.ui.components.SeekBar
import app.valen.ui.components.TransportBar
import app.valen.ui.components.PlayModes
import app.valen.ui.KeepScreenOn
import app.valen.ui.menu.LiquidHeart
import app.valen.ui.menu.LocalProviderPicker
import app.valen.ui.menu.MenuOrigin
import app.valen.ui.menu.MoreButton
import app.valen.ui.menu.ProviderPickerOption
import app.valen.ui.menu.SleepChip
import app.valen.ui.components.glyph
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.foundation.layout.Row
import app.valen.core.PlaylistManager
import app.valen.core.Playlist
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import app.valen.ui.components.VolumeSlider
import app.valen.ui.components.bleed
import app.valen.ui.components.pressScale
import app.valen.ui.components.tap
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.TrackType
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * The stage. The cover's colours fill the room and drift while the song plays; the cover itself
 * is the largest thing in it. Beside it, or under it on a narrow window: the song, one thick rail,
 * three bare glyphs, and what comes next.
 */
@Composable
fun NowPlayingScreen(
    coordinator: PlaybackCoordinator,
    onOpenQueue: () -> Unit,
    onBrowse: () -> Unit,
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
    /** The library the heart fills; without it the stage shows no heart. */
    playlists: PlaylistManager? = null,
    /** Opens the sound notebook; without it the stage shows no way there. */
    onSound: (() -> Unit)? = null,
) {
    val scope = LocalAppScope.current
    val chrome = LocalChrome.current
    val snapshot by coordinator.nowPlaying.collectAsState()
    val position = rememberPosition(coordinator)
    val settings by remember(coordinator) {
        coordinator.settings.map { s ->
            StageSettings(s.keepScreenOn, s.shuffle, s.repeat, s.lyrics, s.volume, s.nowPlayingStyle, s.nowPlayingMusicVideo, s.nowPlayingVisualizer)
        }.distinctUntilChanged()
    }.collectAsState(
        coordinator.settings.value.let { s ->
            StageSettings(s.keepScreenOn, s.shuffle, s.repeat, s.lyrics, s.volume, s.nowPlayingStyle, s.nowPlayingMusicVideo, s.nowPlayingVisualizer)
        },
    )
    val queue by coordinator.queue.collectAsState()
    val index by coordinator.index.collectAsState()
    val track = snapshot?.track
    // Held at the last cover's until the new one is measured: the room goes straight from one
    // song's colour to the next, poured out from the cover.
    val tones = app.valen.ui.artwork.rememberSettledTones(track?.artworkUrl)
    val spot = remember { app.valen.ui.components.RepaintSpot() }
    val next = if (index >= 0) queue.getOrNull(index + 1) else null
    val library = playlists?.library
    val trackKey = track?.key
    val liked by remember(library, trackKey) {
        if (library == null || trackKey == null) {
            MutableStateFlow(false)
        } else {
            library.playlists
                .map { list -> list.firstOrNull { it.isLiked }?.tracks?.any { it.key == trackKey } == true }
                .distinctUntilChanged()
        }
    }.collectAsState(
        initial = library != null && trackKey != null &&
            library.playlists.value.firstOrNull { it.isLiked }?.tracks?.any { it.key == trackKey } == true,
    )
    // The screen stays awake on the stage when asked (on a phone; a desktop has no say here).
    KeepScreenOn(settings.keepScreenOn)

    val stageGestures = rememberStageGestureState()
    val canSkip = snapshot?.canSkip != false
    val podcastPrefs by remember(coordinator) {
        coordinator.settings.map { it.podcasts }.distinctUntilChanged()
    }.collectAsState(coordinator.settings.value.podcasts)
    val isPodcastTrack = remember(track?.key, podcastPrefs) {
        app.valen.core.PodcastDetector.isPodcast(track, podcastPrefs)
    }
    val controls = StageControls(
        onSeek = { pos -> scope.launch { coordinator.seek(pos) } },
        onSeekBy = { delta ->
            val currentDuration = (snapshot?.durationMs ?: track?.durationMs ?: 0L).coerceAtLeast(0L)
            val target = (position.value + delta).coerceIn(0L, currentDuration)
            scope.launch { coordinator.seek(target) }
        },
        onPrevious = { scope.launch { coordinator.previous() } },
        onToggle = { scope.launch { coordinator.toggle() } },
        onNext = { scope.launch { coordinator.next() } },
        onVolume = { value -> scope.launch { coordinator.setVolume(value) } },
        canPrevious = canSkip,
        canNext = canSkip,
        canDismiss = onClose != null,
        onDismiss = { onClose?.invoke() },
        onOpenQueue = onOpenQueue,
        gestureState = stageGestures,
        modes = PlayModes(
            shuffle = settings.shuffle,
            repeat = settings.repeat,
            onShuffle = { coordinator.setShuffle(!settings.shuffle) },
            onRepeat = { coordinator.cycleRepeat() },
        ),
        onSpeedHold = { tempSpeed ->
            val currentSound = coordinator.sound.value
            val target = tempSpeed ?: currentSound.speed
            scope.launch { coordinator.setEffects(currentSound.copy(speed = target)) }
        },
        podcastMode = isPodcastTrack,
        onPodcastBack = {
            val backMs = coordinator.settings.value.podcasts.skipBackSec * 1_000L
            val target = (position.value - backMs).coerceAtLeast(0L)
            scope.launch { coordinator.seek(target) }
        },
        onPodcastForward = {
            val fwdMs = coordinator.settings.value.podcasts.skipForwardSec * 1_000L
            val dur = (snapshot?.durationMs ?: track?.durationMs ?: 0L).coerceAtLeast(0L)
            val target = if (dur > 0L) (position.value + fwdMs).coerceAtMost(dur) else position.value + fwdMs
            scope.launch { coordinator.seek(target) }
        },
        heart = if (library != null && track != null) {
            { key(track.key) { LiquidHeart(liked = liked, onToggle = { scope.launch { library.toggleLiked(track) } }) } }
        } else {
            null
        },
        sleep = { SleepChip(coordinator = coordinator, track = track) },
        lyrics = if (settings.lyrics && track != null) {
            { place, compact ->
                LyricsPane(
                    coordinator = coordinator,
                    track = track,
                    playing = snapshot?.isPlaying == true && snapshot?.isBuffering != true,
                    onSeek = { at -> scope.launch { coordinator.seek(at) } },
                    compact = compact,
                    modifier = place,
                )
            }
        } else {
            null
        },
    )

    val reduced = LocalReducedMotion.current
    val lowEnd = app.valen.ui.theme.LocalLowEndDevice.current
    var preferCover by remember(track?.key) { mutableStateOf(false) }
    val videoStream by produceState<app.valen.core.MusicVideoStream?>(
        initialValue = null,
        track?.key,
        settings.nowPlayingStyle,
        settings.nowPlayingMusicVideo,
        reduced,
        lowEnd,
    ) {
        val current = track
        val resolver = coordinator.videoResolver
        if (current != null &&
            (settings.nowPlayingStyle == NowPlayingStyle.IMMERSIVE || settings.nowPlayingStyle == NowPlayingStyle.ROOM) &&
            settings.nowPlayingMusicVideo &&
            !reduced &&
            !lowEnd &&
            resolver != null
        ) {
            kotlinx.coroutines.delay(450L)
            value = resolver.resolveVideo(current)
        } else {
            value = null
        }
    }

    var showCast by remember { mutableStateOf(false) }
    var bedsideOled by remember { mutableStateOf(false) }
    val castState = coordinator.cast?.state?.collectAsState()?.value

    app.valen.ui.SystemBack(enabled = bedsideOled) { bedsideOled = false }
    app.valen.ui.SystemBack(enabled = showCast) { showCast = false }

    if (bedsideOled && track != null) {
        BedsideNightstand(
            track = track,
            snapshot = snapshot,
            position = position,
            onPrevious = { scope.launch { coordinator.previous() } },
            onToggle = { scope.launch { coordinator.toggle() } },
            onNext = { scope.launch { coordinator.next() } },
            onExit = { bedsideOled = false },
            modifier = modifier,
        )
        return
    }

    val openSignalPath = app.valen.ui.LocalSignalPathOpener.current
    val loopTapeHost = app.valen.ui.LocalLoopTapeHost.current
    val abLoop by coordinator.abLoop.collectAsState()
    val sponsorSegments by coordinator.sponsorSegments.collectAsState()
    val trackBookmarks = remember(track?.key, podcastPrefs.bookmarks) {
        if (track != null) podcastPrefs.bookmarks[track.key].orEmpty() else emptyList()
    }
    val timeline = remember(abLoop, sponsorSegments, trackBookmarks, loopTapeHost, snapshot?.isLive) {
        StageTimeline(
            abLoop = abLoop,
            sponsorSegments = sponsorSegments,
            bookmarks = trackBookmarks,
            isLive = snapshot?.isLive == true,
            onOpenAbLoop = { loopTapeHost.open() },
        )
    }

    androidx.compose.runtime.CompositionLocalProvider(LocalStageTimeline provides timeline) {
    Box(modifier = modifier.fillMaxSize().background(ValenColors.Background)) {
        if (settings.nowPlayingStyle == NowPlayingStyle.DECK ||
            settings.nowPlayingStyle == NowPlayingStyle.BEDSIDE ||
            settings.nowPlayingStyle == NowPlayingStyle.DRIVE
        ) {
            val topPad = chrome.top + if (onClose != null) Space.step12 else Space.step6
            val topBarTop = chrome.top + Space.step2
            val sound by coordinator.sound.collectAsState()
            val soundActive = sound.on && !sound.isFlat
            val soundSupported = track != null && coordinator.effectSupport(track) !is app.valen.core.EffectSupport.None
            val castConnected = castState is app.valen.core.CastState.Connected
            val onToggleLikedCallback: (() -> Unit)? = if (library != null && track != null) {
                { scope.launch { library.toggleLiked(track) } }
            } else null

            when (settings.nowPlayingStyle) {
                NowPlayingStyle.DECK -> app.valen.ui.modes.DeckStage(
                    coordinator = coordinator,
                    track = track,
                    snapshot = snapshot,
                    position = position,
                    volume = settings.volume,
                    tones = tones,
                    liked = liked,
                    onToggleLiked = onToggleLikedCallback,
                    shuffle = settings.shuffle,
                    repeat = settings.repeat,
                    onShuffle = controls.modes.onShuffle,
                    onRepeat = controls.modes.onRepeat,
                    onSeek = controls.onSeek,
                    onPrevious = controls.onPrevious,
                    onToggle = controls.onToggle,
                    onNext = controls.onNext,
                    onVolume = controls.onVolume,
                    onOpenQueue = onOpenQueue,
                    onOpenSound = onSound,
                    onOpenSignalPath = openSignalPath,
                    onBrowse = onBrowse,
                    lyricsOn = settings.lyrics,
                    soundActive = soundActive,
                    soundSupported = soundSupported,
                    castConnected = castConnected,
                    onToggleLyrics = { coordinator.setLyricsShown(!settings.lyrics) },
                    onOpenCast = { showCast = !showCast },
                    onOpenBedside = { coordinator.setNowPlayingStyle(NowPlayingStyle.BEDSIDE) },
                    topBarTop = topBarTop,
                    topInset = topPad,
                    leftChrome = chrome.start,
                    bottomInset = chrome.bottom,
                    visualizerEnabled = settings.nowPlayingVisualizer,
                    modifier = Modifier.fillMaxSize(),
                )
                NowPlayingStyle.BEDSIDE -> app.valen.ui.modes.BedsideStage(
                    coordinator = coordinator,
                    track = track,
                    snapshot = snapshot,
                    position = position,
                    onPrevious = controls.onPrevious,
                    onToggle = controls.onToggle,
                    onNext = controls.onNext,
                    liked = liked,
                    onToggleLiked = onToggleLikedCallback,
                    soundActive = soundActive,
                    soundSupported = soundSupported,
                    castConnected = castConnected,
                    onOpenSound = onSound,
                    onOpenQueue = onOpenQueue,
                    onOpenCast = { showCast = !showCast },
                    topBarTop = topBarTop,
                    topInset = topPad,
                    leftChrome = chrome.start,
                    bottomInset = chrome.bottom,
                    modifier = Modifier.fillMaxSize(),
                )
                NowPlayingStyle.DRIVE -> app.valen.ui.modes.DriveStage(
                    coordinator = coordinator,
                    track = track,
                    snapshot = snapshot,
                    position = position,
                    tones = tones,
                    liked = liked,
                    onToggleLiked = onToggleLikedCallback,
                    onSeek = controls.onSeek,
                    onPrevious = controls.onPrevious,
                    onToggle = controls.onToggle,
                    onNext = controls.onNext,
                    onOpenQueue = onOpenQueue,
                    onStartRadio = if (track != null) {
                        { scope.launch { coordinator.startRadio(track) } }
                    } else null,
                    onBrowse = onBrowse,
                    volume = settings.volume,
                    onVolume = controls.onVolume,
                    soundActive = soundActive,
                    soundSupported = soundSupported,
                    castConnected = castConnected,
                    onOpenSound = onSound,
                    onOpenCast = { showCast = !showCast },
                    onOpenBedside = { coordinator.setNowPlayingStyle(NowPlayingStyle.BEDSIDE) },
                    topBarTop = topBarTop,
                    topInset = topPad,
                    leftChrome = chrome.start,
                    bottomInset = chrome.bottom,
                    visualizerEnabled = settings.nowPlayingVisualizer,
                    modifier = Modifier.fillMaxSize(),
                )
                else -> Unit
            }
            if (onClose != null) {
                IconTap(
                    icon = Icons.Rounded.KeyboardArrowDown,
                    label = "Close the player",
                    onClick = onClose,
                    tint = ValenColors.Text,
                    iconSize = 28.dp,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = chrome.start + chrome.gutter - Space.step2, top = topBarTop),
                )
            }
            if (track != null && settings.nowPlayingStyle != NowPlayingStyle.BEDSIDE) {
                val canSignal = remember(snapshot, sound) { coordinator.signalPath() }
                app.valen.ui.sound.SprayCan(
                    snapshot = canSignal,
                    trackKey = track.key,
                    playing = snapshot?.isPlaying == true,
                    compact = chrome.compact,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(
                            start = chrome.start + if (chrome.compact && onClose != null) chrome.gutter + Space.step10 else chrome.gutter,
                            top = chrome.top + if (!chrome.compact && onClose != null) Space.step12 else Space.step3,
                        ),
                )
            }
            if (showCast) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.42f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { showCast = false },
                        ),
                ) {
                    app.valen.ui.components.CastDevicesSheet(
                        coordinator = coordinator,
                        onClose = { showCast = false },
                        modifier = Modifier
                            .align(if (!chrome.compact) Alignment.TopEnd else Alignment.BottomCenter)
                            .padding(
                                top = if (!chrome.compact) chrome.top + Space.step12 else Space.step4,
                                end = if (!chrome.compact) chrome.gutter else Space.step4,
                                start = Space.step4,
                                bottom = Space.step4,
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {},
                            ),
                    )
                }
            }
            return@Box
        }
        if (settings.nowPlayingStyle == NowPlayingStyle.ROOM) {
            app.valen.ui.room.RoomStage(
                coordinator = coordinator,
                track = track,
                snapshot = snapshot,
                position = position,
                volume = settings.volume,
                next = next,
                tones = tones,
                lyricsShown = settings.lyrics,
                visualizerEnabled = settings.nowPlayingVisualizer,
                videoStream = videoStream,
                preferCover = preferCover,
                onPreferCoverChange = { preferCover = it },
                liked = liked,
                onToggleLiked = if (library != null && track != null) {
                    { scope.launch { library.toggleLiked(track) } }
                } else {
                    null
                },
                shuffle = settings.shuffle,
                repeat = settings.repeat,
                onShuffle = controls.modes.onShuffle,
                onRepeat = controls.modes.onRepeat,
                onSeek = controls.onSeek,
                onPrevious = controls.onPrevious,
                onToggle = controls.onToggle,
                onNext = controls.onNext,
                onVolume = controls.onVolume,
                onOpenQueue = onOpenQueue,
                onBrowse = onBrowse,
                sleep = controls.sleep,
                lyrics = controls.lyrics,
                showVolume = !chrome.compact,
                topInset = chrome.top + if (onClose != null) Space.step12 else Space.step6,
                leftChrome = chrome.start,
                modifier = Modifier.fillMaxSize(),
            )
            // Keep top-right utility controls (or bottom-right when a top bar exists), phone close chevron, and cast sheet consistent over Room.
            val moveToolsDown = !chrome.compact && chrome.bar
            BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(start = chrome.start)) {
                val side = maxWidth >= 820.dp && maxWidth >= maxHeight
                if (track != null) {
                    val sound by coordinator.sound.collectAsState()
                    Row(
                        modifier = Modifier
                            .align(if (moveToolsDown) Alignment.BottomEnd else Alignment.TopEnd)
                            .padding(
                                end = chrome.gutter - Space.step2,
                                top = if (moveToolsDown) 0.dp else chrome.top + Space.step2,
                                bottom = if (moveToolsDown) chrome.bottom + 84.dp else 0.dp,
                            ),
                    ) {
                        IconTap(
                            icon = Icons.Rounded.Lyrics,
                            label = if (settings.lyrics) "Hide lyrics" else "Show lyrics",
                            onClick = { coordinator.setLyricsShown(!settings.lyrics) },
                            tint = if (settings.lyrics) ValenColors.Primary else ValenColors.Text,
                            iconSize = 24.dp,
                        )
                        val songMenu = app.valen.ui.menu.LocalSongMenu.current
                        IconTap(
                            icon = Icons.Rounded.Image,
                            label = "Lyric poster",
                            onClick = {
                                songMenu.open(
                                    track = track,
                                    origin = MenuOrigin.Player,
                                    page = app.valen.ui.menu.MenuPage.ShareLyric,
                                )
                            },
                            tint = ValenColors.Text,
                            iconSize = 22.dp,
                        )
                        if (onSound != null) {
                            IconTap(
                                icon = Icons.Rounded.GraphicEq,
                                label = "Sound",
                                onClick = onSound,
                                tint = when {
                                    coordinator.effectSupport(track) is app.valen.core.EffectSupport.None -> ValenColors.Text3
                                    sound.on && !sound.isFlat -> ValenColors.Primary
                                    else -> ValenColors.Text
                                },
                                iconSize = 24.dp,
                            )
                        }
                        app.valen.ui.menu.AutoSkipButton(
                            coordinator = coordinator,
                            currentTrack = track,
                            iconSize = 22.dp,
                            inactiveTint = ValenColors.Text,
                        )
                        if (coordinator.cast != null) {
                            IconTap(
                                icon = Icons.Rounded.Cast,
                                label = "Devices & Cast",
                                onClick = { showCast = !showCast },
                                tint = if (castState is app.valen.core.CastState.Connected) ValenColors.Primary else ValenColors.Text,
                                iconSize = 22.dp,
                            )
                        }
                        val syncSheet = app.valen.ui.sync.LocalSyncRemoteSheet.current
                        val roomSync = coordinator.sync
                        val roomPeersFlow = remember(roomSync) { roomSync?.peers ?: kotlinx.coroutines.flow.flowOf(emptyList()) }
                        val roomRemoteFlow = remember(roomSync) { roomSync?.activeRemote ?: kotlinx.coroutines.flow.flowOf(null) }
                        val roomSyncPeers by roomPeersFlow.collectAsState(initial = roomSync?.peers?.value ?: emptyList())
                        val roomSyncRemote by roomRemoteFlow.collectAsState(initial = roomSync?.activeRemote?.value)
                        if (roomSyncPeers.any { it.connected }) {
                            IconTap(
                                icon = Icons.Rounded.Devices,
                                label = "Synced devices",
                                onClick = { syncSheet.show() },
                                tint = if (roomSyncRemote?.isPlaying == true) ValenColors.Primary else ValenColors.Text,
                                iconSize = 22.dp,
                            )
                        }
                        val miniPlayer = app.valen.ui.components.LocalMiniPlayer.current
                        if (miniPlayer != null) {
                            IconTap(
                                icon = Icons.Rounded.PictureInPictureAlt,
                                label = if (miniPlayer.open) "Close mini player" else "Mini player",
                                onClick = miniPlayer.toggle,
                                tint = if (miniPlayer.open) ValenColors.Primary else ValenColors.Text,
                                iconSize = 22.dp,
                            )
                        }
                        IconTap(
                            icon = Icons.Rounded.Bedtime,
                            label = "Bedside OLED mode",
                            onClick = { bedsideOled = true },
                            tint = ValenColors.Text2,
                            iconSize = 22.dp,
                        )
                        MoreButton(track = track, origin = MenuOrigin.Player, tint = ValenColors.Text, iconSize = 26.dp)
                    }
                }
                if (onClose != null) {
                    IconTap(
                        icon = Icons.Rounded.KeyboardArrowDown,
                        label = "Close the player",
                        onClick = onClose,
                        tint = ValenColors.Text,
                        iconSize = 28.dp,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(start = chrome.gutter - Space.step2, top = chrome.top + Space.step2),
                    )
                }
                if (track != null) {
                    val soundForCan by coordinator.sound.collectAsState()
                    val canSignal = remember(snapshot, soundForCan) { coordinator.signalPath() }
                    app.valen.ui.sound.SprayCan(
                        snapshot = canSignal,
                        trackKey = track.key,
                        playing = snapshot?.isPlaying == true,
                        compact = chrome.compact,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(
                                start = if (chrome.compact && onClose != null) chrome.gutter + Space.step10 else chrome.gutter,
                                top = chrome.top + if (!chrome.compact && onClose != null) Space.step12 else Space.step3,
                            ),
                    )
                }
                if (showCast) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.42f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { showCast = false },
                            ),
                    ) {
                        app.valen.ui.components.CastDevicesSheet(
                            coordinator = coordinator,
                            onClose = { showCast = false },
                            modifier = Modifier
                                .align(if (side) (if (moveToolsDown) Alignment.BottomEnd else Alignment.TopEnd) else Alignment.BottomCenter)
                                .padding(
                                    top = if (side && !moveToolsDown) chrome.top + Space.step12 else Space.step4,
                                    end = if (side) chrome.gutter else Space.step4,
                                    start = Space.step4,
                                    bottom = if (side && moveToolsDown) chrome.bottom + 132.dp else Space.step4,
                                )
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {},
                                ),
                        )
                    }
                }
            }
            return@Box
        }
        if (settings.nowPlayingStyle == NowPlayingStyle.IMMERSIVE && track != null) {
            ImmersiveBlurredBackdrop(
                artworkUrl = track.artworkUrl,
                lit = snapshot?.isPlaying == true || snapshot?.isBuffering == true,
                visualizerTrackKey = if (settings.nowPlayingVisualizer) track.key else null,
                visualizerPositionMs = { position.value },
                visualizerPlaying = snapshot?.isPlaying == true,
                visualizerAccent = tones.bright,
            )
        } else {
            AmbientWash(
                tones = tones,
                drift = snapshot?.isPlaying == true,
                fade = 0.72f,
                spot = spot,
                // The lights go down while the song is paused (not while it is only loading).
                lit = snapshot?.isPlaying == true || snapshot?.isBuffering == true,
                modifier = Modifier.fillMaxSize(),
            )
            if (settings.nowPlayingVisualizer && track != null) {
                app.valen.ui.components.StageGraffitiBackdrop(
                    trackKey = track.key,
                    positionMs = { position.value },
                    playing = snapshot?.isPlaying == true,
                    accent = tones.bright,
                    placement = app.valen.ui.components.StageBackdropPlacement.BOTTOM_WASH,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        val moveToolsDown = !chrome.compact && chrome.bar
        // Under a bar the stage begins below it; the window's own buttons only take its corner, and
        // the picture runs up behind them.
        val corner = if (chrome.bar) 0.dp else chrome.top
        androidx.compose.runtime.CompositionLocalProvider(app.valen.ui.components.LocalRepaintSpot provides spot) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = chrome.start, top = chrome.top - corner, bottom = chrome.bottom)
                .graphicsLayer {
                    val dy = stageGestures.offsetY.value
                    if (dy > 0f) {
                        translationY = dy
                        val dragProgress = (dy / 420f).coerceIn(0f, 1f)
                        val scale = 1f - 0.05f * dragProgress
                        scaleX = scale
                        scaleY = scale
                        shape = RoundedCornerShape((dragProgress * 28f).dp)
                        clip = true
                    }
                },
        ) {
            val stageWidth = maxWidth
            val stageHeight = maxHeight
            val side = stageWidth >= 820.dp && stageWidth >= stageHeight
            if (track == null) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize().padding(horizontal = chrome.gutter),
                ) {
                    EmptyState(
                        title = "The stage is empty",
                        body = "Nothing is queued. Search for a song and it plays here.",
                        actionLabel = "Search music",
                        onAction = onBrowse,
                        centered = true,
                    )
                }
            } else {
                val slide: StageSlideState = rememberStageSlide(
                    track = track,
                    index = index,
                    queue = queue,
                    repeat = settings.repeat,
                    canNext = canSkip,
                    canPrevious = canSkip,
                    playable = { coordinator.canPlayNow(it) },
                    onNext = { scope.launch { coordinator.next() } },
                    onPrevious = { scope.launch { coordinator.previous(force = true) } },
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .stageSlideGestures(slide),
                ) {
                    when {
                        side && settings.nowPlayingStyle == NowPlayingStyle.IMMERSIVE -> ImmersiveSideStage(
                            coordinator = coordinator,
                            track = track,
                            snapshot = snapshot,
                            position = position,
                            volume = settings.volume,
                            next = next,
                            controls = controls,
                            onOpenQueue = onOpenQueue,
                            videoStream = videoStream,
                            preferCover = preferCover,
                            onPreferCoverChange = { preferCover = it },
                            topInset = if (chrome.bar) Space.step4 else corner + Space.step12,
                            bottomInset = if (moveToolsDown) Space.step12 else Space.step5,
                            rightGutter = chrome.gutter,
                            roundTopStart = chrome.start > 0.dp && chrome.bar,
                            slide = slide,
                        )

                        side -> SideStage(
                            coordinator = coordinator,
                            track = track,
                            snapshot = snapshot,
                            position = position,
                            volume = settings.volume,
                            next = next,
                            controls = controls,
                            onOpenQueue = onOpenQueue,
                            stageWidth = stageWidth,
                            stageHeight = stageHeight,
                            slide = slide,
                        )

                        settings.nowPlayingStyle == NowPlayingStyle.IMMERSIVE -> ImmersiveTallStage(
                            coordinator = coordinator,
                            track = track,
                            snapshot = snapshot,
                            position = position,
                            volume = settings.volume,
                            next = next,
                            controls = controls,
                            onOpenQueue = onOpenQueue,
                            videoStream = videoStream,
                            preferCover = preferCover,
                            onPreferCoverChange = { preferCover = it },
                            showVolume = !chrome.compact,
                            topInset = chrome.top + if (onClose != null) Space.step12 else Space.step6,
                            slide = slide,
                        )

                        else -> TallStage(
                            coordinator = coordinator,
                            track = track,
                            snapshot = snapshot,
                            position = position,
                            volume = settings.volume,
                            next = next,
                            controls = controls,
                            onOpenQueue = onOpenQueue,
                            stageWidth = stageWidth,
                            stageHeight = stageHeight,
                            showVolume = !chrome.compact,
                            topInset = chrome.top + if (onClose != null) Space.step12 else Space.step6,
                            slide = slide,
                        )
                    }
                    StageGestureOverlay(state = stageGestures, modifier = Modifier.fillMaxSize())
                }
            }
            if (track != null) {
                val sound by coordinator.sound.collectAsState()
                StageUtilityBar(
                    coordinator = coordinator,
                    track = track,
                    lyricsOn = settings.lyrics,
                    soundActive = sound.on && !sound.isFlat,
                    soundSupported = coordinator.effectSupport(track) !is app.valen.core.EffectSupport.None,
                    hasCast = coordinator.cast != null,
                    castConnected = castState is app.valen.core.CastState.Connected,
                    compact = chrome.compact,
                    onLyrics = { coordinator.setLyricsShown(!settings.lyrics) },
                    onSound = onSound,
                    onCast = { showCast = !showCast },
                    onBedside = { coordinator.setNowPlayingStyle(NowPlayingStyle.BEDSIDE) },
                    modifier = Modifier
                        .align(if (moveToolsDown) Alignment.BottomEnd else Alignment.TopEnd)
                        .padding(
                            end = chrome.gutter - Space.step2,
                            top = if (moveToolsDown) 0.dp else corner + Space.step2,
                            bottom = if (moveToolsDown) Space.step3 else 0.dp,
                        ),
                )
            }
            if (onClose != null) {
                IconTap(
                    icon = Icons.Rounded.KeyboardArrowDown,
                    label = "Close the player",
                    onClick = onClose,
                    tint = ValenColors.Text,
                    iconSize = 28.dp,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = chrome.gutter - Space.step2, top = corner + Space.step2),
                )
            }
            if (track != null) {
                val soundForCan by coordinator.sound.collectAsState()
                val canSignal = remember(snapshot, soundForCan) { coordinator.signalPath() }
                app.valen.ui.sound.SprayCan(
                    snapshot = canSignal,
                    trackKey = track.key,
                    playing = snapshot?.isPlaying == true,
                    compact = chrome.compact,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(
                            start = if (chrome.compact && onClose != null) chrome.gutter + Space.step10 else chrome.gutter,
                            top = corner + if (!chrome.compact && onClose != null) Space.step12 else Space.step3,
                        ),
                )
            }
            if (showCast) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.42f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { showCast = false },
                        ),
                ) {
                    app.valen.ui.components.CastDevicesSheet(
                        coordinator = coordinator,
                        onClose = { showCast = false },
                        modifier = Modifier
                            .align(if (side) (if (moveToolsDown) Alignment.BottomEnd else Alignment.TopEnd) else Alignment.BottomCenter)
                            .padding(
                                top = if (side && !moveToolsDown) corner + Space.step12 else Space.step4,
                                end = if (side) chrome.gutter else Space.step4,
                                start = Space.step4,
                                bottom = if (side && moveToolsDown) Space.step12 else Space.step4,
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {},
                            ),
                    )
                }
            }
        }
        }
    }
    }
}

private class StageControls(
    val onSeek: (Long) -> Unit,
    val onSeekBy: (Long) -> Unit,
    val onPrevious: () -> Unit,
    val onToggle: () -> Unit,
    val onNext: () -> Unit,
    val onVolume: (Float) -> Unit,
    val canPrevious: Boolean,
    val canNext: Boolean,
    val canDismiss: Boolean,
    val onDismiss: () -> Unit,
    val onOpenQueue: () -> Unit,
    val gestureState: StageGestureState,
    val modes: PlayModes,
    /** Temporary speed hold (`2f` / `0.5f` / `null`). */
    val onSpeedHold: ((Float?) -> Unit)? = null,
    val podcastMode: Boolean = false,
    val onPodcastBack: (() -> Unit)? = null,
    val onPodcastForward: (() -> Unit)? = null,
    /** The like, beside the song's words. */
    val heart: (@Composable () -> Unit)?,
    /** The sleep timer's pill, above what comes next. */
    val sleep: @Composable () -> Unit,
    /** The song's words, placed by the stage (compact on a phone); null while they are hidden. */
    val lyrics: (@Composable (Modifier, Boolean) -> Unit)?,
)

/** The smallest a stage cover gets, the share of the height it may take, and where it stops. */
private val StageCoverFloor = 220.dp
private const val StageCoverShare = 0.62f
private val StageCoverMax = 720.dp

/** The words, rail and transport stop here, so the stage keeps its shape on a very wide window. */
private val StageWordsMax = 560.dp

/** With the lyrics shown the column is wider and the cover sits back to this share of its size. */
private val StageLyricsMax = 680.dp
private const val StageCoverWithWords = 0.8f

/** Wide and landscape: the cover on the left, everything about the song beside it. */
@Composable
private fun SideStage(
    coordinator: PlaybackCoordinator,
    track: Track,
    snapshot: PlayerSnapshot?,
    position: State<Long>,
    volume: Float,
    next: Track?,
    controls: StageControls,
    onOpenQueue: () -> Unit,
    stageWidth: Dp,
    stageHeight: Dp,
    slide: StageSlideState,
) {
    val gutter = LocalChrome.current.gutter
    val reduced = LocalReducedMotion.current
    val gap = if (stageWidth >= 1100.dp) Space.step16 else Space.step10
    val words = controls.lyrics != null
    val column = if (words) StageLyricsMax else StageWordsMax
    // The stage is a block, not a page, so it grows with the window instead of hugging one size:
    // a fixed cover on a 2880px-wide screen reads as a postage stamp. The cover may take a share of
    // the stage's height, up to a size that no longer needs to grow. With the words shown it sits
    // back a little to give them the room.
    val ceiling = maxOf(StageCoverFloor, min(stageHeight * StageCoverShare, StageCoverMax))
    val room = if (words) stageWidth - gutter * 2 - gap - min(column, (stageWidth - gutter * 2 - gap) * 0.56f) else (stageWidth - gutter * 2 - gap) * 0.48f
    val full = min(stageHeight - Space.step24 - Space.step8, room).coerceIn(StageCoverFloor, ceiling)
    val cover by animateDpAsState(
        targetValue = if (words) (full * StageCoverWithWords).coerceAtLeast(StageCoverFloor) else full,
        animationSpec = if (reduced) Motion.fade() else Motion.lean(),
        label = "stageCover",
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = gutter, vertical = Space.step8),
    ) {
        StageSlideCover(state = slide, modifier = Modifier.size(cover)) { pageTrack, active ->
            StagePoster(
                track = pageTrack,
                playing = snapshot?.isPlaying == true,
                iconSize = 64.dp,
                controls = controls,
                active = active,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Spacer(Modifier.width(gap))
        AnimatedContent(
            targetState = controls.lyrics,
            contentKey = { it != null },
            transitionSpec = { stageSwap(reduced, toWords = targetState != null) },
            label = "stageColumn",
            // No weight: a weighted slot keeps its full share even when the column is narrower, so
            // the block would sit off-centre on a very wide window with all the slack on one side.
            modifier = Modifier.widthIn(max = column).fillMaxHeight(),
        ) { lyrics ->
            if (lyrics != null) {
                // The words take the column; the song sits above them and the transport below.
                Column(Modifier.fillMaxSize().padding(top = Space.step10, bottom = Space.step2)) {
                    StageWords(coordinator = coordinator, track = track, isPlaying = snapshot?.isPlaying == true, large = false, heart = controls.heart)
                    Spacer(Modifier.height(Space.step4))
                    lyrics(Modifier.weight(1f).fillMaxWidth(), false)
                    Spacer(Modifier.height(Space.step3))
                    LiveSeekBar(
                        position = position,
                        durationMs = snapshot?.durationMs ?: track.durationMs,
                        enabled = snapshot?.canSeek ?: true,
                        onSeek = controls.onSeek,
                    )
                    Spacer(Modifier.height(Space.step1))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        VolumeSlider(volume = volume, onVolume = controls.onVolume, railWidth = 96.dp)
                    }
                    Spacer(Modifier.height(Space.step1))
                    StageTransport(snapshot, controls, playSize = 60.dp, gap = Space.step6)
                }
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                    Column(
                        modifier = Modifier.heightIn(min = min(cover, 420.dp)),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        StageWords(coordinator = coordinator, track = track, isPlaying = snapshot?.isPlaying == true, large = true, heart = controls.heart)
                        Spacer(Modifier.height(Space.step8))
                        LiveSeekBar(
                            position = position,
                            durationMs = snapshot?.durationMs ?: track.durationMs,
                            enabled = snapshot?.canSeek ?: true,
                            onSeek = controls.onSeek,
                        )
                        Spacer(Modifier.height(Space.step2))
                        StageTransport(snapshot, controls, playSize = 68.dp, gap = Space.step6)
                        Spacer(Modifier.height(Space.step3))
                        VolumeSlider(volume = volume, onVolume = controls.onVolume, railWidth = null, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(Space.step8))
                        controls.sleep()
                        UpNext(next = next, onOpenQueue = onOpenQueue)
                    }
                }
            }
        }
    }
}

/** A phone, or a window taller than it is wide: the cover on top, the song under it. */
@Composable
private fun TallStage(
    coordinator: PlaybackCoordinator,
    track: Track,
    snapshot: PlayerSnapshot?,
    position: State<Long>,
    volume: Float,
    next: Track?,
    controls: StageControls,
    onOpenQueue: () -> Unit,
    stageWidth: Dp,
    stageHeight: Dp,
    showVolume: Boolean,
    topInset: Dp,
    slide: StageSlideState,
) {
    val gutter = LocalChrome.current.gutter
    val reduced = LocalReducedMotion.current
    val column = min(stageWidth - gutter * 2, 520.dp)
    val cover = min(column, stageHeight * 0.44f).coerceAtLeast(160.dp)
    AnimatedContent(
        targetState = controls.lyrics,
        contentKey = { it != null },
        transitionSpec = { stageSwap(reduced, toWords = targetState != null) },
        label = "tallStage",
        modifier = Modifier.fillMaxSize(),
    ) { lyrics ->
        if (lyrics != null) {
            // The words stand where the cover was; the cover comes down to the song's line.
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier
                        .width(column)
                        .fillMaxHeight()
                        .padding(top = topInset + Space.step2, bottom = Space.step6),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        val browser = LocalBrowser.current
                        StageSlideCover(state = slide, modifier = Modifier.size(56.dp)) { pageTrack, _ ->
                            ArtworkSquare(url = pageTrack.artworkUrl, size = 56.dp, contentDescription = pageTrack.title)
                        }
                        Spacer(Modifier.width(Space.step3))
                        Column(Modifier.weight(1f)) {
                            KineticText(text = track.title, style = MaterialTheme.typography.titleLarge, color = ValenColors.Text, maxLines = 1)
                            Text(
                                text = track.artist,
                                style = MaterialTheme.typography.bodyMedium,
                                color = ValenColors.Text2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.tap(onClick = { browser.openArtistOf(track.artist) }, shape = Radii.rowShape),
                            )
                        }
                        controls.heart?.invoke()
                    }
                    Spacer(Modifier.height(Space.step3))
                    lyrics(Modifier.weight(1f).fillMaxWidth(), true)
                    Spacer(Modifier.height(Space.step2))
                    LiveSeekBar(
                        position = position,
                        durationMs = snapshot?.durationMs ?: track.durationMs,
                        enabled = snapshot?.canSeek ?: true,
                        onSeek = controls.onSeek,
                    )
                    if (showVolume) {
                        Spacer(Modifier.height(Space.step1))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            VolumeSlider(volume = volume, onVolume = controls.onVolume, railWidth = 96.dp)
                        }
                    }
                    Spacer(Modifier.height(Space.step1))
                    StageTransport(snapshot, controls, playSize = 64.dp, gap = Space.step4)
                }
            }
        } else {
            Box(
                contentAlignment = Alignment.TopCenter,
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
            ) {
                Column(
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .width(column)
                        .heightIn(min = stageHeight)
                        .padding(top = topInset, bottom = Space.step6),
                ) {
                    StageSlideCover(
                        state = slide,
                        modifier = Modifier
                            .size(cover)
                            .align(Alignment.CenterHorizontally),
                    ) { pageTrack, active ->
                        StagePoster(
                            track = pageTrack,
                            playing = snapshot?.isPlaying == true,
                            iconSize = 56.dp,
                            controls = controls,
                            active = active,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Spacer(Modifier.height(Space.step8))
                    StageWords(coordinator = coordinator, track = track, isPlaying = snapshot?.isPlaying == true, large = false, heart = controls.heart)
                    StageWhisperLine(
                        coordinator = coordinator,
                        track = track,
                        playing = snapshot?.isPlaying == true,
                        onOpenLyrics = { coordinator.setLyricsShown(true) },
                        modifier = Modifier.padding(top = Space.step3),
                    )
                    Spacer(Modifier.height(Space.step4))
                    LiveSeekBar(
                        position = position,
                        durationMs = snapshot?.durationMs ?: track.durationMs,
                        enabled = snapshot?.canSeek ?: true,
                        onSeek = controls.onSeek,
                    )
                    Spacer(Modifier.height(Space.step2))
                    StageTransport(snapshot, controls, playSize = 72.dp, gap = Space.step4)
                    if (showVolume) {
                        Spacer(Modifier.height(Space.step3))
                        VolumeSlider(volume = volume, onVolume = controls.onVolume, railWidth = null, modifier = Modifier.fillMaxWidth())
                    }
                    Spacer(Modifier.height(Space.step6))
                    controls.sleep()
                    UpNext(next = next, onOpenQueue = onOpenQueue)
                }
            }
        }
    }
}

/**
 * The stage's cover: pasted to the wall and taped, leaning toward the pointer, sitting back while
 * paused. Only this cover moves when the song changes; the rest of the stage stays put.
 */
@Composable
private fun StagePoster(
    track: Track,
    playing: Boolean,
    iconSize: Dp,
    controls: StageControls,
    modifier: Modifier = Modifier,
    active: Boolean = true,
) {
    val coverSource = rememberInteraction()
    val spot = app.valen.ui.components.LocalRepaintSpot.current
    val reduced = LocalReducedMotion.current
    val pausedScaleState = androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (playing || reduced) 1f else 0.94f,
        animationSpec = if (reduced) Motion.fade() else Motion.lean(),
        label = "pausedPosterScale",
    )
    val saturationState = androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (playing || reduced) 1f else 0.80f,
        animationSpec = when {
            reduced -> Motion.fade()
            playing -> tween(Motion.LightsUpMs, easing = Motion.Enter)
            else -> tween(Motion.LightsDownMs, easing = Motion.Standard)
        },
        label = "pausedPosterSat",
    )
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = pausedScaleState.value
                scaleY = pausedScaleState.value
            }
            .then(
                if (active) {
                    Modifier.powerampStageGestures(
                        state = controls.gestureState,
                        canDismiss = controls.canDismiss,
                        canOpenQueue = true,
                        isPlaying = playing,
                        onDismiss = controls.onDismiss,
                        onOpenQueue = controls.onOpenQueue,
                        onSeekBy = controls.onSeekBy,
                        onTogglePlay = controls.onToggle,
                    )
                } else {
                    Modifier
                },
            ),
    ) {
        Artwork(
            url = track.artworkUrl,
            shape = Radii.artworkShape,
            contentDescription = track.title,
            measure = active,
            animate = true,
            iconSize = iconSize,
            modifier = Modifier
                .fillMaxSize()
                .then(if (spot != null && active) Modifier.repaintFrom(spot) else Modifier)
                .hoverable(coverSource)
                .breathe(playing && active)
                .tilt()
                .graphicsLayer {
                    alpha = if (active && saturationState.value < 0.99f) 0.92f else 1f
                }
                .pasted(seed = track.key.hashCode(), source = coverSource)
                .taped(track.key),
        )
    }
}

/** The three bare glyphs with shuffle and repeat at their ends. */
@Composable
private fun StageTransport(snapshot: PlayerSnapshot?, controls: StageControls, playSize: Dp, gap: Dp) {
    TransportBar(
        isPlaying = snapshot?.isPlaying == true,
        isBuffering = snapshot?.isBuffering == true,
        canSkipPrevious = snapshot?.canSkip != false,
        canSkipNext = snapshot?.canSkip != false,
        onPrevious = controls.onPrevious,
        onToggle = controls.onToggle,
        onNext = controls.onNext,
        modes = controls.modes,
        onSpeedHold = controls.onSpeedHold,
        podcastMode = controls.podcastMode,
        onPodcastBack = controls.onPodcastBack,
        onPodcastForward = controls.onPodcastForward,
        playSize = playSize,
        skipSize = 44.dp,
        gap = gap,
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * The stage changing between the song and its words. The two layouts put the same things (the
 * title, the rail, the transport) in different places, so they never show at once: what leaves
 * sinks and goes first, and what arrives rises in once it has mostly gone. Nothing is clipped
 * while the column changes width.
 */
private fun AnimatedContentTransitionScope<*>.stageSwap(reduced: Boolean, toWords: Boolean) = if (reduced) {
    (fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())) using SizeTransform(clip = false)
} else {
    val rise = if (toWords) 1 else -1
    val arrive = tween<Float>(Motion.EnterMs, delayMillis = Motion.ExitMs * 3 / 4, easing = Motion.Enter)
    val travel = tween<androidx.compose.ui.unit.IntOffset>(Motion.EnterMs, delayMillis = Motion.ExitMs * 3 / 4, easing = Motion.Enter)
    (
        (fadeIn(arrive) + slideInVertically(travel) { it / 14 * rise }) togetherWith
            (fadeOut(Motion.exit()) + slideOutVertically(Motion.exit()) { -it / 22 * rise })
        ) using SizeTransform(clip = false)
}

/** The song, set left like a headline, cross-fading when the song changes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StageWords(
    coordinator: PlaybackCoordinator,
    track: Track,
    isPlaying: Boolean,
    large: Boolean,
    heart: (@Composable () -> Unit)? = null,
    showMediaSwitch: Boolean = false,
    preferCover: Boolean = false,
    onPreferCoverChange: (Boolean) -> Unit = {},
) {
    val reduced = LocalReducedMotion.current
    // The heart stays put while the words change, so its fill is the song's, not the transition's.
    Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.fillMaxWidth()) {
    AnimatedContent(
        modifier = Modifier.weight(1f),
        targetState = track,
        contentKey = { it.key },
        transitionSpec = {
            if (reduced) {
                fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
            } else {
                fadeIn(Motion.enter()) togetherWith fadeOut(Motion.exit())
            }
        },
        label = "stageWords",
    ) { shown ->
        Column(modifier = Modifier.fillMaxWidth()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Space.step2),
                verticalArrangement = Arrangement.spacedBy(Space.step1),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                SourcePickerPill(
                    coordinator = coordinator,
                    track = shown,
                    isPlaying = isPlaying,
                )
                AnimatedVisibility(
                    visible = showMediaSwitch,
                    enter = fadeIn(Motion.fade()) + expandHorizontally(Motion.lean()),
                    exit = fadeOut(Motion.fade()) + shrinkHorizontally(Motion.lean()),
                ) {
                    StageMediaSwitch(
                        preferCover = preferCover,
                        onSelectCover = onPreferCoverChange,
                    )
                }
            }
            Spacer(Modifier.height(Space.step2))
            val currentSnap by coordinator.nowPlaying.collectAsState()
            if (currentSnap?.isLive == true || app.valen.core.RadioStation.isLiveRadio(shown)) {
                Spacer(Modifier.height(Space.step2))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(6.dp).clip(Radii.pillShape).background(ValenColors.Primary))
                    Text("Live", style = MaterialTheme.typography.labelMedium, color = ValenColors.Text2)
                }
            }
            Spacer(Modifier.height(Space.step2))
            KineticText(
                text = shown.title,
                style = if (large) TrackType.title else TrackType.headline,
                color = ValenColors.Text,
                maxLines = 2,
            )
            Spacer(Modifier.height(Space.step1))
            // Artist names link directly; resolve album names through the catalogue when tapped.
            val browser = LocalBrowser.current
            val scope = LocalAppScope.current
            val names = remember(shown.artist) { artistsIn(shown.artist).ifEmpty { listOf(shown.artist) } }
            val link = TextLinkStyles(
                style = SpanStyle(color = ValenColors.Text2),
                hoveredStyle = SpanStyle(color = ValenColors.Text, textDecoration = TextDecoration.Underline),
                pressedStyle = SpanStyle(color = ValenColors.Text),
            )
            Text(
                text = buildAnnotatedString {
                    names.forEachIndexed { i, name ->
                        if (i > 0) append(", ")
                        withLink(LinkAnnotation.Clickable(tag = name, styles = link) { browser.open(BrowsePage.Artist(name)) }) { append(name) }
                    }
                    shown.album?.takeIf { it.isNotBlank() && it != shown.title }?.let { album ->
                        append("  ·  ")
                        withLink(LinkAnnotation.Clickable(tag = "album:$album", styles = link) {
                            scope.launch {
                                val wantedArtists = artistsIn(shown.artist).map(::artistKey).toSet()
                                val release = coordinator.artists.searchReleases("$album ${shown.artist}", limit = 12)
                                    .firstOrNull { candidate ->
                                        candidate.title.equals(album, ignoreCase = true) &&
                                            artistsIn(candidate.artist).any { artistKey(it) in wantedArtists }
                                    }
                                if (release != null) browser.open(BrowsePage.Album(release))
                            }
                        }) { append(album) }
                    }
                },
                style = if (large) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge,
                color = ValenColors.Text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    heart?.invoke()
    }
}

/**
 * The way to the queue. Shares the same full-width frosted strip language whether a next song is
 * lined up or the queue is on its last track, so the stage never drops to an orphan pill button.
 */
@Composable
internal fun UpNext(next: Track?, onOpenQueue: () -> Unit) {
    if (next == null) {
        val source = rememberInteraction()
        val hovered by source.collectIsHoveredAsState()
        val iconTint by animateColorAsState(
            targetValue = if (hovered) ValenColors.Primary else ValenColors.Text2,
            animationSpec = Motion.press(),
            label = "upNextEmptyIcon",
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .pressScale(source)
                .tap(onClick = onOpenQueue, shape = Radii.rowShape, rest = ValenColors.Fill, source = source)
                .padding(start = Space.step2, end = Space.step3),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(Radii.coverShape)
                    .background(Color.White.copy(alpha = 0.06f)),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = Space.step3),
            ) {
                Text(
                    text = "Queue",
                    style = MaterialTheme.typography.titleSmall,
                    color = ValenColors.Text,
                    maxLines = 1,
                )
                Text(
                    text = "End of queue",
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Text2,
                    maxLines = 1,
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = ValenColors.Text2,
                modifier = Modifier.size(22.dp),
            )
        }
        return
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(60.dp)
            .tap(onClick = onOpenQueue, shape = Radii.rowShape, rest = ValenColors.Fill)
            .padding(start = Space.step2, end = Space.step3),
    ) {
        ArtworkSquare(url = next.artworkUrl, size = 44.dp)
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = Space.step3),
        ) {
            Text(
                text = "Up next",
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text2,
                maxLines = 1,
            )
            Text(
                text = "${next.title}  ·  ${next.artist}",
                style = MaterialTheme.typography.titleSmall,
                color = ValenColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = ValenColors.Text2,
            modifier = Modifier.size(24.dp),
        )
    }
}

/** The seek bar, reading the moving position itself: a tick composes it again, not the stage around it. */
private data class StageSettings(
    val keepScreenOn: Boolean,
    val shuffle: Boolean,
    val repeat: RepeatMode,
    val lyrics: Boolean,
    val volume: Float,
    val nowPlayingStyle: NowPlayingStyle = NowPlayingStyle.IMMERSIVE,
    val nowPlayingMusicVideo: Boolean = true,
    val nowPlayingVisualizer: Boolean = true,
)

@Composable
private fun SourcePickerPill(
    coordinator: PlaybackCoordinator,
    track: Track,
    isPlaying: Boolean,
) {
    val picker = LocalProviderPicker.current
    val scope = LocalAppScope.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var anchor by remember { mutableStateOf<Rect?>(null) }
    val pickerKey = "now-playing-source"
    val open = picker.isOpen(pickerKey)
    val chevronTurn by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (open) 180f else 0f,
        animationSpec = Motion.lean(),
        label = "sourceChevron",
    )

    val providers = remember(coordinator) {
        buildList {
            addAll(coordinator.services)
            if (coordinator.provider(ProviderId.LOCAL) != null) add(ProviderId.LOCAL)
        }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .onGloballyPositioned { anchor = it.boundsInRoot() }
            .clip(Radii.pillShape)
            .background(if (hovered || open) ValenColors.Surface2 else ValenColors.Fill)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = {
                    if (open) {
                        picker.close()
                    } else {
                        val options = providers.map { id ->
                            val usable = if (id == ProviderId.LOCAL) coordinator.provider(id) != null else coordinator.canUseProvider(id)
                            ProviderPickerOption(
                                provider = id,
                                label = id.label,
                                subtitle = when {
                                    id == track.provider -> "Currently playing"
                                    !usable -> "Sign in to ${id.label} to switch"
                                    else -> "Switch playback to ${id.label}"
                                },
                                enabled = usable,
                                selected = id == track.provider,
                            )
                        }
                        picker.open(
                            key = pickerKey,
                            title = "Play from",
                            options = options,
                            anchor = anchor,
                        ) { chosen ->
                            if (chosen != null && chosen != track.provider) {
                                scope.launch { coordinator.switchPlaybackSource(chosen) }
                            }
                        }
                    }
                },
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Icon(
            imageVector = track.provider.glyph(),
            contentDescription = null,
            tint = ValenColors.Primary,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = buildAnnotatedString {
                withStyle(SpanStyle(color = ValenColors.Text2)) {
                    append(if (isPlaying) "Playing from " else "Paused on ")
                }
                append(track.provider.label)
            },
            style = MaterialTheme.typography.labelLarge,
            color = ValenColors.Text,
            maxLines = 1,
        )
        Icon(
            imageVector = Icons.Rounded.KeyboardArrowDown,
            contentDescription = "Change playback source",
            tint = ValenColors.Text2,
            modifier = Modifier
                .size(16.dp)
                .graphicsLayer { rotationZ = chevronTurn },
        )
    }
}

@Composable
private fun ImmersiveBlurredBackdrop(
    artworkUrl: String?,
    lit: Boolean,
    visualizerTrackKey: String? = null,
    visualizerPositionMs: () -> Long = { 0L },
    visualizerPlaying: Boolean = false,
    visualizerAccent: Color = ValenColors.Primary,
) {
    val reduced = LocalReducedMotion.current
    val blurOn = LyricsBlur.supported && LocalElementBlur.current
    // Render and blur the 64dp cover at 1/4 layout resolution and GPU-upscale it, cutting
    // blur shader fillrate by 16x while producing the same smooth frosted backdrop.
    val downscale = if (blurOn) 4f else 1f
    val blurPx = with(LocalDensity.current) { 32.dp.toPx() }.coerceAtMost(48f)
    val blurEffect = remember(blurOn, blurPx, downscale) {
        if (blurOn) LyricsBlur.effect(blurPx / downscale) else null
    }
    val vizBlurEffect = remember(blurOn, blurPx, downscale) {
        if (blurOn) LyricsBlur.effect((blurPx * 0.76f) / downscale) else null
    }
    val alphaState = androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (lit) 0.82f else 0.52f,
        animationSpec = when {
            reduced -> Motion.fade()
            lit -> tween(Motion.LightsUpMs, easing = Motion.Enter)
            else -> tween(Motion.LightsDownMs, easing = Motion.Standard)
        },
        label = "immersiveBackdropAlpha",
    )
    val scrim = remember {
        Brush.horizontalGradient(
            0f to Color.Black.copy(alpha = 0.22f),
            0.48f to Color.Black.copy(alpha = 0.36f),
            1f to Color.Black.copy(alpha = 0.50f),
        )
    }
    BoxWithConstraints(modifier = Modifier.fillMaxSize().clipToBounds()) {
        val renderW = (maxWidth / downscale).coerceAtLeast(1.dp)
        val renderH = (maxHeight / downscale).coerceAtLeast(1.dp)
        AnimatedContent(
            targetState = artworkUrl,
            transitionSpec = {
                if (reduced) fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
                else fadeIn(tween(700, easing = Motion.Enter)) togetherWith fadeOut(tween(550, easing = Motion.Exit))
            },
            label = "immersiveBackdropArt",
            modifier = Modifier.fillMaxSize(),
        ) { url ->
            if (url.isNullOrBlank()) {
                Box(modifier = Modifier.fillMaxSize().background(ValenColors.Background))
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Artwork(
                        url = url,
                        shape = RectangleShape,
                        contentDescription = null,
                        measure = false,
                        animate = false,
                        decodeSize = 64.dp,
                        modifier = Modifier
                            .size(renderW, renderH)
                            .graphicsLayer {
                                scaleX = downscale * 1.24f
                                scaleY = downscale * 1.24f
                                this.alpha = alphaState.value
                                renderEffect = blurEffect
                            },
                    )
                }
            }
        }
        // Liquid beat-reactive color plumes rendered over the blurred cover.
        // On Android, skip re-running a 25-30 fps full-screen GPU Gaussian blur RenderEffect over
        // already-soft radial-gradient plumes so Mali GPUs never stall during Immersive playback.
        if (visualizerTrackKey != null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                app.valen.ui.components.StageGraffitiBackdrop(
                    trackKey = visualizerTrackKey,
                    positionMs = visualizerPositionMs,
                    playing = visualizerPlaying,
                    accent = visualizerAccent,
                    placement = app.valen.ui.components.StageBackdropPlacement.BLUR_INTEGRATED,
                    intensity = if (blurOn) 1.0f else 0.55f,
                    modifier = Modifier
                        .size(renderW, renderH)
                        .graphicsLayer {
                            scaleX = downscale * 1.10f
                            scaleY = downscale * 1.10f
                            if (!app.valen.ui.isAndroid) renderEffect = vizBlurEffect
                        },
                )
            }
        }
        Box(modifier = Modifier.fillMaxSize().background(scrim))
    }
}

@Composable
internal fun StageMediaSwitch(
    preferCover: Boolean,
    onSelectCover: (Boolean) -> Unit,
) {
    val reduced = LocalReducedMotion.current
    var coverBounds by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    var videoBounds by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    val pillLeft = remember { Animatable(0f) }
    val pillRight = remember { Animatable(0f) }
    var initialized by remember { mutableStateOf(false) }

    val targetBounds = if (preferCover) coverBounds else videoBounds
    LaunchedEffect(preferCover, targetBounds, reduced) {
        val (l, r) = targetBounds ?: return@LaunchedEffect
        if (!initialized || reduced) {
            initialized = true
            pillLeft.snapTo(l)
            pillRight.snapTo(r)
            return@LaunchedEffect
        }
        val movingRight = l >= pillLeft.value
        coroutineScope {
            launch { pillLeft.animateTo(l, if (movingRight) Motion.liquidTrail() else Motion.liquidLead()) }
            launch { pillRight.animateTo(r, if (movingRight) Motion.liquidLead() else Motion.liquidTrail()) }
        }
    }

    val sheen = Color.White.copy(alpha = 0.10f)
    val pillFill = Color.White.copy(alpha = 0.14f)

    Box(
        modifier = Modifier
            .height(30.dp)
            .clip(Radii.pillShape)
            .background(ValenColors.Fill)
            .padding(2.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxHeight()
                .drawBehind {
                    val l = pillLeft.value
                    val r = pillRight.value
                    val w = r - l
                    if (w > 1f) {
                        val cr = CornerRadius(size.height / 2f, size.height / 2f)
                        drawRoundRect(
                            color = pillFill,
                            topLeft = Offset(l, 0f),
                            size = Size(w, size.height),
                            cornerRadius = cr,
                        )
                        drawRoundRect(
                            brush = Brush.verticalGradient(
                                0f to sheen,
                                0.55f to Color.Transparent,
                                startY = 0f,
                                endY = size.height,
                            ),
                            topLeft = Offset(l, 0f),
                            size = Size(w, size.height),
                            cornerRadius = cr,
                        )
                    }
                },
        ) {
            MediaSwitchSegment(
                label = "Cover",
                icon = Icons.Rounded.Album,
                selected = preferCover,
                onClick = { onSelectCover(true) },
                modifier = Modifier.onGloballyPositioned { coords ->
                    val x = coords.positionInParent().x
                    val next = x to (x + coords.size.width.toFloat())
                    if (coverBounds != next) coverBounds = next
                },
            )
            MediaSwitchSegment(
                label = "Video",
                icon = Icons.Rounded.Movie,
                selected = !preferCover,
                onClick = { onSelectCover(false) },
                modifier = Modifier.onGloballyPositioned { coords ->
                    val x = coords.positionInParent().x
                    val next = x to (x + coords.size.width.toFloat())
                    if (videoBounds != next) videoBounds = next
                },
            )
        }
    }
}

@Composable
private fun MediaSwitchSegment(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = rememberInteraction()
    val hovered by source.collectIsHoveredAsState()
    val contentColor by animateColorAsState(
        targetValue = when {
            selected -> ValenColors.Text
            hovered -> ValenColors.Text.copy(alpha = 0.84f)
            else -> ValenColors.Text2
        },
        animationSpec = Motion.press(),
        label = "mediaSwitchContent",
    )
    val iconColor by animateColorAsState(
        targetValue = when {
            selected -> ValenColors.Primary
            hovered -> ValenColors.Text
            else -> ValenColors.Text2
        },
        animationSpec = Motion.press(),
        label = "mediaSwitchIcon",
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = modifier
            .fillMaxHeight()
            .clip(Radii.pillShape)
            .pressScale(source)
            .clickable(
                interactionSource = source,
                indication = null,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconColor,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun ImmersiveStageMedia(
    track: Track,
    playing: Boolean,
    position: State<Long>,
    videoStream: app.valen.core.MusicVideoStream?,
    preferCover: Boolean,
    controls: StageControls,
    horizontalFade: Boolean,
    active: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    var videoReady by remember(track.key, preferCover, videoStream?.url) { mutableStateOf(false) }

    val videoAlphaState = androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (videoStream != null && !preferCover && videoReady) 1f else 0f,
        animationSpec = Motion.fade(),
        label = "stageVideoAlpha",
    )

    Box(
        modifier = modifier
            .then(
                if (active) {
                    Modifier.powerampStageGestures(
                        state = controls.gestureState,
                        canDismiss = controls.canDismiss,
                        canOpenQueue = true,
                        isPlaying = playing,
                        onDismiss = controls.onDismiss,
                        onOpenQueue = controls.onOpenQueue,
                        onSeekBy = controls.onSeekBy,
                        onTogglePlay = controls.onToggle,
                    )
                } else {
                    Modifier
                },
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .smoothstepEdgeFade(horizontal = horizontalFade),
        ) {
            AnimatedContent(
                targetState = track,
                contentKey = { it.artworkUrl ?: it.key },
                transitionSpec = {
                    if (reduced) {
                        fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
                    } else {
                        fadeIn(tween(480, easing = Motion.Enter)) togetherWith fadeOut(tween(340, easing = Motion.Exit))
                    }
                },
                label = "immersiveCover",
                modifier = Modifier.fillMaxSize(),
            ) { shown ->
                Artwork(
                    url = shown.artworkUrl,
                    shape = RectangleShape,
                    contentDescription = shown.title,
                    measure = active && shown.key == track.key,
                    animate = true,
                    decodeSize = 480.dp,
                    iconSize = 72.dp,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            val stream = videoStream
            if (stream != null && !preferCover) {
                StageVideoPlayer(
                    url = stream.url,
                    playing = playing,
                    positionMs = { position.value },
                    onReady = { videoReady = true },
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = videoAlphaState.value },
                )
            }
        }
    }
}

private fun smoothstep(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

private fun Modifier.smoothstepEdgeFade(horizontal: Boolean): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            val mask = if (horizontal) {
                val leftStops = Array(9) { i ->
                    val t = i / 8f
                    (t * 0.08f) to Color.Black.copy(alpha = smoothstep(t))
                }
                val rightStops = Array(9) { i ->
                    val t = i / 8f
                    (0.68f + t * 0.32f) to Color.Black.copy(alpha = 1f - smoothstep(t))
                }
                Brush.horizontalGradient(*(leftStops + rightStops))
            } else {
                val bottomStops = Array(9) { i ->
                    val t = i / 8f
                    (0.58f + t * 0.42f) to Color.Black.copy(alpha = 1f - smoothstep(t))
                }
                Brush.verticalGradient(0f to Color.Black, *bottomStops)
            }
            val verticalTrim = if (horizontal) {
                val topStops = Array(9) { i ->
                    val t = i / 8f
                    (t * 0.06f) to Color.Black.copy(alpha = smoothstep(t))
                }
                val botStops = Array(9) { i ->
                    val t = i / 8f
                    (0.90f + t * 0.10f) to Color.Black.copy(alpha = 1f - smoothstep(t))
                }
                Brush.verticalGradient(*(topStops + botStops))
            } else null

            onDrawWithContent {
                drawContent()
                drawRect(mask, blendMode = BlendMode.DstIn)
                if (verticalTrim != null) {
                    drawRect(verticalTrim, blendMode = BlendMode.DstIn)
                }
            }
        }

@Composable
private fun ImmersiveSideStage(
    coordinator: PlaybackCoordinator,
    track: Track,
    snapshot: PlayerSnapshot?,
    position: State<Long>,
    volume: Float,
    next: Track?,
    controls: StageControls,
    onOpenQueue: () -> Unit,
    videoStream: app.valen.core.MusicVideoStream?,
    preferCover: Boolean,
    onPreferCoverChange: (Boolean) -> Unit,
    topInset: Dp,
    bottomInset: Dp = Space.step5,
    rightGutter: Dp,
    roundTopStart: Boolean = false,
    slide: StageSlideState,
) {
    val reduced = LocalReducedMotion.current
    Row(modifier = Modifier.fillMaxSize()) {
        StageSlideCover(
            state = slide,
            modifier = Modifier
                .weight(0.48f)
                .fillMaxHeight()
                .then(
                    if (roundTopStart) Modifier.clip(RoundedCornerShape(topStart = 24.dp))
                    else Modifier,
                ),
        ) { pageTrack, active ->
            ImmersiveStageMedia(
                track = pageTrack,
                playing = snapshot?.isPlaying == true,
                position = position,
                videoStream = if (active) videoStream else null,
                preferCover = preferCover,
                controls = controls,
                horizontalFade = true,
                active = active,
                modifier = Modifier.fillMaxSize(),
            )
        }
        AnimatedContent(
            targetState = controls.lyrics,
            contentKey = { it != null },
            transitionSpec = { stageSwap(reduced, toWords = targetState != null) },
            label = "immersiveRightColumn",
            modifier = Modifier
                .weight(0.52f)
                .fillMaxHeight()
                .padding(top = topInset, end = rightGutter, bottom = bottomInset, start = Space.step4),
        ) { lyrics ->
            if (lyrics != null) {
                Column(modifier = Modifier.fillMaxSize()) {
                    StageWords(
                        coordinator = coordinator,
                        track = track,
                        isPlaying = snapshot?.isPlaying == true,
                        large = false,
                        heart = controls.heart,
                        showMediaSwitch = videoStream != null,
                        preferCover = preferCover,
                        onPreferCoverChange = onPreferCoverChange,
                    )
                    Spacer(Modifier.height(Space.step4))
                    lyrics(Modifier.weight(1f).fillMaxWidth(), false)
                    Spacer(Modifier.height(Space.step3))
                    LiveSeekBar(
                        position = position,
                        durationMs = snapshot?.durationMs ?: track.durationMs,
                        enabled = snapshot?.canSeek ?: true,
                        onSeek = controls.onSeek,
                    )
                    Spacer(Modifier.height(Space.step2))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Space.step2),
                            modifier = Modifier.weight(1f),
                        ) {
                            controls.sleep()
                            if (next != null) {
                                QuietButton(
                                    label = "Up next: ${next.title}",
                                    small = true,
                                    onClick = onOpenQueue,
                                )
                            }
                        }
                        VolumeSlider(volume = volume, onVolume = controls.onVolume, railWidth = 104.dp)
                    }
                    Spacer(Modifier.height(Space.step1))
                    StageTransport(snapshot, controls, playSize = 62.dp, gap = Space.step6)
                }
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .widthIn(max = 520.dp)
                            .fillMaxWidth(),
                    ) {
                        StageWords(
                            coordinator = coordinator,
                            track = track,
                            isPlaying = snapshot?.isPlaying == true,
                            large = true,
                            heart = controls.heart,
                            showMediaSwitch = videoStream != null,
                            preferCover = preferCover,
                            onPreferCoverChange = onPreferCoverChange,
                        )
                        StageWhisperLine(
                            coordinator = coordinator,
                            track = track,
                            playing = snapshot?.isPlaying == true,
                            onOpenLyrics = { coordinator.setLyricsShown(true) },
                            modifier = Modifier.padding(top = Space.step3),
                        )
                        Spacer(Modifier.height(Space.step5))
                        LiveSeekBar(
                            position = position,
                            durationMs = snapshot?.durationMs ?: track.durationMs,
                            enabled = snapshot?.canSeek ?: true,
                            onSeek = controls.onSeek,
                        )
                        Spacer(Modifier.height(Space.step2))
                        StageTransport(snapshot, controls, playSize = 68.dp, gap = Space.step6)
                        Spacer(Modifier.height(Space.step3))
                        VolumeSlider(volume = volume, onVolume = controls.onVolume, railWidth = null, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(Space.step6))
                        controls.sleep()
                        UpNext(next = next, onOpenQueue = onOpenQueue)
                    }
                }
            }
        }
    }
}

@Composable
private fun ImmersiveTallStage(
    coordinator: PlaybackCoordinator,
    track: Track,
    snapshot: PlayerSnapshot?,
    position: State<Long>,
    volume: Float,
    next: Track?,
    controls: StageControls,
    onOpenQueue: () -> Unit,
    videoStream: app.valen.core.MusicVideoStream?,
    preferCover: Boolean,
    onPreferCoverChange: (Boolean) -> Unit,
    showVolume: Boolean,
    topInset: Dp,
    slide: StageSlideState,
) {
    val gutter = LocalChrome.current.gutter
    val reduced = LocalReducedMotion.current
    val mediaAlphaState = androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (controls.lyrics != null) 0.26f else 1f,
        animationSpec = Motion.fade(),
        label = "tallMediaAlpha",
    )
    Box(modifier = Modifier.fillMaxSize()) {
        StageSlideCover(
            state = slide,
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.46f)
                .align(Alignment.TopCenter)
                .graphicsLayer { alpha = mediaAlphaState.value },
        ) { pageTrack, active ->
            ImmersiveStageMedia(
                track = pageTrack,
                playing = snapshot?.isPlaying == true,
                position = position,
                videoStream = if (active) videoStream else null,
                preferCover = preferCover,
                controls = controls,
                horizontalFade = false,
                active = active,
                modifier = Modifier.fillMaxSize(),
            )
        }
        AnimatedContent(
            targetState = controls.lyrics,
            contentKey = { it != null },
            transitionSpec = { stageSwap(reduced, toWords = targetState != null) },
            label = "immersiveTallStage",
            modifier = Modifier.fillMaxSize(),
        ) { lyrics ->
            if (lyrics != null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = gutter, end = gutter, top = topInset + Space.step6, bottom = Space.step5),
                ) {
                    StageWords(
                        coordinator = coordinator,
                        track = track,
                        isPlaying = snapshot?.isPlaying == true,
                        large = false,
                        heart = controls.heart,
                        showMediaSwitch = videoStream != null,
                        preferCover = preferCover,
                        onPreferCoverChange = onPreferCoverChange,
                    )
                    Spacer(Modifier.height(Space.step3))
                    lyrics(Modifier.weight(1f).fillMaxWidth(), true)
                    Spacer(Modifier.height(Space.step2))
                    LiveSeekBar(
                        position = position,
                        durationMs = snapshot?.durationMs ?: track.durationMs,
                        enabled = snapshot?.canSeek ?: true,
                        onSeek = controls.onSeek,
                    )
                    if (showVolume) {
                        Spacer(Modifier.height(Space.step1))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            VolumeSlider(volume = volume, onVolume = controls.onVolume, railWidth = 96.dp)
                        }
                    }
                    Spacer(Modifier.height(Space.step1))
                    StageTransport(snapshot, controls, playSize = 64.dp, gap = Space.step4)
                }
            } else {
                Column(
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = gutter, end = gutter, top = topInset + Space.step6, bottom = Space.step5),
                ) {
                    Spacer(Modifier.weight(0.55f))
                    StageWords(
                        coordinator = coordinator,
                        track = track,
                        isPlaying = snapshot?.isPlaying == true,
                        large = false,
                        heart = controls.heart,
                        showMediaSwitch = videoStream != null,
                        preferCover = preferCover,
                        onPreferCoverChange = onPreferCoverChange,
                    )
                    StageWhisperLine(
                        coordinator = coordinator,
                        track = track,
                        playing = snapshot?.isPlaying == true,
                        onOpenLyrics = { coordinator.setLyricsShown(true) },
                        modifier = Modifier.padding(top = Space.step3),
                    )
                    Spacer(Modifier.height(Space.step3))
                    LiveSeekBar(
                        position = position,
                        durationMs = snapshot?.durationMs ?: track.durationMs,
                        enabled = snapshot?.canSeek ?: true,
                        onSeek = controls.onSeek,
                    )
                    Spacer(Modifier.height(Space.step2))
                    StageTransport(snapshot, controls, playSize = 68.dp, gap = Space.step4)
                    if (showVolume) {
                        Spacer(Modifier.height(Space.step2))
                        VolumeSlider(volume = volume, onVolume = controls.onVolume, railWidth = null, modifier = Modifier.fillMaxWidth())
                    }
                    Spacer(Modifier.height(Space.step4))
                    controls.sleep()
                    UpNext(next = next, onOpenQueue = onOpenQueue)
                    Spacer(Modifier.weight(0.15f))
                }
            }
        }
    }
}

internal data class StageTimeline(
    val abLoop: app.valen.core.AbLoop? = null,
    val sponsorSegments: List<app.valen.core.SponsorSegment> = emptyList(),
    val bookmarks: List<app.valen.core.PodcastBookmark> = emptyList(),
    val isLive: Boolean = false,
    val onOpenAbLoop: (() -> Unit)? = null,
)

internal val LocalStageTimeline = androidx.compose.runtime.compositionLocalOf { StageTimeline() }

@Composable
internal fun LiveSeekBar(position: State<Long>, durationMs: Long, enabled: Boolean, onSeek: (Long) -> Unit, modifier: Modifier = Modifier) {
    val tl = LocalStageTimeline.current
    SeekBar(
        positionMs = { position.value },
        durationMs = durationMs,
        enabled = enabled,
        live = tl.isLive,
        onSeek = onSeek,
        abLoop = tl.abLoop,
        sponsorSegments = tl.sponsorSegments,
        bookmarks = tl.bookmarks,
        onOpenAbLoop = tl.onOpenAbLoop,
        modifier = modifier,
    )
}

/**
 * Top-right Stage utility bar. On desktop all tools sit calmly in a line; on narrow phones the
 * primary trio (Lyrics, Sound, More) stays uncluttered while secondary modes (Lyric poster, Cast,
 * Bedside) unfold inside a small frosted tray on demand.
 */
@Composable
private fun StageUtilityBar(
    coordinator: PlaybackCoordinator,
    track: Track,
    lyricsOn: Boolean,
    soundActive: Boolean,
    soundSupported: Boolean,
    hasCast: Boolean,
    castConnected: Boolean,
    compact: Boolean,
    onLyrics: () -> Unit,
    onSound: (() -> Unit)?,
    onCast: () -> Unit,
    onBedside: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val songMenu = app.valen.ui.menu.LocalSongMenu.current
    val miniPlayer = app.valen.ui.components.LocalMiniPlayer.current
    val syncSheet = app.valen.ui.sync.LocalSyncRemoteSheet.current
    val sync = coordinator.sync
    val syncPeersFlow = remember(sync) { sync?.peers ?: kotlinx.coroutines.flow.flowOf(emptyList()) }
    val syncRemoteFlow = remember(sync) { sync?.activeRemote ?: kotlinx.coroutines.flow.flowOf(null) }
    val syncPeers by syncPeersFlow.collectAsState(initial = sync?.peers?.value ?: emptyList())
    val syncRemote by syncRemoteFlow.collectAsState(initial = sync?.activeRemote?.value)
    val hasSyncedPeer = syncPeers.any { it.connected }
    val syncRemotePlaying = syncRemote?.isPlaying == true
    val haptics = app.valen.ui.util.LocalHaptics.current
    var extrasOpen by remember(track.key) { mutableStateOf(false) }

    Column(horizontalAlignment = Alignment.End, modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!compact && miniPlayer != null) {
                IconTap(
                    icon = Icons.Rounded.PictureInPictureAlt,
                    label = if (miniPlayer.open) "Close mini player" else "Mini player",
                    onClick = {
                        haptics.play(app.valen.ui.util.HapticCue.GlassTap)
                        miniPlayer.toggle()
                    },
                    tint = if (miniPlayer.open) ValenColors.Primary else ValenColors.Text,
                    iconSize = 22.dp,
                )
            }
            IconTap(
                icon = Icons.Rounded.Lyrics,
                label = if (lyricsOn) "Hide lyrics" else "Show lyrics",
                onClick = {
                    haptics.play(app.valen.ui.util.HapticCue.GlassTap)
                    onLyrics()
                },
                tint = if (lyricsOn) ValenColors.Primary else ValenColors.Text,
                iconSize = 24.dp,
            )
            if (!compact) {
                IconTap(
                    icon = Icons.Rounded.Image,
                    label = "Lyric poster",
                    onClick = {
                        songMenu.open(
                            track = track,
                            origin = MenuOrigin.Player,
                            page = app.valen.ui.menu.MenuPage.ShareLyric,
                        )
                    },
                    tint = ValenColors.Text,
                    iconSize = 22.dp,
                )
            }
            if (onSound != null) {
                IconTap(
                    icon = Icons.Rounded.GraphicEq,
                    label = "Sound",
                    onClick = onSound,
                    tint = when {
                        !soundSupported -> ValenColors.Text3
                        soundActive -> ValenColors.Primary
                        else -> ValenColors.Text
                    },
                    iconSize = 24.dp,
                )
            }
            app.valen.ui.menu.AutoSkipButton(
                coordinator = coordinator,
                currentTrack = track,
                iconSize = 22.dp,
                inactiveTint = ValenColors.Text,
            )
            if (hasSyncedPeer) {
                app.valen.ui.sync.SyncDevicesIconButton(
                    coordinator = coordinator,
                    iconSize = 22.dp,
                    tint = ValenColors.Text,
                )
            }
            if (!compact) {
                if (hasCast) {
                    IconTap(
                        icon = Icons.Rounded.Cast,
                        label = "Devices & Cast",
                        onClick = onCast,
                        tint = if (castConnected) ValenColors.Primary else ValenColors.Text,
                        iconSize = 22.dp,
                    )
                }
                IconTap(
                    icon = Icons.Rounded.Bedtime,
                    label = "Bedside OLED mode",
                    onClick = onBedside,
                    tint = ValenColors.Text2,
                    iconSize = 22.dp,
                )
            } else {
                IconTap(
                    icon = Icons.Rounded.Tune,
                    label = if (extrasOpen) "Hide stage tools" else "Stage tools",
                    onClick = {
                        haptics.play(app.valen.ui.util.HapticCue.GlassTap)
                        extrasOpen = !extrasOpen
                    },
                    tint = if (extrasOpen || castConnected || syncRemotePlaying) ValenColors.Primary else ValenColors.Text2,
                    iconSize = 22.dp,
                )
            }
            MoreButton(track = track, origin = MenuOrigin.Player, tint = ValenColors.Text, iconSize = 26.dp)
        }
        if (compact) {
            AnimatedVisibility(
                visible = extrasOpen,
                enter = fadeIn(Motion.enter()) + androidx.compose.animation.expandVertically(Motion.enter()),
                exit = fadeOut(Motion.exit()) + androidx.compose.animation.shrinkVertically(Motion.exit()),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.step1),
                    modifier = Modifier
                        .padding(top = Space.step1, end = Space.step2)
                        .clip(Radii.pillShape)
                        .background(ValenColors.Surface.copy(alpha = 0.88f))
                        .border(1.dp, ValenColors.GlassEdge, Radii.pillShape)
                        .padding(horizontal = Space.step2),
                ) {
                    IconTap(
                        icon = Icons.Rounded.Image,
                        label = "Lyric poster",
                        onClick = {
                            extrasOpen = false
                            songMenu.open(
                                track = track,
                                origin = MenuOrigin.Player,
                                page = app.valen.ui.menu.MenuPage.ShareLyric,
                            )
                        },
                        tint = ValenColors.Text,
                        iconSize = 20.dp,
                        size = 40.dp,
                    )
                    if (miniPlayer != null) {
                        IconTap(
                            icon = Icons.Rounded.PictureInPictureAlt,
                            label = if (miniPlayer.open) "Close mini player" else "Mini player",
                            onClick = {
                                extrasOpen = false
                                miniPlayer.toggle()
                            },
                            tint = if (miniPlayer.open) ValenColors.Primary else ValenColors.Text,
                            iconSize = 20.dp,
                            size = 40.dp,
                        )
                    }
                    if (hasCast) {
                        IconTap(
                            icon = Icons.Rounded.Cast,
                            label = "Devices & Cast",
                            onClick = {
                                extrasOpen = false
                                onCast()
                            },
                            tint = if (castConnected) ValenColors.Primary else ValenColors.Text,
                            iconSize = 20.dp,
                            size = 40.dp,
                        )
                    }
                    IconTap(
                        icon = Icons.Rounded.Bedtime,
                        label = "Bedside OLED mode",
                        onClick = {
                            extrasOpen = false
                            onBedside()
                        },
                        tint = ValenColors.Text2,
                        iconSize = 20.dp,
                        size = 40.dp,
                    )
                }
            }
        }
    }
}

/** Stage lyric preview driven by the 60–144 Hz [rememberLyricsClock] instead of coordinator ticks. */
@Composable
internal fun StageWhisperLine(
    coordinator: PlaybackCoordinator,
    track: Track,
    playing: Boolean,
    onOpenLyrics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val haptics = app.valen.ui.util.LocalHaptics.current
    val source = rememberInteraction()
    val hovered by source.collectIsHoveredAsState()
    val lyricsState by produceState(
        initialValue = coordinator.lyrics.known(track),
        key1 = track.key,
    ) {
        value = coordinator.lyrics.known(track) ?: runCatching { coordinator.lyrics.lyricsFor(track) }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            .getOrNull()
    }
    val rawLyrics = (lyricsState as? app.valen.core.LyricsState.Found)?.lyrics
        ?.takeIf { !it.instrumental && it.timing != app.valen.core.LyricsTiming.None && it.lines.isNotEmpty() }
        ?: return
    val lyrics = remember(rawLyrics) { rawLyrics.withAnimationTiming() }

    val recKey = remember(track.title, track.artist) { app.valen.core.recordingKey(track.title, track.artist) }
    val offsetMs by remember(coordinator, recKey) {
        coordinator.settings.map { it.lyricsOffsetsMs[recKey] ?: 0L }.distinctUntilChanged()
    }.collectAsState(coordinator.settings.value.lyricsOffsetsMs[recKey] ?: 0L)
    val rawClock = rememberLyricsClock(
        coordinator = coordinator,
        playing = playing,
        smooth = true,
    )
    val clock = remember(rawClock) {
        object : androidx.compose.runtime.LongState {
            override val longValue: Long get() = (rawClock.longValue + offsetMs).coerceAtLeast(0L)
        }
    }

    if (!app.valen.ui.isAndroid) {
        app.valen.ui.theme.HighRefreshWhile { playing }
    }

    val activeIndex by remember(lyrics) {
        androidx.compose.runtime.derivedStateOf {
            val pos = clock.longValue
            val lines = lyrics.lines
            var lo = 0
            var hi = lines.lastIndex
            var candidate = -1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (lines[mid].startMs <= pos) {
                    candidate = mid
                    lo = mid + 1
                } else {
                    hi = mid - 1
                }
            }
            if (candidate < 0) return@derivedStateOf -1
            val l = lines[candidate]
            if ((pos <= l.endMs + 450L || candidate == lines.lastIndex || pos < lines[candidate + 1].startMs) && l.text.isNotBlank()) {
                candidate
            } else {
                -1
            }
        }
    }
    if (activeIndex < 0) return

    val cueAlpha by animateFloatAsState(
        targetValue = if (hovered) 0.9f else 0f,
        animationSpec = Motion.press(),
        label = "whisperCueAlpha",
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.step3),
        modifier = modifier
            .fillMaxWidth()
            .bleed(Space.step2)
            .clearAndSetSemantics {
                contentDescription = "Open lyrics"
            }
            .pressScale(source)
            .tap(
                onClick = {
                    haptics.play(app.valen.ui.util.HapticCue.GlassTap)
                    onOpenLyrics()
                },
                shape = Radii.rowShape,
                source = source,
            )
            .padding(vertical = Space.step2, horizontal = Space.step2),
    ) {
        AnimatedContent(
            targetState = activeIndex,
            transitionSpec = {
                if (reduced) {
                    fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
                } else {
                    val arriveFade = tween<Float>(180, easing = Motion.Enter)
                    val arriveSlide = tween<androidx.compose.ui.unit.IntOffset>(360, easing = Motion.Enter)
                    val leaveFade = tween<Float>(150, easing = Motion.Exit)
                    val leaveSlide = tween<androidx.compose.ui.unit.IntOffset>(200, easing = Motion.Exit)
                    (fadeIn(arriveFade) + slideInVertically(arriveSlide) { (it * 0.42f).toInt() }) togetherWith
                        (fadeOut(leaveFade) + slideOutVertically(leaveSlide) { -(it * 0.40f).toInt() })
                }
            },
            label = "stageWhisperLine",
            modifier = Modifier
                .weight(1f)
                .clipToBounds(),
        ) { idx ->
            val current = lyrics.lines.getOrNull(idx)
            if (current != null) {
                val upcoming = remember(lyrics, idx) {
                    ((idx + 1)..lyrics.lines.lastIndex)
                        .asSequence()
                        .map { lyrics.lines[it].text.trim() }
                        .firstOrNull { it.isNotEmpty() }
                }
                val legibilityShadow = remember {
                    androidx.compose.ui.graphics.Shadow(
                        color = Color.Black.copy(alpha = 0.34f),
                        offset = Offset(0f, 1.5f),
                        blurRadius = 6f,
                    )
                }
                Column(
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    WhisperSungText(
                        text = current.text.trim(),
                        words = current.words,
                        startMs = current.startMs,
                        endMs = current.endMs,
                        clock = clock,
                        playing = playing,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                    )
                    if (upcoming != null) {
                        Text(
                            text = upcoming,
                            style = MaterialTheme.typography.bodySmall.copy(shadow = legibilityShadow),
                            color = ValenColors.Text.copy(alpha = 0.56f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        Icon(
            imageVector = Icons.Rounded.Lyrics,
            contentDescription = null,
            tint = ValenColors.Primary,
            modifier = Modifier
                .size(16.dp)
                .graphicsLayer { alpha = cueAlpha },
        )
    }
}

/**
 * Bedside OLED nightstand: pure black canvas, large tabular odometer clock, vertical-drag
 * brightness dimming, bare transport, and a 2dp running-paint progress hairline at the foot.
 */
@Composable
private fun BedsideNightstand(
    track: Track,
    snapshot: PlayerSnapshot?,
    position: State<Long>,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var clockText by remember { mutableStateOf(formatWallClock()) }
    LaunchedEffect(Unit) {
        while (true) {
            clockText = formatWallClock()
            kotlinx.coroutines.delay(15_000L)
        }
    }
    var dim by remember { mutableFloatStateOf(0.72f) }
    val durationMs = snapshot?.durationMs?.takeIf { it > 0L } ?: track.durationMs

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectVerticalDragGestures { change, dragAmount ->
                    change.consume()
                    dim = (dim - dragAmount / 600f).coerceIn(0.24f, 0.96f)
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onExit,
            )
            .padding(Space.step6),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .align(Alignment.Center)
                .graphicsLayer { alpha = dim },
        ) {
            app.valen.ui.components.OdometerNumber(
                value = clockText,
                style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"),
                color = ValenColors.Text,
            )
            Spacer(Modifier.height(Space.step6))
            Text(
                text = track.title,
                style = MaterialTheme.typography.headlineSmall,
                color = ValenColors.Text.copy(alpha = 0.86f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(Space.step1))
            Text(
                text = track.artist,
                style = MaterialTheme.typography.bodyMedium,
                color = ValenColors.Text3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(Space.step8))
            TransportBar(
                isPlaying = snapshot?.isPlaying == true,
                isBuffering = snapshot?.isBuffering == true,
                canSkipPrevious = snapshot?.canSkip != false,
                canSkipNext = snapshot?.canSkip != false,
                onPrevious = onPrevious,
                onToggle = onToggle,
                onNext = onNext,
                playSize = 56.dp,
                skipSize = 36.dp,
            )
            Spacer(Modifier.height(Space.step6))
            Text(
                text = "Slide up or down to dim  ·  Tap anywhere to exit",
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text3.copy(alpha = 0.55f),
            )
        }
        // Quiet 2dp running-paint progress hairline at the bottom edge.
        androidx.compose.foundation.Canvas(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = Space.step4, vertical = Space.step2)
                .height(2.dp)
                .graphicsLayer { alpha = dim },
        ) {
            val progress = if (durationMs > 0L) (position.value.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
            val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2f, size.height / 2f)
            drawRoundRect(ValenColors.Fill, cornerRadius = r)
            if (progress > 0f) {
                drawRoundRect(
                    color = ValenColors.Primary,
                    size = androidx.compose.ui.geometry.Size(size.width * progress, size.height),
                    cornerRadius = r,
                )
            }
        }
    }
}

private fun formatWallClock(): String {
    val cal = java.util.Calendar.getInstance()
    val h = cal.get(java.util.Calendar.HOUR_OF_DAY).toString().padStart(2, '0')
    val m = cal.get(java.util.Calendar.MINUTE).toString().padStart(2, '0')
    return "$h:$m"
}
