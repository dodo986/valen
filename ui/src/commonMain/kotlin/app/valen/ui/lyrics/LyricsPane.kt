/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.lyrics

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
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import app.valen.ui.components.drawDrip
import kotlin.random.Random
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import app.valen.ui.theme.HighRefreshWhile
import app.valen.ui.theme.LocalElementBlur
import androidx.compose.ui.platform.LocalUriHandler
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.valen.core.LyricLine
import app.valen.core.Lyrics
import app.valen.core.LyricsState
import app.valen.core.LyricsTiming
import app.valen.core.PlaybackCoordinator
import app.valen.core.Romanizer
import app.valen.core.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.valen.ui.components.EmptyState
import app.valen.ui.components.bleed
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.tap
import app.valen.ui.screens.openLink
import app.valen.ui.theme.Layout
import app.valen.ui.components.touchDragScroll
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.LyricType
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The song's words on the stage. Timed lyrics follow the song: the line being sung stands at a
 * fixed height, a little forward of the others, its words filling in as they are sung, and the
 * pen goes over some of them once they are (see [markWords]). The lines travel on a soft spring
 * and the ones below pour after the one that leads. A scroll by hand looks around; after a moment
 * the words find the song again. A tap on a line plays from it.
 *
 * Words that are not timed read as a page; while they are looked up, flat blocks stand where the
 * lines will be; a song with none says so in a sentence.
 */
@Composable
fun LyricsPane(
    coordinator: PlaybackCoordinator,
    track: Track,
    playing: Boolean,
    onSeek: (Long) -> Unit,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val book = coordinator.lyrics
    var attempt by remember(track.key) { mutableIntStateOf(0) }
    val state by produceState(book.known(track) ?: LyricsState.Looking, track.key, attempt) {
        // A new song starts from what is known of it, never from the last song's words.
        value = if (attempt > 0) LyricsState.Looking else book.known(track) ?: LyricsState.Looking
        value = book.lyricsFor(track, again = attempt > 0)
    }
    val reduced = LocalReducedMotion.current
    // On Android, keep normal refresh during long lyrics sessions instead of forcing 144 Hz
    // offscreen-composited SungText + LyricsBlur draws continuously for an entire song.
    if (!app.valen.ui.isAndroid) {
        HighRefreshWhile { playing && (state as? LyricsState.Found)?.lyrics?.timing == LyricsTiming.Words }
    }
    AnimatedContent(
        targetState = state,
        contentKey = { s -> if (s is LyricsState.Found) s.lyrics else s::class },
        transitionSpec = {
            // The blocks go before the lines come: the two never stand on each other.
            if (reduced) fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
            else fadeIn(tween(Motion.EnterMs, delayMillis = Motion.ExitMs * 3 / 4, easing = Motion.Enter)) togetherWith fadeOut(Motion.exit())
        },
        label = "lyrics",
        modifier = modifier.semantics { contentDescription = "Lyrics" },
    ) { shown ->
        when (shown) {
            LyricsState.Looking -> LyricsBlocks(compact)
            is LyricsState.Found -> when {
                shown.lyrics.instrumental -> PaneMessage("No lyrics", "This one is an instrumental.")
                shown.lyrics.timing == LyricsTiming.None -> UntimedLyrics(shown.lyrics, track, coordinator, compact)
                else -> key(track.key) {
                    TimedLyrics(shown.lyrics, track, coordinator, playing, onSeek, compact)
                }
            }
            LyricsState.Missing -> PaneMessage("No lyrics for this song", "None of the lyrics sources has its words.")
            is LyricsState.Failed -> PaneMessage("Lyrics did not load", shown.reason, "Try again") { attempt++ }
        }
    }
}

/** One row of the pane: a line, a pause in the singing, or the credit at the end. */
private sealed class Row(val id: String, val startMs: Long, val endMs: Long) {
    class Line(val index: Int, val line: LyricLine) : Row("l$index", line.startMs, line.endMs)
    class Gap(index: Int, start: Long, end: Long) : Row("g$index", start, end)
    class Credit(val source: String, val url: String?) : Row("credit", Long.MAX_VALUE / 4, Long.MAX_VALUE / 4)
}

private fun rowsOf(lyrics: Lyrics): List<Row> {
    val rows = mutableListOf<Row>()
    val lines = lyrics.lines
    lines.firstOrNull()?.let { if (it.startMs >= GAP_MS) rows += Row.Gap(-1, 0, it.startMs) }
    lines.forEachIndexed { i, line ->
        rows += Row.Line(i, line)
        val next = lines.getOrNull(i + 1)
        if (next != null && next.startMs - line.endMs >= GAP_MS) rows += Row.Gap(i, line.endMs, next.startMs)
    }
    rows += Row.Credit(lyrics.source, lyrics.sourceUrl)
    return rows
}

/** A pause this long between two lines shows as its own row of breaths. */
private const val GAP_MS = 4_500L

@Composable
private fun TimedLyrics(
    original: Lyrics,
    track: Track,
    coordinator: PlaybackCoordinator,
    playing: Boolean,
    onSeek: (Long) -> Unit,
    compact: Boolean,
) {
    val lyrics = remember(original) { original.withAnimationTiming() }
    val reduced = LocalReducedMotion.current
    val rawClock = rememberLyricsClock(coordinator, playing, smooth = lyrics.lines.any { it.timedByWord || it.backing.isNotEmpty() })
    val recKey = remember(track.title, track.artist) { app.valen.core.recordingKey(track.title, track.artist) }
    val translateLang by remember(coordinator) {
        coordinator.settings.map { it.lyricsTranslateLang }.distinctUntilChanged()
    }.collectAsState(coordinator.settings.value.lyricsTranslateLang)
    val translations by produceState<List<String>?>(initialValue = null, lyrics, track.key, translateLang) {
        val lang = translateLang
        val translator = coordinator.lyricsTranslator
        value = if (lang.isNullOrBlank() || translator == null) null
        else translator.translate(lyrics.lines.map { it.text }, lang, cacheKey = "${track.key}|$lang")
    }
    val romanizations by rememberRomanizations(lyrics, track, coordinator)
    val offsetMs by remember(coordinator, recKey) {
        coordinator.settings.map { it.lyricsOffsetsMs[recKey] ?: 0L }.distinctUntilChanged()
    }.collectAsState(coordinator.settings.value.lyricsOffsetsMs[recKey] ?: 0L)
    val clock = remember(rawClock) {
        object : LongState {
            override val longValue: Long get() = (rawClock.longValue + offsetMs).coerceAtLeast(0L)
        }
    }
    val rows = remember(lyrics) { rowsOf(lyrics) }
    val lyricsPrefs by remember(coordinator) {
        coordinator.settings.map { Triple(it.lyricsMarks, it.lyricsPenFrequency, it.lyricsMotion) }.distinctUntilChanged()
    }.collectAsState(
        coordinator.settings.value.let { Triple(it.lyricsMarks, it.lyricsPenFrequency, it.lyricsMotion) },
    )
    // Settings → Lyrics: the pen's marks, and whether the words move or simply light up.
    val marks = remember(lyrics, track.key, lyricsPrefs.first, lyricsPrefs.second) {
        if (lyricsPrefs.first) markWords(lyrics, track.key.hashCode(), lyricsPrefs.second) else lyrics.lines.map { emptyList() }
    }
    // Settings → Lyrics → Moving words off, and the system's reduced motion, soften the stage's own
    // transitions — they never strip its motion.
    val soft = reduced || !lyricsPrefs.third
    // How long each row still needs the clock: to its end, or to the end of the last mark on it —
    // and, for a line, until its light and its marks have trailed off, so the two never cut out.
    val liveUntil = remember(rows, marks) {
        LongArray(rows.size) { i ->
            when (val row = rows[i]) {
                is Row.Line -> max(row.endMs, marks.getOrNull(row.index)?.mapNotNull { it?.endMs }?.maxOrNull() ?: 0L) + Motion.LyricTrailMs
                else -> row.endMs
            }
        }
    }
    val stage = remember(rows, liveUntil) {
        LyricStage(LongArray(rows.size) { rows[it].startMs }, LongArray(rows.size) { rows[it].endMs }, liveUntil)
    }
    // The row the words stand on: the last one begun.
    val active by remember(stage) { derivedStateOf { stage.active(clock.longValue) } }
    val sung by remember(stage) { derivedStateOf { stage.sung(clock.longValue, active) } }
    val trailing by remember(stage) { derivedStateOf { stage.trailing(clock.longValue, active, sung) } }

    val style = if (compact) LyricType.lineCompact else LyricType.line
    val backingStyle = if (compact) LyricType.backingCompact else LyricType.backing
    // While the song is paused the whole stage dies down together: the words keep their place
    // and their clock, and their life goes out over the lights-down time.
    val unlit = animateFloatAsState(
        targetValue = if (playing) 0f else 1f,
        animationSpec = when {
            soft -> Motion.soft()
            playing -> tween(Motion.LightsUpMs, easing = Motion.Enter)
            else -> tween(Motion.LightsDownMs, easing = Motion.Standard)
        },
        label = "lyricsUnlit",
    )
    val voices = lyrics.voices
    val gap = if (compact) Space.step5 else Space.step6
    val density = LocalDensity.current
    val gapPx = with(density) { gap.roundToPx() }
    val anchorShare = if (compact) 0.24f else 0.3f
    val maxLagPx = with(density) { 180.dp.toPx() }
    val maxOverscrollPx = with(density) { Motion.LyricsOverscrollMax.toPx() }

    val pos = remember { Animatable(max(active, 0).toFloat()) }
    val stagger = remember(rows) { LyricsStagger(rows.size + 1) }
    LaunchedEffect(stagger) { stagger.run() }
    var following by remember { mutableStateOf(true) }
    var manual by remember { mutableFloatStateOf(0f) }
    val overscroll = remember { Animatable(0f) }
    var scrollSpeedPx by remember { mutableFloatStateOf(0f) }
    var touches by remember { mutableIntStateOf(0) }
    val tops = remember(rows) { IntArray(rows.size + 1) }
    val scope = rememberCoroutineScope()

    fun yAt(p: Float): Float {
        val n = rows.size
        if (n == 0) return 0f
        val i = floor(p).toInt().coerceIn(0, n - 1)
        val next = tops[(i + 1).coerceAtMost(n)]
        return tops[i] + (p - i) * (next - tops[i])
    }
    fun indexAt(y: Float): Float {
        for (i in 0 until rows.size) {
            val next = tops[i + 1]
            if (y < next || i == rows.size - 1) return i + ((y - tops[i]) / (next - tops[i]).coerceAtLeast(1)).coerceAtLeast(0f)
        }
        return 0f
    }
    suspend fun fold() {
        if (manual != 0f) {
            pos.snapTo(indexAt(yAt(pos.value) + manual))
            manual = 0f
        }
        if (overscroll.value != 0f) overscroll.snapTo(0f)
    }

    val lowEndStagger = app.valen.ui.theme.LocalLowEndDevice.current
    val staggerEnabled = !soft && !lowEndStagger
    LaunchedEffect(active, following, staggerEnabled) {
        if (!following) return@LaunchedEffect
        val targetRow = max(active, 0)
        val target = targetRow.toFloat()
        val jump = abs(target - pos.value)
        if (!staggerEnabled || jump > 6f) stagger.clear()
        stagger.anchorRow = targetRow
        var prevY = yAt(pos.value)
        try {
            pos.animateTo(target, if (soft) Motion.soft() else Motion.lyricsRecenter()) {
                val nowY = yAt(value)
                val deltaY = nowY - prevY
                prevY = nowY
                scrollSpeedPx = if (staggerEnabled) (abs(velocity) * LyricsFollow.rowHeight(tops, value)).coerceIn(0f, 1600f) else 0f
                if (staggerEnabled && jump <= 6f && deltaY != 0f) {
                    if (deltaY > 0f) {
                        val last = (targetRow + Motion.LyricsStaggerMaxRows + 2).coerceAtMost(rows.lastIndex)
                        stagger.holdBackRange(targetRow + 1, last, deltaY, maxLagPx)
                    } else {
                        val first = (targetRow - Motion.LyricsStaggerMaxRows - 2).coerceAtLeast(0)
                        stagger.holdBackRange(first, targetRow - 1, deltaY, maxLagPx)
                    }
                }
            }
        } finally {
            scrollSpeedPx = 0f
        }
    }
    LaunchedEffect(touches, soft) {
        if (touches == 0) return@LaunchedEffect
        delay(Motion.GooeySettleMs)
        scrollSpeedPx = 0f
        if (!soft && overscroll.value != 0f) {
            overscroll.animateTo(0f, Motion.lyricsFollow())
        } else if (overscroll.value != 0f) {
            overscroll.snapTo(0f)
        }
        delay(Motion.LyricsResumeMs)
        fold()
        following = true
    }
    val scrolling = rememberScrollableState { delta ->
        if (following) {
            following = false
            stagger.clear()
        }
        val here = yAt(pos.value)
        val lastTop = tops[(rows.size - 1).coerceAtLeast(0)].toFloat()
        val minManual = tops[0] - here
        val maxManual = lastTop - here
        val before = manual
        val wanted = before - delta
        val clamped = wanted.coerceIn(minManual, maxManual)
        manual = clamped
        val leftover = wanted - clamped
        if (!soft && abs(leftover) > 0.1f) {
            val resistance = 1f - (abs(overscroll.value) / maxOverscrollPx).coerceIn(0f, 0.85f)
            val nextOver = (overscroll.value + leftover * 0.32f * resistance).coerceIn(-maxOverscrollPx, maxOverscrollPx)
            scope.launch { overscroll.snapTo(nextOver) }
        } else if (overscroll.value != 0f) {
            scope.launch { overscroll.snapTo(0f) }
        }
        scrollSpeedPx = if (soft) 0f else (abs(delta) * 26f).coerceIn(0f, 1600f)
        touches++
        before - manual
    }

    val onLineTap = remember(onSeek, scope) {
        { startMs: Long ->
            onSeek(startMs)
            scope.launch {
                fold()
                following = true
            }
            Unit
        }
    }

    val dim = 0.4f
    Layout(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .fadeEdges(top = if (compact) 0.06f else 0.1f, bottom = 0.2f)
            .scrollable(scrolling, Orientation.Vertical),
        content = {
            // The depth of field: each line's place in the plane behind the words on show. A line
            // near the song softens and one further off recedes. Only the lines around the song ever
            // get a blurred layer — and the active one never does — while every line's recede is the
            // same one curve, so nothing steps as a line crosses that edge. The depth is not a
            // motion: it stays on under reduced motion too, so the stage never goes flat.
            val lead = max(active, 0)
            val lowEnd = app.valen.ui.theme.LocalLowEndDevice.current
            // Per-line animated RenderEffect blurs force simultaneous offscreen Gaussian passes on
            // every frame during line transitions; Android uses crisp opacity depth-of-field instead.
            val blurOn = LyricsBlur.supported && !app.valen.ui.isAndroid && LocalElementBlur.current && !lowEnd
            val blurReach = when {
                !blurOn -> 0
                compact -> 2
                else -> Motion.LyricBlurLines
            }
            rows.forEachIndexed { i, row ->
                key(row.id) {
                    val phase = when {
                        i == sung -> LinePhase.Sung
                        i in trailing -> LinePhase.Trailing
                        i <= active -> LinePhase.Past
                        else -> LinePhase.Upcoming
                    }
                    // The credit is not a lyric: it keeps its tone and stays readable wherever the
                    // song has got to.
                    val distance = if (row is Row.Credit) 0 else i - lead
                    val rowBlur = blurOn && abs(distance) <= blurReach
                    val rowSource = rememberInteraction()
                    val rowHovered by rowSource.collectIsHoveredAsState()
                    val targetFocus = if (rowHovered && row is Row.Line) {
                        max(LyricsDepth.focus(distance), 0.86f)
                    } else {
                        LyricsDepth.focus(distance)
                    }
                    Arrive(
                        index = i,
                        from = lead,
                        distance = distance,
                        focus = targetFocus,
                        blur = rowBlur,
                        soft = soft,
                        velocityPx = {
                            if (soft || !blurOn) 0f else max(abs(stagger.velocityOf(i)), scrollSpeedPx * 0.72f)
                        },
                    ) { level ->
                        when (row) {
                            is Row.Line -> {
                                val end = voices.size >= 2 && row.line.voice == voices[1]
                                LineRow(
                                    line = row.line,
                                    romanized = romanizations?.getOrNull(row.index),
                                    translation = translations?.getOrNull(row.index),
                                    marks = marks.getOrNull(row.index).orEmpty(),
                                    phase = phase,
                                    clock = clock,
                                    style = style,
                                    backingStyle = backingStyle,
                                    alignEnd = end,
                                    dim = dim,
                                    soft = soft,
                                    depth = level,
                                    blur = blurOn,
                                    unlit = unlit,
                                    interactionSource = rowSource,
                                    onTap = onLineTap,
                                )
                            }
                            is Row.Gap -> Breaths(row, phase, clock, style, soft, level, blurOn, unlit)
                            is Row.Credit -> LyricsCredit(
                                source = row.source,
                                url = row.url,
                                modifier = Modifier.padding(top = Space.step4, bottom = Space.step2),
                            )
                        }
                    }
                }
            }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val placeables = measurables.map { it.measure(Constraints(maxWidth = width)) }
        var y = 0
        placeables.forEachIndexed { i, p ->
            tops[i] = y
            y += p.height + if (p.height > 0) gapPx else 0
        }
        tops[placeables.size] = y
        val height = if (constraints.hasBoundedHeight) constraints.maxHeight else y
        layout(width, height) {
            val anchor = height * anchorShare
            val p = pos.value
            val base = yAt(p) + manual + overscroll.value
            val applyLag = following && !soft
            placeables.forEachIndexed { i, placeable ->
                val lag = if (applyLag) stagger.lagOf(i) else 0f
                val yPos = (tops[i] - base + anchor + lag).roundToInt()
                if (yPos + placeable.height >= -200 && yPos <= height + 200) {
                    placeable.place(0, yPos)
                }
            }
        }
    }
}

/** A line, its backing vocals under it, and the press that plays from it. */
@Composable
private fun LineRow(
    line: LyricLine,
    romanized: String? = null,
    translation: String? = null,
    marks: List<Mark?>,
    phase: LinePhase,
    clock: LongState,
    style: TextStyle,
    backingStyle: TextStyle,
    alignEnd: Boolean,
    dim: Float,
    /** Moving words off / reduced motion: the line still settles, on the shorter tween. */
    soft: Boolean,
    /** How near the song this line stands; read in the draw, so it costs no recomposition. */
    depth: State<Float>,
    /** Whether the platform blurs a line's layer at all (see [LyricsDepth.alpha]). */
    blur: Boolean,
    /** How far the stage's lights are down while paused; read in the draw. */
    unlit: State<Float>,
    interactionSource: androidx.compose.foundation.interaction.MutableInteractionSource,
    onTap: (Long) -> Unit,
) {
    val isSung = phase == LinePhase.Sung
    val focus = remember { Animatable(if (isSung) 1f else 0f) }
    LaunchedEffect(isSung, soft) {
        val target = if (isSung) 1f else 0f
        if (focus.value == target && !focus.isRunning) return@LaunchedEffect
        if (soft) focus.animateTo(target, Motion.soft()) else focus.animateTo(target, Motion.lyricFocus())
    }
    val rise = with(LocalDensity.current) { Motion.LyricSettleRise.toPx() }
    val align = if (alignEnd) TextAlign.End else TextAlign.Start
    val tapThisLine = remember(onTap, line.startMs) { { onTap(line.startMs) } }
    Box(
        // hover sharpens the line instead of painting a gray box behind it
        Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = tapThisLine,
            )
            .semantics(mergeDescendants = true) {
                role = Role.Button
                onClick(label = "Play from here") { tapThisLine(); true }
            },
    ) {
        Column(
            horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = Space.step1)
                .graphicsLayer {
                    val f = focus.value
                    val s = Motion.LyricRestScale + (1f - Motion.LyricRestScale) * f
                    scaleX = s
                    scaleY = s
                    transformOrigin = TransformOrigin(if (alignEnd) 1f else 0f, 0.5f)
                    translationY = -f * rise
                },
        ) {
            if (line.text.isNotBlank()) {
                SungText(
                    text = line.text,
                    words = line.words,
                    marks = marks,
                    phase = phase,
                    clock = clock,
                    style = if (line.aside) backingStyle else style,
                    align = align,
                    dim = if (line.aside) dim * 0.75f else dim,
                    soft = soft,
                    startMs = line.startMs,
                    endMs = line.endMs,
                    field = true,
                    depth = depth,
                    blur = blur,
                    unlit = unlit,
                )
            }
            val backing = line.backingText
            if (!backing.isNullOrBlank()) {
                SungText(
                    text = backing,
                    words = line.backing,
                    marks = emptyList(),
                    phase = phase,
                    clock = clock,
                    style = backingStyle,
                    align = align,
                    dim = dim * 0.75f,
                    soft = soft,
                    startMs = line.startMs,
                    endMs = line.endMs,
                    depth = depth,
                    blur = blur,
                    modifier = Modifier.padding(top = Space.step1),
                    unlit = unlit,
                )
            }
            if (!romanized.isNullOrBlank() && romanized != line.text) {
                val romGlowState = animateFloatAsState(
                    targetValue = if (phase == LinePhase.Sung) 0.88f else 0.42f,
                    animationSpec = Motion.press(),
                    label = "romanizedGlow",
                )
                Text(
                    text = romanized,
                    style = backingStyle,
                    color = Color.White,
                    textAlign = align,
                    modifier = Modifier
                        .padding(top = Space.step1)
                        .graphicsLayer {
                            val depthFade = if (phase == LinePhase.Sung) 1f else LyricsDepth.alpha(depth.value, blur)
                            alpha = romGlowState.value * depthFade * LyricsUnlit.alpha(unlit.value)
                        },
                )
            }
            if (!translation.isNullOrBlank() && translation != line.text) {
                Text(
                    text = translation,
                    style = MaterialTheme.typography.bodyMedium,
                    color = ValenColors.Text2.copy(alpha = if (phase == LinePhase.Sung) 0.92f else 0.58f),
                    textAlign = align,
                    modifier = Modifier
                        .padding(top = 3.dp)
                        .graphicsLayer { alpha = LyricsUnlit.alpha(unlit.value) },
                )
            }
        }
    }
}

/**
 * A pause in the singing: three dabs of the marker that fill one after another across it, then
 * swell and go as the next line comes. A long pause is a held breath: a faint halo of the one
 * colour gathers behind the dabs over it, then is drawn in and gone as the next line arrives. It
 * takes room only while it is the pause being sung.
 */
@Composable
private fun Breaths(
    gap: Row,
    phase: LinePhase,
    clock: LongState,
    style: TextStyle,
    /** Moving words off / reduced motion: the row still opens, on the shorter tween. */
    soft: Boolean,
    /** How near the song this pause stands; read in the draw. */
    depth: State<Float>,
    blur: Boolean,
    /** How far the stage's lights are down while paused; read in the draw. */
    unlit: State<Float>,
) {
    val shown = phase == LinePhase.Sung
    val open = remember { Animatable(if (shown) 1f else 0f) }
    LaunchedEffect(shown) {
        val target = if (shown) 1f else 0f
        when {
            soft -> open.animateTo(target, Motion.soft())
            shown -> open.animateTo(1f, tween(Motion.EnterMs, easing = Motion.Enter))
            else -> open.animateTo(0f, tween(Motion.ExitMs, easing = Motion.Exit))
        }
    }
    val density = LocalDensity.current
    val em = with(density) { style.fontSize.toPx() }
    val full = with(density) { (em * PAUSE_EM).toDp() }
    val maxRibbonPx = with(density) { 320.dp.toPx() }
    val primary = ValenColors.Primary
    val beatStyle = remember(gap.id) {
        GraffitiBeatStyle.entries[abs(gap.id.hashCode()) % GraffitiBeatStyle.entries.size]
    }
    val ribbon = remember(gap.id, em, beatStyle) { GraffitiBeat(gap.id.hashCode(), em, beatStyle) }
    val segment = remember { Path() }

    Canvas(
        Modifier
            .fillMaxWidth()
            .layout { measurable, constraints ->
                val h = (full.toPx() * open.value).roundToInt().coerceAtLeast(0)
                val placeable = measurable.measure(constraints.copy(minHeight = h, maxHeight = h))
                layout(placeable.width, h) { placeable.place(0, 0) }
            },
    ) {
        if (open.value <= 0.01f) return@Canvas
        val paused = unlit.value
        val live = LyricsUnlit.live(paused)
        if (live <= 0.01f) return@Canvas
        val alpha = LyricsDepth.alpha(depth.value, blur) * open.value * LyricsUnlit.alpha(paused) * live
        val t = if (shown) clock.longValue else gap.endMs
        val g = ((t - gap.startMs).toFloat() / (gap.endMs - gap.startMs).coerceAtLeast(1)).coerceIn(0f, 1f)
        val leaving = ((t - (gap.endMs - BREATH_OUT_MS)).toFloat() / BREATH_OUT_MS).coerceIn(0f, 1f)
        val fadeAlpha = alpha * (1f - leaving)
        if (fadeAlpha <= 0.01f) return@Canvas

        val ribbonWidth = min(size.width * 0.62f, maxRibbonPx).coerceAtLeast(em * 4f)
        val cy = size.height * 0.44f
        val progress = Motion.Standard.transform(g).coerceIn(0.02f, 1f)
        val pulse = 0.5f + 0.5f * sin(t / 140f)

        ribbon.draw(
            scope = this,
            width = ribbonWidth,
            cy = cy,
            progress = progress,
            pulse = pulse,
            tMs = t,
            fadeAlpha = fadeAlpha,
            primary = primary,
            segment = segment,
        )
    }
}

private enum class GraffitiBeatStyle {
    TagPulse,
    EqualizerBars,
    SprayLoops,
    LightningZigzag,
    StencilDabs,
}

private class GraffitiBeat(
    private val seed: Int,
    private val em: Float,
    private val style: GraffitiBeatStyle,
) {
    class DripPoint(val x: Float, val dy: Float, val length: Float, val along: Float)
    class BurstSlash(val x0: Float, val y0: Float, val x1: Float, val y1: Float)
    class BurstPeak(val x: Float, val dy: Float, val along: Float, val slashes: List<BurstSlash>)
    class BeatSpeck(val x: Float, val dy: Float, val along: Float, val radius: Float, val alpha: Float)
    class BarSpec(val u: Float, val amp: Float, val slant: Float, val phase: Float, val widthScale: Float, val hasDrip: Boolean, val dripLen: Float)
    class DabSpec(val u: Float, val dy: Float, val radius: Float, val dripLen: Float, val along: Float)

    private val rng = Random(seed)
    private val knots = buildList {
        when (style) {
            GraffitiBeatStyle.LightningZigzag -> {
                val count = 11
                add(0f to 0.06f * em)
                for (i in 1 until count) {
                    val u = i.toFloat() / count
                    val dir = if (i % 2 == 1) -1f else 1f
                    val amp = if (i == 5) 0.58f * em else (0.28f + rng.nextFloat() * 0.24f) * em
                    add((u + (rng.nextFloat() - 0.5f) * 0.02f) to (dir * amp))
                }
                add(1f to -0.32f * em)
            }
            GraffitiBeatStyle.SprayLoops -> {
                val count = 16
                for (i in 0..count) {
                    val u = i.toFloat() / count
                    val loopAngle = u * PI.toFloat() * 4.5f
                    val xOff = sin(loopAngle) * 0.035f
                    val yOff = sin(loopAngle * 0.8f) * 0.42f * em - u * 0.08f * em
                    add((u + xOff).coerceIn(0f, 1.04f) to yOff)
                }
            }
            else -> {
                val count = 13
                add(0f to 0.08f * em)
                for (i in 1 until count) {
                    val u = i.toFloat() / count
                    val dir = if (i % 2 == 1) -1f else 1f
                    val amp = when {
                        i == 5 -> 0.56f * em
                        i % 4 == 1 -> (0.34f + rng.nextFloat() * 0.16f) * em
                        else -> (0.16f + rng.nextFloat() * 0.22f) * em
                    }
                    val jitter = (rng.nextFloat() - 0.5f) * 0.08f * em
                    add((u + (rng.nextFloat() - 0.5f) * 0.025f) to (dir * amp + jitter))
                }
                add(1f to -0.24f * em)
            }
        }
    }

    private val bars = List(8) { idx ->
        BarSpec(
            u = (idx + 0.5f) / 8f,
            amp = (0.24f + rng.nextFloat() * 0.34f) * em,
            slant = (0.08f + rng.nextFloat() * 0.10f) * em,
            phase = idx * 0.72f + rng.nextFloat() * 0.4f,
            widthScale = 0.85f + rng.nextFloat() * 0.45f,
            hasDrip = idx in listOf(1, 4, 6),
            dripLen = (0.38f + rng.nextFloat() * 0.36f) * em,
        )
    }

    private val dabs = List(4) { idx ->
        DabSpec(
            u = 0.10f + idx * 0.25f + (rng.nextFloat() - 0.5f) * 0.04f,
            dy = (rng.nextFloat() - 0.5f) * 0.18f * em,
            radius = (0.22f + rng.nextFloat() * 0.10f) * em,
            dripLen = (0.45f + rng.nextFloat() * 0.40f) * em,
            along = idx * 0.22f,
        )
    }

    private val strokeCap = if (style == GraffitiBeatStyle.LightningZigzag) StrokeCap.Square else StrokeCap.Round
    private val strokeJoin = if (style == GraffitiBeatStyle.LightningZigzag) StrokeJoin.Miter else StrokeJoin.Round
    private val haloStroke = Stroke(width = em * 0.14f, cap = strokeCap, join = strokeJoin)
    private val shadowStroke = Stroke(width = em * 0.12f, cap = strokeCap, join = strokeJoin)
    private val mainStroke = Stroke(width = em * 0.095f, cap = strokeCap, join = strokeJoin)
    private val coreStroke = Stroke(width = em * 0.035f, cap = strokeCap, join = strokeJoin)

    private var builtWidth = -1f
    private var builtCy = Float.NaN
    val path = Path()
    val measure = PathMeasure()
    var totalLength: Float = 1f
        private set
    var drips: List<DripPoint> = emptyList()
        private set
    var burstPeak: BurstPeak = BurstPeak(0f, 0f, 0.5f, emptyList())
        private set
    var specks: List<BeatSpeck> = emptyList()
        private set

    fun prepare(width: Float, cy: Float) {
        if (width == builtWidth && cy == builtCy) return
        builtWidth = width
        builtCy = cy
        path.reset()
        val pts = knots.map { (u, dy) -> Offset(u * width + em * 0.12f, cy + dy) }
        path.moveTo(pts[0].x, pts[0].y)
        if (style == GraffitiBeatStyle.LightningZigzag) {
            for (i in 1 until pts.size) {
                path.lineTo(pts[i].x, pts[i].y)
            }
        } else {
            for (i in 1 until pts.size - 1) {
                val mx = (pts[i].x + pts[i + 1].x) / 2f
                val my = (pts[i].y + pts[i + 1].y) / 2f
                path.quadraticTo(pts[i].x, pts[i].y, mx, my)
            }
            path.lineTo(pts.last().x, pts.last().y)
        }
        measure.setPath(path, false)
        totalLength = measure.length.coerceAtLeast(1f)

        val r = Random(seed + width.toInt())
        drips = pts.mapIndexedNotNull { idx, pt ->
            if (idx in listOf(2, 6, 10)) {
                DripPoint(
                    x = pt.x,
                    dy = pt.y - cy,
                    length = (0.45f + r.nextFloat() * 0.42f) * em,
                    along = (idx.toFloat() / pts.size).coerceIn(0.15f, 0.85f),
                )
            } else null
        }

        val peakIdx = min(5, pts.lastIndex)
        val peakPt = pts[peakIdx]
        burstPeak = BurstPeak(
            x = peakPt.x,
            dy = peakPt.y - cy,
            along = peakIdx.toFloat() / pts.size.coerceAtLeast(1),
            slashes = listOf(
                BurstSlash(-0.22f * em, -0.16f * em, -0.34f * em, -0.36f * em),
                BurstSlash(0.02f * em, -0.20f * em, 0.04f * em, -0.44f * em),
                BurstSlash(0.24f * em, -0.14f * em, 0.38f * em, -0.34f * em),
            ),
        )

        specks = List(26) {
            val u = r.nextFloat()
            val pos = measure.getPosition(totalLength * u)
            BeatSpeck(
                x = pos.x + (r.nextFloat() - 0.5f) * 0.48f * em,
                dy = (pos.y - cy) + (r.nextFloat() - 0.5f) * 0.58f * em,
                along = u,
                radius = (0.025f + r.nextFloat() * 0.045f) * em,
                alpha = 0.25f + r.nextFloat() * 0.55f,
            )
        }
    }

    fun draw(
        scope: androidx.compose.ui.graphics.drawscope.DrawScope,
        width: Float,
        cy: Float,
        progress: Float,
        pulse: Float,
        tMs: Long,
        fadeAlpha: Float,
        primary: Color,
        segment: Path,
    ) = with(scope) {
        prepare(width, cy)
        when (style) {
            GraffitiBeatStyle.EqualizerBars -> drawEqualizerBars(width, cy, progress, tMs, fadeAlpha, primary)
            GraffitiBeatStyle.StencilDabs -> drawStencilDabs(width, cy, progress, pulse, fadeAlpha, primary)
            GraffitiBeatStyle.TagPulse,
            GraffitiBeatStyle.SprayLoops,
            GraffitiBeatStyle.LightningZigzag -> drawPathStyle(cy, progress, pulse, fadeAlpha, primary, segment)
        }
    }

    private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawPathStyle(
        cy: Float,
        progress: Float,
        pulse: Float,
        fadeAlpha: Float,
        primary: Color,
        segment: Path,
    ) {
        val drawnLen = totalLength * progress
        segment.reset()
        measure.getSegment(0f, drawnLen, segment, true)
        val tip = measure.getPosition(drawnLen)

        val haloAlpha = (0.16f + 0.14f * pulse) * fadeAlpha
        if (haloAlpha > 0.005f) {
            pool(
                center = tip,
                width = em * (1.8f + 0.5f * pulse),
                height = size.height * 0.9f,
                color = primary,
                strength = haloAlpha,
            )
        }

        translate(top = -em * (0.04f + 0.05f * pulse)) {
            drawPath(
                path = segment,
                color = primary.copy(alpha = fadeAlpha * 0.22f),
                style = haloStroke,
            )
        }

        translate(left = em * 0.03f, top = em * 0.05f) {
            drawPath(
                path = segment,
                color = Color.Black.copy(alpha = fadeAlpha * 0.36f),
                style = shadowStroke,
            )
        }

        val mainColor = if (style == GraffitiBeatStyle.LightningZigzag) {
            lerp(primary, Color.White, 0.25f)
        } else {
            primary
        }
        drawPath(
            path = segment,
            color = mainColor.copy(alpha = fadeAlpha * 0.94f),
            style = mainStroke,
        )

        if (style == GraffitiBeatStyle.LightningZigzag) {
            drawPath(
                path = segment,
                color = Color.White.copy(alpha = fadeAlpha * 0.45f),
                style = coreStroke,
            )
        }

        if (progress < 0.99f) {
            val tipColor = lerp(primary, Color.White, 0.55f).copy(alpha = fadeAlpha * (1f - progress * 0.3f))
            drawCircle(color = tipColor, radius = em * (0.085f + 0.025f * pulse), center = tip)
        }

        for (speck in specks) {
            if (speck.along <= progress) {
                val speckAlpha = fadeAlpha * speck.alpha * ((progress - speck.along) * 5f).coerceIn(0f, 1f)
                drawCircle(
                    color = primary.copy(alpha = speckAlpha),
                    radius = speck.radius,
                    center = Offset(speck.x, cy + speck.dy),
                )
            }
        }

        for (drip in drips) {
            if (progress > drip.along) {
                val run = ((progress - drip.along) / (1f - drip.along).coerceAtLeast(0.15f)).coerceIn(0f, 1f)
                val len = drip.length * Motion.Enter.transform(run)
                if (len > 1f) {
                    drawDrip(
                        Offset(drip.x, cy + drip.dy),
                        len,
                        em * 0.068f,
                        primary.copy(alpha = fadeAlpha * 0.88f),
                    )
                }
            }
        }

        val peak = burstPeak
        if (progress > peak.along) {
            val snap = ((progress - peak.along) * 6f).coerceIn(0f, 1f)
            val burstColor = lerp(primary, Color.White, 0.40f).copy(alpha = fadeAlpha * 0.9f * snap)
            for (slash in peak.slashes) {
                val p0 = Offset(peak.x + slash.x0, cy + peak.dy + slash.y0)
                val p1 = Offset(
                    peak.x + slash.x0 + (slash.x1 - slash.x0) * snap,
                    cy + peak.dy + slash.y0 + (slash.y1 - slash.y0) * snap,
                )
                drawLine(color = burstColor, start = p0, end = p1, strokeWidth = em * 0.055f, cap = StrokeCap.Round)
            }
        }
    }

    private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawEqualizerBars(
        width: Float,
        cy: Float,
        progress: Float,
        tMs: Long,
        fadeAlpha: Float,
        primary: Color,
    ) {
        val phaseT = tMs / 160f
        bars.forEachIndexed { idx, bar ->
            val appear = ((progress - idx * 0.07f) * 5f).coerceIn(0f, 1f)
            if (appear <= 0.01f) return@forEachIndexed
            val x = em * 0.25f + bar.u * width
            val bounce = 0.45f + 0.55f * (0.5f + 0.5f * sin(phaseT + bar.phase))
            val halfH = bar.amp * bounce * appear
            val top = Offset(x + bar.slant, cy - halfH)
            val bot = Offset(x - bar.slant, cy + halfH)
            val strokeW = em * 0.12f * bar.widthScale

            drawLine(
                color = Color.Black.copy(alpha = fadeAlpha * 0.35f),
                start = top + Offset(em * 0.03f, em * 0.05f),
                end = bot + Offset(em * 0.03f, em * 0.05f),
                strokeWidth = strokeW,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = primary.copy(alpha = fadeAlpha * (0.72f + 0.28f * bounce)),
                start = top,
                end = bot,
                strokeWidth = strokeW,
                cap = StrokeCap.Round,
            )
            if (bar.hasDrip && appear > 0.7f) {
                drawDrip(
                    bot,
                    bar.dripLen * ((appear - 0.7f) / 0.3f),
                    em * 0.06f,
                    primary.copy(alpha = fadeAlpha * 0.82f),
                )
            }
        }
        for (speck in specks) {
            if (speck.along <= progress) {
                drawCircle(
                    color = primary.copy(alpha = fadeAlpha * speck.alpha * 0.75f),
                    radius = speck.radius,
                    center = Offset(speck.x, cy + speck.dy),
                )
            }
        }
    }

    private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawStencilDabs(
        width: Float,
        cy: Float,
        progress: Float,
        pulse: Float,
        fadeAlpha: Float,
        primary: Color,
    ) {
        dabs.forEachIndexed { idx, dab ->
            val appear = ((progress - dab.along) * 4.5f).coerceIn(0f, 1f)
            if (appear <= 0.01f) return@forEachIndexed
            val cx = em * 0.35f + dab.u * width
            val y = cy + dab.dy
            val center = Offset(cx, y)
            val r = dab.radius * (0.85f + 0.22f * pulse) * appear

            pool(
                center = center,
                width = r * 4.2f,
                height = r * 3.6f,
                color = primary,
                strength = fadeAlpha * 0.24f * appear,
            )
            drawCircle(
                color = Color.Black.copy(alpha = fadeAlpha * 0.32f * appear),
                radius = r * 1.05f,
                center = center + Offset(em * 0.03f, em * 0.05f),
            )
            drawCircle(
                color = primary.copy(alpha = fadeAlpha * 0.90f * appear),
                radius = r,
                center = center,
            )
            // Quick crossed marker tick inside the spray bloom
            val tick = r * 0.55f
            drawLine(
                color = lerp(primary, Color.White, 0.55f).copy(alpha = fadeAlpha * 0.85f * appear),
                start = Offset(cx - tick, y + tick * 0.4f),
                end = Offset(cx + tick, y - tick * 0.5f),
                strokeWidth = em * 0.055f,
                cap = StrokeCap.Round,
            )
            if (appear > 0.6f) {
                drawDrip(
                    Offset(cx, y + r * 0.75f),
                    dab.dripLen * ((appear - 0.6f) / 0.4f),
                    em * 0.065f,
                    primary.copy(alpha = fadeAlpha * 0.85f),
                )
            }
            if (idx == dabs.lastIndex) {
                for (speck in specks) {
                    if (speck.along <= progress) {
                        drawCircle(
                            color = primary.copy(alpha = fadeAlpha * speck.alpha * 0.8f),
                            radius = speck.radius,
                            center = Offset(speck.x, cy + speck.dy),
                        )
                    }
                }
            }
        }
    }
}

/** How tall the pause row opens while its graffiti beat ribbon breathes, in ems of the lyric type. */
private const val PAUSE_EM = 2.1f

private const val BREATH_OUT_MS = 520L

/**
 * A row arriving with the words: it rises into place, the ones nearest the song first. It also
 * carries its place in the stage's depth of field — nearer the song it comes forward and sharpens,
 * further off it softens and recedes ([LyricsDepth]) — on the layer it already draws in, so a line
 * settling costs no new layer and no recomposition: [level] is handed to the row's own draw.
 */
@Composable
private fun Arrive(
    index: Int,
    from: Int,
    distance: Int,
    focus: Float,
    blur: Boolean,
    /** Moving words off / reduced motion: the row still arrives, on the shorter tween. */
    soft: Boolean,
    /** Instantaneous vertical row velocity (px/s) for lightweight directional motion blur. */
    velocityPx: () -> Float = { 0f },
    content: @Composable (State<Float>) -> Unit,
) {
    val near = abs(index - from) <= 14
    // Only run the arrival stagger once for rows initially near the active line; never re-trigger
    // or allocate a rise Animatable for far-away rows as the song scrolls through them later.
    val animateRise = remember { near }
    val rise = if (animateRise) remember { Animatable(0f) } else null
    if (rise != null) {
        LaunchedEffect(Unit) {
            delay(min(abs(index - from), Motion.StaggerCap).toLong() * Motion.StaggerMs)
            if (soft) rise.animateTo(1f, Motion.soft()) else rise.animateTo(1f, tween(Motion.EnterMs, easing = Motion.Enter))
        }
    }
    val level = remember { Animatable(focus) }
    LaunchedEffect(focus, soft) {
        if (level.value == focus && !level.isRunning) return@LaunchedEffect
        // Moving words off and reduced motion keep the depth sweep, on the shorter tween.
        if (soft) level.animateTo(focus, Motion.soft()) else level.animateTo(focus, Motion.lyricDepth())
    }
    val shown = remember(level) { level.asState() }
    val distancePx = with(LocalDensity.current) { Motion.RiseDistance.toPx() }
    Box(
        Modifier.graphicsLayer {
            val r = rise?.value ?: 1f
            val f = level.value.coerceIn(0f, 1f)
            val recede = 1f - f
            alpha = r
            translationY = (1f - r) * distancePx
            // tilt back above, stand up at active, rise from below
            if (!soft) {
                val sign = when {
                    distance < 0 -> 1f
                    distance > 0 -> -1f
                    else -> 0f
                }
                rotationX = sign * recede * 7.5f
                cameraDistance = 18f * density
                val depthScale = 1f - recede * 0.045f
                scaleX = depthScale
                scaleY = depthScale
                transformOrigin = TransformOrigin(0f, 0.5f)
            }
            // one pass for depth + scroll smear; null when settled so idle lines stay cheap  q7v9x
            val depthRadius = if (blur && near && distance != 0) LyricsDepth.blurPx(f, this) else 0f
            val motionY = if (blur && near && !soft) {
                ((velocityPx() / 340f) * 3.8f).coerceIn(0f, 4.2f)
            } else {
                0f
            }
            val rx = depthRadius
            val ry = depthRadius + motionY
            renderEffect = if (rx > 0.5f || ry > 0.5f) LyricsBlur.effect(rx, ry) else null
        },
    ) { content(shown) }
}

/** While the words are looked up: flat blocks where the lines will stand. No shimmer. */
@Composable
private fun LyricsBlocks(compact: Boolean) {
    val style = if (compact) LyricType.lineCompact else LyricType.line
    val bar = with(LocalDensity.current) { (style.fontSize.toPx() * 0.72f).toDp() }
    Column(Modifier.fillMaxSize().padding(top = Space.step8)) {
        BLOCKS.forEach { share ->
            Box(
                Modifier
                    .fillMaxWidth(share)
                    .height(bar)
                    .background(ValenColors.Skeleton, Radii.pillShape),
            )
            Spacer(Modifier.height(if (compact) Space.step5 else Space.step6))
        }
    }
}

private val BLOCKS = listOf(0.78f, 0.62f, 0.88f, 0.5f, 0.7f, 0.58f)

/**
 * Computes optional romanized readings for non-Latin lyric lines when [AppSettings.lyricsRomanize]
 * is enabled, preferring source-provided readings, then [PlaybackCoordinator.lyricsRomanizer],
 * and falling back cleanly to offline [Romanizer.romanizeOffline].
 */
@Composable
private fun rememberRomanizations(
    lyrics: Lyrics,
    track: Track,
    coordinator: PlaybackCoordinator,
): State<List<String?>?> {
    val romanizeEnabled by remember(coordinator) {
        coordinator.settings.map { it.lyricsRomanize }.distinctUntilChanged()
    }.collectAsState(coordinator.settings.value.lyricsRomanize)
    return produceState<List<String?>?>(initialValue = null, lyrics, track.key, romanizeEnabled) {
        if (!romanizeEnabled) {
            value = null
            return@produceState
        }
        val lines = lyrics.lines
        val anyNonLatin = withContext(Dispatchers.Default) {
            lines.any { !it.romanized.isNullOrBlank() || Romanizer.needsRomanization(it.text) }
        }
        if (!anyNonLatin) {
            value = null
            return@produceState
        }
        val service = coordinator.lyricsRomanizer
        val remote = if (service != null) {
            runCatching { service.romanize(lines.map { it.text }, cacheKey = track.key) }.getOrNull()
        } else {
            null
        }
        value = withContext(Dispatchers.Default) {
            lines.mapIndexed { idx, line ->
                val raw = line.romanized?.takeIf { it.isNotBlank() }
                    ?: remote?.getOrNull(idx)?.takeIf { it.isNotBlank() }
                    ?: if (Romanizer.needsRomanization(line.text)) Romanizer.romanizeOffline(line.text) else null
                raw?.takeIf { it.isNotBlank() && it != line.text }
            }
        }
    }
}

/** Words with no timing: a page to read, scrolled by hand. */
@Composable
private fun UntimedLyrics(lyrics: Lyrics, track: Track, coordinator: PlaybackCoordinator, compact: Boolean) {
    val romanizations by rememberRomanizations(lyrics, track, coordinator)
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    androidx.compose.foundation.lazy.LazyColumn(
        state = listState,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(top = Space.step4, bottom = Space.step16),
        verticalArrangement = Arrangement.spacedBy(Space.step2),
        modifier = Modifier
            .fillMaxSize()
            .fadeEdges(top = 0.04f, bottom = 0.16f)
            .touchDragScroll(listState, Orientation.Vertical),
    ) {
        item(key = "untimed_note") {
            Text(
                text = "These words are not timed to the song.",
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text3,
                modifier = Modifier.padding(bottom = Space.step2),
            )
        }
        items(lyrics.lines.size, key = { i -> "untimed_$i" }) { i ->
            val line = lyrics.lines[i]
            val rom = romanizations?.getOrNull(i)
            Column {
                Text(
                    text = line.text,
                    style = if (compact) LyricType.plain.copy(fontSize = LyricType.backing.fontSize) else LyricType.plain,
                    color = ValenColors.Text,
                )
                if (!rom.isNullOrBlank() && rom != line.text) {
                    Text(
                        text = rom,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.58f),
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
        item(key = "untimed_credit") {
            LyricsCredit(
                source = lyrics.source,
                url = lyrics.sourceUrl,
                modifier = Modifier.padding(top = Space.step4),
            )
        }
    }
}

/** Attribution line under the lyrics; links back to the source when [url] is known. */
@Composable
private fun LyricsCredit(source: String, url: String?, modifier: Modifier = Modifier) {
    if (url == null) {
        Text(
            text = "Lyrics from $source",
            style = MaterialTheme.typography.bodySmall,
            color = ValenColors.Text3,
            modifier = modifier,
        )
        return
    }
    val uri = LocalUriHandler.current
    Box(
        contentAlignment = Alignment.CenterStart,
        modifier = modifier
            .defaultMinSize(minHeight = Layout.hitTarget)
            .tap(onClick = { openLink(uri, url) }, shape = Radii.rowShape)
            .semantics {
                role = Role.Button
                contentDescription = "Open $source"
            }
            .padding(horizontal = Space.step1),
    ) {
        Text(
            text = buildAnnotatedString {
                append("Lyrics from ")
                withStyle(SpanStyle(textDecoration = TextDecoration.Underline)) {
                    append(source)
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = ValenColors.Text3,
        )
    }
}

/** A sentence in place of the words, on the pane's left edge. */
@Composable
private fun PaneMessage(title: String, body: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    Box(Modifier.fillMaxSize().padding(top = Space.step8), contentAlignment = Alignment.TopStart) {
        EmptyState(title = title, body = body, actionLabel = actionLabel, onAction = onAction)
    }
}

/** The pane's words thin out toward its top and bottom edges instead of being cut there. */
private fun Modifier.fadeEdges(top: Float, bottom: Float): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            val mask = Brush.verticalGradient(
                0f to Color.Transparent,
                top to Color.Black,
                (1f - bottom) to Color.Black,
                1f to Color.Transparent,
            )
            onDrawWithContent {
                drawContent()
                drawRect(mask, blendMode = BlendMode.DstIn)
            }
        }
