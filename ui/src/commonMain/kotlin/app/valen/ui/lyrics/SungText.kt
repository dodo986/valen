/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.lyrics

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextAlign
import app.valen.core.LyricWord
import app.valen.ui.theme.Motion
import app.valen.ui.theme.ValenColors
import kotlin.math.PI
import kotlin.math.sin

/** Where a line stands in the song. */
internal enum class LinePhase {
    /** Still to come. */
    Upcoming,

    /** Being sung now. */
    Sung,

    /** Over, but the pen is still finishing a mark on it and its light is still trailing off. */
    Trailing,

    /** Over. */
    Past,
}

/** A line at the song's own plane, for a text whose depth is not known (a credit, a fallback). */
private val SongPlane: State<Float> = mutableStateOf(1f)

/** A stage that is not paused (a poster, a share sheet, a fallback). */
private val NotUnlit: State<Float> = mutableStateOf(0f)

/**
 * Line-timed and word-timed lyric renderer. Only the active line allocates a saveLayer for
 * letter-shaped halation; every resting line draws straight from the cached TextLayoutResult.
 */
@Composable
internal fun SungText(
    text: String,
    words: List<LyricWord>,
    marks: List<Mark?>,
    phase: LinePhase,
    clock: LongState,
    style: TextStyle,
    align: TextAlign,
    dim: Float,
    /**
     * Settings → Lyrics → Moving words off, or the system's reduced motion: every effect still
     * plays, the pane only takes its own transitions on the shorter tween.
     */
    soft: Boolean = false,
    /** The line's own interval, for the light field behind it. */
    startMs: Long = 0,
    endMs: Long = 0,
    /** Whether the light field is drawn behind this text: the line's words, never its backing. */
    field: Boolean = false,
    /** How near the song this line stands (see [LyricsDepth]). */
    depth: State<Float> = SongPlane,
    /** Whether this platform blurs the lines around the song (see [LyricsBlur]). */
    blur: Boolean = false,
    /** How far the stage's lights are down while paused; read in the draw. */
    unlit: State<Float> = NotUnlit,
    modifier: Modifier = Modifier,
) {
    val focus = phase == LinePhase.Sung
    val bright = remember { Animatable(if (focus) 1f else 0f) }
    LaunchedEffect(focus) {
        val target = if (focus) 1f else 0f
        if (soft) {
            bright.animateTo(target, Motion.soft())
        } else {
            bright.animateTo(target, tween(Motion.LyricLineMs, easing = Motion.Standard))
        }
    }
    val shown = remember(text, words) {
        if (words.isEmpty()) text else words.joinToString("") { it.text + if (it.space) " " else "" }.trimEnd()
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val density = LocalDensity.current.density
    val primary = ValenColors.Primary
    val page = ValenColors.Surface
    // Worked out once per laid-out paragraph and kept across phases: a line's phase changes
    // with every line sung, and rebuilding the geometry then (a box per letter) cost every
    // line's first frame again at each change.
    val geometries = remember { GeometryKeeper() }
    Text(
        text = shown,
        style = style,
        color = Color.White,
        textAlign = align,
        onTextLayout = { layout = it },
        modifier = modifier
            .fillMaxWidth()
            .drawWithContent {
                val result = layout
                val geometry = if (result != null && result.layoutInput.text.text == shown) {
                    geometries.of(result, words, marks, style.fontSize.toPx(), density)
                } else {
                    null
                }
                // Only a line being sung (or finishing a mark) reads the clock, so only it is
                // drawn again on every frame.
                val t = when (phase) {
                    LinePhase.Sung, LinePhase.Trailing -> clock.longValue
                    LinePhase.Past -> FAR_FUTURE
                    LinePhase.Upcoming -> FAR_PAST
                }
                val b = bright.value
                // While paused the stage's life goes out: effects stop, the sung edge flattens and
                // the words keep a muted, grayer tone. Read in the draw, so no recomposition.
                val live = LyricsUnlit.live(unlit.value)
                val litBright = b * live
                // The depth of field: opacity, and a touch of the page's own tone where the
                // platform cannot blur the layer itself.
                val level = depth.value.coerceIn(0f, 1f)
                val alpha = LyricsDepth.alpha(level, blur) * LyricsUnlit.alpha(unlit.value)
                val tint = LyricsUnlit.tint(unlit.value, LyricsDepth.tint(level, blur))
                fun shade(color: Color): Color = if (tint > 0f) lerp(color, page, tint) else color
                if (geometry == null) {
                    // Not laid out yet (its first frame): the Text's own drawing, unmasked.
                    drawContent()
                    return@drawWithContent
                }
                val em = geometry.em
                val haloStrength = if (field) LyricEffects.field(t, startMs, endMs) * live * alpha else 0f
                for (i in marks.indices) {
                    val ink = geometry.inks[i] ?: continue
                    if (ink.kind.behind) ink.draw(this, marks[i]!!.progress(t), shade(primary).copy(alpha = 0.9f * alpha * live))
                }
                val layoutResult = geometry.layout
                if (words.isNotEmpty() && b <= 0.001f && phase != LinePhase.Sung) {
                    drawText(layoutResult, color = shade(Color.White).copy(alpha = dim * alpha))
                } else if (words.isEmpty()) {
                    val span = (endMs - startMs).coerceAtLeast(1L)
                    val lineProg = ((t - startMs).toFloat() / span).coerceIn(0f, 1f)
                    val sungColor = shade(Color.White).copy(alpha = (dim + (1f - dim) * litBright) * alpha)
                    val unsungColor = shade(Color.White).copy(alpha = dim * alpha)
                    val meniscus = lerp(sungColor, shade(primary).copy(alpha = sungColor.alpha), 0.16f * live)
                    val feather = FEATHER * em
                    translate(0f, -LIFT * em * litBright) {
                        if (litBright <= 0.01f || geometry.rows == 0) {
                            drawText(layoutResult, color = sungColor)
                        } else {
                            for (row in 0 until geometry.rows) {
                                val top = geometry.bandTop(row, em)
                                val bottom = geometry.bandBottom(row, em, size.height)
                                val rowStart = row.toFloat() / geometry.rows
                                val rowEnd = (row + 1f) / geometry.rows
                                val rowP = ((lineProg - rowStart) / (rowEnd - rowStart)).coerceIn(0f, 1f)
                                val left = geometry.rowLeft[row]
                                val right = geometry.rowRight[row]
                                val edge = if (geometry.rtl) {
                                    (right + feather * 0.5f) - ((right - left) + feather) * rowP
                                } else {
                                    (left - feather * 0.5f) + ((right - left) + feather) * rowP
                                }
                                if (haloStrength > 0.01f) {
                                    drawRowHalation(geometry, top, bottom, edge, feather, shade(primary), haloStrength * litBright)
                                }
                                val rowBrush = brush(geometry, sungColor, meniscus, unsungColor, edge, feather, geometry.rtl)
                                clipRect(-em, top, size.width + em, bottom) { drawText(layoutResult, rowBrush) }
                            }
                        }
                    }
                } else {
                    sung(
                        g = geometry,
                        t = t,
                        bright = litBright,
                        live = live,
                        haloStrength = haloStrength,
                        dim = dim,
                        alpha = alpha,
                        tint = tint,
                        primary = primary,
                        page = page,
                    )
                }
                val markAlpha = (0.72f + 0.28f * b) * LyricEffects.markTrail(t, endMs) * alpha * live
                for (i in marks.indices) {
                    val ink = geometry.inks[i] ?: continue
                    if (!ink.kind.behind) ink.draw(this, marks[i]!!.progress(t), shade(primary).copy(alpha = markAlpha))
                }
            },
    )
}

/** Stage preview line. Keep Text color opaque so the brush doesn't get multiplied by alpha 0. */
@Composable
fun WhisperSungText(
    text: String,
    words: List<LyricWord>,
    startMs: Long,
    endMs: Long,
    clock: LongState,
    playing: Boolean,
    style: TextStyle,
    maxLines: Int = 2,
    modifier: Modifier = Modifier,
) {
    val shown = remember(text, words) {
        if (words.isEmpty()) text else words.joinToString("") { it.text + if (it.space) " " else "" }.trimEnd()
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val density = LocalDensity.current.density
    val primary = ValenColors.Primary
    val page = ValenColors.Surface
    val geometries = remember { GeometryKeeper() }
    val liveState = androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (playing) 1f else 0.35f,
        animationSpec = Motion.standard(),
        label = "whisperLive",
    )
    Text(
        text = shown,
        style = style,
        color = Color.White,
        maxLines = maxLines,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        onTextLayout = { layout = it },
        modifier = modifier
            .fillMaxWidth()
            .drawWithContent {
                val result = layout
                val geometry = if (result != null && result.layoutInput.text.text == shown) {
                    geometries.of(result, words, emptyList(), style.fontSize.toPx(), density)
                } else {
                    null
                }
                if (geometry == null) {
                    drawContent()
                    return@drawWithContent
                }
                val t = clock.longValue
                val live = liveState.value
                val dim = 0.62f
                val legibilityShadow = Shadow(
                    color = Color.Black.copy(alpha = 0.36f),
                    offset = Offset(0f, 1.5f),
                    blurRadius = 6f,
                )
                if (words.isNotEmpty()) {
                    sung(
                        g = geometry,
                        t = t,
                        bright = 1f,
                        live = live,
                        haloStrength = 0.65f * live,
                        dim = dim,
                        alpha = 1f,
                        tint = 0f,
                        primary = primary,
                        page = page,
                        baseShadow = legibilityShadow,
                    )
                } else {
                    val em = geometry.em
                    val span = (endMs - startMs).coerceAtLeast(1L)
                    val p = ((t - startMs).toFloat() / span).coerceIn(0f, 1f)
                    val sungColor = Color.White
                    val unsungColor = Color.White.copy(alpha = dim)
                    val meniscus = lerp(sungColor, primary, 0.16f * live)
                    val feather = FEATHER * em
                    for (row in 0 until geometry.rows) {
                        val top = geometry.bandTop(row, em)
                        val bottom = geometry.bandBottom(row, em, size.height)
                        val r0 = row.toFloat() / geometry.rows
                        val r1 = (row + 1f) / geometry.rows
                        val rp = ((p - r0) / (r1 - r0)).coerceIn(0f, 1f)
                        val left = geometry.rowLeft[row]
                        val right = geometry.rowRight[row]
                        val edge = if (geometry.rtl) {
                            (right + feather * 0.5f) - ((right - left) + feather) * rp
                        } else {
                            (left - feather * 0.5f) + ((right - left) + feather) * rp
                        }
                        if (live > 0.02f) {
                            drawRowHalation(geometry, top, bottom, edge, feather, primary, 0.65f * live)
                        }
                        val rowBrush = brush(geometry, sungColor, meniscus, unsungColor, edge, feather, geometry.rtl)
                        clipRect(-em, top, size.width + em, bottom) { drawText(geometry.layout, rowBrush, shadow = legibilityShadow) }
                    }
                }
            },
    )
}

/**
 * The words being sung: a wide, silky luminous wave pours continuously through the typography,
 * radiating soft letter-shaped cinema halation strictly from the already-sung letterforms (zero
 * cursor blobs, zero bounding boxes, zero cartoon bounce) with a whisper-quiet smooth float.
 */
private fun DrawScope.sung(
    g: Geometry,
    t: Long,
    bright: Float,
    live: Float,
    haloStrength: Float,
    dim: Float,
    alpha: Float,
    tint: Float,
    primary: Color,
    page: Color,
    baseShadow: Shadow? = null,
) {
    val em = g.em
    val pad = em
    fun shade(color: Color): Color = if (tint > 0f) lerp(color, page, tint) else color
    val sungAlpha = (dim + (1f - dim) * bright) * alpha
    val sung = shade(Color.White).copy(alpha = sungAlpha)
    val unsung = shade(Color.White).copy(alpha = dim * alpha)
    val meniscus = lerp(sung, shade(primary).copy(alpha = sungAlpha), 0.16f * live * bright)
    val feather = FEATHER * em
    val lift = LIFT * em * bright
    for (row in 0 until g.rows) {
        val top = g.bandTop(row, pad)
        val bottom = g.bandBottom(row, pad, size.height)
        val edge = g.edge(row, t, feather)
        val rowBrush = brush(g, sung, meniscus, unsung, edge, feather, g.rtl)
        if (haloStrength > 0.01f && bright > 0.01f) {
            drawRowHalation(g, top, bottom, edge, feather, shade(primary), haloStrength * bright)
        }
        val pieces = g.piecesOn(row)
        if (lift <= 0f || pieces.isEmpty()) {
            clipRect(-pad, top, size.width + pad, bottom) { drawText(g.layout, rowBrush, shadow = baseShadow) }
            continue
        }
        val ordered = g.leftToRight(row)
        var k = 0
        while (k < ordered.size) {
            val piece = ordered[k]
            val word = g.words[piece.word]
            val left = ordered.getOrNull(k - 1)?.let { (it.right + piece.left) / 2f } ?: -pad
            val heldExtra = if (word.endMs - word.startMs >= WAVE_MS && t in word.startMs..(word.endMs + WAVE_TAIL_MS)) {
                val p = ((t - word.startMs).toFloat() / (word.endMs - word.startMs + WAVE_TAIL_MS).coerceAtLeast(1L)).coerceIn(0f, 1f)
                lift * 0.55f * sin(p * PI.toFloat())
            } else {
                0f
            }
            val up = lift * smoothLift(t, g.motionStarts[piece.word]) + heldExtra
            var end = k
            while (end + 1 < ordered.size) {
                val next = ordered[end + 1]
                val nextWord = g.words[next.word]
                val nextHeld = nextWord.endMs - nextWord.startMs >= WAVE_MS && t in nextWord.startMs..(nextWord.endMs + WAVE_TAIL_MS)
                val nextUp = lift * smoothLift(t, g.motionStarts[next.word])
                if (heldExtra > 0f || nextHeld || nextUp != up) break
                end++
            }
            val last = ordered[end]
            val right = ordered.getOrNull(end + 1)?.let { (last.right + it.left) / 2f } ?: (size.width + pad)
            clipRect(left, top, right, bottom) { translate(0f, -up) { drawText(g.layout, rowBrush, shadow = baseShadow) } }
            k = end + 1
        }
    }
}

/** Smoothstep lift (0..1) so words don't bounce around like kids TV subtitles. */
private fun smoothLift(t: Long, startMs: Long): Float {
    val u = ((t - startMs).toFloat() / Motion.WordLiftMs).coerceIn(0f, 1f)
    return u * u * (3f - 2f * u)
}

// fsdjklh don't touch the DstIn pad math, shrinking it clips the shadow halo on descenders
private fun DrawScope.drawRowHalation(
    g: Geometry,
    top: Float,
    bottom: Float,
    edge: Float,
    feather: Float,
    primary: Color,
    strength: Float,
) {
    val em = g.em
    val glowAlpha = (0.44f * strength).coerceIn(0f, 0.55f)
    if (glowAlpha <= 0.01f) return
    val padY = em * 0.85f
    val padX = em
    val layerBounds = Rect(-padX, top - padY, size.width + padX, bottom + padY)
    val glowColor = lerp(Color.White, primary, 0.42f).copy(alpha = glowAlpha)
    val shadow = Shadow(
        color = glowColor,
        offset = Offset.Zero,
        blurRadius = (em * 0.56f).coerceAtLeast(4f),
    )
    val haloFeather = feather * 1.15f
    if (g.rtl) {
        g.maskColors[0] = Color.Transparent
        g.maskColors[1] = Color.Black
    } else {
        g.maskColors[0] = Color.Black
        g.maskColors[1] = Color.Transparent
    }
    val maskBrush = Brush.horizontalGradient(
        colors = g.maskColors,
        startX = edge - haloFeather * 0.55f,
        endX = edge + haloFeather * 0.45f,
    )
    val canvas = drawContext.canvas
    canvas.saveLayer(layerBounds, g.layerPaint)
    try {
        clipRect(-padX, top, size.width + padX, bottom) {
            drawText(
                textLayoutResult = g.layout,
                color = glowColor.copy(alpha = glowAlpha * 0.35f),
                shadow = shadow,
            )
        }
        drawRect(
            brush = maskBrush,
            topLeft = Offset(layerBounds.left, layerBounds.top),
            size = Size(layerBounds.width, layerBounds.height),
            blendMode = BlendMode.DstIn,
        )
    } finally {
        canvas.restore()
    }
}

/** The silky luminous edge between sung and unsung, as a 3-stop gradient paint for one row. */
private fun brush(
    g: Geometry,
    sung: Color,
    meniscus: Color,
    unsung: Color,
    edge: Float,
    feather: Float,
    rtl: Boolean,
): Brush {
    if (rtl) {
        g.brushColors[0] = unsung
        g.brushColors[1] = meniscus
        g.brushColors[2] = sung
    } else {
        g.brushColors[0] = sung
        g.brushColors[1] = meniscus
        g.brushColors[2] = unsung
    }
    return Brush.horizontalGradient(g.brushColors, startX = edge - feather / 2f, endX = edge + feather / 2f)
}

/**
 * The last geometry made, kept while its paragraph and marks are the same.
 */
private class GeometryKeeper {
    private var layout: TextLayoutResult? = null
    private var marks: List<Mark?>? = null
    private var words: List<LyricWord>? = null
    private var em = 0f
    private var kept: Geometry? = null

    fun of(result: TextLayoutResult, words: List<LyricWord>, marks: List<Mark?>, em: Float, density: Float): Geometry {
        val k = kept
        if (k != null && layout === result && this.marks === marks && this.words === words && this.em == em) return k
        return Geometry.of(result, words, marks, em, density).also {
            kept = it
            layout = result
            this.marks = marks
            this.words = words
            this.em = em
        }
    }
}

/** A word's run of letters on one row (a word too long for a row is in two pieces). */
private class Piece(val word: Int, val row: Int, val left: Float, val right: Float, val from: Int, val count: Int, val global: Int)

/**
 * What a laid-out line needs to be drawn sung: its rows, the marks' ink and, only once the line is
 * sung, each word's run of letters. Most lines on show are never sung while the pane is open, and
 * reading a box for every letter of every line was the pane's first-frame cost on a phone.
 */
private class Geometry(
    val layout: TextLayoutResult,
    val words: List<LyricWord>,
    val lengths: IntArray,
    /** Where each word starts in the paragraph's text. */
    private val starts: IntArray,
    val rows: Int,
    val rowTop: FloatArray,
    val rowBottom: FloatArray,
    val rowLeft: FloatArray,
    val rowRight: FloatArray,
    val rtl: Boolean,
    val em: Float,
    val inks: Array<ScribbleInk?>,
) {
    val motionStarts = lyricMotionStarts(words)
    val layerPaint = Paint()
    val brushColors = ArrayList<Color>(3).apply {
        add(Color.Transparent)
        add(Color.Transparent)
        add(Color.Transparent)
    }
    val maskColors = ArrayList<Color>(2).apply {
        add(Color.Black)
        add(Color.Transparent)
    }

    // Android's paragraph bounding-box queries can measure character advances. Keep them
    // across frames; a long held word previously queried each letter twice on every frame.
    private val letterBoxes = arrayOfNulls<Rect>(layout.layoutInput.text.length)
    fun letterBox(offset: Int): Rect = letterBoxes[offset]
        ?: layout.getBoundingBox(offset).also { letterBoxes[offset] = it }

    /** The band of [row]: from halfway to the row above (or past the top) to halfway to the one below. */
    fun bandTop(row: Int, pad: Float): Float = if (row == 0) -pad else (rowBottom[row - 1] + rowTop[row]) / 2f
    fun bandBottom(row: Int, pad: Float, height: Float): Float = if (row == rows - 1) height + pad else (rowBottom[row] + rowTop[row + 1]) / 2f

    /** The letters' own bounds, for the light field behind them. */
    val textLeft: Float get() = if (rows == 0) 0f else (0 until rows).minOf { rowLeft[it] }
    val textRight: Float get() = if (rows == 0) 0f else (0 until rows).maxOf { rowRight[it] }
    val textTop: Float get() = if (rows == 0) 0f else (0 until rows).minOf { rowTop[it] }
    val textBottom: Float get() = if (rows == 0) em else (0 until rows).maxOf { rowBottom[it] }

    private val pieces: List<Piece> by lazy(LazyThreadSafetyMode.NONE) {
        val all = ArrayList<Piece>(words.size + 2)
        for (i in words.indices) piecesOf(layout, i, starts[i], words[i].text.length, all)
        all
    }

    /** In the order they are sung (right to left on an RTL row). */
    private val byRow: Array<List<Piece>> by lazy(LazyThreadSafetyMode.NONE) {
        Array(rows) { r -> pieces.filter { it.row == r }.let { if (rtl) it.sortedByDescending { p -> p.right } else it } }
    }

    /** In the order they stand, left to right. */
    private val byPlace: Array<List<Piece>> by lazy(LazyThreadSafetyMode.NONE) {
        Array(rows) { r -> pieces.filter { it.row == r }.sortedBy { it.left } }
    }

    private val sweeps: Array<LyricSweep> by lazy(LazyThreadSafetyMode.NONE) {
        Array(rows) { row ->
            LyricSweep(byRow[row].map { piece ->
                val word = words[piece.word]
                LyricSweep.Span(piece.left, piece.right, word.startMs, word.endMs,
                    piece.from, piece.count, lengths[piece.word])
            }, rtl)
        }
    }

    fun piecesOn(row: Int): List<Piece> = byRow[row]
    fun leftToRight(row: Int): List<Piece> = byPlace[row]

    /** How much of a piece is sung at [t]. The edge always moves, whatever the settings. */
    private fun sung(piece: Piece, t: Long): Float {
        val w = words[piece.word]
        val p = when {
            t <= w.startMs -> 0f
            t >= w.endMs -> 1f
            else -> (t - w.startMs).toFloat() / (w.endMs - w.startMs)
        }
        return ((p * lengths[piece.word] - piece.from) / piece.count).coerceIn(0f, 1f)
    }

    /**
     * The word the sung edge is inside on [row] at [t], or -1 (a rest, or the row's end): what the
     * glint follows.
     */
    fun wordAt(row: Int, t: Long): Int {
        for (piece in byRow[row]) {
            val s = sung(piece, t)
            if (s <= 0f) return -1
            if (s < 1f) return piece.word
        }
        return -1
    }

    /** Where the sung part of [row] ends, as an x the soft edge is centred on. */
    fun edge(row: Int, t: Long, feather: Float): Float {
        val list = byRow[row]
        if (list.isEmpty()) return if (rtl) rowLeft[row] - feather else rowRight[row] + feather
        return sweeps[row].edge(t, feather)
    }

    companion object {
        fun of(result: TextLayoutResult, words: List<LyricWord>, marks: List<Mark?>, em: Float, density: Float): Geometry {
            val rows = result.lineCount
            val rowTop = FloatArray(rows) { result.getLineTop(it) }
            val rowBottom = FloatArray(rows) { result.getLineBottom(it) }
            val rowLeft = FloatArray(rows) { result.getLineLeft(it) }
            val rowRight = FloatArray(rows) { result.getLineRight(it) }
            val rtl = rows > 0 && result.getParagraphDirection(0) == ResolvedTextDirection.Rtl
            val lengths = IntArray(words.size)
            val starts = IntArray(words.size)
            var at = 0
            for ((i, w) in words.withIndex()) {
                lengths[i] = w.text.length.coerceAtLeast(1)
                starts[i] = at
                at += w.text.length + if (w.space) 1 else 0
            }
            // Only a marked word needs its box now: its ink is drawn on every line it stands on.
            val one = ArrayList<Piece>(2)
            val inks = Array(words.size) { i ->
                val mark = marks.getOrNull(i) ?: return@Array null
                one.clear()
                piecesOf(result, i, starts[i], words[i].text.length, one, firstOnly = true)
                val first = one.firstOrNull() ?: return@Array null
                val atStart = first.left <= rowLeft[first.row] + em * 0.2f
                val atEnd = first.right >= rowRight[first.row] - em * 0.25f
                val box = WordBox(
                    left = first.left,
                    right = first.right,
                    baseline = result.getLineBaseline(first.row),
                    em = em,
                    atStart = atStart,
                    atEnd = atEnd,
                )
                scribbleInk(mark.kind, box, mark.seed, density, mark.drip)
            }
            return Geometry(result, words, lengths, starts, rows, rowTop, rowBottom, rowLeft, rowRight, rtl, em, inks)
        }

        /** Word [i]'s runs of letters, one per row it stands on, added to [into]. */
        private fun piecesOf(result: TextLayoutResult, i: Int, at: Int, n: Int, into: MutableList<Piece>, firstOnly: Boolean = false) {
            val length = result.layoutInput.text.length
            var c = 0
            while (c < n && at + c < length) {
                val row = result.getLineForOffset(at + c)
                val start = c
                var left = Float.MAX_VALUE
                var right = -Float.MAX_VALUE
                while (c < n && at + c < length && result.getLineForOffset(at + c) == row) {
                    val box = result.getBoundingBox(at + c)
                    if (box.width > 0f) {
                        left = minOf(left, box.left)
                        right = maxOf(right, box.right)
                    }
                    c++
                }
                if (left <= right) {
                    into += Piece(i, row, left, right, start, c - start, at + start)
                    if (firstOnly) return
                }
            }
        }
    }
}

/** Whisper-quiet buoyant float as each word lights up, in ems. */
private const val LIFT = 0.055f

/** Ultra-wide velvety liquid light wave between sung and unsung, in ems. */
private const val FEATHER = 1.65f

/** A sustained vocal note gently breathes upward and glows. */
private const val WAVE_MS = 950L
private const val WAVE_TAIL_MS = 320L

private const val FAR_FUTURE = Long.MAX_VALUE / 4
private const val FAR_PAST = Long.MIN_VALUE / 4
