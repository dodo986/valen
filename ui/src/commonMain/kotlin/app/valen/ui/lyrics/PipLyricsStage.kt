/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.lyrics

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.valen.core.LyricLine
import app.valen.core.Lyrics
import app.valen.core.LyricsTiming
import app.valen.core.PenFrequency
import app.valen.core.PipLyricsStatus
import app.valen.core.PipState
import app.valen.core.Track
import app.valen.ui.components.rememberInteraction
import app.valen.ui.theme.HighRefreshWhile
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.time.TimeSource

/**
 * Continuous display clock for the isolated Picture-in-Picture process, using Valen's exact
 * [LyricsTimebase] smoothing so progress bars and word-by-word karaoke sweep run at full display
 * refresh rate between IPC position updates.
 */
@Composable
fun rememberPipPlaybackClock(
    trackKey: String?,
    reportedPositionMs: Long,
    playing: Boolean,
    buffering: Boolean,
    rate: Float,
    smooth: Boolean,
): LongState {
    val clock = remember(trackKey) { mutableLongStateOf(reportedPositionMs) }
    val latestReported = rememberUpdatedState(reportedPositionMs)
    val frames = smooth && playing && !buffering

    LaunchedEffect(trackKey, playing, buffering, frames, rate) {
        val since = TimeSource.Monotonic.markNow()
        val timebase = LyricsTimebase(clock.longValue, 0, rate)
        launch {
            snapshotFlow { latestReported.value }.collect { reported ->
                val now = since.elapsedNow().inWholeMilliseconds
                when {
                    frames -> timebase.report(reported, now)
                    !smooth -> clock.longValue = reported
                    else -> clock.longValue = pausedLyricPosition(clock.longValue, reported)
                }
            }
        }
        if (!frames) return@LaunchedEffect
        while (true) {
            withFrameMillis {
                clock.longValue = timebase.positionAt(since.elapsedNow().inWholeMilliseconds)
            }
        }
    }
    return clock
}

/**
 * Single live karaoke lyric caption powered by Valen's [SungText] engine, designed to float
 * gracefully over idle album artwork or inside the compact PiP strip.
 */
@Composable
fun PipLiveLyricCaption(
    state: PipState,
    track: Track,
    clock: LongState,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    if (state.lyricsStatus != PipLyricsStatus.FOUND) return
    val found = state.lyrics ?: return
    if (found.instrumental || found.timing == LyricsTiming.None || found.lines.isEmpty()) return

    val lyrics = remember(found) { found.withAnimationTiming() }
    val reduced = LocalReducedMotion.current
    val smooth = remember(lyrics) { lyrics.lines.any { it.timedByWord || it.backing.isNotEmpty() } }
    HighRefreshWhile { state.isPlaying && smooth }

    val offsetMs = state.lyricsOffsetMs
    val lyricClock = remember(clock, offsetMs) {
        object : LongState {
            override val longValue: Long get() = (clock.longValue + offsetMs).coerceAtLeast(0L)
        }
    }
    val marks = remember(lyrics, track.key, state.lyricsMarks, state.lyricsPenFrequency) {
        if (state.lyricsMarks) markWords(lyrics, track.key.hashCode(), state.lyricsPenFrequency)
        else lyrics.lines.map { emptyList() }
    }
    val soft = reduced || !state.lyricsMotion

    val starts = remember(lyrics) { LongArray(lyrics.lines.size + 1) { i -> if (i < lyrics.lines.size) lyrics.lines[i].startMs else Long.MAX_VALUE } }
    val ends = remember(lyrics) { LongArray(lyrics.lines.size + 1) { i -> if (i < lyrics.lines.size) lyrics.lines[i].endMs else Long.MAX_VALUE } }
    val liveUntil = remember(lyrics, marks) {
        LongArray(lyrics.lines.size + 1) { i ->
            if (i < lyrics.lines.size) {
                max(lyrics.lines[i].endMs, marks.getOrNull(i)?.mapNotNull { it?.endMs }?.maxOrNull() ?: 0L) + Motion.LyricTrailMs
            } else Long.MAX_VALUE
        }
    }
    val stage = remember(starts, ends, liveUntil) { LyricStage(starts, ends, liveUntil) }
    val activeIdx by remember(stage) { derivedStateOf { stage.active(lyricClock.longValue) } }
    val isLive by remember(stage, activeIdx) {
        derivedStateOf {
            if (activeIdx < 0 || activeIdx >= lyrics.lines.size) return@derivedStateOf false
            val line = lyrics.lines[activeIdx]
            lyricClock.longValue <= line.endMs + 3_500L
        }
    }
    val unlit = animateFloatAsState(
        targetValue = if (state.isPlaying) 0f else 1f,
        animationSpec = if (soft) Motion.soft() else tween(Motion.LightsDownMs, easing = Motion.Standard),
        label = "pipCaptionUnlit",
    )

    val shownIndex = if (isLive) activeIdx else -1
    val style = if (compact) {
        MaterialTheme.typography.bodySmall.copy(
            fontWeight = FontWeight.SemiBold,
            fontSize = 12.5.sp,
            lineHeight = 16.sp,
            letterSpacing = (-0.015).em,
        )
    } else {
        MaterialTheme.typography.titleMedium.copy(
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.5.sp,
            lineHeight = 20.sp,
            letterSpacing = (-0.025).em,
        )
    }

    AnimatedContent(
        targetState = shownIndex,
        transitionSpec = {
            if (soft) {
                fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
            } else {
                (slideInVertically(Motion.enter()) { it / 2 } + fadeIn(Motion.enter())) togetherWith
                    (slideOutVertically(Motion.exit()) { -it / 3 } + fadeOut(Motion.exit()))
            }
        },
        label = "pipLyricCaption",
        modifier = modifier,
    ) { idx ->
        if (idx in lyrics.lines.indices) {
            val line = lyrics.lines[idx]
            val lineMarks = marks.getOrNull(idx).orEmpty()
            SungText(
                text = line.text,
                words = line.words,
                marks = lineMarks,
                phase = LinePhase.Sung,
                clock = lyricClock,
                style = style,
                align = TextAlign.Start,
                dim = 0.48f,
                soft = soft,
                startMs = line.startMs,
                endMs = line.endMs,
                field = !compact,
                unlit = unlit,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * Full-window Valen Lyrics Stage tailored for the Picture-in-Picture mini player.
 */
@Composable
fun PipLyricsStage(
    state: PipState,
    track: Track,
    clock: LongState,
    onSeek: (Long) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    HighRefreshWhile { state.isPlaying && state.lyrics?.timing == LyricsTiming.Words }

    AnimatedContent(
        targetState = Pair(state.lyricsStatus, state.lyrics),
        contentKey = { (status, lyrics) -> if (status == PipLyricsStatus.FOUND) lyrics else status },
        transitionSpec = { fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade()) },
        label = "pipLyricsStage",
        modifier = modifier.clipToBounds(),
    ) { (status, lyrics) ->
        when (status) {
            PipLyricsStatus.LOOKING -> PipLyricsSkeleton()
            PipLyricsStatus.FOUND -> when {
                lyrics == null -> PipLyricsMessage(
                    title = "No lyrics found",
                    detail = "None of the lyrics sources has words for this song",
                )
                lyrics.instrumental -> PipLyricsMessage(
                    title = "Instrumental",
                    detail = "No vocals on this track",
                )
                lyrics.timing == LyricsTiming.None -> PipUntimedLyrics(lyrics)
                else -> key(track.key) {
                    PipTimedLyrics(
                        original = lyrics,
                        track = track,
                        clock = clock,
                        playing = state.isPlaying,
                        offsetMs = state.lyricsOffsetMs,
                        translations = state.lyricsTranslations,
                        marksEnabled = state.lyricsMarks,
                        penFrequency = state.lyricsPenFrequency,
                        lyricsMotion = state.lyricsMotion,
                        onSeek = onSeek,
                    )
                }
            }
            PipLyricsStatus.MISSING -> PipLyricsMessage(
                title = "No lyrics found",
                detail = "None of the lyrics sources has words for this song",
            )
            PipLyricsStatus.FAILED -> PipLyricsMessage(
                title = "Lyrics unavailable",
                detail = state.lyricsError ?: "Could not load lyrics",
                actionLabel = "Retry",
                onAction = onRetry,
            )
        }
    }
}

@Composable
private fun PipTimedLyrics(
    original: Lyrics,
    track: Track,
    clock: LongState,
    playing: Boolean,
    offsetMs: Long,
    translations: List<String>?,
    marksEnabled: Boolean,
    penFrequency: PenFrequency,
    lyricsMotion: Boolean,
    onSeek: (Long) -> Unit,
) {
    val lyrics = remember(original) { original.withAnimationTiming() }
    val reduced = LocalReducedMotion.current
    val lyricClock = remember(clock, offsetMs) {
        object : LongState {
            override val longValue: Long get() = (clock.longValue + offsetMs).coerceAtLeast(0L)
        }
    }

    val marks = remember(lyrics, track.key, marksEnabled, penFrequency) {
        if (marksEnabled) markWords(lyrics, track.key.hashCode(), penFrequency)
        else lyrics.lines.map { emptyList() }
    }
    val soft = reduced || !lyricsMotion

    val lines = lyrics.lines
    val starts = remember(lines) { LongArray(lines.size + 1) { i -> if (i < lines.size) lines[i].startMs else Long.MAX_VALUE } }
    val ends = remember(lines) { LongArray(lines.size + 1) { i -> if (i < lines.size) lines[i].endMs else Long.MAX_VALUE } }
    val liveUntil = remember(lines, marks) {
        LongArray(lines.size + 1) { i ->
            if (i < lines.size) {
                max(lines[i].endMs, marks.getOrNull(i)?.mapNotNull { it?.endMs }?.maxOrNull() ?: 0L) + Motion.LyricTrailMs
            } else Long.MAX_VALUE
        }
    }
    val stage = remember(starts, ends, liveUntil) { LyricStage(starts, ends, liveUntil) }
    val active by remember(stage) { derivedStateOf { stage.active(lyricClock.longValue) } }
    val sung by remember(stage) { derivedStateOf { stage.sung(lyricClock.longValue, active) } }
    val trailing by remember(stage) { derivedStateOf { stage.trailing(lyricClock.longValue, active, sung) } }

    val unlit = animateFloatAsState(
        targetValue = if (playing) 0f else 1f,
        animationSpec = when {
            soft -> Motion.soft()
            playing -> tween(Motion.LightsUpMs, easing = Motion.Enter)
            else -> tween(Motion.LightsDownMs, easing = Motion.Standard)
        },
        label = "pipStageUnlit",
    )

    val pos = remember { Animatable(max(active, 0).toFloat()) }
    LaunchedEffect(active, soft) {
        val target = max(active, 0).toFloat()
        val jump = abs(target - pos.value)
        when {
            soft -> pos.animateTo(target, Motion.soft())
            jump > 4f -> pos.snapTo(target)
            else -> pos.animateTo(target, Motion.lyricsRecenter())
        }
    }

    val density = LocalDensity.current
    val gapPx = with(density) { 14.dp.roundToPx() }
    val lineStyle = MaterialTheme.typography.titleLarge.copy(
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 25.sp,
        letterSpacing = (-0.03).em,
    )
    val backingStyle = MaterialTheme.typography.bodyMedium.copy(
        fontSize = 14.sp,
        lineHeight = 18.sp,
        letterSpacing = (-0.015).em,
    )
    val translationStyle = MaterialTheme.typography.bodySmall.copy(
        fontSize = 12.5.sp,
        lineHeight = 16.sp,
    )
    val tops = remember(lines) { IntArray(lines.size + 1) }

    fun yAt(p: Float): Float {
        val n = lines.size
        if (n == 0) return 0f
        val clamped = p.coerceIn(0f, (n - 1).toFloat())
        val i = floor(clamped).toInt().coerceIn(0, n - 1)
        val next = tops[(i + 1).coerceAtMost(n)]
        return tops[i] + (clamped - i) * (next - tops[i])
    }

    val blurSupported = remember { LyricsBlur.supported }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val fadeH = (size.height * 0.22f).coerceIn(24f, 64f)
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.Transparent,
                        (fadeH / size.height).coerceIn(0.05f, 0.45f) to Color.Black,
                        (1f - fadeH / size.height).coerceIn(0.55f, 0.95f) to Color.Black,
                        1f to Color.Transparent,
                    ),
                    blendMode = BlendMode.DstIn,
                )
            }
            .padding(horizontal = Space.step4),
    ) {
        Layout(
            content = {
                lines.forEachIndexed { index, line ->
                    val phase = when {
                        index == sung -> LinePhase.Sung
                        index in trailing -> LinePhase.Trailing
                        index < active -> LinePhase.Past
                        else -> LinePhase.Upcoming
                    }
                    val depth: State<Float> = remember(index) {
                        derivedStateOf {
                            val d = abs(index - pos.value)
                            (1f - d * 0.34f).coerceIn(0.18f, 1f)
                        }
                    }
                    val translated = translations?.getOrNull(index)?.takeIf {
                        it.isNotBlank() && !it.equals(line.text, ignoreCase = true)
                    }
                    PipLyricRow(
                        line = line,
                        marks = marks.getOrNull(index).orEmpty(),
                        translated = translated,
                        phase = phase,
                        clock = lyricClock,
                        style = if (line.aside) backingStyle else lineStyle,
                        backingStyle = backingStyle,
                        translationStyle = translationStyle,
                        depth = depth,
                        blur = blurSupported,
                        unlit = unlit,
                        soft = soft,
                        onSeek = { onSeek(line.startMs) },
                    )
                }
            },
            modifier = Modifier.fillMaxSize(),
        ) { measurables, constraints ->
            val childConstraints = Constraints(
                minWidth = constraints.maxWidth,
                maxWidth = constraints.maxWidth,
                minHeight = 0,
                maxHeight = Constraints.Infinity,
            )
            val placeables = measurables.map { it.measure(childConstraints) }
            var yCursor = 0
            placeables.forEachIndexed { i, p ->
                tops[i] = yCursor
                yCursor += p.height + gapPx
            }
            tops[placeables.size] = yCursor

            val viewportH = constraints.maxHeight
            val anchorY = (viewportH * 0.36f)
            layout(constraints.maxWidth, viewportH) {
                val scrollY = yAt(pos.value) - anchorY
                placeables.forEachIndexed { i, p ->
                    val y = (tops[i] - scrollY).roundToInt()
                    if (y + p.height >= -12 && y <= viewportH + 12) {
                        p.placeRelative(0, y)
                    }
                }
            }
        }
    }
}

@Composable
private fun PipLyricRow(
    line: LyricLine,
    marks: List<Mark?>,
    translated: String?,
    phase: LinePhase,
    clock: LongState,
    style: androidx.compose.ui.text.TextStyle,
    backingStyle: androidx.compose.ui.text.TextStyle,
    translationStyle: androidx.compose.ui.text.TextStyle,
    depth: State<Float>,
    blur: Boolean,
    unlit: State<Float>,
    soft: Boolean,
    onSeek: () -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(interactionSource = rememberInteraction(), indication = null, onClick = onSeek)
            .padding(vertical = 2.dp),
    ) {
        SungText(
            text = line.text,
            words = line.words,
            marks = marks,
            phase = phase,
            clock = clock,
            style = style,
            align = TextAlign.Start,
            dim = 0.42f,
            soft = soft,
            startMs = line.startMs,
            endMs = line.endMs,
            field = !line.aside,
            depth = depth,
            blur = blur,
            unlit = unlit,
        )
        if (line.backing.isNotEmpty() || !line.backingText.isNullOrBlank()) {
            SungText(
                text = line.backingText.orEmpty(),
                words = line.backing,
                marks = emptyList(),
                phase = phase,
                clock = clock,
                style = backingStyle,
                align = TextAlign.Start,
                dim = 0.34f,
                soft = soft,
                startMs = line.startMs,
                endMs = line.endMs,
                field = false,
                depth = depth,
                blur = blur,
                unlit = unlit,
            )
        }
        if (translated != null) {
            Text(
                text = translated,
                style = translationStyle,
                color = Color.White.copy(alpha = (0.62f * depth.value).coerceIn(0.18f, 0.72f)),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PipUntimedLyrics(lyrics: Lyrics) {
    val scroll = rememberScrollState()
    Column(
        verticalArrangement = Arrangement.spacedBy(Space.step3),
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = Space.step4, vertical = Space.step3),
    ) {
        lyrics.lines.forEach { line ->
            Text(
                text = line.text,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                ),
                color = Color.White.copy(alpha = 0.88f),
            )
        }
        Spacer(Modifier.height(Space.step5))
    }
}

@Composable
private fun PipLyricsSkeleton() {
    Column(
        verticalArrangement = Arrangement.spacedBy(Space.step3, Alignment.CenterVertically),
        modifier = Modifier.fillMaxSize().padding(horizontal = Space.step4),
    ) {
        listOf(0.78f, 0.92f, 0.64f, 0.85f).forEachIndexed { idx, frac ->
            Box(
                modifier = Modifier
                    .fillMaxWidth(frac)
                    .height(if (idx == 1) 20.dp else 15.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.White.copy(alpha = if (idx == 1) 0.16f else 0.08f)),
            )
        }
    }
}

@Composable
private fun PipLyricsMessage(
    title: String,
    detail: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.step2, Alignment.CenterVertically),
        modifier = Modifier.fillMaxSize().padding(horizontal = Space.step5),
    ) {
        Icon(
            imageVector = Icons.Rounded.MusicNote,
            contentDescription = null,
            tint = ValenColors.Primary.copy(alpha = 0.85f),
            modifier = Modifier.padding(bottom = 2.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            textAlign = TextAlign.Center,
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.68f),
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(Space.step1))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.White.copy(alpha = 0.14f))
                    .clickable(onClick = onAction)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                )
            }
        }
    }
}
