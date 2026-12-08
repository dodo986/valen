/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.artwork

import app.valen.core.PlatformDirs
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath

/**
 * Configures Coil's shared [ImageLoader] on desktop with a 24 MiB memory cache (no weak
 * references holding off-heap Skia bitmaps), an 80 MiB disk cache, and the app's [OkHttpClient].
 */
fun configureArtworkLoader(http: OkHttpClient) {
    SingletonImageLoader.setSafe { ctx ->
        ImageLoader.Builder(ctx)
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizeBytes(24L * 1024 * 1024)
                    .weakReferencesEnabled(false)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(PlatformDirs.cache.resolve("artwork").toOkioPath())
                    .maxSizeBytes(80L * 1024 * 1024)
                    .build()
            }
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { http }))
            }
            .build()
    }
}
