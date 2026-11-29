/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.artwork

/** Android's image painter already takes a `file:` or `content:` URI as it is. */
internal actual fun artworkSource(url: String): String = url