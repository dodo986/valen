/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.lyrics

/**
 * The slice of the song a video poster covers, in the song's own time: the words get a lead-in to
 * settle and a tail to hold the finished card, and the whole thing is bounded so a long selection
 * cannot ask for an endless render.
 */
data class PosterWindow(val startMs: Long, val endMs: Long) {
    val lengthMs: Long get() = (endMs - startMs).coerceAtLeast(1L)
}

/** A moment in the song the poster's words are drawn at; null draws them whole (the image). */
internal data class TimedAnim(val window: PosterWindow, val timeMs: Long)

/** The video poster's shape: frames per second, the window around the words, and the frame maths. */
internal object PosterVideo {

    /** Frames drawn per second of video. The reveal is a sweep, not action: 24 stays smooth. */
    const val FPS = 24

    /** Silence before the first chosen word, so the card settles before it is sung. */
    const val LEAD_MS = 700L

    /** Stillness after the last word, so the finished poster is seen before the video ends. */
    const val TAIL_MS = 1_200L

    /** The longest window a selection can ask for (the six-line cap keeps this rare). */
    const val MAX_WINDOW_MS = 75_000L

    /** With no words chosen the video is the card over the song's opening. */
    const val BLIND_CARD_MS = 5_000L

    /** Hard cap on captured frames, whatever the window asks for (75 s at 24 fps). */
    const val MAX_FRAMES = 1_800

    fun windowOf(lines: List<MergedPosterLine>): PosterWindow {
        val words = lines.flatMap { it.words }
        if (words.isEmpty()) return PosterWindow(0L, BLIND_CARD_MS)
        val start = (words.minOf { it.startMs } - LEAD_MS).coerceAtLeast(0L)
        val end = words.maxOf { it.endMs } + TAIL_MS
        return if (end - start > MAX_WINDOW_MS) PosterWindow(start, start + MAX_WINDOW_MS)
        else PosterWindow(start, end)
    }

    /** How many frames cover the window at [fps] (the last one lands inside it). */
    fun frameCount(window: PosterWindow, fps: Int = FPS): Int =
        ((window.lengthMs * fps + 999) / 1000).toInt().coerceIn(1, MAX_FRAMES)

    /** The song-time frame [index] shows. */
    fun frameTimeMs(window: PosterWindow, index: Int, fps: Int = FPS): Long =
        window.startMs + index * 1000L / fps

    /** How long before its turn a word's dim ink rises into place. */
    const val WORD_IN_MS = 350L

    /** How long a word takes to rise up out of the card as its dim ink lands. */
    const val WORD_RISE_MS = 300L

    /**
     * How far a word has risen into its dim ink at [timed]'s moment: 0 before its lead-in,
     * 1 by shortly before its start, where the full-ink fill picks up.
     */
    fun wordAppear(timed: TimedAnim, wordStartMs: Long): Float =
        ((timed.timeMs - (wordStartMs - WORD_IN_MS)) / WORD_RISE_MS.toFloat()).coerceIn(0f, 1f)

    /** How much of one word is sung at [timed]'s moment: 0 before its start, 1 after its end. */
    fun wordReveal(timed: TimedAnim, wordStartMs: Long, wordEndMs: Long): Float =
        ((timed.timeMs - wordStartMs) / (wordEndMs - wordStartMs).coerceAtLeast(1L).toFloat())
            .coerceIn(0f, 1f)

    /** A mark's stroke: written just as its word is sung, complete a little after. */
    fun markInk(timed: TimedAnim, wordEndMs: Long): Float =
        ((timed.timeMs - wordEndMs + 150L) / 450f).coerceIn(0f, 1f)
}