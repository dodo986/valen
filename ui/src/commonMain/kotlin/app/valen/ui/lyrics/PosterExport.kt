/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.lyrics

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap

/** Cross-platform PNG, GIF & video exporter for Valen lyric posters. */
interface PosterExporter {
    val canNativeShare: Boolean

    /**
     * Whether this machine can make a video poster: the desktop answers with its FFmpeg (already
     * the player's), a phone answers no — it has no FFmpeg and no encoder of its own yet.
     */
    val canVideo: Boolean

    suspend fun extractArgbPixels(bitmap: ImageBitmap): IntArray
    suspend fun copyImage(bitmap: ImageBitmap): Boolean
    suspend fun saveImage(bitmap: ImageBitmap, fileNameBase: String): String?
    suspend fun shareImage(bitmap: ImageBitmap, subject: String, fileNameBase: String): Boolean
    suspend fun copyGif(gifBytes: ByteArray, fileNameBase: String): Boolean
    suspend fun saveGif(gifBytes: ByteArray, fileNameBase: String): String?
    suspend fun shareGif(gifBytes: ByteArray, subject: String, fileNameBase: String): Boolean

    /** One captured poster frame as PNG bytes, what the video encoder eats. */
    suspend fun pngBytes(bitmap: ImageBitmap): ByteArray?

    /**
     * The video poster: [frames] (PNG, in order, [PosterVideo.FPS] per second) over the song's own
     * audio cut to [window] from [audioPath]. Null when nothing came of it.
     */
    suspend fun encodeVideoPoster(
        frames: List<ByteArray>,
        fps: Int,
        window: PosterWindow,
        audioPath: String,
        title: String,
        artist: String,
    ): ByteArray?

    suspend fun saveVideo(videoBytes: ByteArray, fileNameBase: String): String?
    suspend fun copyVideo(videoBytes: ByteArray, fileNameBase: String): Boolean
    suspend fun shareVideo(videoBytes: ByteArray, subject: String, fileNameBase: String): Boolean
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
