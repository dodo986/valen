/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.android

import android.app.Application
import android.graphics.Paint
import app.valen.ui.artwork.trimArtworkMemory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The process's entry point: builds the runtime (WebViews, providers, coordinator, media session)
 * before any activity, so music and sign-in survive the activity being recreated or closed.
 */
class ValenApplication : Application() {
    private val warmupScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        ValenRuntime.start(this)
        // Warm CJK/emoji system fallback fonts off the main thread so first-scroll frames never stall.
        warmupScope.launch {
            runCatching { Paint().measureText("あ漢한😀") }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        trimArtworkMemory(this, level)
    }
}
