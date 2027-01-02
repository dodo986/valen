/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.valen.core.ListeningLog
import app.valen.core.PlaybackCoordinator
import app.valen.core.Track
import app.valen.core.artistKey
import app.valen.core.artistsIn
import app.valen.ui.LocalAppScope
import app.valen.ui.LocalWallVisible
import app.valen.ui.artist.BrowsePage
import app.valen.ui.artist.LocalBrowser
import app.valen.ui.artwork.ArtworkTones
import app.valen.ui.components.Artwork
import app.valen.ui.components.GlassBackdropCard
import app.valen.ui.components.KineticText
import app.valen.ui.components.LocalRepaintSpot
import app.valen.ui.components.PlayingBars
import app.valen.ui.components.QuietButton
import app.valen.ui.components.drawDrip
import app.valen.ui.components.hoverLift
import app.valen.ui.components.pressScale
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.damageBoundary
import app.valen.ui.components.rememberPosition
import app.valen.ui.components.repaintFrom
import app.valen.ui.components.tap
import app.valen.ui.components.tilt
import app.valen.ui.menu.MenuOrigin
import app.valen.ui.menu.rememberSongMenuOpener
import app.valen.ui.menu.songMenuOnRightClick
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.TrackType
import app.valen.ui.theme.ValenColors
import app.valen.ui.util.formatTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** One tabular figure and its quiet label inside the Home hero widget. */
@Immutable
internal data class HeroStat(val value: String, val label: String)

/**
 * The three right-hand stats for the playing Home hero card. Honest local facts only: queue
 * position/count, queue or track duration, and local plays (with clean fallbacks when a song has
 * not been counted yet, since Valen has no global listener count).
 */
internal fun computeHomeHeroStats(
    track: Track,
    queue: List<Track>,
    index: Int,
    log: ListeningLog,
    effectiveDurationMs: Long,
): List<HeroStat> {
    val trackDuration = effectiveDurationMs.coerceAtLeast(0L)
    val inMultiQueue = queue.size > 1
    val queueStat = if (inMultiQueue && index in queue.indices) {
        HeroStat("${index + 1}/${queue.size}", "Queue")
    } else {
        HeroStat("${queue.size.coerceAtLeast(1)}", if (queue.size <= 1) "Track" else "Tracks")
    }

    val queueDurationMs = if (inMultiQueue) {
        queue.sumOf { item ->
            val d = item.durationMs.coerceAtLeast(0L)
            if (d > 0L) d else if (item.key == track.key) trackDuration else 0L
        }
    } else {
        trackDuration
    }
    val durationStat = when {
        queueDurationMs > 0L -> HeroStat(formatTime(queueDurationMs), "Duration")
        trackDuration > 0L -> HeroStat(formatTime(trackDuration), "Duration")
        else -> HeroStat("-", "Duration")
    }

    val songPlays = log.songs[track.key]?.plays ?: 0
    val artistPlays = log.songs.values
        .filter { it.artist.equals(track.artist, ignoreCase = true) }
        .sumOf { it.plays }
    val thirdStat = when {
        songPlays > 0 -> HeroStat(songPlays.toString(), if (songPlays == 1) "Play" else "Plays")
        artistPlays > 0 -> HeroStat(artistPlays.toString(), if (artistPlays == 1) "Artist play" else "Artist plays")
        inMultiQueue && trackDuration > 0L -> HeroStat(formatTime(trackDuration), "Length")
        else -> HeroStat(track.provider.short, "Source")
    }

    return listOf(queueStat, durationStat, thirdStat)
}

/** The album name worth morphing the "by Artist" line into, or null when missing or redundant. */
internal fun albumForHero(track: Track): String? =
    track.album?.trim()?.takeIf { it.isNotEmpty() && !it.equals(track.artist.trim(), ignoreCase = true) }

/** Alternate line shown during the timed credit morph when an album, playlist, or next song is known. */
@Immutable
internal data class HeroSecondaryCredit(
    val prefix: String,
    val value: String,
    val albumName: String? = null,
)

/**
 * Picks the honest alternate credit for the timed morph on the Home hero:
 * album name first ("from ..."), then active playlist/mix name ("in ..."), then the next queued
 * song ("up next ..."). Returns null when no honest alternate exists.
 */
internal fun secondaryCreditForHero(
    track: Track,
    sourceFrom: String?,
    nextTrack: Track?,
): HeroSecondaryCredit? {
    albumForHero(track)?.let { album ->
        return HeroSecondaryCredit(prefix = "from ", value = album, albumName = album)
    }
    sourceFrom?.trim()?.takeIf {
        it.isNotEmpty() &&
            !it.equals(track.title.trim(), ignoreCase = true) &&
            !it.equals(track.artist.trim(), ignoreCase = true)
    }?.let { from ->
        return HeroSecondaryCredit(prefix = "in ", value = from)
    }
    nextTrack?.title?.trim()?.takeIf {
        it.isNotEmpty() &&
            nextTrack.key != track.key &&
            !it.equals(track.title.trim(), ignoreCase = true)
    }?.let { next ->
        return HeroSecondaryCredit(prefix = "up next ", value = next)
    }
    return null
}

/**
 * The glassy Home hero widget for both desktop and Android. Replaces the old hero band with a
 * self-contained blurred glass card, a circular cover encircled by Valen's dynamic gravity-driven
 * graffiti progress marker, three live local stats, an accent circular play/pause button, and a
 * timed morphing "by Artist" credit that jumps back to the clickable artist links on hover.
 */
@Composable
fun HomeHeroCard(
    coordinator: PlaybackCoordinator,
    track: Track,
    isPlaying: Boolean,
    durationMs: Long,
    queue: List<Track>,
    index: Int,
    log: ListeningLog,
    tones: ArtworkTones,
    rail: Boolean,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    sourceFrom: String? = null,
    nextTrack: Track? = null,
) {
    val chrome = LocalChrome.current
    val compact = chrome.compact
    val stats = remember(track.key, track.artist, track.provider, queue, index, log, durationMs) {
        computeHomeHeroStats(track, queue, index, log, durationMs)
    }
    val secondary = remember(track.key, track.album, track.title, track.artist, sourceFrom, nextTrack?.key, nextTrack?.title) {
        secondaryCreditForHero(track, sourceFrom, nextTrack)
    }
    var cardHovered by remember { mutableStateOf(false) }
    val openMenu = rememberSongMenuOpener(track, MenuOrigin.Player)
    val glassVeil = ValenColors.GlassVeil
    val veil = remember(glassVeil) {
        glassVeil.copy(alpha = 0.50f)
    }

    GlassBackdropCard(
        shape = Radii.cardShape,
        corner = Radii.card * 0.62f,
        veil = veil,
        sweepKey = track.key,
        onHoverChanged = if (compact) null else ({ cardHovered = it }),
        fallback = { HeroGlassFallback(tones = tones) },
        backdropContent = { HeroGlassBackdrop(artworkUrl = track.artworkUrl, tones = tones) },
        modifier = modifier
            .fillMaxWidth()
            .songMenuOnRightClick(track, MenuOrigin.Player),
    ) {
        // Subtle directional scrim keeps text crisp while letting the blurred cover glow behind the art.
        Spacer(
            Modifier
                .matchParentSize()
                .drawWithCache {
                    val brush = if (compact) {
                        Brush.verticalGradient(
                            0f to tones.deep.copy(alpha = 0.36f),
                            0.55f to tones.deep.copy(alpha = 0.22f),
                            1f to ValenColors.Background.copy(alpha = 0.52f),
                        )
                    } else {
                        Brush.horizontalGradient(
                            0f to ValenColors.Background.copy(alpha = 0.44f),
                            0.55f to ValenColors.Background.copy(alpha = 0.24f),
                            1f to tones.deep.copy(alpha = 0.14f),
                        )
                    }
                    onDrawBehind { drawRect(brush) }
                },
        )

        if (compact) {
            CompactHeroBody(
                coordinator = coordinator,
                track = track,
                secondary = secondary,
                isPlaying = isPlaying,
                durationMs = durationMs,
                stats = stats,
                onToggle = onToggle,
                onOpen = onOpen,
                onLongClick = openMenu,
            )
        } else {
            WideHeroBody(
                coordinator = coordinator,
                track = track,
                secondary = secondary,
                isPlaying = isPlaying,
                durationMs = durationMs,
                stats = stats,
                rail = rail,
                cardHovered = cardHovered,
                onToggle = onToggle,
                onOpen = onOpen,
                onLongClick = openMenu,
            )
        }
    }
}

@Composable
private fun WideHeroBody(
    coordinator: PlaybackCoordinator,
    track: Track,
    secondary: HeroSecondaryCredit?,
    isPlaying: Boolean,
    durationMs: Long,
    stats: List<HeroStat>,
    rail: Boolean,
    cardHovered: Boolean,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    val coverSize = if (rail) 148.dp else 184.dp
    val ringPad = if (rail) 21.dp else 24.dp
    val padH = if (rail) Space.step6 else Space.step8
    val padV = if (rail) Space.step5 else Space.step6
    val spot = LocalRepaintSpot.current

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = padH, vertical = padV),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = if (rail) Space.step5 else Space.step8),
        ) {
            HeroSourceLine(track = track, isPlaying = isPlaying, compact = false)
            Spacer(Modifier.height(if (rail) Space.step2 else Space.step3))
            KineticText(
                text = track.title,
                style = if (rail) TrackType.title else TrackType.display,
                color = ValenColors.Text,
                maxLines = 2,
            )
            Spacer(Modifier.height(Space.step2))
            MorphingCreditLine(
                coordinator = coordinator,
                track = track,
                secondary = secondary,
                hovered = cardHovered,
                compact = false,
            )
            Spacer(Modifier.height(Space.step2))
            HeroMetaLine(stats = stats)
            Spacer(Modifier.height(if (rail) Space.step5 else Space.step6))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step3),
            ) {
                HeroPlayButton(
                    isPlaying = isPlaying,
                    onToggle = onToggle,
                    size = if (rail) 50.dp else 56.dp,
                )
                QuietButton(label = "Open player", small = rail, onClick = onOpen)
            }
        }

        CircularGraffitiArtwork(
            coordinator = coordinator,
            track = track,
            isPlaying = isPlaying,
            durationMs = durationMs,
            coverSize = coverSize,
            ringPad = ringPad,
            compact = false,
            onOpen = onOpen,
            onLongClick = onLongClick,
            modifier = if (spot != null) Modifier.repaintFrom(spot) else Modifier,
        )
    }
}

@Composable
private fun CompactHeroBody(
    coordinator: PlaybackCoordinator,
    track: Track,
    secondary: HeroSecondaryCredit?,
    isPlaying: Boolean,
    durationMs: Long,
    stats: List<HeroStat>,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(Space.step5),
    ) {
        HeroSourceLine(track = track, isPlaying = isPlaying, compact = true)
        Spacer(Modifier.height(Space.step3))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            CircularGraffitiArtwork(
                coordinator = coordinator,
                track = track,
                isPlaying = isPlaying,
                durationMs = durationMs,
                coverSize = 104.dp,
                ringPad = 14.dp,
                compact = true,
                onOpen = onOpen,
                onLongClick = onLongClick,
            )
            Spacer(Modifier.width(Space.step4))
            Column(
                modifier = Modifier.weight(1f),
            ) {
                KineticText(
                    text = track.title,
                    style = TrackType.headline,
                    color = ValenColors.Text,
                    maxLines = 2,
                )
                Spacer(Modifier.height(Space.step1))
                MorphingCreditLine(
                    coordinator = coordinator,
                    track = track,
                    secondary = secondary,
                    hovered = false,
                    compact = true,
                )
                Spacer(Modifier.height(Space.step2))
                HeroMetaLine(stats = stats.take(2))
            }
        }
        Spacer(Modifier.height(Space.step4))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.step3),
            modifier = Modifier.fillMaxWidth(),
        ) {
            HeroPlayButton(
                isPlaying = isPlaying,
                onToggle = onToggle,
                size = 48.dp,
            )
            QuietButton(label = "Open player", small = true, onClick = onOpen)
        }
    }
}

@Composable
private fun HeroMetaLine(stats: List<HeroStat>, modifier: Modifier = Modifier) {
    val line = remember(stats) {
        stats.joinToString("  ·  ") { stat ->
            when (stat.label) {
                "Queue" -> "Queue ${stat.value}"
                "Duration", "Length" -> stat.value
                "Source" -> stat.value
                else -> "${stat.value} ${stat.label.lowercase()}"
            }
        }
    }
    Text(
        text = line,
        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
        color = ValenColors.Text2,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

@Composable
private fun HeroGlassBackdrop(artworkUrl: String?, tones: ArtworkTones) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(tones.deep),
    ) {
        if (!artworkUrl.isNullOrBlank()) {
            Artwork(
                url = artworkUrl,
                shape = RectangleShape,
                measure = false,
                decodeSize = 128.dp,
                iconSize = 0.dp,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = 1.24f
                        scaleY = 1.24f
                    },
            )
        }
        Spacer(
            Modifier
                .fillMaxSize()
                .drawWithCache {
                    val reach = maxOf(size.width, size.height).coerceAtLeast(1f)
                    val b1 = Brush.radialGradient(
                        0f to tones.poolLeft.copy(alpha = 0.52f),
                        0.65f to tones.poolLeft.copy(alpha = 0.14f),
                        1f to Color.Transparent,
                        center = Offset(size.width * 0.14f, size.height * 0.12f),
                        radius = reach * 0.72f,
                    )
                    val b2 = Brush.radialGradient(
                        0f to tones.poolRight.copy(alpha = 0.44f),
                        0.6f to tones.poolRight.copy(alpha = 0.12f),
                        1f to Color.Transparent,
                        center = Offset(size.width * 0.88f, size.height * 0.42f),
                        radius = reach * 0.62f,
                    )
                    val b3 = Brush.radialGradient(
                        0f to tones.poolAccent.copy(alpha = 0.34f),
                        1f to Color.Transparent,
                        center = Offset(size.width * 0.50f, size.height * 1.05f),
                        radius = reach * 0.64f,
                    )
                    onDrawBehind {
                        drawRect(b1)
                        drawRect(b2)
                        drawRect(b3)
                    }
                },
        )
    }
}

@Composable
private fun HeroGlassFallback(tones: ArtworkTones) {
    Spacer(
        Modifier
            .fillMaxSize()
            .drawWithCache {
                val reach = maxOf(size.width, size.height).coerceAtLeast(1f)
                val b1 = Brush.radialGradient(
                    0f to tones.poolLeft.copy(alpha = 0.68f),
                    1f to Color.Transparent,
                    center = Offset(size.width * 0.12f, size.height * 0.10f),
                    radius = reach * 0.78f,
                )
                val b2 = Brush.radialGradient(
                    0f to tones.poolRight.copy(alpha = 0.58f),
                    1f to Color.Transparent,
                    center = Offset(size.width * 0.86f, size.height * 0.38f),
                    radius = reach * 0.68f,
                )
                val b3 = Brush.radialGradient(
                    0f to tones.poolAccent.copy(alpha = 0.42f),
                    1f to Color.Transparent,
                    center = Offset(size.width * 0.48f, size.height * 1.0f),
                    radius = reach * 0.64f,
                )
                onDrawBehind {
                    drawRect(tones.deep)
                    drawRect(b1)
                    drawRect(b2)
                    drawRect(b3)
                }
            },
    )
}

@Composable
private fun HeroSourceLine(track: Track, isPlaying: Boolean, compact: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.step2),
    ) {
        if (isPlaying) {
            PlayingBars(
                playing = true,
                tint = ValenColors.Primary,
                modifier = Modifier.size(width = 14.dp, height = 12.dp),
            )
        }
        Text(
            text = buildAnnotatedString {
                withStyle(SpanStyle(color = ValenColors.Text2)) {
                    append(if (isPlaying) "Playing from " else "Paused on ")
                }
                append(if (compact) track.provider.short else track.provider.label)
            },
            style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
            color = ValenColors.Text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HeroStatBlock(stat: HeroStat, compact: Boolean) {
    val numberStyle = MaterialTheme.typography.titleLarge.copy(
        fontSize = if (compact) 21.sp else 24.sp,
        lineHeight = if (compact) 24.sp else 26.sp,
        letterSpacing = (-0.03).em,
        fontWeight = FontWeight.SemiBold,
        fontFeatureSettings = "tnum",
    )
    Column {
        Text(
            text = stat.value,
            style = numberStyle,
            color = ValenColors.Text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = stat.label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = if (compact) 12.sp else 13.sp, lineHeight = 16.sp),
            color = ValenColors.Text2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Alternates on a steady timer between "by Artist" and the [secondary] credit ("from Album",
 * "in Playlist", or "up next Song"). Hovering the hero card on desktop morphs straight back to
 * "by Artist" and pauses the timer so clicking any credited artist name is effortless.
 */
@Composable
private fun MorphingCreditLine(
    coordinator: PlaybackCoordinator,
    track: Track,
    secondary: HeroSecondaryCredit?,
    hovered: Boolean,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val wallVisible = LocalWallVisible.current
    val browser = LocalBrowser.current
    val scope = LocalAppScope.current
    val artistNames = remember(track.artist) { artistsIn(track.artist).ifEmpty { listOf(track.artist) } }

    var showSecondary by remember(track.key) { mutableStateOf(false) }

    LaunchedEffect(track.key, secondary, hovered, reduced, wallVisible) {
        if (secondary == null || reduced || !wallVisible) {
            showSecondary = false
            return@LaunchedEffect
        }
        if (!compact && hovered) {
            showSecondary = false
            return@LaunchedEffect
        }
        // Give mobile readers a calmer dwell on the artist link before morphing, so tapping the
        // artist rarely collides with an unexpected mid-tap swap.
        val holdMs = if (compact) CreditHoldMs + 1_600L else CreditHoldMs
        while (true) {
            delay(holdMs)
            showSecondary = !showSecondary
        }
    }

    val showingSecondary = secondary != null && showSecondary && (compact || !hovered)
    val style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge
    val primary = ValenColors.Primary
    val artistLinkStyle = remember(primary) {
        TextLinkStyles(
            style = SpanStyle(color = primary),
            hoveredStyle = SpanStyle(color = primary, textDecoration = TextDecoration.Underline),
            pressedStyle = SpanStyle(color = primary.copy(alpha = 0.78f), textDecoration = TextDecoration.Underline),
        )
    }

    // Avoid AnimatedContent subcomposition inside HomeScreen's LazyColumn (known Compose
    // RectList crash vector on LazyColumn teardown, and eliminates layout churn every 5s).
    val shownSecondary = if (showingSecondary) secondary else null
    Box(modifier = modifier) {
        if (shownSecondary == null) {
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(color = ValenColors.Text2)) {
                        append("by ")
                    }
                    artistNames.forEachIndexed { i, name ->
                        if (i > 0) {
                            withStyle(SpanStyle(color = ValenColors.Text2)) { append(", ") }
                        }
                        withLink(
                            LinkAnnotation.Clickable(
                                tag = "hero-artist:$name",
                                styles = artistLinkStyle,
                            ) {
                                browser.open(BrowsePage.Artist(name))
                            },
                        ) {
                            append(name)
                        }
                    }
                },
                style = style,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            val albumName = shownSecondary.albumName
            val lineModifier = if (albumName == null && compact) {
                Modifier
                    .clip(Radii.rowShape)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = "Show artist",
                        onClick = { showSecondary = false },
                    )
            } else {
                Modifier
            }
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(color = ValenColors.Text2)) {
                        append(shownSecondary.prefix)
                    }
                    if (albumName != null) {
                        withLink(
                            LinkAnnotation.Clickable(
                                tag = "hero-album:$albumName",
                                styles = artistLinkStyle,
                            ) {
                                scope.launch {
                                    val wantedArtists = artistsIn(track.artist).map(::artistKey).toSet()
                                    val release = coordinator.artists.searchReleases("$albumName ${track.artist}", limit = 12)
                                        .firstOrNull { candidate ->
                                            candidate.title.equals(albumName, ignoreCase = true) &&
                                                artistsIn(candidate.artist).any { artistKey(it) in wantedArtists }
                                        }
                                    if (release != null) {
                                        browser.open(BrowsePage.Album(release))
                                    } else {
                                        showSecondary = false
                                    }
                                }
                            },
                        ) {
                            append(shownSecondary.value)
                        }
                    } else {
                        withStyle(SpanStyle(color = primary)) {
                            append(shownSecondary.value)
                        }
                    }
                },
                style = style,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = lineModifier,
            )
        }
    }
}

@Composable
private fun HeroPlayButton(
    isPlaying: Boolean,
    onToggle: () -> Unit,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val source = rememberInteraction()
    val hovered by source.collectIsHoveredAsState()
    val fill by animateColorAsState(
        targetValue = if (hovered) ValenColors.Primary.copy(alpha = 0.88f) else ValenColors.Primary,
        animationSpec = Motion.press(),
        label = "heroPlayFill",
    )
    val ink = ValenColors.OnPrimary

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .pressScale(source)
            .clip(CircleShape)
            .background(fill)
            .tap(onClick = onToggle, shape = CircleShape, source = source)
            .semantics { contentDescription = if (isPlaying) "Pause" else "Play" },
    ) {
        AnimatedContent(
            targetState = isPlaying,
            transitionSpec = {
                if (reduced) {
                    fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
                } else {
                    (scaleIn(Motion.morph(), initialScale = 0.4f) + fadeIn(Motion.morph())) togetherWith
                        (scaleOut(Motion.exit(), targetScale = 0.4f) + fadeOut(Motion.exit()))
                }
            },
            label = "heroPlayIcon",
        ) { playing ->
            val turn = remember { Animatable(if (reduced) 0f else -90f) }
            LaunchedEffect(Unit) { if (!reduced) turn.animateTo(0f, Motion.squish()) }
            Icon(
                imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = ink,
                modifier = Modifier
                    .size(size * 0.50f)
                    .graphicsLayer { rotationZ = turn.value },
            )
        }
    }
}

@Composable
private fun CircularGraffitiArtwork(
    coordinator: PlaybackCoordinator,
    track: Track,
    isPlaying: Boolean,
    durationMs: Long,
    coverSize: Dp,
    ringPad: Dp,
    compact: Boolean,
    onOpen: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val coverSource = rememberInteraction()
    val scale = remember { Animatable(if (isPlaying || reduced) 1f else PausedCoverScale) }
    LaunchedEffect(isPlaying, reduced) {
        if (reduced) {
            scale.snapTo(1f)
        } else {
            scale.animateTo(if (isPlaying) 1f else PausedCoverScale, Motion.lean())
        }
    }
    val boxSize = coverSize + ringPad * 2

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(boxSize)
            .then(if (compact) Modifier else Modifier.tilt().hoverLift(coverSource)),
    ) {
        CircularGraffitiRing(
            coordinator = coordinator,
            trackKey = track.key,
            isPlaying = isPlaying,
            durationMs = durationMs,
            coverSize = coverSize,
            compact = compact,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(coverSize)
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                }
                .background(ValenColors.Background.copy(alpha = 0.35f), CircleShape)
                .border(1.dp, ValenColors.GlassEdge, CircleShape)
                .semantics { contentDescription = "Open Now Playing for ${track.title}" }
                .tap(onClick = onOpen, onLongClick = onLongClick, shape = CircleShape, source = coverSource),
        ) {
            Artwork(
                url = track.artworkUrl,
                shape = CircleShape,
                contentDescription = null,
                measure = true,
                decodeSize = coverSize,
                iconSize = 44.dp,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * Isolated leaf composable that subscribes to `rememberPosition(coordinator)` so position ticks
 * never recompose the surrounding hero card or Home list. Draws Valen's organic round-marker
 * circle with subtle overspray specks, dry-brush echo flick, and delicate paint drips advancing
 * clockwise as the track plays.
 */
@Composable
private fun CircularGraffitiRing(
    coordinator: PlaybackCoordinator,
    trackKey: String,
    isPlaying: Boolean,
    durationMs: Long,
    coverSize: Dp,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val positionState = rememberPosition(coordinator)
    val reduced = LocalReducedMotion.current
    val lowEnd = app.valen.ui.theme.LocalLowEndDevice.current
    val wallVisible = LocalWallVisible.current

    val progress = remember(trackKey) {
        val initial = if (durationMs > 0L) (positionState.value.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
        Animatable(initial)
    }
    LaunchedEffect(trackKey, durationMs, isPlaying, reduced, lowEnd, wallVisible) {
        snapshotFlow { positionState.value }.collect { pos ->
            val targetFraction = if (durationMs > 0L) (pos.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
            // On Android, snap cleanly on each 250ms position tick instead of running a continuous
            // 260ms Animatable tween (which forced 90-144 fps full-screen Wall backdrop re-records).
            if (app.valen.ui.isAndroid || reduced || lowEnd || !isPlaying || !wallVisible || abs(targetFraction - progress.value) > SeekSnapThreshold) {
                progress.snapTo(targetFraction)
            } else {
                progress.animateTo(targetFraction, tween(ProgressStepMs, easing = LinearEasing))
            }
        }
    }
    val paintAlpha = remember { Animatable(if (isPlaying || reduced) 1f else PausedRingAlpha) }
    LaunchedEffect(isPlaying, reduced) {
        if (reduced) {
            paintAlpha.snapTo(if (isPlaying) 1f else PausedRingAlpha)
        } else {
            paintAlpha.animateTo(
                targetValue = if (isPlaying) 1f else PausedRingAlpha,
                animationSpec = if (isPlaying) tween(Motion.LightsUpMs, easing = Motion.Enter) else tween(Motion.LightsDownMs, easing = Motion.Standard),
            )
        }
    }

    // Dynamic gravity clock stepped on a calm timer (never a 60-120 fps frame loop) so drips
    // stay smooth without invalidating Home's Wall backdrop on every display vsync.
    val dripTime = remember(trackKey) { mutableFloatStateOf(0f) }
    val animatingDrips = isPlaying && !reduced && !lowEnd && wallVisible
    LaunchedEffect(animatingDrips, compact, trackKey) {
        if (!animatingDrips) return@LaunchedEffect
        val stepMs = when {
            app.valen.ui.isAndroid -> AndroidDripStepMs
            compact -> CompactDripStepMs
            else -> DesktopDripStepMs
        }
        val dt = stepMs / 1000f
        while (true) {
            delay(stepMs)
            dripTime.floatValue += dt
        }
    }

    val primary = ValenColors.Primary
    val guideColor = ValenColors.Text.copy(alpha = 0.14f)
    val speckHighlight = ValenColors.Text.copy(alpha = 0.36f)

    androidx.compose.runtime.key(trackKey, coverSize, compact) {
        Spacer(
            modifier = modifier
                .damageBoundary()
                .drawWithCache {
                val seed = trackKey.hashCode()
                val random = Random(seed)
                val center = Offset(size.width / 2f, size.height / 2f)
                val coverR = coverSize.toPx() / 2f
                val nib = (if (compact) 4.4.dp else 5.4.dp).toPx()
                val baseR = coverR + (if (compact) 8.dp else 9.5.dp).toPx()
                val wobble = (if (compact) 1.9.dp else 2.4.dp).toPx()
                val p1 = random.nextFloat() * 6.2832f
                val p2 = random.nextFloat() * 6.2832f
                val p3 = random.nextFloat() * 6.2832f
                val overshoot = (if (compact) 1.2.dp else 1.8.dp).toPx()

                fun organicCircle(radiusOffset: Float, extraPhase: Float, sweepScale: Float = 1f): Path {
                    val steps = 128
                    val sweep = (2f * PI.toFloat() + 0.075f) * sweepScale
                    val pts = ArrayList<Offset>(steps + 1)
                    for (i in 0..steps) {
                        val t = i / steps.toFloat()
                        val a = -PI.toFloat() / 2f + sweep * t
                        val wave = 0.55f * sin(2f * a + p1 + extraPhase) +
                            0.30f * sin(5f * a + p2 - extraPhase * 0.5f) +
                            0.15f * sin(9f * a + p3 + extraPhase * 1.3f)
                        val open = if (t > 0.84f) overshoot * ((t - 0.84f) / 0.16f) else 0f
                        val r = baseR + radiusOffset + wobble * wave + open
                        pts += Offset(center.x + cos(a) * r, center.y + sin(a) * r)
                    }
                    return Path().apply {
                        moveTo(pts[0].x, pts[0].y)
                        for (i in 1 until pts.size - 1) {
                            val mid = Offset((pts[i].x + pts[i + 1].x) / 2f, (pts[i].y + pts[i + 1].y) / 2f)
                            quadraticTo(pts[i].x, pts[i].y, mid.x, mid.y)
                        }
                        lineTo(pts.last().x, pts.last().y)
                    }
                }

                val mainPath = organicCircle(radiusOffset = 0f, extraPhase = 0f)
                val echoPath = organicCircle(radiusOffset = nib * 0.56f, extraPhase = 0.95f)
                val guidePath = organicCircle(radiusOffset = 0f, extraPhase = 0.25f, sweepScale = 0.99f)

                val mainMeasure = PathMeasure().apply { setPath(mainPath, false) }
                val echoMeasure = PathMeasure().apply { setPath(echoPath, false) }
                val mainLen = mainMeasure.length
                val echoLen = echoMeasure.length
                val piece = Path()
                val echoPiece = Path()
                val dripPath = Path()

                // Overspray specks clustered near the 12 o'clock start and lightly thrown along the ring.
                val speckCount = 72
                val specks = List(speckCount) { idx ->
                    val along = if (idx < 18) random.nextFloat() * 0.08f else random.nextFloat()
                    val at = mainMeasure.getPosition(mainLen * along)
                    val angle = random.nextFloat() * 2f * PI.toFloat()
                    val spread = nib * (0.7f + random.nextFloat() * 1.65f)
                    RingSpeck(
                        along = along,
                        at = Offset(at.x + cos(angle) * spread, at.y + sin(angle) * spread),
                        small = random.nextFloat() < 0.6f,
                    )
                }
                val smallPts = ArrayList<Offset>(speckCount)
                val largePts = ArrayList<Offset>(speckCount)

                // Six gravity-aware drips around the circle. Length, flow amplitude, and curve
                // direction follow angular position: shoulders slide outward off the rim, flanks
                // run straight down tangentially, and the bottom pulls longest with droplets.
                val slots = floatArrayOf(0.12f, 0.25f, 0.39f, 0.50f, 0.64f, 0.76f)
                val baseUnit = (if (compact) 4.4.dp else 5.6.dp).toPx()
                val drips = slots.map { slot ->
                    val along = (slot + (random.nextFloat() - 0.5f) * 0.045f).coerceIn(0.08f, 0.84f)
                    val angle = -PI.toFloat() / 2f + 2f * PI.toFloat() * along
                    val down = sin(angle)
                    val outX = cos(angle)
                    val gravity = ((down + 1f) * 0.5f).coerceIn(0f, 1f)
                    val pt = mainMeasure.getPosition(mainLen * along)
                    val shoulder = down < -0.2f
                    val anchor = if (shoulder) {
                        Offset(pt.x + outX * nib * 0.42f, pt.y - nib * 0.06f)
                    } else {
                        Offset(pt.x + outX * nib * 0.30f, pt.y + down.coerceAtLeast(0f) * nib * 0.16f)
                    }
                    val rest = baseUnit * (0.58f + 0.85f * gravity) * (0.88f + random.nextFloat() * 0.26f)
                    val amp = baseUnit * (0.35f + 0.72f * gravity) * (0.85f + random.nextFloat() * 0.35f)
                    RingDrip(
                        along = along,
                        anchor = anchor,
                        outX = outX,
                        down = down,
                        shoulder = shoulder,
                        restLength = rest,
                        flowAmp = amp,
                        periodSec = 3.2f + random.nextFloat() * 2.2f,
                        phase = random.nextFloat(),
                        hasDrop = down >= 0.05f,
                        dropTravel = baseUnit * (0.7f + 0.75f * gravity),
                    )
                }

                val guidePen = Stroke((if (compact) 1.5.dp else 1.8.dp).toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val mainPen = Stroke(nib, cap = StrokeCap.Round, join = StrokeJoin.Round)
                val echoPen = Stroke(nib * 0.36f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                val smallSpeckStroke = nib * 0.25f
                val largeSpeckStroke = nib * 0.4f

                onDrawBehind {
                    drawPath(guidePath, guideColor, style = guidePen)
                    val showPaint = durationMs > 0L && (isPlaying || positionState.value > 0L)
                    if (!showPaint) return@onDrawBehind
                    val p = progress.value.coerceIn(0f, 1f)
                    if (p <= 0.002f) return@onDrawBehind
                    val a = paintAlpha.value
                    val t = dripTime.floatValue
                    val ink = primary.copy(alpha = primary.alpha * a)
                    val echoInk = primary.copy(alpha = primary.alpha * 0.46f * a)
                    val sprayInk = primary.copy(alpha = primary.alpha * 0.62f * a)

                    smallPts.clear()
                    largePts.clear()
                    for (s in specks) {
                        if (s.along <= p) {
                            if (s.small) smallPts += s.at else largePts += s.at
                        }
                    }
                    if (smallPts.isNotEmpty()) {
                        drawPoints(smallPts, PointMode.Points, sprayInk, strokeWidth = smallSpeckStroke, cap = StrokeCap.Round)
                    }
                    if (largePts.isNotEmpty()) {
                        drawPoints(largePts, PointMode.Points, sprayInk, strokeWidth = largeSpeckStroke, cap = StrokeCap.Round)
                    }

                    echoPiece.reset()
                    echoMeasure.getSegment(0f, echoLen * p, echoPiece, true)
                    drawPath(echoPiece, echoInk, style = echoPen)

                    piece.reset()
                    mainMeasure.getSegment(0f, mainLen * p, piece, true)
                    drawPath(piece, ink, style = mainPen)

                    for (d in drips) {
                        if (p <= d.along + 0.015f) continue
                        val reveal = Motion.Enter.transform(((p - d.along - 0.015f) / 0.075f).coerceIn(0f, 1f))
                        val u = if (reduced) 0.35f else ((t / d.periodSec) + d.phase) % 1f
                        val flow = dripFlowWave(u)
                        val length = (d.restLength + d.flowAmp * flow) * reveal
                        val width = nib * (0.56f + 0.14f * flow)
                        if (d.shoulder) {
                            drawShoulderDrip(d.anchor, length, width, d.outX, ink, dripPath)
                        } else {
                            drawDrip(d.anchor, length, width, ink, dripPath)
                        }
                        // On gravity-strong flanks/bottom, pinch off a tiny falling bead near the peak of the cycle.
                        if (!reduced && d.hasDrop && reveal >= 0.9f && u in 0.66f..0.98f) {
                            val dropP = (u - 0.66f) / 0.32f
                            val easeDrop = dropP * dropP
                            val dropAlpha = (1f - dropP) * (if (dropP < 0.14f) dropP / 0.14f else 1f)
                            val dropCenter = Offset(
                                d.anchor.x,
                                d.anchor.y + length + d.dropTravel * easeDrop,
                            )
                            val dropR = width * (0.38f - 0.16f * dropP)
                            if (dropR > 0.4f && dropAlpha > 0.02f) {
                                drawCircle(ink.copy(alpha = ink.alpha * dropAlpha), radius = dropR, center = dropCenter)
                            }
                        }
                    }

                    if (p in 0.004f..0.996f) {
                        val tip = mainMeasure.getPosition(mainLen * p)
                        val aTip = -PI.toFloat() / 2f + 2f * PI.toFloat() * p
                        val downTip = sin(aTip)
                        val outXTip = cos(aTip)
                        val breathe = if (reduced) 1f else 1f + 0.08f * sin(t * 2.8f)
                        if (p >= 0.04f) {
                            val gHead = ((downTip + 0.3f) / 1.3f).coerceIn(0.18f, 1f)
                            val tailPulse = if (reduced) 0.55f else 0.72f + 0.28f * sin(t * 2.2f + p * 8f)
                            val tailLen = nib * (0.48f + 0.95f * gHead) * tailPulse
                            if (downTip < -0.15f) {
                                drawShoulderDrip(
                                    from = Offset(tip.x + outXTip * nib * 0.24f, tip.y),
                                    length = tailLen,
                                    width = nib * 0.58f,
                                    outX = outXTip,
                                    color = ink,
                                    out = dripPath,
                                )
                            } else {
                                drawDrip(
                                    from = Offset(tip.x + outXTip * nib * 0.18f, tip.y),
                                    length = tailLen,
                                    width = nib * 0.58f,
                                    color = ink,
                                    out = dripPath,
                                )
                            }
                        }
                        val headR = nib * 0.68f * breathe
                        drawCircle(ink, radius = headR, center = tip)
                        drawCircle(
                            speckHighlight.copy(alpha = speckHighlight.alpha * a),
                            radius = nib * 0.24f,
                            center = tip - Offset(nib * 0.14f, nib * 0.14f),
                        )
                    }
                }
            },
        )
    }
}

/** Smooth creep-downward, hold-swell, gentle retract waveform for living spray-paint drips. */
private fun dripFlowWave(u: Float): Float = when {
    u < 0.58f -> {
        val x = u / 0.58f
        x * x * (3f - 2f * x)
    }
    u < 0.72f -> 1f
    else -> {
        val x = (u - 0.72f) / 0.28f
        1f - x * x * (3f - 2f * x)
    }
}

/**
 * Gravity run along the upper shoulder of the circle: slides outward around the rim before
 * pulling downward, so wet paint never cuts across the album art face.
 */
private fun DrawScope.drawShoulderDrip(
    from: Offset,
    length: Float,
    width: Float,
    outX: Float,
    color: Color,
    out: Path,
) {
    if (length <= 0.6f) return
    val sign = if (outX >= 0f) 1f else -1f
    val reachX = sign * length * 0.52f
    val ctrlX = from.x + reachX * 0.85f
    val ctrlY = from.y + length * 0.22f
    val end = Offset(from.x + reachX, from.y + length)
    out.reset()
    out.moveTo(from.x, from.y)
    out.quadraticTo(ctrlX, ctrlY, end.x, end.y)
    drawPath(out, color, style = Stroke(width = width * 0.64f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawCircle(color, radius = width * 0.48f, center = end)
}

private class RingSpeck(val along: Float, val at: Offset, val small: Boolean)
private class RingDrip(
    val along: Float,
    val anchor: Offset,
    val outX: Float,
    val down: Float,
    val shoulder: Boolean,
    val restLength: Float,
    val flowAmp: Float,
    val periodSec: Float,
    val phase: Float,
    val hasDrop: Boolean,
    val dropTravel: Float,
)

private const val CreditHoldMs = 3_400L
private const val MorphEnterMs = 340
private const val MorphSlideMs = 380
private const val MorphExitMs = 220
private const val ProgressStepMs = 260
private const val AndroidDripStepMs = 250L
private const val CompactDripStepMs = 90L
private const val DesktopDripStepMs = 66L
private const val SeekSnapThreshold = 0.08f
private const val PausedCoverScale = 0.95f
private const val PausedRingAlpha = 0.58f
