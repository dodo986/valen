/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.artwork

import java.net.URI
import java.nio.file.Paths

/**
 * A `file:` URI becomes the path it names. `java.nio` is what knows a Windows drive letter from a
 * path segment; nothing else about the URL is touched, so an `http(s)` cover stays as it is and the
 * palette's own key (the URL the caller holds) is never affected.
 */
internal actual fun artworkSource(url: String): String {
    if (!url.startsWith("file:", ignoreCase = true)) return url
    return runCatching { Paths.get(URI.create(url)).toString() }.getOrDefault(url)
}