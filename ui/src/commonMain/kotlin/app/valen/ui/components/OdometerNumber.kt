/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion

/**
 * Rolling odometer counter for Profile / Recap headline metrics.
 */
@Composable
fun OdometerNumber(
    value: String,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    Row(modifier = modifier) {
        value.forEachIndexed { idx, ch ->
            AnimatedContent(
                targetState = ch,
                transitionSpec = {
                    if (reduced || !ch.isDigit()) {
                        fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
                    } else {
                        (slideInVertically(Motion.enter()) { it / 2 } + fadeIn(Motion.enter())) togetherWith
                            (slideOutVertically(Motion.exit()) { -it / 2 } + fadeOut(Motion.exit()))
                    }
                },
                label = "odo_$idx",
            ) { digit ->
                Text(text = digit.toString(), style = style, color = color, maxLines = 1)
            }
        }
    }
}
