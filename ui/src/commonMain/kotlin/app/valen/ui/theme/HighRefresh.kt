/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.theme

import androidx.compose.runtime.Composable

/**
 * On Android 15+ (Adaptive Refresh Rate), requests the display's maximum refresh rate while
 * [active] is true and the lifecycle is STARTED so touchless animations stay at 120 Hz.
 */
@Composable
expect fun HighRefreshWhile(active: () -> Boolean)
