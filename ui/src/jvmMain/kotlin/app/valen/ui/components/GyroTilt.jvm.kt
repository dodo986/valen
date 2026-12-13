/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

private val ZeroTilt = GyroTiltState()

@Composable
actual fun rememberGyroTilt(enabled: Boolean): GyroTiltState = ZeroTilt
