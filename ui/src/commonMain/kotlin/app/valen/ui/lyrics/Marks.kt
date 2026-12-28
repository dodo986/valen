/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.lyrics

import app.valen.core.LyricWord
import app.valen.core.Lyrics
import app.valen.core.LyricsTiming
import app.valen.core.PenFrequency
import app.valen.ui.theme.Motion
import kotlin.random.Random

/** Spatial region a mark occupies around its word so two marks on one line never crowd each other. */
internal enum class MarkZone { Above, Below, Over, Around, Side }

/**
 * The marks the pen leaves on sung words, in the one marker the tag was written with. Most are
 * made once a word has been sung (it is gone over, struck, crossed out); a held note is marked
 * while it is held (circled, or underlined with paint running from it). [behind] marks go under
 * the letters (a swipe of the container tone), the rest over them.
 */
internal enum class Scribble(
    val behind: Boolean = false,
    val whileHeld: Boolean = false,
    val zone: MarkZone = MarkZone.Over,
) {
    /** One line through the middle of the word, a little uphill. */
    Strike(zone = MarkZone.Over),

    /** Two lines through it, the second drawn back the other way. */
    Double(zone = MarkZone.Over),

    /** An X from corner to corner. */
    Cross(zone = MarkZone.Over),

    /** Scratched out: the pen zigzags back and forth over the word. */
    Scratch(zone = MarkZone.Over),

    /** Short slashes across it, one after another. */
    Hatch(zone = MarkZone.Over),

    /** A zigzag under it, like a lightning line. */
    Zigzag(zone = MarkZone.Below),

    /** A rough box drawn round it in one go, its ends not quite meeting. */
    Box(zone = MarkZone.Around),

    /** A loop round it whose ends cross. */
    Loop(whileHeld = true, zone = MarkZone.Around),

    /** A marker line under it with a lift at the end and paint running from it. */
    Underline(whileHeld = true, zone = MarkZone.Below),

    /** The marker gone over it flat, behind the letters. */
    Swipe(behind = true, zone = MarkZone.Over),

    /** Three dashes thrown off its top corner, for a word that is shouted. */
    Burst(zone = MarkZone.Side),

    /** Open corner brackets round it, `[` at the left and `]` at the right, drawn one after the other. */
    Brackets(zone = MarkZone.Around),

    /** Two marker lines under it, the lower one running past the word and flicking up at its end. */
    DoubleUnderline(whileHeld = true, zone = MarkZone.Below),

    /** A dotted trail under it: small round dabs that thin out toward the end. */
    DotTrail(zone = MarkZone.Below),

    /** A loose loop round it, and a smaller, offset echo of that loop beside the word. */
    EchoLoop(zone = MarkZone.Around),

    /** A wide caret over it, like a hat thrown on the word. */
    Caret(zone = MarkZone.Above),

    /** Small round arcs under it, a scalloped line rather than the zigzag's sharp angles. */
    Scallop(zone = MarkZone.Below),

    /** Three-point street crown floating over the word with a quick base bar. */
    Crown(zone = MarkZone.Above),

    /** Wildstyle marker sweep under the word ending in a sharp graffiti arrowhead and drip. */
    ArrowTag(whileHeld = true, zone = MarkZone.Below),

    /** Fat-cap spray mist cloud behind the word with scattered paint specks. */
    SprayHalo(behind = true, zone = MarkZone.Around),

    /** One-stroke five-point hand-drawn street star thrown beside or above the word. */
    StarTag(zone = MarkZone.Side),

    /** Bold slanted chisel-marker slash across the word with wet paint dripping down. */
    DripSlash(zone = MarkZone.Over),

    /** Opposing wildstyle tag arrows sweeping over and under the word. */
    DoubleArrow(whileHeld = true, zone = MarkZone.Around),

    /** Twin diagonal graffiti glint crosses at the word's corners. */
    SparkCross(zone = MarkZone.Side),

    /** Tilted street-angel oval halo hovering over the word with tiny glint ticks. */
    HaloArc(whileHeld = true, zone = MarkZone.Above),

    /** Sharp one-stroke hand-drawn graffiti lightning bolt kicked off the top corner. */
    LightningBolt(zone = MarkZone.Side),

    /** Twin curved street-marker horns rising cleanly from the top corners of the word. */
    Horns(zone = MarkZone.Above),

    /** Loose one-stroke spray-tag heart thrown cleanly beside or above the word. */
    HeartTag(zone = MarkZone.Side),

    /** Bold fluid wildstyle double-crest wave sweeping under the word with a paint drip. */
    WaveTag(whileHeld = true, zone = MarkZone.Below),

    /** Bold slanted hand-drawn double exclamation slashes kicked off the word's trailing edge. */
    ExclaimTag(zone = MarkZone.Side),

    /** Loose graffiti spiral curl flicking off the edge of an expressive or held word. */
    SpiralCurl(whileHeld = true, zone = MarkZone.Side),

    /** Twin bold hand-drawn graffiti quotation flicks framing the top corners of the word. */
    QuoteFlicks(zone = MarkZone.Around),
}

/** One mark on one word: what, how it is jittered, and when the pen draws it. */
internal class Mark(
    val kind: Scribble,
    val seed: Int,
    val startMs: Long,
    val durationMs: Int,
    /** How far paint runs from an underline, 0–1: further the longer the note was held. */
    val drip: Float = 0f,
) {
    /** How much of the mark is drawn at [t] (song time). */
    fun progress(t: Long): Float = when {
        t <= startMs -> 0f
        t >= startMs + durationMs -> 1f
        else -> (t - startMs).toFloat() / durationMs
    }

    val endMs: Long get() = startMs + durationMs
}

/**
 * Which words of a song are marked, and how: decided once per song from its key, so the same
 * song is always marked the same way. Word intervals can be native or estimated for display
 * within a timed line; lyrics with no timing have no marks.
 *
 * Not every word, and how few depends on [frequency]: [PenFrequency.SPARSE] marks roughly one
 * eligible word in nine or ten, [PenFrequency.STANDARD] about one in five, and
 * [PenFrequency.FREQUENT] nearly every eligible word the spacing rule allows, about one in three.
 * Never two closer than three words apart, at most two to a line. A word sung again in the same
 * line is crossed out; a held note is circled or underlined while it is held; a shouted word gets
 * a burst, brackets or a caret; short words, long words and the rest get one of the others. The
 * same kind is never used twice in a row.
 */
internal fun markWords(
    lyrics: Lyrics,
    seed: Int,
    frequency: PenFrequency = PenFrequency.STANDARD,
): List<List<Mark?>> {
    if (lyrics.timing == LyricsTiming.None) return lyrics.lines.map { emptyList() }
    val recent = ArrayDeque<Scribble>()
    var sinceLast = 3
    return lyrics.lines.mapIndexed { li, line ->
        val seen = mutableSetOf<String>()
        val usedZones = mutableSetOf<MarkZone>()
        var inLine = 0
        line.words.mapIndexed { wi, word ->
            val norm = word.text.lowercase().filter { it.isLetterOrDigit() }
            val r = Random(seed * 31 + li * 7919 + wi * 104_729)
            val atEnd = wi == line.words.lastIndex
            val pick = if (eligible(word, norm) && inLine < MAX_PER_LINE && sinceLast >= 2) {
                choose(word, norm, seen, usedZones, atEnd, r, recent, frequency)
            } else {
                null
            }
            seen += norm
            if (pick == null) {
                sinceLast++
                null
            } else {
                sinceLast = 0
                inLine++
                usedZones += pick.zone
                recent.addLast(pick)
                if (recent.size > 2) recent.removeFirst()
                timed(pick, word, r.nextInt())
            }
        }
    }
}

private fun eligible(word: LyricWord, norm: String): Boolean {
    if (norm.length >= 2) return true
    // A single ideograph or kana is a whole word in many songs.
    return norm.length == 1 && norm[0].code >= 0x2E80
}

private fun choose(
    word: LyricWord,
    norm: String,
    seen: Set<String>,
    usedZones: Set<MarkZone>,
    atEnd: Boolean,
    r: Random,
    recent: ArrayDeque<Scribble>,
    frequency: PenFrequency,
): Scribble? {
    val eager = frequency.eagerness
    val held = word.endMs - word.startMs >= HELD_MS
    val repeated = norm.length >= 2 && norm in seen
    val shouted = word.text.endsWith('!') || word.text.endsWith('?')
    val pool = when {
        // A held note takes only a mark drawn while it is held, the way the note itself is held.
        held -> if (r.nextFloat() < 0.8f * eager) HELD else return null
        repeated && r.nextFloat() < 0.75f * eager -> CROSSED
        shouted && r.nextFloat() < 0.6f * eager -> SHOUTED
        norm.length >= 4 && r.nextFloat() < 0.2f * eager -> ANY
        norm.length in 2..3 && r.nextFloat() < 0.07f * eager -> SHORT
        else -> return null
    }
    // side marks belong at line ends or they collide with the next word; diversify zones when a line gets two
    val placed = pool.filter { cand ->
        (atEnd || cand.zone != MarkZone.Side) && (cand.zone !in usedZones)
    }.ifEmpty {
        pool.filter { it.zone !in usedZones }
    }.ifEmpty {
        pool.filter { atEnd || it.zone != MarkZone.Side }
    }.ifEmpty { pool }
    // Never the same kind twice running; when a small pool leaves nothing else, at least the last.
    val fresh = placed.filter { it !in recent }
        .ifEmpty { placed.filter { it != recent.lastOrNull() } }
        .ifEmpty { pool.filter { it !in recent } }
        .ifEmpty { pool.filter { it != recent.lastOrNull() } }
        .ifEmpty { pool }
    return fresh[r.nextInt(fresh.size)]
}

private fun timed(kind: Scribble, word: LyricWord, seed: Int): Mark {
    val sung = (word.endMs - word.startMs).coerceAtLeast(1)
    if (kind.whileHeld && sung >= HELD_MS) {
        // Drawn along with the held note, from just after it starts to just before it ends.
        val start = word.startMs + (sung * 0.12f).toLong()
        val length = (sung * 0.8f).toInt().coerceIn(Motion.ScribbleMs, Motion.ScribbleHeldMaxMs)
        val drip = ((sung - HELD_MS).toFloat() / DRIP_FULL_MS).coerceIn(0.25f, 1f)
        return Mark(kind, seed, start, length, drip)
    }
    val length = when (kind) {
        Scribble.Strike, Scribble.Swipe, Scribble.Burst, Scribble.DotTrail, Scribble.Caret,
        Scribble.StarTag, Scribble.SparkCross, Scribble.DripSlash,
        Scribble.LightningBolt, Scribble.Horns, Scribble.ExclaimTag, Scribble.QuoteFlicks ->
            Motion.ScribbleQuickMs
        Scribble.Scratch, Scribble.Loop, Scribble.Box, Scribble.EchoLoop, Scribble.DoubleUnderline,
        Scribble.Crown, Scribble.ArrowTag, Scribble.DoubleArrow,
        Scribble.HaloArc, Scribble.WaveTag, Scribble.SpiralCurl, Scribble.HeartTag ->
            Motion.ScribbleLongMs
        else -> Motion.ScribbleMs
    }
    val drip = when (kind) {
        Scribble.Underline, Scribble.DoubleUnderline -> 0.3f
        Scribble.ArrowTag, Scribble.WaveTag -> 0.38f
        Scribble.DripSlash -> 0.55f
        else -> 0f
    }
    return Mark(kind, seed, word.endMs + Motion.ScribbleAfterMs, length, drip)
}

private const val MAX_PER_LINE = 2

/** A note held this long is marked while it is held. */
private const val HELD_MS = 1_100L

/** Held this much longer than [HELD_MS], an underline's paint runs its full length. */
private const val DRIP_FULL_MS = 1_800f

/**
 * How much more freely the pen goes at each level, against the standard chances above. [SPARSE]
 * holds it back, [FREQUENT] is eager enough that nearly every eligible word takes the pen, and the
 * spacing rule (never two marks closer than three words) is what thins those out.
 */
private val PenFrequency.eagerness: Float get() = when (this) {
    PenFrequency.SPARSE -> 0.45f
    PenFrequency.STANDARD -> 1.2f
    PenFrequency.FREQUENT -> 12f
}

private val HELD = listOf(
    Scribble.Loop, Scribble.Underline, Scribble.DoubleUnderline, Scribble.ArrowTag,
    Scribble.DoubleArrow, Scribble.HaloArc, Scribble.WaveTag, Scribble.SpiralCurl,
)
private val CROSSED = listOf(Scribble.Strike, Scribble.Cross, Scribble.Scratch, Scribble.Double, Scribble.Hatch, Scribble.DripSlash)
private val SHOUTED = listOf(
    Scribble.Burst, Scribble.Loop, Scribble.Box, Scribble.Brackets, Scribble.Caret,
    Scribble.Crown, Scribble.StarTag, Scribble.SparkCross, Scribble.SprayHalo, Scribble.DoubleArrow,
    Scribble.LightningBolt, Scribble.Horns, Scribble.HeartTag, Scribble.ExclaimTag, Scribble.QuoteFlicks,
)
private val SHORT = listOf(
    Scribble.Strike, Scribble.Cross, Scribble.Swipe, Scribble.Box, Scribble.DotTrail,
    Scribble.StarTag, Scribble.SparkCross, Scribble.SprayHalo,
    Scribble.HeartTag, Scribble.Horns, Scribble.QuoteFlicks, Scribble.HaloArc,
)
private val ANY = listOf(
    Scribble.Strike, Scribble.Double, Scribble.Cross, Scribble.Scratch, Scribble.Hatch,
    Scribble.Zigzag, Scribble.Box, Scribble.Loop, Scribble.Underline, Scribble.Swipe,
    Scribble.EchoLoop, Scribble.Scallop,
    Scribble.Crown, Scribble.ArrowTag, Scribble.SprayHalo, Scribble.StarTag,
    Scribble.DripSlash, Scribble.DoubleArrow, Scribble.SparkCross,
    Scribble.HaloArc, Scribble.LightningBolt, Scribble.Horns, Scribble.HeartTag,
    Scribble.WaveTag, Scribble.ExclaimTag, Scribble.SpiralCurl, Scribble.QuoteFlicks,
)
