/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.artwork

/**
 * [url] as the image loader wants it.
 *
 * A `file:` URI is how a downloaded song's cover and a chosen profile picture are named, and on
 * Android it is exactly what an image painter takes. On the JVM the loader reads it as a path, and
 * on Windows `file:/C:/…` is not one: the drive letter ends up inside the path and nothing loads.
 * The plain path is unambiguous on both, so it is what a desktop is given.
 */
internal expect fun artworkSource(url: String): String