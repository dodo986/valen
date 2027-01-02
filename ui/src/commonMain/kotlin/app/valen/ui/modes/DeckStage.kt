/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.modes

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.valen.core.AbLoop
import app.valen.core.PlaybackCoordinator
import app.valen.core.PlayerSnapshot
import app.valen.core.PodcastDetector
import app.valen.core.RepeatMode
import app.valen.core.Track
import app.valen.ui.artwork.ArtworkTones
import app.valen.ui.components.AmbientWash
import app.valen.ui.components.Artwork
import app.valen.ui.components.EmptyState
import app.valen.ui.components.IconTap
import app.valen.ui.components.KineticText
import app.valen.ui.components.LocalMiniPlayer
import app.valen.ui.components.PlayModes
import app.valen.ui.components.RepaintSpot
import app.valen.ui.components.TransportBar
import app.valen.ui.components.VolumeSlider
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.repaintFrom
import app.valen.ui.components.tap
import app.valen.ui.lyrics.LyricsPane
import app.valen.ui.menu.AutoSkipButton
import app.valen.ui.menu.LiquidHeart
import app.valen.ui.menu.LocalSongMenu
import app.valen.ui.menu.MenuOrigin
import app.valen.ui.menu.MenuPage
import app.valen.ui.menu.MoreButton
import app.valen.ui.menu.SleepChip
import app.valen.ui.screens.StageWhisperLine
import app.valen.ui.sync.SyncDevicesIconButton
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.TrackType
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

private object VinylMetrics {
    /** Generous 52% circular cover label so artwork reads clearly inside the obsidian wax. */
    const val LabelFrac = 0.52f
    const val RunOutFrac = 0.576f
    const val RimInFrac = 0.972f

    /** Silent LP track-break rings between songs, as fractions of R. */
    val TrackGaps = floatArrayOf(0.672f, 0.756f, 0.836f, 0.910f)

    /** Floating stadium arm base offset from vinyl center, in units of R. */
    const val BaseOffsetX = 1.035f
    const val BaseHalfW = 0.145f
    const val BaseTopOffsetY = -0.89f
    const val BaseBottomOffsetY = -0.15f
    const val PivotOffsetX = 1.035f
    const val PivotOffsetY = -0.715f

    /** Articulated aluminum arm proportions, in units of R. */
    const val TubeLength = 1.135f
    const val HeadBendDeg = 27f
    const val HeadLength = 0.215f
    const val StylusAlong = 0.165f
    const val ScrubArcExtra = 0.088f

    private fun toRad(deg: Float) = (deg * PI / 180.0).toFloat()
    private fun toDeg(rad: Float) = (rad * 180.0 / PI).toFloat()

    /** Distance from pivot to stylus tip, in units of R. */
    val StylusReach: Float = hypot(
        TubeLength + StylusAlong * cos(toRad(HeadBendDeg)),
        StylusAlong * sin(toRad(HeadBendDeg)),
    )

    /** Angular offset from the tube axis to the stylus tip, in degrees. */
    val StylusOffsetDeg: Float = toDeg(
        atan2(
            StylusAlong * sin(toRad(HeadBendDeg)),
            TubeLength + StylusAlong * cos(toRad(HeadBendDeg)),
        ),
    )

    /** Screen angle (0° = right, 90° = down) placing the stylus at [radiusFrac] * R. */
    fun tubeDegreesFor(radiusFrac: Float): Float {
        val vx = -PivotOffsetX
        val vy = -PivotOffsetY
        val v = hypot(vx, vy)
        val c = ((StylusReach * StylusReach + v * v - radiusFrac * radiusFrac) / (2f * StylusReach * v))
            .coerceIn(-1f, 1f)
        val turn = toDeg(acos(c))
        return toDeg(atan2(vy, vx)) - turn - StylusOffsetDeg
    }

    /** Outer lead-in groove (start of song), inner run-out groove (end), and parked off-rim rest. */
    val StartTubeDeg: Float = tubeDegreesFor(0.935f)
    val EndTubeDeg: Float = tubeDegreesFor(RunOutFrac + 0.014f)
    val ParkTubeDeg: Float = tubeDegreesFor(1.068f)

    fun tubeAngleFor(progress: Float): Float =
        StartTubeDeg + (EndTubeDeg - StartTubeDeg) * progress.coerceIn(0f, 1f)

    fun progressForTubeAngle(deg: Float): Float =
        ((deg - StartTubeDeg) / (EndTubeDeg - StartTubeDeg)).coerceIn(0f, 1f)

    fun unit(deg: Float): Offset {
        val r = toRad(deg)
        return Offset(cos(r), sin(r))
    }
}

private data class ArmFinish(val lit: Color, val shade: Color, val side: Color)

private val VinylObsidian = Color(0xFF08080B)
private val TapeWarm = Color(0xFFE6D39A)
private val BrushedAluminum = arrayOf(
    0.00f to Color(0xFF56595E),
    0.12f to Color(0xFF72767C),
    0.32f to Color(0xFF90949A),
    0.54f to Color(0xFFADB1B6),
    0.68f to Color(0xFFCBCDD1),
    0.78f to Color(0xFFE2E4E7),
    0.86f to Color(0xFFC5C7CB),
    0.94f to Color(0xFF92959B),
    1.00f to Color(0xFF606369),
)
private val AnodizedCollar = arrayOf(
    0.00f to Color(0xFF0B0B0D),
    0.38f to Color(0xFF18191C),
    0.68f to Color(0xFF2B2C30),
    0.80f to Color(0xFF42444A),
    0.91f to Color(0xFF25262A),
    1.00f to Color(0xFF101114),
)
private val FingerLiftMetal = arrayOf(
    0.00f to Color(0xFF3E4045),
    0.55f to Color(0xFF81848A),
    0.76f to Color(0xFFB5B8BD),
    1.00f to Color(0xFF5B5E63),
)
private val MatteGimbal = ArmFinish(Color(0xFF2E3035), Color(0xFF191A1D), Color(0xFF0D0E10))
private val CounterweightCap = ArmFinish(Color(0xFF34363B), Color(0xFF1C1D20), Color(0xFF0E0F11))
private val HeadshellFinish = ArmFinish(Color(0xFF36383E), Color(0xFF1F2024), Color(0xFF101114))

/**
 * Deck mode (`NowPlayingStyle.DECK`): a bespoke vinyl listening-room layout built around a
 * floating, resolution-independent vinyl record, a sculpted floating aluminum tonearm, and a
 * single **curved stylus progress arc** (no duplicate straight progress bar).
 *
 * - Wide desktop: heroic floating turntable + always-visible curved `Primary` stylus scrub arc
 *   on the left; editorial title + live lyric insert / "Up next on deck" on the right; sleek
 *   borderless transport dock anchored cleanly across the foot of the room.
 * - Portrait phone: floating turntable + curved stylus scrub arc above, centered editorial title
 *   & whisper lyric in the middle, bare transport & quiet utility row at the foot.
 * - Dragging the tonearm, dragging directly along the curved arc, or swiping horizontally on the
 *   vinyl lifts the needle and scrubs smoothly along the grooves.
 * - Coasts smoothly to a dead stop over 1.6s when paused (0 idle frames once at rest).
 */
@Composable
fun DeckStage(
    coordinator: PlaybackCoordinator,
    track: Track?,
    snapshot: PlayerSnapshot?,
    position: State<Long>,
    volume: Float,
    tones: ArtworkTones,
    liked: Boolean,
    onToggleLiked: (() -> Unit)?,
    shuffle: Boolean,
    repeat: RepeatMode,
    onShuffle: () -> Unit,
    onRepeat: () -> Unit,
    onSeek: (Long) -> Unit,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onVolume: (Float) -> Unit,
    onOpenQueue: () -> Unit,
    onOpenSound: (() -> Unit)?,
    onOpenSignalPath: () -> Unit,
    onBrowse: () -> Unit,
    lyricsOn: Boolean = false,
    soundActive: Boolean = false,
    soundSupported: Boolean = true,
    castConnected: Boolean = false,
    onToggleLyrics: () -> Unit = {},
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
    val scope = rememberCoroutineScope()

    val speed by remember(coordinator) {
        coordinator.sound.map { it.speed }.distinctUntilChanged()
    }.collectAsState(coordinator.sound.value.speed)
    val abLoop by coordinator.abLoop.collectAsState()
    val queue by coordinator.queue.collectAsState()
    val queueIndex by coordinator.index.collectAsState()
    val podcastPrefs by remember(coordinator) {
        coordinator.settings.map { it.podcasts }.distinctUntilChanged()
    }.collectAsState(coordinator.settings.value.podcasts)

    var consoleExtrasOpen by remember(track?.key) { mutableStateOf(false) }

    val isPlaying = snapshot?.isPlaying == true && snapshot.isBuffering != true
    val isBuffering = snapshot?.isBuffering == true
    val canSkip = snapshot?.canSkip != false
    val durationMs = (snapshot?.durationMs ?: track?.durationMs ?: 0L).coerceAtLeast(0L)
    val isPodcast = remember(track?.key, podcastPrefs) { PodcastDetector.isPodcast(track, podcastPrefs) }
    val activeAbLoop = abLoop?.takeIf { track != null && it.trackKey == track.key }
    val nextUp = if (queueIndex >= 0) queue.getOrNull(queueIndex + 1) else null
    val spot = remember { RepaintSpot() }
    val soundTint = when {
        !soundSupported -> ValenColors.Text3
        soundActive -> ValenColors.Primary
        else -> ValenColors.Text2
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ValenColors.Background),
    ) {
        AmbientWash(
            tones = tones,
            drift = isPlaying,
            fade = 0.25f,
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
                style = LiquidFluidStyle.Deck,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (track == null) {
            EmptyState(
                title = "Nothing on the deck",
                body = "Drop a record from Home or Search to spin it up.",
                actionLabel = "Go to Home",
                onAction = onBrowse,
                modifier = Modifier.fillMaxSize(),
            )
            return@Box
        }

        val startPad = leftChrome + chrome.gutter
        val endPad = chrome.gutter
        val bottomPad = bottomInset + Space.step4

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = startPad, end = endPad, top = topInset, bottom = bottomPad),
        ) {
            val wide = maxWidth >= 760.dp

            if (wide) {
                                                                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Space.step10),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1.22f)
                                .fillMaxHeight(),
                        ) {
                            FloatingVinylDeck(
                                trackKey = track.key,
                                artworkUrl = track.artworkUrl,
                                playing = isPlaying,
                                speed = speed,
                                position = position,
                                durationMs = durationMs,
                                canSeek = snapshot?.isLive != true && durationMs > 0L,
                                abLoop = activeAbLoop,
                                onSeek = onSeek,
                                onTogglePlay = onToggle,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .repaintFrom(spot),
                            )
                        }

                        Column(
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .weight(0.88f)
                                .widthIn(max = 460.dp)
                                .fillMaxHeight()
                                .padding(vertical = Space.step4),
                        ) {
                            StageSourceSwitcher(
                                coordinator = coordinator,
                                track = track,
                                isPlaying = isPlaying,
                                isLive = snapshot?.isLive == true,
                                skin = SourceSkin.DeckEditorial,
                            )
                            Spacer(Modifier.height(Space.step2))
                            Row(
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(Space.step2),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    KineticText(
                                        text = track.title,
                                        style = TrackType.title.copy(
                                            fontSize = 38.sp,
                                            lineHeight = 42.sp,
                                            letterSpacing = (-0.036).em,
                                        ),
                                        color = ValenColors.Text,
                                        maxLines = 2,
                                    )
                                    Spacer(Modifier.height(Space.step2))
                                    StageArtistCredits(
                                        coordinator = coordinator,
                                        track = track,
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontWeight = FontWeight.Medium,
                                        ),
                                        includeAlbum = true,
                                    )
                                }
                                if (onToggleLiked != null) {
                                    LiquidHeart(liked = liked, onToggle = onToggleLiked)
                                }
                            }

                            Spacer(Modifier.height(Space.step5))

                            AnimatedContent(
                                targetState = lyricsOn,
                                transitionSpec = {
                                    fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
                                },
                                label = "deckLinerNotes",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(if (lyricsOn) Modifier.weight(1f) else Modifier),
                            ) { expanded ->
                                if (expanded) {
                                    LyricsPane(
                                        coordinator = coordinator,
                                        track = track,
                                        playing = isPlaying,
                                        onSeek = { at -> scope.launch { coordinator.seek(at) } },
                                        compact = false,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(Space.step6),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        StageWhisperLine(
                                            coordinator = coordinator,
                                            track = track,
                                            playing = isPlaying,
                                            onOpenLyrics = onToggleLyrics,
                                        )
                                        if (nextUp != null) {
                                            DeckNextRecordPeek(
                                                track = nextUp,
                                                onClick = onNext,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(Space.step3))

                                        Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Space.step2),
                            modifier = Modifier.weight(1f),
                        ) {
                            VolumeSlider(
                                volume = volume,
                                onVolume = onVolume,
                                modifier = Modifier.widthIn(max = 176.dp),
                            )
                            SleepChip(coordinator = coordinator, track = track)
                        }

                        TransportBar(
                            isPlaying = snapshot?.isPlaying == true,
                            isBuffering = isBuffering,
                            canSkipPrevious = canSkip,
                            canSkipNext = canSkip,
                            onPrevious = onPrevious,
                            onToggle = onToggle,
                            onNext = onNext,
                            playSize = 56.dp,
                            skipSize = 30.dp,
                            gap = Space.step5,
                            modes = PlayModes(shuffle, repeat, onShuffle, onRepeat),
                            podcastMode = isPodcast,
                            modifier = Modifier.widthIn(min = 280.dp, max = 380.dp),
                        )

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Space.step1, Alignment.End),
                            modifier = Modifier.weight(1f),
                        ) {
                            IconTap(
                                icon = Icons.Rounded.Lyrics,
                                label = if (lyricsOn) "Hide lyrics" else "Lyrics",
                                onClick = onToggleLyrics,
                                tint = if (lyricsOn) ValenColors.Primary else ValenColors.Text2,
                                iconSize = 20.dp,
                            )
                            if (onOpenSound != null) {
                                IconTap(
                                    icon = Icons.Rounded.GraphicEq,
                                    label = "Sound",
                                    onClick = onOpenSound,
                                    tint = soundTint,
                                    iconSize = 20.dp,
                                )
                            }
                            IconTap(
                                icon = Icons.AutoMirrored.Rounded.QueueMusic,
                                label = "Queue",
                                onClick = onOpenQueue,
                                tint = ValenColors.Text2,
                                iconSize = 22.dp,
                            )
                        }
                    }
                }
            } else {
                                                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1.18f),
                    ) {
                        AnimatedContent(
                            targetState = lyricsOn,
                            transitionSpec = {
                                fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
                            },
                            label = "deckPhoneTop",
                            modifier = Modifier.fillMaxSize(),
                        ) { lyricsOpen ->
                            if (lyricsOpen) {
                                LyricsPane(
                                    coordinator = coordinator,
                                    track = track,
                                    playing = isPlaying,
                                    onSeek = { at -> scope.launch { coordinator.seek(at) } },
                                    compact = true,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                FloatingVinylDeck(
                                    trackKey = track.key,
                                    artworkUrl = track.artworkUrl,
                                    playing = isPlaying,
                                    speed = speed,
                                    position = position,
                                    durationMs = durationMs,
                                    canSeek = snapshot?.isLive != true && durationMs > 0L,
                                    abLoop = activeAbLoop,
                                    onSeek = onSeek,
                                    onTogglePlay = onToggle,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .repaintFrom(spot),
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(Space.step2))

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Space.step2),
                    ) {
                        StageSourceSwitcher(
                            coordinator = coordinator,
                            track = track,
                            isPlaying = isPlaying,
                            isLive = snapshot?.isLive == true,
                            skin = SourceSkin.DeckEditorial,
                        )
                        Spacer(Modifier.height(Space.step1))
                        KineticText(
                            text = track.title,
                            style = TrackType.headline.copy(textAlign = TextAlign.Center),
                            color = ValenColors.Text,
                            maxLines = 2,
                        )
                        Spacer(Modifier.height(Space.step1))
                        StageArtistCredits(
                            coordinator = coordinator,
                            track = track,
                            style = MaterialTheme.typography.bodyMedium,
                            includeAlbum = false,
                            textAlign = TextAlign.Center,
                        )
                        if (!lyricsOn) {
                            Spacer(Modifier.height(Space.step2))
                            StageWhisperLine(
                                coordinator = coordinator,
                                track = track,
                                playing = isPlaying,
                                onOpenLyrics = onToggleLyrics,
                            )
                        }
                    }

                    Spacer(Modifier.height(Space.step4))

                    TransportBar(
                        isPlaying = snapshot?.isPlaying == true,
                        isBuffering = isBuffering,
                        canSkipPrevious = canSkip,
                        canSkipNext = canSkip,
                        onPrevious = onPrevious,
                        onToggle = onToggle,
                        onNext = onNext,
                        playSize = 60.dp,
                        skipSize = 32.dp,
                        gap = Space.step4,
                        modes = PlayModes(shuffle, repeat, onShuffle, onRepeat),
                        podcastMode = isPodcast,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Spacer(Modifier.height(Space.step3))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (onToggleLiked != null) {
                            LiquidHeart(liked = liked, onToggle = onToggleLiked)
                        }
                        IconTap(
                            icon = Icons.Rounded.Lyrics,
                            label = if (lyricsOn) "Show turntable" else "Lyrics",
                            onClick = onToggleLyrics,
                            tint = if (lyricsOn) ValenColors.Primary else ValenColors.Text2,
                            iconSize = 20.dp,
                        )
                        if (onOpenSound != null) {
                            IconTap(
                                icon = Icons.Rounded.GraphicEq,
                                label = "Sound",
                                onClick = onOpenSound,
                                tint = soundTint,
                                iconSize = 20.dp,
                            )
                        }
                        SleepChip(coordinator = coordinator, track = track)
                        IconTap(
                            icon = Icons.AutoMirrored.Rounded.QueueMusic,
                            label = "Queue",
                            onClick = onOpenQueue,
                            tint = ValenColors.Text2,
                            iconSize = 22.dp,
                        )
                    }
                }
            }
        }

        // Top-right hi-fi console utilities (unified with MoreButton so nothing overlaps)
        val songMenu = LocalSongMenu.current
        val miniPlayer = LocalMiniPlayer.current
        val sync = coordinator.sync
        val syncPeersFlow = remember(sync) { sync?.peers ?: kotlinx.coroutines.flow.flowOf(emptyList()) }
        val syncPeers by syncPeersFlow.collectAsState(initial = sync?.peers?.value ?: emptyList())
        val hasSyncedPeer = syncPeers.any { it.connected }

        Column(
            horizontalAlignment = Alignment.End,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = chrome.gutter - Space.step2, top = topBarTop),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!chrome.compact) {
                    if (miniPlayer != null) {
                        IconTap(
                            icon = Icons.Rounded.PictureInPictureAlt,
                            label = if (miniPlayer.open) "Close mini player" else "Mini player",
                            onClick = miniPlayer.toggle,
                            tint = if (miniPlayer.open) ValenColors.Primary else ValenColors.Text2,
                            iconSize = 20.dp,
                        )
                    }
                    IconTap(
                        icon = Icons.Rounded.Image,
                        label = "Lyric poster",
                        onClick = {
                            songMenu.open(
                                track = track,
                                origin = MenuOrigin.Player,
                                page = MenuPage.ShareLyric,
                            )
                        },
                        tint = ValenColors.Text2,
                        iconSize = 20.dp,
                    )
                    AutoSkipButton(
                        coordinator = coordinator,
                        currentTrack = track,
                        iconSize = 20.dp,
                        inactiveTint = ValenColors.Text2,
                    )
                    if (hasSyncedPeer) {
                        SyncDevicesIconButton(
                            coordinator = coordinator,
                            iconSize = 20.dp,
                            tint = ValenColors.Text2,
                        )
                    }
                    if (coordinator.cast != null) {
                        IconTap(
                            icon = Icons.Rounded.Cast,
                            label = "Devices & Cast",
                            onClick = onOpenCast,
                            tint = if (castConnected) ValenColors.Primary else ValenColors.Text2,
                            iconSize = 20.dp,
                        )
                    }
                    IconTap(
                        icon = Icons.Rounded.Bedtime,
                        label = "Bedside mode",
                        onClick = onOpenBedside,
                        tint = ValenColors.Text2,
                        iconSize = 20.dp,
                    )
                } else {
                    IconTap(
                        icon = Icons.Rounded.Tune,
                        label = if (consoleExtrasOpen) "Hide deck tools" else "Deck tools",
                        onClick = { consoleExtrasOpen = !consoleExtrasOpen },
                        tint = if (consoleExtrasOpen || castConnected) ValenColors.Primary else ValenColors.Text2,
                        iconSize = 21.dp,
                    )
                }
                MoreButton(track = track, origin = MenuOrigin.Player, tint = ValenColors.Text, iconSize = 24.dp)
            }
            if (chrome.compact) {
                StageOverflowDrawer(
                    visible = consoleExtrasOpen,
                    compact = true,
                    coordinator = coordinator,
                    track = track,
                    showAutoSkip = true,
                    showCast = true,
                    castConnected = castConnected,
                    showSync = true,
                    showMiniPlayer = false,
                    showBedside = true,
                    onDismiss = { consoleExtrasOpen = false },
                    onCast = onOpenCast,
                    onBedside = onOpenBedside,
                    modifier = Modifier.padding(end = Space.step2),
                )
            }
        }
    }
}

/** Quiet, borderless "Next on deck" record peek with a circular mini vinyl cover. */
@Composable
private fun DeckNextRecordPeek(
    track: Track,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = rememberInteraction()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.step3),
        modifier = modifier
            .fillMaxWidth()
            .clip(Radii.rowShape)
            .tap(onClick = onClick, shape = Radii.rowShape, source = source)
            .padding(vertical = Space.step2, horizontal = Space.step1),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(VinylObsidian),
        ) {
            Artwork(
                url = track.artworkUrl,
                shape = CircleShape,
                decodeSize = 24.dp,
                modifier = Modifier.size(24.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Next on deck",
                style = MaterialTheme.typography.labelSmall,
                color = ValenColors.Text3,
                maxLines = 1,
            )
            Text(
                text = "${track.title} · ${track.artist}",
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun FloatingVinylDeck(
    trackKey: String,
    artworkUrl: String?,
    playing: Boolean,
    speed: Float,
    position: State<Long>,
    durationMs: Long,
    canSeek: Boolean,
    abLoop: AbLoop?,
    onSeek: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(cacheSize = 24)
    val arcLabelStyle = MaterialTheme.typography.labelSmall.copy(
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.5.sp,
        fontFeatureSettings = "tnum",
        color = ValenColors.Text,
    )

        var shownArtwork by remember { mutableStateOf(artworkUrl) }
    var lastKey by remember { mutableStateOf(trackKey) }
    var swapping by remember { mutableStateOf(false) }
    val vinylSlide = remember { Animatable(0f) } // 0 = seated, -1 = out left, +1 = entering from right

    // keep position reads inside effects/canvas or this whole stage recomposes every tick  chk:q7kx
    fun currentProgress(): Float =
        if (durationMs > 0L) (position.value.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    val armAngle = remember {
        Animatable(if (playing) VinylMetrics.tubeAngleFor(currentProgress()) else VinylMetrics.ParkTubeDeg)
    }
    val armLift = remember { Animatable(if (playing) 0f else 1f) } // 0 = needle on wax, 1 = lifted
    val held = remember { Animatable(0f) } // 1 while user drags tonearm, arc, or vinyl
    var dragging by remember { mutableStateOf(false) }
    val scrubMs = remember { mutableLongStateOf(-1L) }

    LaunchedEffect(trackKey, reduced) {
        if (trackKey == lastKey) {
            shownArtwork = artworkUrl
            return@LaunchedEffect
        }
        lastKey = trackKey
        if (reduced) {
            shownArtwork = artworkUrl
            vinylSlide.snapTo(0f)
            return@LaunchedEffect
        }
        swapping = true
        coroutineScope {
            launch { armLift.animateTo(1f, tween(170, easing = Motion.Standard)) }
            launch { armAngle.animateTo(VinylMetrics.ParkTubeDeg, tween(280, easing = Motion.Exit)) }
        }
        vinylSlide.animateTo(-1f, tween(270, easing = Motion.Exit))
        shownArtwork = artworkUrl
        vinylSlide.snapTo(1f)
        vinylSlide.animateTo(0f, Motion.liquid())
        swapping = false
    }

    LaunchedEffect(artworkUrl) {
        if (!swapping) shownArtwork = artworkUrl
    }

        LaunchedEffect(playing, swapping, reduced, durationMs) {
        if (swapping || dragging) return@LaunchedEffect
        val targetGrooveDeg = VinylMetrics.tubeAngleFor(currentProgress())
        if (reduced) {
            armAngle.snapTo(if (playing) targetGrooveDeg else VinylMetrics.ParkTubeDeg)
            armLift.snapTo(if (playing) 0f else 1f)
            return@LaunchedEffect
        }
        if (playing) {
            armLift.animateTo(1f, tween(140, easing = Motion.Standard))
            armAngle.animateTo(VinylMetrics.tubeAngleFor(currentProgress()), tween(640, easing = Motion.Enter))
            armLift.animateTo(0f, tween(200, easing = Motion.Standard))
        } else {
            armLift.animateTo(1f, tween(180, easing = Motion.Standard))
            armAngle.animateTo(VinylMetrics.ParkTubeDeg, Motion.liquid())
        }
    }

        LaunchedEffect(playing, swapping, dragging, durationMs) {
        if (!playing || swapping || dragging || durationMs <= 0L) return@LaunchedEffect
        snapshotFlow { position.value }.collect { posMs ->
            if (!armAngle.isRunning && armLift.value < 0.05f) {
                val frac = (posMs.toFloat() / durationMs).coerceIn(0f, 1f)
                armAngle.snapTo(VinylMetrics.tubeAngleFor(frac))
            }
        }
    }

    // 33 1/3 rpm = 200 deg/s; coasts to a stop so paused screens burn 0 frames
    val vinylDeg = remember { mutableFloatStateOf(0f) }
    val velDegPerSec = remember { mutableFloatStateOf(0f) }

    LaunchedEffect(playing, speed, swapping, reduced) {
        if (reduced) {
            velDegPerSec.floatValue = 0f
            return@LaunchedEffect
        }
        val spinning = playing && !swapping
        val targetVel = if (spinning) 200f * speed.coerceIn(0.5f, 2f) else 0f
        if (!spinning && velDegPerSec.floatValue <= 0.1f) {
            velDegPerSec.floatValue = 0f
            return@LaunchedEffect
        }
        var lastNs = -1L
        while (true) {
            val stop = withFrameNanos { now ->
                if (lastNs < 0L) {
                    lastNs = now
                    return@withFrameNanos false
                }
                val dt = ((now - lastNs) / 1_000_000_000f).coerceIn(0f, 0.10f)
                lastNs = now
                val cur = velDegPerSec.floatValue
                val next = if (spinning) {
                    cur + (targetVel - cur) * (dt * 6.5f).coerceAtMost(1f)
                } else {
                    val decel = (200f / 1.6f) * dt
                    (cur - decel).coerceAtLeast(0f)
                }
                velDegPerSec.floatValue = next
                vinylDeg.floatValue = (vinylDeg.floatValue + next * dt) % 360f
                !spinning && next <= 0.05f
            }
            if (stop) {
                velDegPerSec.floatValue = 0f
                break
            }
        }
    }

    val primary = ValenColors.Primary
    val labelSaturationState = animateFloatAsState(
        targetValue = if (playing) 1f else 0.80f,
        animationSpec = tween(
            durationMillis = if (playing) Motion.LightsUpMs else Motion.LightsDownMs,
            easing = Motion.Standard,
        ),
        label = "deckLabelSat",
    )

    val latestCanSeek by rememberUpdatedState(canSeek)
    val latestDuration by rememberUpdatedState(durationMs)
    val latestOnSeek by rememberUpdatedState(onSeek)
    val latestOnToggle by rememberUpdatedState(onTogglePlay)
    val latestPlaying by rememberUpdatedState(playing)

    BoxWithConstraints(
        modifier = modifier.pointerInput(Unit) {
            val grabSlop = 28.dp.toPx()
            awaitEachGesture {
                val w = size.width.toFloat()
                val h = size.height.toFloat()
                val r = min(w / 2.44f, h / 2.38f).coerceAtLeast(48f)
                val vc = Offset(w * 0.5f - 0.10f * r, h * 0.48f)
                val pivot = Offset(vc.x + VinylMetrics.PivotOffsetX * r, vc.y + VinylMetrics.PivotOffsetY * r)

                val down = awaitFirstDown(requireUnconsumed = false)
                val hitArm = isPointOnArm(down.position, pivot, armAngle.value, r, grabSlop)
                val hitArc = isPointOnArc(down.position, pivot, r, grabSlop)
                val hitVinyl = (down.position - vc).getDistance() <= r * 1.02f
                if (!hitArm && !hitArc && !hitVinyl) return@awaitEachGesture

                val slop = viewConfiguration.touchSlop
                var startedDrag = hitArm || hitArc
                if (!startedDrag) {
                                        while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                        if (!change.pressed) {
                            latestOnToggle()
                            return@awaitEachGesture
                        }
                        if (change.isConsumed) return@awaitEachGesture
                        val delta = change.position - down.position
                        if (delta.getDistance() < slop) continue
                        if (!latestCanSeek || abs(delta.x) < abs(delta.y) * 0.8f) return@awaitEachGesture
                        startedDrag = true
                        change.consume()
                        break
                    }
                } else {
                    if (!latestCanSeek) return@awaitEachGesture
                    down.consume()
                }

                if (!startedDrag || !latestCanSeek || latestDuration <= 0L) return@awaitEachGesture

                dragging = true
                scope.launch { armAngle.stop() }
                scope.launch { held.animateTo(1f, tween(170, easing = Motion.Standard)) }
                scope.launch { armLift.animateTo(1f, tween(170, easing = Motion.Standard)) }

                val initialDeg = if (hitArc) {
                    (degreesFrom(down.position, pivot) - VinylMetrics.StylusOffsetDeg)
                        .coerceIn(VinylMetrics.StartTubeDeg, VinylMetrics.EndTubeDeg)
                } else {
                    armAngle.value.coerceIn(VinylMetrics.StartTubeDeg, VinylMetrics.EndTubeDeg)
                }
                if (hitArc) {
                    scope.launch { armAngle.snapTo(initialDeg) }
                }
                val grabDelta = initialDeg - degreesFrom(down.position, pivot)
                scrubMs.longValue = (VinylMetrics.progressForTubeAngle(initialDeg) * latestDuration).toLong()

                val completed = drag(down.id) { change ->
                    change.consume()
                    val rawDeg = when {
                        hitArc -> degreesFrom(change.position, pivot) - VinylMetrics.StylusOffsetDeg
                        hitArm -> degreesFrom(change.position, pivot) + grabDelta
                        else -> initialDeg + ((change.position.x - down.position.x) / (r * 1.8f)) *
                            (VinylMetrics.EndTubeDeg - VinylMetrics.StartTubeDeg)
                    }
                    val clamped = rawDeg.coerceIn(VinylMetrics.StartTubeDeg, VinylMetrics.EndTubeDeg)
                    scope.launch { armAngle.snapTo(clamped) }
                    scrubMs.longValue = (VinylMetrics.progressForTubeAngle(clamped) * latestDuration).toLong()
                }

                if (completed && scrubMs.longValue >= 0L) {
                    latestOnSeek(scrubMs.longValue.coerceIn(0L, (latestDuration - 1L).coerceAtLeast(0L)))
                }
                dragging = false
                scope.launch {
                    delay(260L)
                    held.animateTo(0f, tween(260, easing = Motion.Exit))
                    if (!dragging) {
                        scrubMs.longValue = -1L
                        if (latestPlaying) {
                            armLift.animateTo(0f, tween(200, easing = Motion.Standard))
                        } else {
                            armAngle.animateTo(VinylMetrics.ParkTubeDeg, Motion.liquid())
                        }
                    }
                }
            }
        },
    ) {
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { maxHeight.toPx() }
        val radiusPx = min(wPx / 2.44f, hPx / 2.38f).coerceAtLeast(48f)
        val vinylCenter = Offset(wPx * 0.5f - 0.10f * radiusPx, hPx * 0.48f)
        val pivot = Offset(
            vinylCenter.x + VinylMetrics.PivotOffsetX * radiusPx,
            vinylCenter.y + VinylMetrics.PivotOffsetY * radiusPx,
        )

        val discDiamDp = with(density) { (radiusPx * 2f).toDp() }
        val labelDiamDp = with(density) { (radiusPx * 2f * VinylMetrics.LabelFrac).toDp() }
        val discLeftPx = (vinylCenter.x - radiusPx).roundToInt()
        val discTopPx = (vinylCenter.y - radiusPx).roundToInt()

                Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val baseBrush = armBaseBodyBrush(vinylCenter, radiusPx)
                    val rimBrush = armBaseRimBrush(vinylCenter, radiusPx)
                    onDrawBehind {
                        drawFloatingArmBase(vinylCenter = vinylCenter, r = radiusPx, bodyBrush = baseBrush, rimBrush = rimBrush)
                        val slide = vinylSlide.value
                        val slideAlpha = (1f - abs(slide)).coerceIn(0f, 1f)
                        if (slideAlpha > 0.005f) {
                            val shadowCenter = Offset(
                                vinylCenter.x + slide * radiusPx * 0.95f + radiusPx * 0.016f,
                                vinylCenter.y + radiusPx * 0.045f,
                            )
                            drawCircle(
                                brush = Brush.radialGradient(
                                    0.76f to Color.Black.copy(alpha = 0.56f * slideAlpha),
                                    0.90f to Color.Black.copy(alpha = 0.22f * slideAlpha),
                                    1.00f to Color.Transparent,
                                    center = shadowCenter,
                                    radius = radiusPx * 1.13f,
                                ),
                                radius = radiusPx * 1.13f,
                                center = shadowCenter,
                            )
                        }
                    }
                },
        )

                val discSlideModifier = Modifier
            .offset { IntOffset(discLeftPx, discTopPx) }
            .size(discDiamDp)
            .graphicsLayer {
                val slide = vinylSlide.value
                translationX = slide * radiusPx * 0.95f
                rotationZ = slide * 8f
                alpha = (1f - abs(slide)).coerceIn(0f, 1f)
            }

        Box(modifier = discSlideModifier) {
            // shaders cached per size so we aren't rebuilding 200 stops a frame
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val r = size.minDimension / 2f
                        val c = Offset(size.width / 2f, size.height / 2f)
                        val cache = buildVinylCache(c, r, VinylMetrics.LabelFrac, density)
                        onDrawBehind {
                            drawFloatingVinylCached(cache)
                        }
                    },
            )

                        Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(labelDiamDp)
                    .graphicsLayer { rotationZ = vinylDeg.floatValue }
                    .clip(CircleShape)
                    .background(Color(0xFF1A1B20)),
            ) {
                Artwork(
                    url = shownArtwork,
                    shape = CircleShape,
                    decodeSize = labelDiamDp,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val sat = labelSaturationState.value
                            colorFilter = if (sat < 0.995f) {
                                ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(sat) })
                            } else {
                                null
                            }
                        },
                )
            }

                        Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val r = size.minDimension / 2f
                        val c = Offset(size.width / 2f, size.height / 2f)
                        val labelR = r * VinylMetrics.LabelFrac
                        val keyLight = if (labelR > 1f) Brush.radialGradient(
                            0f to Color.White.copy(alpha = 0.11f),
                            1f to Color.Transparent,
                            center = c + Offset(-labelR * 0.36f, -labelR * 0.42f),
                            radius = labelR * 1.15f,
                        ) else null
                        val recess = if (labelR > 1f) Brush.radialGradient(
                            0.80f to Color.Transparent,
                            1.00f to Color.Black.copy(alpha = 0.48f),
                            center = c,
                            radius = labelR,
                        ) else null
                        val boreR = max(3f, labelR * 0.052f)
                        val spindleMetal = Brush.linearGradient(
                            colors = listOf(Color(0xFFE4E6EA), Color(0xFF8C9096), Color(0xFF42454A)),
                            start = c - Offset(boreR * 0.7f, boreR * 0.7f),
                            end = c + Offset(boreR * 0.7f, boreR * 0.7f),
                        )
                        onDrawBehind {
                            drawLabelLightingAndSpindleCached(c, labelR, keyLight, recess, boreR, spindleMetal)
                        }
                    },
            )
        }

                Canvas(modifier = Modifier.fillMaxSize()) {
            val lift = max(armLift.value, held.value).coerceIn(0f, 1f)
            val deg = armAngle.value

                        val shift = radiusPx * (0.018f + 0.036f * lift)
            val baseShadowAlpha = 0.24f - 0.06f * lift
            val spreads = floatArrayOf(0f, 0.008f, 0.018f, 0.030f)
            val weights = floatArrayOf(0.46f, 0.28f, 0.16f, 0.10f)
            for (i in spreads.indices) {
                val extra = spreads[i] * radiusPx
                withTransform({
                    translate(
                        left = shift * 0.55f + extra * 0.45f,
                        top = shift * 1.15f + extra * 0.85f,
                    )
                }) {
                    drawSculptedTonearm(
                        pivot = pivot,
                        degrees = deg,
                        r = radiusPx,
                        silhouetteAlpha = baseShadowAlpha * weights[i] * 2.2f,
                    )
                }
            }

                        val scale = 1f + 0.015f * lift
            withTransform({
                scale(scale, scale, pivot = pivot)
            }) {
                drawSculptedTonearm(
                    pivot = pivot,
                    degrees = deg,
                    r = radiusPx,
                    silhouetteAlpha = null,
                )
            }

                        if (durationMs > 0L) {
                val posMs = position.value
                val liveProgress = (posMs.toFloat() / durationMs).coerceIn(0f, 1f)
                val arcProgressDeg = if (dragging) {
                    deg.coerceIn(VinylMetrics.StartTubeDeg, VinylMetrics.EndTubeDeg)
                } else {
                    VinylMetrics.tubeAngleFor(liveProgress)
                }
                drawValenScrubArc(
                    pivot = pivot,
                    tubeDegrees = arcProgressDeg,
                    r = radiusPx,
                    activeDrag = held.value,
                    positionMs = if (scrubMs.longValue >= 0L) scrubMs.longValue else posMs,
                    durationMs = durationMs,
                    abLoop = abLoop,
                    primary = primary,
                    measurer = measurer,
                    labelStyle = arcLabelStyle,
                )
            }
        }
    }
}

private fun vinylHash(i: Int): Float {
    val s = sin(i * 12.9898f + 78.233f) * 43758.547f
    return s - floor(s)
}

/** Dual-lobe anisotropic sheen across circular vinyl grooves. */
private fun studioSheenBrush(center: Offset, peak: Float, power: Double, floor: Float = 0f): Brush {
    val steps = 180
    val stops = Array(steps + 1) { i ->
        val f = i / steps.toFloat()
        val c = abs(cos(f * 2.0 * PI)).pow(power).toFloat()
        f to Color.White.copy(alpha = floor + (peak - floor) * c)
    }
    return Brush.sweepGradient(*stops, center = center)
}

/** Organic loudness-modulated tonal bands cut into the vinyl wax. */
private fun vinylGrooveBands(center: Offset, radius: Float, from: Float, to: Float, bandPx: Float): Brush {
    val n = ((to - from) * radius / bandPx).toInt().coerceIn(14, 200)
    val stops = ArrayList<Pair<Float, Color>>(n + 3)
    stops += 0f to Color.Transparent
    for (i in 0..n) {
        val fine = vinylHash(i)
        val slow = 0.5f + 0.5f * sin(i * 0.25f + 1.6f * sin(i * 0.047f))
        val dark = (0.04f + 0.17f * fine * fine + 0.14f * slow).coerceAtMost(0.39f)
        stops += (from + (to - from) * i / n) to Color.Black.copy(alpha = dark)
    }
    stops += 1f to Color.Transparent
    return Brush.radialGradient(*stops.toTypedArray(), center = center, radius = radius.coerceAtLeast(1f))
}

/** Fine repeating micro-groove rings across the playing zone. */
private fun vinylMicroGrooves(center: Offset, periodPx: Float): Brush = Brush.radialGradient(
    0f to Color.Black.copy(alpha = 0f),
    0.5f to Color.Black.copy(alpha = 0.15f),
    1f to Color.Black.copy(alpha = 0f),
    center = center,
    radius = periodPx.coerceAtLeast(1f),
    tileMode = TileMode.Repeated,
)

private class CachedVinylBrushes(
    val center: Offset,
    val r: Float,
    val labelFrac: Float,
    val mainSheen: Brush,
    val grooveBands: Brush,
    val microGrooves: Brush,
    val gapSheen: Brush,
    val deadwaxSheen: Brush,
    val lipSoftSheen: Brush,
    val lipRimSheen: Brush,
)

private fun buildVinylCache(
    center: Offset,
    radius: Float,
    labelFrac: Float,
    density: androidx.compose.ui.unit.Density,
): CachedVinylBrushes {
    val bandPx = with(density) { 2.4.dp.toPx() }
    val microPx = max(2.8f, with(density) { 1.15.dp.toPx() })
    return CachedVinylBrushes(
        center = center,
        r = radius,
        labelFrac = labelFrac,
        mainSheen = studioSheenBrush(center, peak = 0.21f, power = 4.8, floor = 0.012f),
        grooveBands = vinylGrooveBands(center, radius, VinylMetrics.RunOutFrac, VinylMetrics.RimInFrac, bandPx),
        microGrooves = vinylMicroGrooves(center, microPx),
        gapSheen = studioSheenBrush(center, peak = 0.18f, power = 135.0),
        deadwaxSheen = studioSheenBrush(center, peak = 0.07f, power = 85.0),
        lipSoftSheen = studioSheenBrush(center, peak = 0.08f, power = 5.0),
        lipRimSheen = studioSheenBrush(center, peak = 0.34f, power = 11.0, floor = 0.035f),
    )
}

private fun DrawScope.drawFloatingVinylCached(cache: CachedVinylBrushes) {
    val center = cache.center
    val r = cache.r
    val labelFrac = cache.labelFrac
    val runOut = VinylMetrics.RunOutFrac
    val rimIn = VinylMetrics.RimInFrac

    drawCircle(VinylObsidian, r, center)

    // -26 deg matches the overhead top-left light
    val bandRadius = (runOut + rimIn) * 0.5f * r
    val bandStroke = Stroke(width = (rimIn - runOut) * r)

    rotate(degrees = -26f, pivot = center) {
        drawCircle(cache.mainSheen, bandRadius, center, style = bandStroke)
    }
    drawCircle(cache.grooveBands, bandRadius, center, style = bandStroke)
    drawCircle(cache.microGrooves, bandRadius, center, style = bandStroke)

        val gapW = max(1.5f, r * 0.0046f)
    rotate(degrees = -26f, pivot = center) {
        for (g in VinylMetrics.TrackGaps) {
            if (g < runOut + 0.02f || g > rimIn - 0.01f) continue
            drawCircle(Color.Black.copy(alpha = 0.44f), g * r, center, style = Stroke(gapW))
            drawCircle(cache.gapSheen, g * r, center, style = Stroke(gapW * 0.55f))
        }
                drawCircle(
            cache.deadwaxSheen,
            (labelFrac + runOut) * 0.5f * r,
            center,
            style = Stroke((runOut - labelFrac) * r),
        )
    }
    drawCircle(Color.Black.copy(alpha = 0.48f), runOut * r, center, style = Stroke(max(1f, r * 0.0032f)))

        rotate(degrees = -26f, pivot = center) {
        drawCircle(cache.lipSoftSheen, (rimIn + 1f) * 0.5f * r, center, style = Stroke((1f - rimIn) * r))
        drawCircle(cache.lipRimSheen, r * 0.991f, center, style = Stroke(max(1f, r * 0.0036f)))
    }
    drawCircle(Color.Black.copy(alpha = 0.52f), r - 0.75f, center, style = Stroke(1.5f))
}

/** Fixed overhead paper light, recessed vinyl lip vignette, LP stamper ring & tiny steel spindle. */
private fun DrawScope.drawLabelLightingAndSpindleCached(
    center: Offset,
    labelR: Float,
    keyLight: Brush?,
    recess: Brush?,
    boreR: Float,
    spindleMetal: Brush,
) {
    if (labelR <= 1f) return
    if (keyLight != null) drawCircle(brush = keyLight, radius = labelR, center = center)
    if (recess != null) drawCircle(brush = recess, radius = labelR, center = center)
    val pressR = labelR * 0.38f
    drawCircle(
        color = Color.Black.copy(alpha = 0.14f),
        radius = pressR,
        center = center,
        style = Stroke(max(1f, labelR * 0.012f)),
    )
    drawCircle(
        color = Color.White.copy(alpha = 0.07f),
        radius = pressR + max(1f, labelR * 0.012f),
        center = center,
        style = Stroke(max(0.8f, labelR * 0.009f)),
    )
    drawCircle(Color(0xFF0A0A0D), radius = boreR, center = center)
    drawCircle(brush = spindleMetal, radius = boreR * 0.72f, center = center)
    drawCircle(
        color = Color.Black.copy(alpha = 0.55f),
        radius = boreR,
        center = center,
        style = Stroke(max(0.8f, labelR * 0.008f)),
    )
}

private fun armBaseBodyBrush(vinylCenter: Offset, r: Float): Brush {
    val cx = vinylCenter.x + VinylMetrics.BaseOffsetX * r
    val halfW = VinylMetrics.BaseHalfW * r
    val left = cx - halfW
    val top = vinylCenter.y + VinylMetrics.BaseTopOffsetY * r
    val width = halfW * 2f
    val height = (VinylMetrics.BaseBottomOffsetY - VinylMetrics.BaseTopOffsetY) * r
    return Brush.linearGradient(
        colors = listOf(Color(0xFF1D1E22), Color(0xFF111215), Color(0xFF0A0B0D)),
        start = Offset(left, top),
        end = Offset(left + width, top + height),
    )
}

private fun armBaseRimBrush(vinylCenter: Offset, r: Float): Brush {
    val cx = vinylCenter.x + VinylMetrics.BaseOffsetX * r
    val halfW = VinylMetrics.BaseHalfW * r
    val left = cx - halfW
    val top = vinylCenter.y + VinylMetrics.BaseTopOffsetY * r
    val width = halfW * 2f
    val height = (VinylMetrics.BaseBottomOffsetY - VinylMetrics.BaseTopOffsetY) * r
    return Brush.linearGradient(
        colors = listOf(Color.White.copy(alpha = 0.13f), Color.White.copy(alpha = 0.03f), Color.Transparent),
        start = Offset(left, top),
        end = Offset(left + width, top + height * 0.62f),
    )
}

/** Pure matte-anodized floating stadium slab for the tonearm (zero distracting indicator dots). */
private fun DrawScope.drawFloatingArmBase(
    vinylCenter: Offset,
    r: Float,
    bodyBrush: Brush,
    rimBrush: Brush,
) {
    val cx = vinylCenter.x + VinylMetrics.BaseOffsetX * r
    val halfW = VinylMetrics.BaseHalfW * r
    val left = cx - halfW
    val top = vinylCenter.y + VinylMetrics.BaseTopOffsetY * r
    val width = halfW * 2f
    val height = (VinylMetrics.BaseBottomOffsetY - VinylMetrics.BaseTopOffsetY) * r
    val round = halfW

    for (i in 1..5) {
        val grow = r * 0.011f * i
        drawRoundRect(
            color = Color.Black.copy(alpha = 0.072f),
            topLeft = Offset(left - grow + r * 0.014f, top - grow + r * 0.028f),
            size = Size(width + grow * 2f, height + grow * 2f),
            cornerRadius = CornerRadius(round + grow),
        )
    }

    drawRoundRect(
        brush = bodyBrush,
        topLeft = Offset(left, top),
        size = Size(width, height),
        cornerRadius = CornerRadius(round),
    )

    val hair = max(1f, r * 0.0032f)
    drawRoundRect(
        brush = rimBrush,
        topLeft = Offset(left + hair * 0.5f, top + hair * 0.5f),
        size = Size(width - hair, height - hair),
        cornerRadius = CornerRadius(round),
        style = Stroke(hair),
    )
}

/**
 * Sculpted machined tonearm drawn in local coordinates (+x down the wand, +y toward top-left key light).
 * When [silhouetteAlpha] is non-null, draws a flat black silhouette for the cast shadow pass.
 */
private fun DrawScope.drawSculptedTonearm(
    pivot: Offset,
    degrees: Float,
    r: Float,
    silhouetteAlpha: Float?,
) {
    val shadow = silhouetteAlpha != null
    val shadowColor = Color.Black.copy(alpha = silhouetteAlpha ?: 1f)
    val hair = max(1f, r * 0.0024f)

    withTransform({
        translate(pivot.x, pivot.y)
        rotate(degrees, Offset.Zero)
    }) {
        val tubeHalf = 0.022f * r
        val tubeFrom = 0.135f * r
        val tubeTo = (VinylMetrics.TubeLength - 0.068f) * r

        drawArmCylinder(tubeFrom, tubeTo, tubeHalf, BrushedAluminum, shadow, shadowColor)
        if (!shadow) {
            val ao = 0.032f * r
            drawRect(
                brush = Brush.horizontalGradient(
                    0f to Color.Black.copy(alpha = 0.55f),
                    1f to Color.Transparent,
                    startX = 0.148f * r,
                    endX = 0.148f * r + ao,
                ),
                topLeft = Offset(0.148f * r, -tubeHalf),
                size = Size(ao, tubeHalf * 2f),
            )
            drawRect(
                brush = Brush.horizontalGradient(
                    0f to Color.Transparent,
                    1f to Color.Black.copy(alpha = 0.50f),
                    startX = tubeTo - ao,
                    endX = tubeTo,
                ),
                topLeft = Offset(tubeTo - ao, -tubeHalf),
                size = Size(ao, tubeHalf * 2f),
            )
        }

        drawArmCylinder(
            from = (VinylMetrics.TubeLength - 0.078f) * r,
            to = (VinylMetrics.TubeLength + 0.008f) * r,
            half = 0.026f * r,
            stops = AnodizedCollar,
            shadow = shadow,
            shadowColor = shadowColor,
            round = 0.005f * r,
        )
        drawArmCylinder(
            from = 0.050f * r,
            to = 0.148f * r,
            half = 0.028f * r,
            stops = AnodizedCollar,
            shadow = shadow,
            shadowColor = shadowColor,
            round = 0.005f * r,
        )
        if (!shadow) {
            for (x in floatArrayOf((VinylMetrics.TubeLength - 0.078f) * r, 0.148f * r)) {
                drawLine(
                    color = Color.White.copy(alpha = 0.17f),
                    start = Offset(x, -0.024f * r),
                    end = Offset(x, 0.025f * r),
                    strokeWidth = hair,
                )
            }
        }

        drawArmBlock(
            left = -0.078f * r,
            top = -0.085f * r,
            right = 0.062f * r,
            bottom = 0.125f * r,
            corner = 0.018f * r,
            depth = 0.016f * r,
            finish = MatteGimbal,
            shadow = shadow,
            shadowColor = shadowColor,
            hair = hair,
        )
        if (!shadow) {
            drawLine(
                color = Color.Black.copy(alpha = 0.55f),
                start = Offset(-0.008f * r, -0.068f * r),
                end = Offset(-0.008f * r, 0.122f * r),
                strokeWidth = hair * 1.4f,
            )
            drawLine(
                color = Color.White.copy(alpha = 0.08f),
                start = Offset(-0.012f * r, -0.068f * r),
                end = Offset(-0.012f * r, 0.122f * r),
                strokeWidth = hair,
            )
        }
        drawArmBlock(
            left = -0.150f * r,
            top = -0.038f * r,
            right = -0.060f * r,
            bottom = 0.084f * r,
            corner = 0.014f * r,
            depth = 0.012f * r,
            finish = CounterweightCap,
            shadow = shadow,
            shadowColor = shadowColor,
            hair = hair,
        )
        if (!shadow) {
            for (k in 1..3) {
                val x = (-0.136f + k * 0.018f) * r
                drawLine(
                    color = Color.Black.copy(alpha = 0.36f),
                    start = Offset(x, -0.024f * r),
                    end = Offset(x, 0.078f * r),
                    strokeWidth = hair,
                )
            }
        }

        withTransform({
            translate(VinylMetrics.TubeLength * r, 0f)
            rotate(VinylMetrics.HeadBendDeg, Offset.Zero)
        }) {
            drawLine(
                brush = if (shadow) {
                    SolidColor(shadowColor)
                } else {
                    Brush.linearGradient(
                        *FingerLiftMetal,
                        start = Offset(0.155f * r, 0f),
                        end = Offset(0.195f * r, 0f),
                    )
                },
                start = Offset(0.165f * r, -0.036f * r),
                end = Offset(0.188f * r, -0.098f * r),
                strokeWidth = 0.0155f * r,
                cap = StrokeCap.Round,
            )
            drawArmBlock(
                left = -0.020f * r,
                top = -0.048f * r,
                right = VinylMetrics.HeadLength * r,
                bottom = 0.048f * r,
                corner = 0.014f * r,
                depth = 0.012f * r,
                finish = HeadshellFinish,
                shadow = shadow,
                shadowColor = shadowColor,
                hair = hair,
            )
            if (!shadow) {
                drawLine(
                    color = Color.Black.copy(alpha = 0.50f),
                    start = Offset(0.020f * r, -0.034f * r),
                    end = Offset(0.020f * r, 0.045f * r),
                    strokeWidth = hair,
                )
                drawLine(
                    color = Color.Black.copy(alpha = 0.62f),
                    start = Offset(0.186f * r, 0.012f * r),
                    end = Offset(0.186f * r, 0.038f * r),
                    strokeWidth = hair * 1.6f,
                )
            }
        }
    }
}

private fun DrawScope.drawArmCylinder(
    from: Float,
    to: Float,
    half: Float,
    stops: Array<Pair<Float, Color>>,
    shadow: Boolean,
    shadowColor: Color,
    round: Float = 0f,
) {
    drawRoundRect(
        brush = if (shadow) SolidColor(shadowColor) else Brush.verticalGradient(*stops, startY = -half, endY = half),
        topLeft = Offset(from, -half),
        size = Size(to - from, half * 2f),
        cornerRadius = CornerRadius(round),
    )
}

private fun DrawScope.drawArmBlock(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    corner: Float,
    depth: Float,
    finish: ArmFinish,
    shadow: Boolean,
    shadowColor: Color,
    hair: Float,
) {
    val rad = CornerRadius(corner)
    if (shadow) {
        drawRoundRect(shadowColor, Offset(left, top), Size(right - left, bottom - top), rad)
        return
    }
    drawRoundRect(finish.side, Offset(left, top), Size(right - left, bottom - top), rad)
    val faceTL = Offset(left, top + depth)
    val faceSize = Size(right - left - depth, bottom - top - depth)
    drawRoundRect(
        brush = Brush.linearGradient(
            colors = listOf(finish.lit, finish.shade),
            start = Offset(left, bottom),
            end = Offset(right, top),
        ),
        topLeft = faceTL,
        size = faceSize,
        cornerRadius = rad,
    )
    drawRoundRect(
        brush = Brush.linearGradient(
            colors = listOf(Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.03f), Color.Transparent),
            start = Offset(left, bottom),
            end = Offset(right - depth, top + depth),
        ),
        topLeft = faceTL + Offset(hair * 0.5f, hair * 0.5f),
        size = Size(faceSize.width - hair, faceSize.height - hair),
        cornerRadius = rad,
        style = Stroke(hair),
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// Permanent curved Valen stylus progress & scrub arc (Deck's sole progress bar)
// ─────────────────────────────────────────────────────────────────────────────

private fun DrawScope.drawValenScrubArc(
    pivot: Offset,
    tubeDegrees: Float,
    r: Float,
    activeDrag: Float,
    positionMs: Long,
    durationMs: Long,
    abLoop: AbLoop?,
    primary: Color,
    measurer: TextMeasurer,
    labelStyle: TextStyle,
) {
    val arcR = (VinylMetrics.StylusReach + VinylMetrics.ScrubArcExtra) * r
    val strokeW = (4.5f + 2.0f * activeDrag).dp.toPx()
    val topLeft = pivot - Offset(arcR, arcR)
    val arcSize = Size(arcR * 2f, arcR * 2f)
    val startDeg = VinylMetrics.StartTubeDeg + VinylMetrics.StylusOffsetDeg
    val totalSweep = VinylMetrics.EndTubeDeg - VinylMetrics.StartTubeDeg
    val playedSweep = (tubeDegrees - VinylMetrics.StartTubeDeg).coerceIn(0.35f, totalSweep)

    // Quiet track arc always hugging the stylus sweep
    drawArc(
        color = Color.White.copy(alpha = 0.22f + 0.14f * activeDrag),
        startAngle = startDeg,
        sweepAngle = totalSweep,
        useCenter = false,
        topLeft = topLeft,
        size = arcSize,
        style = Stroke(strokeW, cap = StrokeCap.Round),
    )
    // Valen Primary painted progress sweep
    drawArc(
        color = primary.copy(alpha = 0.90f + 0.10f * activeDrag),
        startAngle = startDeg,
        sweepAngle = playedSweep,
        useCenter = false,
        topLeft = topLeft,
        size = arcSize,
        style = Stroke(strokeW, cap = StrokeCap.Round),
    )

    // Warm masking-tape A–B loop span & ticks along the stylus arc when active
    if (abLoop != null && abLoop.startMs != null && durationMs > 0L) {
        val aFrac = (abLoop.startMs!!.toFloat() / durationMs).coerceIn(0f, 1f)
        val bFrac = abLoop.endMs?.let { (it.toFloat() / durationMs).coerceIn(0f, 1f) }
        val aDeg = startDeg + totalSweep * aFrac
        if (bFrac != null && bFrac > aFrac) {
            drawArc(
                color = TapeWarm.copy(alpha = 0.88f),
                startAngle = aDeg,
                sweepAngle = (totalSweep * (bFrac - aFrac)).coerceAtLeast(0.2f),
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(strokeW * 1.15f, cap = StrokeCap.Butt),
            )
            drawArcTick(pivot, startDeg + totalSweep * bFrac, arcR, strokeW, TapeWarm)
        }
        drawArcTick(pivot, aDeg, arcR, strokeW, TapeWarm)
    }

    // Crisp tabular time stamps curved cleanly just past both ends of the arc
    // Spacing adapts to the measured label width so phone & desktop never touch the arc cap.
    val timeAlpha = 0.78f + 0.22f * activeDrag
    val padPx = 8.dp.toPx() + strokeW * 0.5f
    drawCurvedTimeOutside(
        text = formatDeckTime(positionMs),
        pivot = pivot,
        edgeDegrees = startDeg,
        direction = -1f,
        padPx = padPx,
        radius = arcR,
        alpha = timeAlpha,
        measurer = measurer,
        style = labelStyle,
    )
    drawCurvedTimeOutside(
        text = formatDeckTime(durationMs),
        pivot = pivot,
        edgeDegrees = startDeg + totalSweep,
        direction = +1f,
        padPx = padPx,
        radius = arcR,
        alpha = timeAlpha * 0.88f,
        measurer = measurer,
        style = labelStyle,
    )
}

private fun DrawScope.drawArcTick(
    pivot: Offset,
    degrees: Float,
    arcR: Float,
    strokeW: Float,
    color: Color,
) {
    val u = VinylMetrics.unit(degrees)
    drawLine(
        color = color,
        start = pivot + u * (arcR - strokeW * 1.3f),
        end = pivot + u * (arcR + strokeW * 1.3f),
        strokeWidth = 2.dp.toPx(),
        cap = StrokeCap.Round,
    )
}

private fun DrawScope.drawCurvedTimeOutside(
    text: String,
    pivot: Offset,
    edgeDegrees: Float,
    direction: Float,
    padPx: Float,
    radius: Float,
    alpha: Float,
    measurer: TextMeasurer,
    style: TextStyle,
) {
    // Measure with invariant style so TextMeasurer's cache hits 100% during drag alpha fades
    val layout = measurer.measure(text, style)
    val halfSpanRad = (layout.size.width * 0.5f + padPx) / radius.coerceAtLeast(1f)
    val degrees = edgeDegrees + direction * (halfSpanRad * 180.0 / PI).toFloat()
    val at = pivot + VinylMetrics.unit(degrees) * radius
    rotate(degrees - 90f, at) {
        drawText(
            textLayoutResult = layout,
            color = style.color.copy(alpha = alpha),
            topLeft = Offset(at.x - layout.size.width / 2f, at.y - layout.size.height / 2f),
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Pointer hit-testing & helpers
// ─────────────────────────────────────────────────────────────────────────────

private fun degreesFrom(p: Offset, pivot: Offset): Float =
    (atan2(p.y - pivot.y, p.x - pivot.x) * 180.0 / PI).toFloat()

private fun isPointOnArm(p: Offset, pivot: Offset, degrees: Float, r: Float, slop: Float): Boolean {
    val u = VinylMetrics.unit(degrees)
    val joint = pivot + u * (VinylMetrics.TubeLength * r)
    val head = joint + VinylMetrics.unit(degrees + VinylMetrics.HeadBendDeg) * (VinylMetrics.HeadLength * r * 0.5f)
    if (hypot(p.x - head.x, p.y - head.y) < VinylMetrics.HeadLength * r * 0.6f + slop * 0.6f) return true
    val rel = p - pivot
    val along = rel.x * u.x + rel.y * u.y
    if (along < 0.14f * r || along > VinylMetrics.TubeLength * r) return false
    return abs(rel.y * u.x - rel.x * u.y) < slop
}

private fun isPointOnArc(p: Offset, pivot: Offset, r: Float, slop: Float): Boolean {
    val arcR = (VinylMetrics.StylusReach + VinylMetrics.ScrubArcExtra) * r
    val dist = (p - pivot).getDistance()
    if (abs(dist - arcR) > slop) return false
    val deg = degreesFrom(p, pivot)
    val minDeg = VinylMetrics.StartTubeDeg + VinylMetrics.StylusOffsetDeg - 5f
    val maxDeg = VinylMetrics.EndTubeDeg + VinylMetrics.StylusOffsetDeg + 5f
    return deg in minDeg..maxDeg
}

private fun formatDeckTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "$min:${sec.toString().padStart(2, '0')}"
}
