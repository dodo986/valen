/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.artwork

import android.content.ComponentCallbacks2
import android.content.Context
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import okhttp3.OkHttpClient
import java.io.File

/**
 * Configures Coil's shared [ImageLoader] on Android with a 25% memory cache, 120 MB disk cache,
 * and the app's own [OkHttpClient] so Home artwork stays warm in RAM across tab switches.
 */
fun configureArtworkLoader(context: Context, http: OkHttpClient) {
    val app = context.applicationContext
    SingletonImageLoader.setSafe { ctx ->
        ImageLoader.Builder(ctx)
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(ctx, 0.12)
                    .weakReferencesEnabled(false)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(app.cacheDir, "artwork"))
                    .maxSizeBytes(80L * 1024 * 1024)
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
    val cache = runCatching { SingletonImageLoader.get(context).memoryCache }.getOrNull() ?: return
    when {
        level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> cache.clear()
        level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> cache.trimToSize(cache.maxSize / 4)
        level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> cache.trimToSize(cache.maxSize / 2)
    }
}
