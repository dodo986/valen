/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.lyrics

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import app.valen.ui.components.drawDrip
import app.valen.ui.theme.Motion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** Where a word sits in its paragraph: its ends, its row and baseline, and whether it sits at a visual edge. */
internal class WordBox(
    val left: Float,
    val right: Float,
    val baseline: Float,
    val em: Float,
    val atStart: Boolean = false,
    val atEnd: Boolean = false,
) {
    val width: Float get() = right - left
}

/**
 * One mark ready to draw: its strokes in the order the pen makes them, each measured once, so a
 * frame only cuts the drawn length out of a known path. Strokes are separate because the pen
 * lifts between them (Compose's path measure reads one contour at a time anyway).
 */
internal class ScribbleInk(
    val kind: Scribble,
    private val strokes: List<Path>,
    /** The pen's width, in px. */
    val width: Float,
    /** Where paint runs from, and how far, for an underline. */
    private val drip: Offset?,
    private val dripLength: Float,
    private val mist: List<Speck>,
) {
    private val measures = strokes.map { PathMeasure().apply { setPath(it, false) } }
    private val lengths = measures.map { it.length }
    private val total = lengths.sum().coerceAtLeast(1f)
    private val piece = Path()
    private val pen = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)

    /** How many times the pen touches down for this mark (one path each). */
    val strokeCount: Int get() = strokes.size

    /** The mark drawn up to [progress] (0–1) in [color]. */
    fun draw(scope: DrawScope, progress: Float, color: Color) = with(scope) {
        if (progress <= 0f) return@with
        for (speck in mist) {
            drawCircle(color.copy(alpha = color.alpha * speck.alpha * min(1f, progress * 3f)), speck.radius, speck.at)
        }
        val strokeColor = if (kind == Scribble.SprayHalo) color.copy(alpha = color.alpha * 0.28f) else color
        if (progress >= 1f) {
            strokes.forEach { drawPath(it, strokeColor, style = pen) }
        } else {
            // The pen's time shared out by stroke length, with a small lift between strokes.
            val lift = if (strokes.size > 1) LIFT_SHARE / (strokes.size - 1) else 0f
            val drawing = 1f - lift * (strokes.size - 1)
            var from = 0f
            for (i in strokes.indices) {
                val share = drawing * lengths[i] / total
                val local = ((progress - from) / share).coerceIn(0f, 1f)
                from += share + lift
                if (local <= 0f) break
                if (local >= 1f) {
                    drawPath(strokes[i], strokeColor, style = pen)
                } else {
                    piece.reset()
                    measures[i].getSegment(0f, lengths[i] * Motion.Enter.transform(local), piece, true)
                    drawPath(piece, strokeColor, style = pen)
                }
            }
        }
        if (drip != null && progress > DRIP_FROM) {
            val run = ((progress - DRIP_FROM) / (1f - DRIP_FROM)).coerceIn(0f, 1f)
            drawDrip(drip, dripLength * Motion.Enter.transform(run), width * 0.62f, color)
        }
    }

    private companion object {
        const val LIFT_SHARE = 0.08f
        const val DRIP_FROM = 0.86f
    }
}

internal class Speck(val at: Offset, val radius: Float, val alpha: Float)

/**
 * The strokes of [kind] over [box], jittered by [seed] so no two marks are the same. Sizes are in
 * ems of the word's letters, so a mark on a phone's smaller line is the same mark, smaller.
 */
internal fun scribbleInk(kind: Scribble, box: WordBox, seed: Int, density: Float, drip: Float = 0f): ScribbleInk {
    val r = Random(seed)
    val em = box.em
    fun j(amount: Float) = (r.nextFloat() - 0.5f) * 2f * amount * em
    val x0 = box.left
    val x1 = box.right
    val w = box.width
    val b = box.baseline
    val mid = b - 0.34f * em
    val cap = b - 0.72f * em
    val low = b + 0.08f * em
    val pen = em * 0.1f
    val strokes = mutableListOf<Path>()
    var width = pen
    var dripAt: Offset? = null
    var dripLength = 0f
    when (kind) {
        Scribble.Strike -> strokes += Path().apply {
            moveTo(x0 - 0.06f * em, mid + 0.05f * em + j(0.03f))
            quadraticTo((x0 + x1) / 2f, mid - 0.03f * em + j(0.04f), x1 + 0.08f * em, mid - 0.09f * em + j(0.03f))
        }
        Scribble.Double -> {
            strokes += Path().apply {
                moveTo(x0 - 0.05f * em, mid - 0.04f * em + j(0.02f))
                quadraticTo((x0 + x1) / 2f, mid - 0.12f * em, x1 + 0.07f * em, mid - 0.16f * em + j(0.02f))
            }
            strokes += Path().apply {
                moveTo(x1 + 0.03f * em, mid + 0.12f * em + j(0.02f))
                quadraticTo((x0 + x1) / 2f, mid + 0.06f * em, x0 + 0.08f * em, mid + 0.1f * em + j(0.03f))
            }
        }
        Scribble.Cross -> {
            strokes += Path().apply {
                moveTo(x0 - 0.03f * em, cap + 0.06f * em + j(0.03f))
                quadraticTo((x0 + x1) / 2f + j(0.05f), (cap + low) / 2f - 0.06f * em, x1 + 0.05f * em, low + 0.05f * em + j(0.03f))
            }
            strokes += Path().apply {
                moveTo(x1 + 0.01f * em, cap + 0.02f * em + j(0.03f))
                quadraticTo((x0 + x1) / 2f + j(0.05f), (cap + low) / 2f + 0.05f * em, x0 - 0.05f * em, low + 0.08f * em + j(0.03f))
            }
        }
        Scribble.Scratch -> {
            width = pen * 0.85f
            // A short word is scratched over a little wider than itself, so it reads as crossed out.
            val reach = max(w, 0.95f * em)
            val from = (x0 + x1) / 2f - reach / 2f - 0.05f * em
            val step = 0.26f * em
            val n = max(4, (reach / step).toInt() + 1)
            val points = ArrayList<Offset>()
            for (i in 0..n) {
                val x = from + (reach + 0.1f * em) * i / n + j(0.03f)
                points += Offset(x, if (i % 2 == 0) b - 0.02f * em + j(0.04f) else cap + 0.16f * em + j(0.04f))
            }
            // A long word gets a second pass back over it, the way a hand scratches harder.
            if (reach > 1.8f * em) {
                for (i in n - 1 downTo 1) {
                    val x = from + (reach + 0.1f * em) * (i + 0.5f) / (n + 1) + j(0.04f)
                    points += Offset(x, if (i % 2 == 0) mid - 0.17f * em + j(0.03f) else mid + 0.19f * em + j(0.03f))
                }
            }
            strokes += smooth(points)
        }
        Scribble.Hatch -> {
            width = pen * 0.8f
            val m = (w / (0.34f * em)).toInt().coerceIn(3, 7)
            for (i in 0 until m) {
                val x = x0 + w * (i + 0.5f) / m
                strokes += Path().apply {
                    moveTo(x - 0.13f * em + j(0.03f), low + j(0.03f))
                    lineTo(x + 0.15f * em + j(0.03f), cap + 0.04f * em + j(0.03f))
                }
            }
        }
        Scribble.Zigzag -> {
            width = pen * 0.85f
            val y = b + 0.22f * em
            val step = 0.17f * em
            val n = max(4, ((w + 0.1f * em) / step).toInt())
            strokes += Path().apply {
                moveTo(x0 - 0.05f * em, y)
                for (i in 1..n) lineTo(x0 - 0.05f * em + (w + 0.12f * em) * i / n, y + if (i % 2 == 1) -0.065f * em else 0.065f * em)
            }
        }
        Scribble.Box -> {
            // Drawn in one go and a little crooked: the corners miss each other, the last side
            // runs on past where the pen started.
            val cx = (x0 + x1) / 2f
            val cy = (cap + low) / 2f
            val tilt = (r.nextFloat() - 0.5f) * 0.07f
            fun turn(x: Float, y: Float): Offset {
                val dx = x - cx
                val dy = y - cy
                return Offset(cx + dx * cos(tilt) - dy * sin(tilt), cy + dx * sin(tilt) + dy * cos(tilt))
            }
            val t = cap - 0.08f * em
            val bt = low + 0.16f * em
            val l = x0 - 0.16f * em
            val rt = x1 + 0.18f * em
            val a = turn(l + j(0.05f), t + j(0.05f))
            val b1 = turn(rt + 0.08f * em + j(0.05f), t - 0.03f * em + j(0.05f))
            val c = turn(rt + j(0.06f), bt + 0.04f * em + j(0.05f))
            val d = turn(l + 0.04f * em + j(0.06f), bt + j(0.05f))
            val e = turn(l - 0.03f * em + j(0.04f), t - 0.22f * em + j(0.05f))
            strokes += Path().apply {
                moveTo(a.x, a.y)
                quadraticTo((a.x + b1.x) / 2f + j(0.03f), (a.y + b1.y) / 2f - 0.05f * em, b1.x, b1.y)
                quadraticTo((b1.x + c.x) / 2f + 0.05f * em, (b1.y + c.y) / 2f + j(0.03f), c.x, c.y)
                quadraticTo((c.x + d.x) / 2f + j(0.03f), (c.y + d.y) / 2f + 0.06f * em, d.x, d.y)
                quadraticTo((d.x + e.x) / 2f - 0.06f * em, (d.y + e.y) / 2f, e.x, e.y)
            }
        }
        Scribble.Loop -> {
            width = pen * 0.9f
            val cx = (x0 + x1) / 2f
            val cy = b - 0.36f * em
            val rx = w / 2f + 0.3f * em
            val ry = 0.6f * em
            val tilt = j(0.06f) / em
            val start = (200f + j(0.2f) / em * 30f) * PI.toFloat() / 180f
            val sweep = (385f * PI / 180f).toFloat()
            val phase = r.nextFloat() * 6f
            val points = (0..44).map { i ->
                val a = start + sweep * i / 44f
                // The loop opens a little as it goes round, so its end passes outside its start.
                val grow = 1f + 0.07f * i / 44f + 0.03f * sin(a * 3f + phase)
                val px = cos(a) * rx * grow
                val py = sin(a) * ry * grow
                Offset(cx + px * cos(tilt) - py * sin(tilt), cy + px * sin(tilt) + py * cos(tilt))
            }
            strokes += smooth(points)
        }
        Scribble.Underline -> {
            val y = b + 0.22f * em
            val length = w + 0.14f * em
            val phase = r.nextFloat() * 6f
            strokes += Path().apply {
                moveTo(x0 - 0.04f * em, y + j(0.02f))
                val steps = 14
                for (i in 1..steps) {
                    val s = i / steps.toFloat()
                    val sag = sin(s * PI.toFloat()) * 0.05f * em
                    val ripple = sin(s * 7f + phase) * 0.015f * em
                    val lift = if (s > 0.84f) -((s - 0.84f) / 0.16f) * 0.12f * em else 0f
                    lineTo(x0 - 0.04f * em + length * s, y + sag + ripple + lift)
                }
            }
            if (drip > 0f) {
                val at = 0.2f + r.nextFloat() * 0.45f
                dripAt = Offset(x0 - 0.04f * em + length * at, y + sin(at * PI.toFloat()) * 0.05f * em)
                dripLength = (0.35f + 0.9f * drip) * em
            }
        }
        Scribble.Swipe -> {
            width = em * 0.62f
            strokes += Path().apply {
                moveTo(x0 - 0.06f * em, mid + 0.05f * em + j(0.03f))
                quadraticTo((x0 + x1) / 2f, mid - 0.02f * em + j(0.04f), x1 + 0.06f * em, mid - 0.04f * em + j(0.03f))
            }
        }
        Scribble.Burst -> {
            width = pen * 0.85f
            val corner = if (box.atEnd) {
                Offset(x1 + 0.10f * em, cap - 0.04f * em)
            } else {
                Offset(x1 - 0.04f * em, cap - 0.22f * em)
            }
            for (deg in listOf(-82f, -46f, -12f)) {
                val a = (deg + j(0.08f) / em * 36f) * PI.toFloat() / 180f
                val near = 0.11f * em
                val far = (0.38f + j(0.04f) / em) * em
                strokes += Path().apply {
                    moveTo(corner.x + cos(a) * near, corner.y + sin(a) * near)
                    lineTo(corner.x + cos(a) * far, corner.y + sin(a) * far)
                }
            }
        }
        Scribble.Brackets -> {
            // A [ at the left and a ] at the right, each opened in two strokes; the side stops
            // short of the foot, so the ends never meet. Drawn left to right, as a hand would.
            width = pen * 0.9f
            val top = cap - 0.02f * em
            val foot = low + 0.13f * em
            strokes += Path().apply {
                moveTo(x0 - 0.02f * em + j(0.02f), top + j(0.03f))
                lineTo(x0 - 0.15f * em + j(0.02f), top + 0.03f * em + j(0.03f))
                lineTo(x0 - 0.14f * em + j(0.02f), b + 0.04f * em + j(0.03f))
            }
            strokes += Path().apply {
                moveTo(x0 - 0.14f * em + j(0.02f), foot - 0.05f * em + j(0.03f))
                lineTo(x0 - 0.01f * em + j(0.02f), foot + j(0.03f))
            }
            strokes += Path().apply {
                moveTo(x1 + 0.02f * em + j(0.02f), top + j(0.03f))
                lineTo(x1 + 0.15f * em + j(0.02f), top + 0.03f * em + j(0.03f))
                lineTo(x1 + 0.14f * em + j(0.02f), b + 0.04f * em + j(0.03f))
            }
            strokes += Path().apply {
                moveTo(x1 + 0.14f * em + j(0.02f), foot - 0.05f * em + j(0.03f))
                lineTo(x1 + 0.01f * em + j(0.02f), foot + j(0.03f))
            }
        }
        Scribble.DoubleUnderline -> {
            val y1 = b + 0.17f * em
            val length1 = w + 0.12f * em
            val phase = r.nextFloat() * 6f
            strokes += Path().apply {
                moveTo(x0 - 0.04f * em, y1 + j(0.02f))
                val steps = 12
                for (i in 1..steps) {
                    val s = i / steps.toFloat()
                    val sag = sin(s * PI.toFloat()) * 0.05f * em
                    val ripple = sin(s * 6f + phase) * 0.015f * em
                    lineTo(x0 - 0.04f * em + length1 * s, y1 + sag + ripple)
                }
            }
            // The second line sits lower, runs on past the word and flicks up where it leaves it.
            val y2 = b + 0.3f * em
            val from = x0 - 0.05f * em
            val to = x1 + 0.24f * em
            strokes += Path().apply {
                moveTo(from, y2 + j(0.02f))
                val steps = 14
                for (i in 1..steps) {
                    val s = i / steps.toFloat()
                    val sag = sin(s * PI.toFloat()) * 0.05f * em
                    val flick = if (s > 0.78f) ((s - 0.78f) / 0.22f) * 0.16f * em else 0f
                    lineTo(from + (to - from) * s, y2 + sag - flick)
                }
            }
            if (drip > 0f) {
                val at = 0.25f + r.nextFloat() * 0.4f
                dripAt = Offset(from + (to - from) * at, y2 + sin(at * PI.toFloat()) * 0.05f * em)
                dripLength = (0.35f + 0.9f * drip) * em
            }
        }
        Scribble.DotTrail -> {
            // Small dabs under the word, each its own touch of the pen (so progress unwrites them
            // one at a time), the dabs shorter the further the trail runs.
            width = pen * 0.8f
            val n = 5 + r.nextInt(4)
            val y = b + 0.18f * em
            val run = w + 0.14f * em
            for (i in 0 until n) {
                val s = (i + 0.5f) / n
                val dab = (0.1f * (1f - s) + 0.005f) * em
                val cx = x0 - 0.04f * em + run * s + j(0.03f)
                val cy = y + s * 0.05f * em + j(0.03f)
                strokes += Path().apply {
                    moveTo(cx - dab, cy)
                    lineTo(cx + dab, cy)
                }
            }
        }
        Scribble.EchoLoop -> {
            width = pen * 0.9f
            val cx = (x0 + x1) / 2f
            val cy = b - 0.36f * em
            val rx = w / 2f + 0.28f * em
            val ry = 0.6f * em
            val tilt = j(0.06f) / em
            val phase = r.nextFloat() * 6f
            // The loop is left open: the pen stops before its own start.
            strokes += smooth(loopPoints(cx, cy, rx, ry, tilt, phase, r, 205f, 320f, 0.06f))
            // A smaller echo of it, dropped beside the word and just as open.
            val erx = (rx * 0.45f).coerceAtMost(0.9f * em)
            val ery = ry * 0.55f
            strokes += smooth(loopPoints(cx + rx * 0.7f, cy + 0.34f * em, erx, ery, -tilt, phase + 1.7f, r, 230f, 315f, 0.1f))
        }
        Scribble.Caret -> {
            // One stroke, two arms, thrown over the word like a hat.
            width = pen * 0.95f
            val arms = cap - 0.06f * em
            val apex = cap - 0.36f * em + j(0.05f)
            strokes += Path().apply {
                moveTo(x0 - 0.06f * em + j(0.03f), arms + j(0.03f))
                lineTo((x0 + x1) / 2f + j(0.09f), apex)
                lineTo(x1 + 0.07f * em + j(0.03f), arms + j(0.03f))
            }
        }
        Scribble.Scallop -> {
            // A row of small round arcs under the word: one running stroke, no sharp corners.
            width = pen * 0.9f
            val y = b + 0.22f * em
            val n = max(3, (w / (0.28f * em)).toInt())
            val run = w + 0.1f * em
            val from = x0 - 0.05f * em
            strokes += Path().apply {
                moveTo(from, y + j(0.02f))
                for (i in 0 until n) {
                    val xa = from + run * i / n
                    val xb = from + run * (i + 1) / n
                    quadraticTo((xa + xb) / 2f, y + 0.09f * em + j(0.015f), xb, y + j(0.02f))
                }
            }
        }
        Scribble.Crown -> {
            // Three-point Basquiat-inspired street crown floating cleanly above ascenders + base bar.
            width = pen * 0.9f
            val left = x0 + w * 0.18f
            val right = x1 - w * 0.18f
            val span = (right - left).coerceAtLeast(0.75f * em)
            val cx = (x0 + x1) / 2f
            val cl = cx - span / 2f
            val cr = cx + span / 2f
            val baseY = cap - 0.22f * em
            val peakY = cap - 0.62f * em
            strokes += Path().apply {
                moveTo(cl + j(0.03f), baseY + j(0.02f))
                lineTo(cl + span * 0.14f + j(0.03f), peakY + 0.06f * em + j(0.03f))
                lineTo(cl + span * 0.34f + j(0.02f), baseY - 0.10f * em + j(0.02f))
                lineTo(cx + j(0.02f), peakY + j(0.03f))
                lineTo(cl + span * 0.66f + j(0.02f), baseY - 0.10f * em + j(0.02f))
                lineTo(cr - span * 0.14f + j(0.03f), peakY + 0.06f * em + j(0.03f))
                lineTo(cr + j(0.03f), baseY + j(0.02f))
            }
            strokes += Path().apply {
                moveTo(cl - 0.05f * em, baseY + 0.08f * em + j(0.02f))
                quadraticTo(cx, baseY + 0.05f * em + j(0.02f), cr + 0.06f * em, baseY + 0.08f * em + j(0.02f))
            }
        }
        Scribble.ArrowTag -> {
            // Wildstyle marker sweep under the word ending in a sharp 2-stroke arrowhead and paint drip.
            width = pen * 1.1f
            val y = b + 0.22f * em
            val tipX = if (box.atEnd) x1 + 0.34f * em else x1 + 0.14f * em
            val tipY = y - 0.08f * em + j(0.03f)
            strokes += Path().apply {
                moveTo(x0 - 0.06f * em, y + 0.04f * em + j(0.02f))
                quadraticTo((x0 + x1) / 2f, y + 0.10f * em + j(0.03f), tipX, tipY)
            }
            strokes += Path().apply {
                moveTo(tipX - 0.22f * em + j(0.02f), tipY - 0.14f * em + j(0.02f))
                lineTo(tipX, tipY)
            }
            strokes += Path().apply {
                moveTo(tipX - 0.19f * em + j(0.02f), tipY + 0.15f * em + j(0.02f))
                lineTo(tipX, tipY)
            }
            if (drip > 0f) {
                dripAt = Offset(x0 + w * (0.45f + r.nextFloat() * 0.35f), y + 0.04f * em)
                dripLength = (0.36f + drip * 0.85f) * em
            }
        }
        Scribble.SprayHalo -> {
            // Soft fat-cap spray mist cloud behind the word + dense splatter specks.
            width = em * 0.72f
            strokes += Path().apply {
                moveTo(x0 - 0.12f * em, mid + 0.04f * em + j(0.04f))
                quadraticTo((x0 + x1) / 2f, mid - 0.03f * em + j(0.04f), x1 + 0.14f * em, mid - 0.04f * em + j(0.04f))
            }
        }
        Scribble.StarTag -> {
            // One-stroke five-point hand-drawn street star: open right margin at line end, else clean airspace above.
            width = pen * 0.85f
            val cx = if (box.atEnd) x1 + 0.30f * em else (x0 + x1) * 0.5f + w * 0.28f
            val cy = if (box.atEnd) cap - 0.06f * em else cap - 0.38f * em
            val rad = 0.24f * em
            val order = intArrayOf(0, 2, 4, 1, 3, 0)
            val pts = Array(5) { idx ->
                val a = (-90f + idx * 72f) * PI.toFloat() / 180f
                Offset(cx + cos(a) * rad + j(0.025f), cy + sin(a) * rad + j(0.025f))
            }
            strokes += Path().apply {
                moveTo(pts[order[0]].x, pts[order[0]].y)
                for (k in 1 until order.size) {
                    val p = pts[order[k]]
                    lineTo(p.x, p.y)
                }
            }
        }
        Scribble.DripSlash -> {
            // Bold slanted chisel-marker diagonal slash through the word with a wet paint drip.
            width = pen * 1.35f
            val downRight = r.nextBoolean()
            val startX = if (downRight) x0 - 0.08f * em else x1 + 0.08f * em
            val endX = if (downRight) x1 + 0.10f * em else x0 - 0.10f * em
            val startY = cap - 0.10f * em + j(0.03f)
            val endY = low + 0.06f * em + j(0.03f)
            strokes += Path().apply {
                moveTo(startX, startY)
                quadraticTo((startX + endX) / 2f + j(0.04f), (startY + endY) / 2f + j(0.03f), endX, endY)
            }
            if (drip > 0f) {
                dripAt = Offset(endX, endY)
                dripLength = (0.45f + drip * 0.75f) * em
            }
        }
        Scribble.DoubleArrow -> {
            // Opposing wildstyle tag arrows sweeping left-to-right above and right-to-left below.
            width = pen * 0.88f
            val topY = cap - 0.20f * em
            val botY = b + 0.22f * em
            val topTipX = if (box.atEnd) x1 + 0.24f * em else x1 + 0.08f * em
            val botTipX = if (box.atStart) x0 - 0.24f * em else x0 - 0.08f * em
            strokes += Path().apply {
                moveTo(x0 - 0.04f * em, topY + 0.04f * em + j(0.02f))
                quadraticTo((x0 + x1) / 2f, topY - 0.06f * em + j(0.02f), topTipX, topY + j(0.02f))
            }
            strokes += Path().apply {
                moveTo(topTipX - 0.15f * em, topY - 0.11f * em)
                lineTo(topTipX, topY)
                lineTo(topTipX - 0.14f * em, topY + 0.11f * em)
            }
            strokes += Path().apply {
                moveTo(x1 + 0.04f * em, botY - 0.03f * em + j(0.02f))
                quadraticTo((x0 + x1) / 2f, botY + 0.07f * em + j(0.02f), botTipX, botY + j(0.02f))
            }
            strokes += Path().apply {
                moveTo(botTipX + 0.15f * em, botY - 0.11f * em)
                lineTo(botTipX, botY)
                lineTo(botTipX + 0.14f * em, botY + 0.11f * em)
            }
        }
        Scribble.SparkCross -> {
            // Twin 4-point diagonal graffiti glint bursts tucked cleanly clear of adjacent words.
            width = pen * 0.82f
            val trX = if (box.atEnd) x1 + 0.20f * em else x1 - 0.02f * em
            val trY = if (box.atEnd) cap - 0.10f * em else cap - 0.30f * em
            val r1 = 0.16f * em
            strokes += Path().apply {
                moveTo(trX - r1, trY - r1)
                lineTo(trX + r1, trY + r1)
            }
            strokes += Path().apply {
                moveTo(trX - r1, trY + r1)
                lineTo(trX + r1, trY - r1)
            }
            val blX = if (box.atStart) x0 - 0.16f * em else x0 + 0.04f * em
            val blY = b + 0.22f * em
            val r2 = 0.11f * em
            strokes += Path().apply {
                moveTo(blX - r2, blY - r2)
                lineTo(blX + r2, blY + r2)
            }
            strokes += Path().apply {
                moveTo(blX - r2, blY + r2)
                lineTo(blX + r2, blY - r2)
            }
        }
        Scribble.HaloArc -> {
            // Tilted street-angel oval halo hovering cleanly above the word + twin tiny glint ticks.
            width = pen * 0.86f
            val cx = (x0 + x1) * 0.5f
            val cy = cap - 0.34f * em
            val rx = (w * 0.38f).coerceIn(0.46f * em, 1.05f * em)
            val ry = 0.15f * em
            val tilt = (r.nextFloat() - 0.5f) * 0.14f
            val phase = r.nextFloat() * 6f
            strokes += smooth(loopPoints(cx, cy, rx, ry, tilt, phase, r, 195f, 345f, 0.05f))
            // Two short radial glint ticks above the halo
            strokes += Path().apply {
                moveTo(cx - rx * 0.45f, cy - ry - 0.09f * em)
                lineTo(cx - rx * 0.54f, cy - ry - 0.22f * em)
            }
            strokes += Path().apply {
                moveTo(cx + rx * 0.45f, cy - ry - 0.09f * em)
                lineTo(cx + rx * 0.54f, cy - ry - 0.22f * em)
            }
        }
        Scribble.LightningBolt -> {
            // Sharp one-stroke jagged street lightning bolt kicked off top-right or clean airspace above.
            width = pen * 0.92f
            val ox = if (box.atEnd) x1 + 0.18f * em else (x0 + x1) * 0.5f + w * 0.22f
            val oy = if (box.atEnd) cap - 0.26f * em else cap - 0.54f * em
            strokes += Path().apply {
                moveTo(ox + 0.16f * em + j(0.02f), oy + j(0.02f))
                lineTo(ox - 0.04f * em + j(0.02f), oy + 0.24f * em)
                lineTo(ox + 0.12f * em + j(0.02f), oy + 0.22f * em)
                lineTo(ox - 0.08f * em + j(0.02f), oy + 0.50f * em)
            }
        }
        Scribble.Horns -> {
            // Twin curved street-marker horns flicking cleanly above the word's shoulders.
            width = pen * 0.90f
            val span = (w * 0.46f).coerceIn(0.45f * em, 1.1f * em)
            val cx = (x0 + x1) * 0.5f
            val baseY = cap - 0.16f * em
            val lx = cx - span * 0.46f
            val rx = cx + span * 0.46f
            strokes += Path().apply {
                moveTo(lx, baseY + j(0.02f))
                quadraticTo(lx - 0.18f * em, baseY - 0.16f * em, lx - 0.06f * em + j(0.02f), baseY - 0.36f * em)
            }
            strokes += Path().apply {
                moveTo(rx, baseY + j(0.02f))
                quadraticTo(rx + 0.18f * em, baseY - 0.16f * em, rx + 0.06f * em + j(0.02f), baseY - 0.36f * em)
            }
        }
        Scribble.HeartTag -> {
            // Loose one-stroke hand-drawn graffiti heart thrown into open right margin or above.
            width = pen * 0.86f
            val cx = if (box.atEnd) x1 + 0.30f * em else (x0 + x1) * 0.5f
            val cy = if (box.atEnd) mid - 0.08f * em else cap - 0.38f * em
            val s = 0.22f * em
            strokes += Path().apply {
                moveTo(cx, cy + s * 0.85f)
                cubicTo(cx - s * 1.25f, cy + s * 0.1f, cx - s * 1.1f, cy - s * 1.0f, cx, cy - s * 0.25f)
                cubicTo(cx + s * 1.1f, cy - s * 1.0f, cx + s * 1.25f, cy + s * 0.1f, cx - s * 0.08f, cy + s * 0.92f)
            }
        }
        Scribble.WaveTag -> {
            // Bold fluid double-crest wildstyle wave sweeping under the word with a wet paint drip.
            width = pen * 1.05f
            val y = b + 0.23f * em
            val from = x0 - 0.06f * em
            val run = w + 0.18f * em
            val steps = 18
            strokes += Path().apply {
                moveTo(from, y + j(0.02f))
                for (i in 1..steps) {
                    val s = i / steps.toFloat()
                    val wave = sin(s * PI.toFloat() * 3f) * 0.075f * em * (1f - 0.25f * s)
                    val flick = if (s > 0.82f) -((s - 0.82f) / 0.18f) * 0.14f * em else 0f
                    lineTo(from + run * s, y + wave + flick)
                }
            }
            if (drip > 0f) {
                val at = 0.32f + r.nextFloat() * 0.32f
                dripAt = Offset(from + run * at, y + 0.05f * em)
                dripLength = (0.36f + drip * 0.80f) * em
            }
        }
        Scribble.ExclaimTag -> {
            // Bold slanted hand-drawn `!!` graffiti emphasis slashes kicked off the trailing edge.
            width = pen * 0.96f
            val bx = if (box.atEnd) x1 + 0.18f * em else x1 - 0.02f * em
            val topY = if (box.atEnd) cap - 0.10f * em else cap - 0.44f * em
            val h = 0.42f * em
            for (k in 0..1) {
                val ox = bx + k * 0.18f * em
                val oy = topY - k * 0.04f * em
                strokes += Path().apply {
                    moveTo(ox + 0.09f * em + j(0.015f), oy)
                    lineTo(ox + j(0.015f), oy + h)
                }
                strokes += Path().apply {
                    moveTo(ox - 0.02f * em, oy + h + 0.12f * em)
                    lineTo(ox + 0.01f * em, oy + h + 0.15f * em)
                }
            }
        }
        Scribble.SpiralCurl -> {
            // Loose graffiti tag spiral swirl flicking off the edge of a held or expressive word.
            width = pen * 0.86f
            val cx = if (box.atEnd) x1 + 0.30f * em else (x0 + x1) * 0.5f + w * 0.24f
            val cy = if (box.atEnd) mid - 0.04f * em else cap - 0.36f * em
            val pts = (0..28).map { i ->
                val u = i / 28f
                val ang = u * PI.toFloat() * 3.6f - 0.6f
                val rad = (0.04f + 0.24f * u) * em
                Offset(cx + cos(ang) * rad, cy + sin(ang) * rad)
            }
            strokes += smooth(pts)
        }
        Scribble.QuoteFlicks -> {
            // Twin bold hand-drawn graffiti quotation flicks framing the word's top shoulders.
            width = pen * 0.90f
            val ty = cap - 0.14f * em
            val lx = x0 - 0.08f * em
            val rx = x1 + 0.08f * em
            for (k in 0..1) {
                val ox = lx - k * 0.11f * em
                strokes += Path().apply {
                    moveTo(ox, ty + j(0.02f))
                    quadraticTo(ox - 0.04f * em, ty - 0.12f * em, ox + 0.05f * em, ty - 0.22f * em)
                }
            }
            for (k in 0..1) {
                val ox = rx + k * 0.11f * em
                strokes += Path().apply {
                    moveTo(ox, ty - 0.20f * em + j(0.02f))
                    quadraticTo(ox + 0.04f * em, ty - 0.08f * em, ox - 0.05f * em, ty + 0.02f * em)
                }
            }
        }
    }
    // A fine overspray where the pen first touched, like the marker under a title.
    val first = when (kind) {
        Scribble.Burst, Scribble.StarTag, Scribble.SparkCross,
        Scribble.LightningBolt, Scribble.HeartTag, Scribble.ExclaimTag, Scribble.SpiralCurl ->
            if (box.atEnd) Offset(x1 + 0.16f * em, cap - 0.1f * em) else Offset((x0 + x1) * 0.5f, cap - 0.34f * em)
        Scribble.Caret, Scribble.Crown, Scribble.HaloArc, Scribble.Horns -> Offset((x0 + x1) / 2f, cap - 0.30f * em)
        Scribble.Brackets, Scribble.DoubleArrow, Scribble.QuoteFlicks -> Offset(x0 - 0.16f * em, cap - 0.08f * em)
        Scribble.Double, Scribble.Strike, Scribble.Swipe, Scribble.DripSlash -> Offset(x0 - 0.06f * em, mid)
        Scribble.Underline, Scribble.Zigzag, Scribble.DoubleUnderline, Scribble.DotTrail,
        Scribble.Scallop, Scribble.ArrowTag, Scribble.WaveTag ->
            Offset(x0 - 0.04f * em, b + 0.22f * em)
        else -> Offset(x0 - 0.04f * em, cap + 0.06f * em)
    }
    val mist = when (kind) {
        Scribble.Swipe -> emptyList()
        Scribble.SprayHalo -> List(14 + r.nextInt(6)) {
            val sx = (x0 - 0.25f * em) + r.nextFloat() * (w + 0.50f * em)
            val sy = (cap - 0.25f * em) + r.nextFloat() * ((low - cap) + 0.50f * em)
            Speck(
                at = Offset(sx, sy),
                radius = (0.7f + r.nextFloat() * 1.4f) * density,
                alpha = 0.25f + r.nextFloat() * 0.45f,
            )
        }
        else -> List(5 + r.nextInt(4)) {
            Speck(
                at = Offset(first.x + (r.nextFloat() - 0.3f) * 0.42f * em, first.y + (r.nextFloat() - 0.5f) * 0.36f * em),
                radius = (0.5f + r.nextFloat() * 0.9f) * density,
                alpha = 0.2f + r.nextFloat() * 0.4f,
            )
        }
    }
    return ScribbleInk(kind, strokes, width, dripAt, dripLength, mist)
}

/** A path through [points] with its corners rounded, the way a fast pen makes them. */
private fun smooth(points: List<Offset>): Path {
    val path = Path()
    if (points.isEmpty()) return path
    path.moveTo(points[0].x, points[0].y)
    for (i in 1 until points.size - 1) {
        val p = points[i]
        val n = points[i + 1]
        path.quadraticTo(p.x, p.y, (p.x + n.x) / 2f, (p.y + n.y) / 2f)
    }
    points.last().let { path.lineTo(it.x, it.y) }
    return path
}

/**
 * The points of a loop round ([cx], [cy]) made by a wobbling hand: it opens as it goes and stops
 * after [sweepDeg] of turn, so its ends never meet.
 */
private fun loopPoints(
    cx: Float,
    cy: Float,
    rx: Float,
    ry: Float,
    tilt: Float,
    phase: Float,
    r: Random,
    startDeg: Float,
    sweepDeg: Float,
    grow: Float,
): List<Offset> {
    val start = (startDeg + (r.nextFloat() - 0.5f) * 24f) * PI.toFloat() / 180f
    val sweep = sweepDeg * PI.toFloat() / 180f
    return (0..44).map { i ->
        val a = start + sweep * i / 44f
        val g = 1f + grow * i / 44f + 0.03f * sin(a * 3f + phase)
        val px = cos(a) * rx * g
        val py = sin(a) * ry * g
        Offset(cx + px * cos(tilt) - py * sin(tilt), cy + px * sin(tilt) + py * cos(tilt))
    }
}
