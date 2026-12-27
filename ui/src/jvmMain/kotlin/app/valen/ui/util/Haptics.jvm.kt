/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.util

import androidx.compose.runtime.Composable

@Composable
internal actual fun rememberPlatformHaptics(): ValenHaptics = ValenHaptics.None
