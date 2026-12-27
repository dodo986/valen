/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.sync

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.valen.ui.components.IconTap
import app.valen.ui.components.LinkField
import app.valen.ui.components.PrimaryButton
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import app.valen.ui.typing

actual val supportsQrScanner: Boolean = false

@Composable
actual fun QrScannerOverlay(
    visible: Boolean,
    statusText: String?,
    errorText: String?,
    busy: Boolean,
    onScanned: (String) -> Unit,
    onManualCode: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(Motion.enter()),
        exit = fadeOut(Motion.exit()),
    ) {
        var code by remember { mutableStateOf("") }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.56f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(Space.step4),
                modifier = Modifier
                    .widthIn(max = 440.dp)
                    .padding(Space.step6)
                    .clip(Radii.cardShape)
                    .background(ValenColors.Surface)
                    .border(1.dp, ValenColors.Hairline, Radii.cardShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .padding(Space.step5),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Enter sync code",
                        style = MaterialTheme.typography.headlineSmall,
                        color = ValenColors.Text,
                        modifier = Modifier.weight(1f),
                    )
                    IconTap(icon = Icons.Rounded.Close, label = "Close", onClick = onDismiss)
                }
                Text(
                    text = "Paste a Valen sync code from another computer on your Wi-Fi.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = ValenColors.Text2,
                )
                LinkField(
                    value = code,
                    onValueChange = { code = it },
                    placeholder = "valen:s1:...",
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!errorText.isNullOrBlank()) {
                    Text(errorText, style = MaterialTheme.typography.bodySmall, color = ValenColors.Danger)
                }
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    PrimaryButton(
                        label = if (busy) "Connecting…" else "Connect",
                        enabled = code.isNotBlank() && !busy,
                        onClick = { onManualCode(code.trim()) },
                    )
                }
            }
        }
    }
}
