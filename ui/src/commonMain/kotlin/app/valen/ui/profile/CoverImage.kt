/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.profile

/**
 * Reads the local image at [fileUri], scales it so its longest edge is at most [maxSide] pixels,
 * composites any transparency over a solid dark background, and encodes it as JPEG bytes under
 * [maxBytes] when possible (or null if the image cannot be read).
 */
expect fun encodeCoverJpeg(fileUri: String, maxBytes: Int = 240_000, maxSide: Int = 1000): ByteArray?
