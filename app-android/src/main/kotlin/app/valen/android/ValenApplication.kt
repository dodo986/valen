/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.android

import android.app.Application
import android.graphics.Paint
import android.util.Log
import app.valen.ui.artwork.trimArtworkMemory
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The process's entry point: builds the runtime (WebViews, providers, coordinator, media session)
 * before any activity, so music and sign-in survive the activity being recreated or closed.
 */
class ValenApplication : Application() {
    private val warmupScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, err ->
            Log.e("ValenApp", "warmup failed: ${err.message}", err)
        },
    )

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        ValenRuntime.start(this)
        // Warm CJK/emoji system fallback fonts off the main thread so first-scroll frames never stall.
        warmupScope.launch {
            runCatching { Paint().measureText("あ漢한😀") }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        trimArtworkMemory(this, level)
        ValenRuntime.trimMemory(level)
    }

    @Deprecated("Deprecated in Java")
    override fun onLowMemory() {
        super.onLowMemory()
        trimArtworkMemory(this, android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        ValenRuntime.trimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
    }
}
