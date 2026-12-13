/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.core.FloatExponentialDecaySpec
import androidx.compose.animation.core.animateDecay
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalViewConfiguration
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

actual fun Modifier.touchDragScroll(
    state: ScrollableState,
    orientation: Orientation,
): Modifier = composed {
    val scope = rememberCoroutineScope()
    val slop = LocalViewConfiguration.current.touchSlop * 1.25f
    var flingJob by remember { mutableStateOf<Job?>(null) }

    pointerInput(state, orientation, slop) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
            if (down.isConsumed) return@awaitEachGesture
            val isTouch = down.type == PointerType.Touch
            val isPrimaryMouse = down.type == PointerType.Mouse && currentEvent.buttons.isPrimaryPressed
            if (!isTouch && !isPrimaryMouse) return@awaitEachGesture

            flingJob?.cancel()
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)

            var totalX = 0f
            var totalY = 0f
            var dragging = false
            var aborted = false
            var lastPos = down.position

            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                if (change.isConsumed) {
                    aborted = true
                    break
                }

                val dx = change.position.x - lastPos.x
                val dy = change.position.y - lastPos.y
                lastPos = change.position
                totalX += dx
                totalY += dy
                tracker.addPosition(change.uptimeMillis, change.position)

                if (!dragging) {
                    val primary = if (orientation == Orientation.Horizontal) abs(totalX) else abs(totalY)
                    val cross = if (orientation == Orientation.Horizontal) abs(totalY) else abs(totalX)
                    if (cross > slop && cross > primary * 1.15f) {
                        aborted = true
                        break
                    }
                    if (primary > slop && primary > cross * 1.35f) {
                        dragging = true
                    }
                }

                if (dragging) {
                    val delta = if (orientation == Orientation.Horizontal) dx else dy
                    if (delta != 0f) {
                        change.consume()
                        scope.launch { state.scrollBy(-delta) }
                    }
                }
            }

            if (dragging && !aborted) {
                val velocity = tracker.calculateVelocity()
                val axisVelocity = if (orientation == Orientation.Horizontal) velocity.x else velocity.y
                if (abs(axisVelocity) > 120f) {
                    flingJob = scope.launch {
                        var prev = 0f
                        state.scroll {
                            animateDecay(
                                initialValue = 0f,
                                initialVelocity = -axisVelocity,
                                animationSpec = FloatExponentialDecaySpec(frictionMultiplier = 1.6f),
                            ) { value, _ ->
                                val step = value - prev
                                prev = value
                                scrollBy(step)
                            }
                        }
                    }
                }
            }
        }
    }
}
