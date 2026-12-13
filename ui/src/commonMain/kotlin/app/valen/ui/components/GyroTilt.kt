/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.runtime.Composable

/**
 * Returns subtle normalized pitch/roll tilt offsets (-1f..1f) from device motion when supported.
 * Registered only while the screen is resumed.
 */
@Composable
expect fun rememberGyroTilt(enabled: Boolean): Pair<Float, Float>
