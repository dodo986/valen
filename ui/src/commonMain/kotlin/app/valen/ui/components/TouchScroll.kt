/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.ui.Modifier

/**
 * Enables smooth touch-drag scrolling (including X11/XWayland touchscreens that report primary-button
 * pointer drags on desktop) with kinetic fling on JVM desktop, while leaving Android's native touch
 * scroll pipeline untouched.
 */
expect fun Modifier.touchDragScroll(
    state: ScrollableState,
    orientation: Orientation,
): Modifier
