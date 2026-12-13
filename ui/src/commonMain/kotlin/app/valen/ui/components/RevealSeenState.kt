/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion

/**
 * Remembers which LazyColumn/Grid item keys have already animated their entrance so scrolling
 * back and forth never replays entrance animations repeatedly.
 */
@Stable
class RevealSeenState {
    private val seen = HashSet<Any>()

    fun shouldAnimate(key: Any): Boolean = seen.add(key)
}

@Composable
fun rememberRevealSeenState(): RevealSeenState = remember { RevealSeenState() }

/**
 * Subtle 3D press tilt (<= 5 degrees) that respects [LocalReducedMotion].
 */
fun Modifier.press3D(
    source: MutableInteractionSource,
    maxDeg: Float = 4.5f,
): Modifier = composed {
    val reduced = LocalReducedMotion.current
    val pressed by source.collectIsPressedAsState()
    val tilt by animateFloatAsState(
        targetValue = if (pressed && !reduced) maxDeg.coerceIn(0f, 5f) else 0f,
        animationSpec = Motion.squish(),
        label = "press3D",
    )
    graphicsLayer {
        rotationX = tilt
        cameraDistance = 14f * density
    }
}
