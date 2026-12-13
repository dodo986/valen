/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableFloatStateOf

/**
 * Draw-phase-readable device tilt offsets (-1f..1f). Reading [x] and [y] inside `graphicsLayer`
 * avoids recomposing the host Composable on every sensor sample.
 */
@Stable
class GyroTiltState {
    internal val xState = mutableFloatStateOf(0f)
    internal val yState = mutableFloatStateOf(0f)

    val x: Float get() = xState.floatValue
    val y: Float get() = yState.floatValue
}

/**
 * Returns subtle normalized pitch/roll tilt offsets (-1f..1f) from device motion when supported.
 * Registered only while the screen is resumed.
 */
@Composable
expect fun rememberGyroTilt(enabled: Boolean): GyroTiltState
