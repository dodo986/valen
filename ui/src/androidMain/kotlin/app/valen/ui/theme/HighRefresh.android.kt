/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.theme

import android.os.Build
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.WeakHashMap

/**
 * Votes for the display's fastest refresh rate directly on the host ComposeView (API 35+) using
 * a lightweight refcount, avoiding AndroidView inflation/attachment inside page transitions.
 */
@Composable
actual fun HighRefreshWhile(active: () -> Boolean) {
    if (Build.VERSION.SDK_INT < 35) return
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var started by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            started = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val want = started && active()
    DisposableEffect(view, want) {
        if (want) {
            HostRefreshVoter.acquire(view)
            onDispose { HostRefreshVoter.release(view) }
        } else {
            onDispose {}
        }
    }
}

private object HostRefreshVoter {
    private val counts = WeakHashMap<View, Int>()

    fun acquire(view: View) {
        val next = (counts[view] ?: 0) + 1
        counts[view] = next
        if (next == 1) apply(view, true)
    }

    fun release(view: View) {
        val next = ((counts[view] ?: 0) - 1).coerceAtLeast(0)
        if (next == 0) {
            counts.remove(view)
            apply(view, false)
        } else {
            counts[view] = next
        }
    }

    private fun apply(view: View, voting: Boolean) {
        if (Build.VERSION.SDK_INT >= 35) {
            val maxHz = (view.display?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 90f).coerceAtMost(90f)
            view.requestedFrameRate = if (voting) maxHz else 0f
        }
    }
}
