/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

/**
 * Lightweight video stream resolved for the Now Playing stage.
 */
data class MusicVideoStream(
    val url: String,
    val width: Int = 0,
    val height: Int = 0,
)

/**
 * Optional resolver that finds a lightweight muted video stream for a playing [Track].
 */
interface MusicVideoResolver {
    suspend fun resolveVideo(track: Track): MusicVideoStream?
}
