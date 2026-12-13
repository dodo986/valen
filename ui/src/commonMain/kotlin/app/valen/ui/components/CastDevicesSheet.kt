/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.valen.core.CastState
import app.valen.core.PlaybackCoordinator
import app.valen.ui.LocalAppScope
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.launch

/**
 * Compact, properly-scaled LAN speaker popover/sheet for Chromecast & DLNA devices.
 */
@Composable
fun CastDevicesSheet(
    coordinator: PlaybackCoordinator,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = LocalAppScope.current
    val cast = coordinator.cast ?: return

    LaunchedEffect(cast) {
        cast.discover()
    }

    val devices by cast.devices.collectAsState()
    val castState by cast.state.collectAsState()

    Column(
        verticalArrangement = Arrangement.spacedBy(Space.step3),
        modifier = modifier
            .widthIn(min = 300.dp, max = 400.dp)
            .clip(Radii.cardShape)
            .background(ValenColors.Surface)
            .border(1.dp, ValenColors.Hairline, Radii.cardShape)
            .padding(Space.step4),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.step3),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(ValenColors.Primary.copy(alpha = 0.16f)),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Cast,
                    contentDescription = null,
                    tint = ValenColors.Primary,
                    modifier = Modifier.size(18.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text("Cast to speaker", style = MaterialTheme.typography.titleMedium, color = ValenColors.Text)
                Text(
                    if (castState is CastState.Discovering) "Scanning local network…" else "Chromecast & DLNA",
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Text3,
                )
            }
            IconTap(
                icon = Icons.Rounded.Refresh,
                label = "Scan",
                onClick = { scope.launch { cast.discover() } },
                tint = ValenColors.Text2,
                iconSize = 20.dp,
            )
            IconTap(
                icon = Icons.Rounded.Close,
                label = "Close",
                onClick = onClose,
                tint = ValenColors.Text2,
                iconSize = 20.dp,
            )
        }

        when (val st = castState) {
            is CastState.Connected -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.step2),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Radii.rowShape)
                        .background(ValenColors.Container)
                        .padding(horizontal = Space.step3, vertical = Space.step2),
                ) {
                    Text(
                        text = "Connected: ${st.device.name}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = ValenColors.OnContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    QuietButton(label = "Disconnect", small = true, onClick = { scope.launch { cast.disconnect() } })
                }
            }
            is CastState.Failed -> Text(st.message, style = MaterialTheme.typography.bodySmall, color = ValenColors.Danger)
            else -> Unit
        }

        if (devices.isEmpty()) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Space.step2),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Radii.rowShape)
                    .background(ValenColors.Surface2)
                    .padding(vertical = Space.step5, horizontal = Space.step4),
            ) {
                Text(
                    text = "No Chromecast or DLNA speakers found yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Text2,
                )
                QuietButton(
                    label = "Scan again",
                    small = true,
                    onClick = { scope.launch { cast.discover() } },
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(Space.step2), modifier = Modifier.fillMaxWidth()) {
                devices.forEach { dev ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Space.step3),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(Radii.rowShape)
                            .background(ValenColors.Surface2)
                            .padding(horizontal = Space.step3, vertical = Space.step2),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Speaker,
                            contentDescription = null,
                            tint = ValenColors.Text2,
                            modifier = Modifier.size(18.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(dev.name, style = MaterialTheme.typography.bodyMedium, color = ValenColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${dev.protocol.label} · ${dev.host}", style = MaterialTheme.typography.bodySmall, color = ValenColors.Text3, maxLines = 1)
                        }
                        Spacer(Modifier.width(Space.step1))
                        QuietButton(label = "Connect", small = true, onClick = { scope.launch { cast.connect(dev) } })
                    }
                }
            }
        }
    }
}
