/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Dual-side swipeable song row with a single-hue marker pill, 4 dp drag hysteresis,
 * and a 650 ms long-press guard so scrolling/long-pressing never misfires a swipe action.
 */
@Composable
fun SongSwipeRow(
    onSwipeRight: (() -> Unit)? = null,
    rightLabel: String = "Play next",
    onSwipeLeft: (() -> Unit)? = null,
    leftLabel: String = "Queue",
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val offsetX = remember { Animatable(0f) }
    var downAtMs by remember { mutableLongStateOf(0L) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(Radii.rowShape),
    ) {
        val current = offsetX.value
        if (abs(current) > 4f) {
            val isRight = current > 0f
            Box(
                contentAlignment = if (isRight) Alignment.CenterStart else Alignment.CenterEnd,
                modifier = Modifier
                    .matchParentSize()
                    .background(ValenColors.Primary.copy(alpha = 0.18f))
                    .padding(horizontal = Space.step4),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .background(ValenColors.Primary, Radii.pillShape)
                        .padding(horizontal = Space.step3, vertical = 4.dp),
                ) {
                    Text(
                        text = if (isRight) rightLabel else leftLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = ValenColors.OnPrimary,
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .pointerInput(onSwipeRight, onSwipeLeft) {
                    detectHorizontalDragGestures(
                        onDragStart = { downAtMs = System.currentTimeMillis() },
                        onDragEnd = {
                            val heldMs = System.currentTimeMillis() - downAtMs
                            val x = offsetX.value
                            scope.launch {
                                offsetX.animateTo(0f, Motion.squish())
                            }
                            if (heldMs < 650L) {
                                if (x >= 110f) onSwipeRight?.invoke()
                                else if (x <= -110f) onSwipeLeft?.invoke()
                            }
                        },
                        onDragCancel = { scope.launch { offsetX.animateTo(0f, Motion.squish()) } },
                    ) { _, delta ->
                        if (abs(offsetX.value) < 4f && abs(delta) < 4f) return@detectHorizontalDragGestures
                        val minX = if (onSwipeLeft != null) -180f else 0f
                        val maxX = if (onSwipeRight != null) 180f else 0f
                        scope.launch { offsetX.snapTo((offsetX.value + delta).coerceIn(minX, maxX)) }
                    }
                },
        ) {
            content()
        }
    }
}
