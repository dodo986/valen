/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

@Composable
internal actual fun systemReducedMotion(): Boolean = false

@Composable
internal actual fun rememberLowEndDevice(): Boolean = remember {
    val software = System.getProperty("skiko.renderApi")?.startsWith("SOFTWARE", ignoreCase = true) == true
    software || Runtime.getRuntime().availableProcessors() <= 2
}
