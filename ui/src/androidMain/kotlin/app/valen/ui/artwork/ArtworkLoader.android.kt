/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.artwork

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import app.valen.ui.lyrics.LyricsBlur
import app.valen.ui.room.RoomPlateCache
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import okhttp3.OkHttpClient
import java.io.File

/**
 * Configures Coil's shared [ImageLoader] on Android with a bounded memory cache (capped at
 * 16 MiB on low-RAM phones and 32 MiB on standard devices so `largeHeap` never inflates it),
 * a 48–80 MiB disk cache, and the app's own [OkHttpClient].
 */
fun configureArtworkLoader(context: Context, http: OkHttpClient) {
    val app = context.applicationContext
    val am = app.getSystemService(ActivityManager::class.java)
    val memInfo = ActivityManager.MemoryInfo()
    val lowRam = am?.isLowRamDevice == true ||
        (am != null && runCatching { am.getMemoryInfo(memInfo); memInfo.totalMem <= 3L * 1024 * 1024 * 1024 }.getOrDefault(false))
    val heapBytes = Runtime.getRuntime().maxMemory().coerceAtLeast(64L * 1024 * 1024)
    val memCapBytes = if (lowRam) {
        minOf((heapBytes * 0.08).toLong(), 16L * 1024 * 1024)
    } else {
        minOf((heapBytes * 0.12).toLong(), 32L * 1024 * 1024)
    }
    val diskCapBytes = if (lowRam) 48L * 1024 * 1024 else 80L * 1024 * 1024
    SingletonImageLoader.setSafe { ctx ->
        ImageLoader.Builder(ctx)
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizeBytes(memCapBytes)
                    .weakReferencesEnabled(false)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(app.cacheDir, "artwork"))
                    .maxSizeBytes(diskCapBytes)
                    .build()
            }
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { http }))
            }
            .build()
    }
}

@Suppress("DEPRECATION")
fun trimArtworkMemory(context: Context, level: Int) {
    val cache = runCatching { SingletonImageLoader.get(context).memoryCache }.getOrNull()
    when {
        level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> {
            cache?.clear()
            ArtworkPalette.clear()
            LyricsBlur.clear()
            RoomPlateCache.clear()
        }
        level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> {
            cache?.trimToSize(cache.maxSize / 4)
            LyricsBlur.clear()
            RoomPlateCache.clear()
        }
        level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
            cache?.trimToSize(cache.maxSize / 2)
            LyricsBlur.clear()
        }
    }
}
