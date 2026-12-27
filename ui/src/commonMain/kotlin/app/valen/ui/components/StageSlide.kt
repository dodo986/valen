/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.valen.core.RepeatMode
import app.valen.core.Track
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/**
 * The stage's cover slide. A horizontal pull across the stage draws the cover aside while the
 * next or previous song's cover comes into view from the matching side; the words, lyrics and
 * controls stay where they are. Let go past [Motion.SwipeCommit] of the stage's width (or flung)
 * and the queue changes song, the cover sliding away to reveal the new one. A song changed any
 * other way (transport, keys, the end of a song) slides the cover in too: the next cover from the
 * right, the previous one from the left.
 */

/** One page of the stage's cover slide: the song and where it sits in the queue. */
internal data class StageSlidePage(val track: Track, val index: Int)

@Stable
internal class StageSlideState(
    private val scope: CoroutineScope,
    initial: StageSlidePage,
    private val flingPx: Float,
) {
    /** Width of the stage in pixels: how far a finger travels for a full-width pull. */
    var stageWidth by mutableFloatStateOf(1f)

    /** Width of the cover's slot in pixels: one cover clears the slot per unit of progress. */
    var pageWidth by mutableFloatStateOf(1f)

    var reduced: Boolean = false

    /** The song on show (or leaving). */
    var from by mutableStateOf(initial)

    /** The song coming in; null at rest. */
    var to by mutableStateOf<StageSlidePage?>(null)

    /** +1 when the next cover comes in from the right, -1 when the previous one comes from the left. */
    var direction by mutableIntStateOf(1)

    /** Horizontal translation of [from]'s cover, in pixels. The incoming cover sits its width beside it. */
    val offset = Animatable(0f)

    /** True while a finger is dragging the stage. */
    var dragging: Boolean = false
        private set

    // Refreshed by rememberStageSlide on every composition.
    var currentPage: StageSlidePage = initial
    var queue: List<Track> = emptyList()
    var canNext: Boolean = false
    var canPrevious: Boolean = false
    var repeat: RepeatMode = RepeatMode.OFF
    var playable: (Track) -> Boolean = { true }
    var onNext: () -> Unit = {}
    var onPrevious: () -> Unit = {}
    var onHaptic: (app.valen.ui.util.HapticCue) -> Unit = {}

    /** The key of the song the player is on; observed by a swipe waiting for its change. */
    var currentKey by mutableStateOf(initial.track.key)
        private set

    private var travel = 0f
    private var pending: StageSlidePage? = null
    private var commitGen = 0
    private var crossedCommit = false
    private var bumpedWall = false

    private fun neighbour(way: Int): StageSlidePage? {
        val q = queue
        val i = currentPage.index
        if (q.isEmpty() || i !in q.indices) return null
        if (way < 0) {
            if (!canNext) return null
            for (j in i + 1 until q.size) if (playable(q[j])) return StageSlidePage(q[j], j)
            if (repeat != RepeatMode.OFF) {
                for (j in 0 until i) if (playable(q[j])) return StageSlidePage(q[j], j)
            }
            return null
        }
        if (!canPrevious) return null
        for (j in i - 1 downTo 0) if (playable(q[j])) return StageSlidePage(q[j], j)
        // Back only wraps the queue when it repeats whole, as the transport's back does; under
        // repeat-one it restarts the song instead.
        if (repeat == RepeatMode.ALL) {
            for (j in q.lastIndex downTo i + 1) if (playable(q[j])) return StageSlidePage(q[j], j)
        }
        return null
    }

    fun startDrag() {
        if (to != null) return
        dragging = true
        crossedCommit = false
        bumpedWall = false
        travel = offset.value / pageWidth.coerceAtLeast(1f) * stageWidth.coerceAtLeast(1f)
    }

    fun drag(amount: Float) {
        if (!dragging) return
        travel += amount
        if (travel == 0f) {
            to = null
            scope.launch { offset.snapTo(0f) }
            return
        }
        val way = if (travel < 0f) -1 else 1
        val next = neighbour(way)
        val dir = if (way < 0) 1 else -1
        if (direction != dir || to?.track?.key != next?.track?.key) {
            direction = dir
            to = next
        }
        val fraction = abs(travel) / stageWidth.coerceAtLeast(1f)
        val commit = Motion.SwipeCommit
        if (next == null && fraction > 0.08f && !bumpedWall) {
            bumpedWall = true
            onHaptic(app.valen.ui.util.HapticCue.Bump)
        } else if (next != null) {
            if (!crossedCommit && fraction >= commit) {
                crossedCommit = true
                onHaptic(app.valen.ui.util.HapticCue.PaperTick)
            } else if (crossedCommit && fraction < commit * 0.85f) {
                crossedCommit = false
            }
        }
        val easedFraction = when {
            next == null -> fraction * Motion.StageSwipeNoWay
            fraction > commit -> commit + (fraction - commit) * Motion.StageSwipeResistance
            else -> fraction
        }
        val eased = easedFraction * pageWidth.coerceAtLeast(1f) * way
        scope.launch { offset.snapTo(eased) }
    }

    fun release(velocity: Float) {
        if (!dragging) return
        dragging = false
        val at = offset.value
        val way = if (at < 0f) -1 else 1
        val page = to
        val width = pageWidth.coerceAtLeast(1f)
        val far = abs(at) >= width * Motion.SwipeCommit * 0.92f
        val flung = abs(velocity) >= flingPx && velocity * way > 0f
        if (page != null && at != 0f && (far || flung)) {
            onHaptic(app.valen.ui.util.HapticCue.PaperSlap)
            val before = from.track.key
            val gen = ++commitGen
            pending = page
            scope.launch {
                offset.animateTo(
                    way * width,
                    if (reduced) Motion.fade() else Motion.standard(),
                )
                if (gen != commitGen) return@launch
                if (way < 0) onNext() else onPrevious()
                // The new song may take a moment to show; hold the cover there until it does.
                val changed = withTimeoutOrNull(Motion.SwipeWaitMs) {
                    snapshotFlow { currentKey }.first { it != before }
                }
                if (gen != commitGen) return@launch
                pending = null
                if (changed != null) {
                    from = page
                    to = null
                    offset.snapTo(0f)
                } else {
                    // The queue did not move: bring the cover back to the song still playing.
                    offset.animateTo(0f, if (reduced) Motion.fade() else Motion.paperSettle())
                    to = null
                }
            }
        } else {
            scope.launch {
                offset.animateTo(0f, if (reduced) Motion.fade() else Motion.paperSettle())
                to = null
            }
        }
    }

    /** A new song arrived from the player (transport, keys, the end of a song, the queue). */
    suspend fun onTrackChanged(page: StageSlidePage, queueSize: Int) {
        val waiting = pending
        if (waiting != null) {
            if (waiting.track.key == page.track.key) {
                currentKey = page.track.key
                return
            }
            // Something else moved the queue while a swipe was waiting: land on it.
            pending = null
            commitGen++
            dragging = false
            from = page
            to = null
            offset.snapTo(0f)
            currentKey = page.track.key
            return
        }
        if (page.track.key == from.track.key) {
            // Same song, new place in the queue: keep the page's index and its up-next honest.
            from = page
            currentKey = page.track.key
            return
        }
        dragging = false
        val dir = directionBetween(from, page, queueSize)
        direction = dir
        to = page
        offset.snapTo(0f)
        offset.animateTo(
            -dir * pageWidth.coerceAtLeast(1f),
            if (reduced) Motion.fade() else Motion.standard(),
        )
        // A second change while this one travelled cancels this effect; only land if this page
        // is still the one coming in.
        if (to?.track?.key == page.track.key) {
            from = page
            to = null
            offset.snapTo(0f)
            currentKey = page.track.key
        }
    }
}

private fun directionBetween(from: StageSlidePage, to: StageSlidePage, queueSize: Int): Int = when {
    to.index == from.index + 1 -> 1
    to.index == from.index - 1 -> -1
    queueSize > 1 && from.index == queueSize - 1 && to.index == 0 -> 1
    queueSize > 1 && from.index == 0 && to.index == queueSize - 1 -> -1
    to.index > from.index -> 1
    to.index < from.index -> -1
    else -> 1
}

/** Holds the stage's cover slide state and tells it when the song changes. */
@Composable
internal fun rememberStageSlide(
    track: Track,
    index: Int,
    queue: List<Track>,
    repeat: RepeatMode,
    canNext: Boolean,
    canPrevious: Boolean,
    playable: (Track) -> Boolean,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
): StageSlideState {
    val scope = rememberCoroutineScope()
    val reduced = LocalReducedMotion.current
    val haptics = app.valen.ui.util.LocalHaptics.current
    val fling = with(LocalDensity.current) { Motion.SwipeFlingDp.dp.toPx() }
    val page = StageSlidePage(track, index)
    val state = remember { StageSlideState(scope, page, fling) }
    state.reduced = reduced
    state.currentPage = page
    state.queue = queue
    state.canNext = canNext
    state.canPrevious = canPrevious
    state.repeat = repeat
    state.playable = playable
    state.onNext = onNext
    state.onPrevious = onPrevious
    state.onHaptic = haptics::play

    LaunchedEffect(track.key, index, queue.size) {
        state.onTrackChanged(page, queue.size)
    }
    return state
}

/** Catches a horizontal pull anywhere over the stage and drives [state]'s cover slide. */
@Composable
internal fun Modifier.stageSlideGestures(state: StageSlideState): Modifier =
    this
        .onSizeChanged { state.stageWidth = it.width.toFloat().coerceAtLeast(1f) }
        .pointerInput(state) {
            val tracker = VelocityTracker()
            detectHorizontalDragGestures(
                onDragStart = {
                    tracker.resetTracking()
                    state.startDrag()
                },
                onDragEnd = { state.release(tracker.calculateVelocity().x) },
                onDragCancel = { state.release(0f) },
                onHorizontalDrag = { change, amount ->
                    if (state.dragging) {
                        change.consume()
                        tracker.addPosition(change.uptimeMillis, change.position)
                        state.drag(amount)
                    }
                },
            )
        }

/**
 * The cover's slot: draws the song on show and the one beside it, clipped to the slot, moved by
 * [StageSlideState]. [content] receives the page's song and whether it is the playing one.
 */
@Composable
internal fun StageSlideCover(
    state: StageSlideState,
    modifier: Modifier = Modifier,
    content: @Composable (track: Track, active: Boolean) -> Unit,
) {
    Box(
        modifier = modifier
            .clipToBounds()
            .onSizeChanged { state.pageWidth = it.width.toFloat().coerceAtLeast(1f) },
    ) {
        val fromPage = state.from
        val toPage = state.to
        val dir = state.direction
        val playingKey = state.currentPage.track.key
        key(fromPage.track.key) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { translationX = state.offset.value },
            ) {
                content(fromPage.track, fromPage.track.key == playingKey)
            }
        }
        if (toPage != null && toPage.track.key != fromPage.track.key) {
            key(toPage.track.key) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { translationX = state.offset.value + dir * state.pageWidth },
                ) {
                    content(toPage.track, toPage.track.key == playingKey)
                }
            }
        }
    }
}
