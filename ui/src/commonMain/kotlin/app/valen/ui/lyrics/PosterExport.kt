/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.lyrics

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap

/** Cross-platform PNG & GIF exporter for Valen lyric posters. */
interface PosterExporter {
    val canNativeShare: Boolean
    suspend fun extractArgbPixels(bitmap: ImageBitmap): IntArray
    suspend fun copyImage(bitmap: ImageBitmap): Boolean
    suspend fun saveImage(bitmap: ImageBitmap, fileNameBase: String): String?
    suspend fun shareImage(bitmap: ImageBitmap, subject: String, fileNameBase: String): Boolean
    suspend fun copyGif(gifBytes: ByteArray, fileNameBase: String): Boolean
    suspend fun saveGif(gifBytes: ByteArray, fileNameBase: String): String?
    suspend fun shareGif(gifBytes: ByteArray, subject: String, fileNameBase: String): Boolean
}

@Composable
expect fun rememberPosterExporter(): PosterExporter

internal fun sanitizePosterFileName(title: String, artist: String): String {
    val raw = listOf(artist, title)
        .filter { it.isNotBlank() }
        .joinToString("-")
        .lowercase()
        .replace(Regex("[^a-z0-9]+"), "-")
        .trim('-')
    return if (raw.isBlank()) "valen-lyric-poster" else raw.take(64).trimEnd('-')
}
