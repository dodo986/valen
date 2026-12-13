/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.theme

import android.content.Context
import android.os.Build
import android.view.View
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

@Composable
actual fun HighRefreshWhile(active: () -> Boolean) {
    if (Build.VERSION.SDK_INT < 35) return
    val currentActive by rememberUpdatedState(active)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var started by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            started = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val want = started && currentActive()
    AndroidView(
        factory = { ctx -> VoterPixel(ctx) },
        modifier = Modifier.size(1.dp),
        update = { view -> view.setVoting(want) },
    )
}

private class VoterPixel(context: Context) : View(context) {
    private var voting = false
    private var maxHz = 120f

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val modes = display?.supportedModes ?: return
        maxHz = modes.maxOfOrNull { it.refreshRate } ?: 120f
        applyVote()
    }

    fun setVoting(active: Boolean) {
        if (voting == active) return
        voting = active
        applyVote()
    }

    private fun applyVote() {
        if (Build.VERSION.SDK_INT >= 35) {
            requestedFrameRate = if (voting) maxHz else 0f
        }
    }
}
