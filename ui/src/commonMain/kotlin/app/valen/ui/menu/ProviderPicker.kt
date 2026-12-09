/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.menu

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.valen.core.PlaybackCoordinator
import app.valen.core.ProviderId
import app.valen.ui.SystemBack
import app.valen.ui.components.Group
import app.valen.ui.components.LocalPageEntrance
import app.valen.ui.components.glyph
import app.valen.ui.components.pressScale
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.rememberPageEntrance
import app.valen.ui.components.rise
import app.valen.ui.components.tap
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors

/** One option in the provider-picker dropdown. `provider == null` means the playlist's own source. */
@Immutable
data class ProviderPickerOption(
    val provider: ProviderId?,
    val label: String,
    val subtitle: String? = null,
    val enabled: Boolean = true,
    val selected: Boolean = false,
)

/** One opening of the provider-picker dropdown, anchored to its trigger pill in root coordinates. */
@Immutable
data class ProviderPickerRequest(
    val key: String,
    val title: String,
    val options: List<ProviderPickerOption>,
    val onSelect: (ProviderId?) -> Unit,
    val anchor: Rect?,
    val id: Long,
)

/** Shared state for the floating provider-picker dropdown, hosted beside chrome in [ValenApp]. */
@Stable
class ProviderPickerState {
    var request by mutableStateOf<ProviderPickerRequest?>(null)
        private set
    private var opened = 0L

    fun open(
        key: String,
        title: String,
        options: List<ProviderPickerOption>,
        anchor: Rect?,
        onSelect: (ProviderId?) -> Unit,
    ) {
        request = ProviderPickerRequest(key, title, options, onSelect, anchor, ++opened)
    }

    fun close() {
        request = null
    }

    fun isOpen(key: String): Boolean = request?.key == key
}

val LocalProviderPicker = staticCompositionLocalOf { ProviderPickerState() }

private val PickerPanelWidth = 280.dp
private val PickerRowHeight = 52.dp

/**
 * Draws the open provider-picker dropdown outside the wall: a poured glass panel anchored under the
 * trigger pill on wide windows, or a poured sheet on phones.
 */
@Composable
fun ProviderPickerHost(
    compact: Boolean,
    modifier: Modifier = Modifier,
    start: Dp = 0.dp,
    bottom: Dp = 0.dp,
) {
    val state = LocalProviderPicker.current
    val songMenu = LocalSongMenu.current
    val playlistMenu = LocalPlaylistMenu.current
    val request = state.request
    LaunchedEffect(request?.id) {
        if (request != null) {
            songMenu.close()
            playlistMenu.close()
        }
    }
    var shown by remember { mutableStateOf<ProviderPickerRequest?>(null) }
    if (request != null && request.id != shown?.id) shown = request
    val current = shown ?: return
    val open = request?.id == current.id
    SystemBack(enabled = open) { state.close() }
    val gone = { if (state.request == null) shown = null }
    val body: @Composable (Boolean) -> Unit = { glass ->
        val entrance = rememberPageEntrance("provider-picker:${current.id}")
        CompositionLocalProvider(LocalPageEntrance provides entrance) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(Space.step4),
            ) {
                Text(
                    text = current.title,
                    style = MaterialTheme.typography.labelLarge,
                    color = ValenColors.Text2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = Space.step2, vertical = Space.step1).rise(0),
                )
                Spacer(Modifier.height(Space.step2))
                val fill = stepFill(glass)
                Group(
                    rows = current.options.map { option ->
                        {
                            ProviderPickerRow(
                                option = option,
                                onClick = {
                                    current.onSelect(option.provider)
                                    state.close()
                                },
                            )
                        }
                    },
                    fill = fill,
                    shape = Radii.rowShape,
                    modifier = Modifier.rise(1),
                )
            }
        }
    }
    Box(modifier = modifier) {
        if (compact) {
            PouredSheet(
                key = current.id,
                open = open,
                onDismiss = state::close,
                onGone = gone,
                closeLabel = "Close provider menu",
            ) { body(false) }
        } else {
            PouredPanel(
                key = current.id,
                open = open,
                anchor = current.anchor,
                alignEnd = false,
                sweepKey = null,
                start = start,
                bottom = bottom,
                width = PickerPanelWidth,
                closeLabel = "Close provider menu",
                onDismiss = state::close,
                onGone = gone,
            ) { body(true) }
        }
    }
}

@Composable
private fun ProviderPickerRow(option: ProviderPickerOption, onClick: () -> Unit) {
    val icon = option.provider?.glyph() ?: Icons.Rounded.SwapHoriz
    val ink = when {
        !option.enabled -> ValenColors.Text3
        option.selected -> ValenColors.Primary
        else -> ValenColors.Text
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = PickerRowHeight)
            .tap(enabled = option.enabled, onClick = onClick, shape = Radii.rowShape)
            .padding(horizontal = Space.step4, vertical = Space.step2),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = ink,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(Space.step3))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = option.label,
                style = MaterialTheme.typography.titleMedium,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            option.subtitle?.let { sub ->
                Text(
                    text = sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Text3,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (option.selected) {
            Spacer(Modifier.width(Space.step2))
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = "Selected",
                tint = ValenColors.Primary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/**
 * Pill dropdown for choosing which streaming service plays a playlist (for example, playing a
 * Spotify playlist through YouTube Music or SoundCloud). Hides itself when no alternative service
 * exists on this build.
 */
@Composable
fun PlayThroughDropdown(
    key: String,
    selected: ProviderId?,
    originalProvider: ProviderId?,
    coordinator: PlaybackCoordinator,
    onSelect: (ProviderId?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val services = coordinator.services
    val hasAlternative = if (originalProvider != null && originalProvider.isService) {
        services.any { it != originalProvider }
    } else {
        services.isNotEmpty()
    }
    if (!hasAlternative) return

    val sessions by coordinator.sessions.collectAsState()
    val picker = LocalProviderPicker.current
    val isOpen = picker.isOpen(key)
    DisposableEffect(key) {
        onDispose { if (picker.isOpen(key)) picker.close() }
    }

    var anchor by remember { mutableStateOf<Rect?>(null) }
    val source = rememberInteraction()
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val reduced = LocalReducedMotion.current
    val isOverridden = selected != null && selected != originalProvider

    val fill by animateColorAsState(
        targetValue = if (isOverridden || isOpen || hovered || focused) {
            ValenColors.Container
        } else {
            ValenColors.Container.copy(alpha = 0.7f)
        },
        animationSpec = Motion.press(),
        label = "pickerFill",
    )
    val chevronAngle by animateFloatAsState(
        targetValue = if (isOpen) 180f else 0f,
        animationSpec = if (reduced) Motion.fade() else Motion.press(),
        label = "pickerChevron",
    )

    val label = when {
        isOverridden -> "Play via ${selected!!.short}"
        originalProvider != null -> "Play via ${originalProvider.short}"
        else -> "Play via"
    }
    val leadingIcon = (selected ?: originalProvider)?.glyph() ?: Icons.Rounded.SwapHoriz
    val leadingTint = if (isOverridden) ValenColors.Primary else ValenColors.Text

    fun buildOptions(): List<ProviderPickerOption> = buildList {
        // Trigger `sessions` read so availability updates live while connected/disconnected.
        val currentSessions = sessions
        fun usable(id: ProviderId): Boolean =
            coordinator.canUseProvider(id) && (currentSessions[id] != null || coordinator.provider(id)?.playsSignedOut == true)

        if (originalProvider != null && originalProvider.isService) {
            add(
                ProviderPickerOption(
                    provider = null,
                    label = originalProvider.label,
                    subtitle = if (usable(originalProvider)) "Original source" else "Original · Signed out",
                    enabled = true,
                    selected = selected == null || selected == originalProvider,
                ),
            )
            services.filter { it != originalProvider }.forEach { service ->
                val ok = usable(service)
                add(
                    ProviderPickerOption(
                        provider = service,
                        label = service.label,
                        subtitle = if (ok) null else "Signed out",
                        enabled = ok,
                        selected = selected == service,
                    ),
                )
            }
        } else {
            add(
                ProviderPickerOption(
                    provider = null,
                    label = "Original",
                    subtitle = "Each song's own service",
                    enabled = true,
                    selected = selected == null,
                ),
            )
            services.forEach { service ->
                val ok = usable(service)
                add(
                    ProviderPickerOption(
                        provider = service,
                        label = service.label,
                        subtitle = if (ok) null else "Signed out",
                        enabled = ok,
                        selected = selected == service,
                    ),
                )
            }
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .defaultMinSize(minHeight = Layout.hitTarget)
            .onGloballyPositioned { anchor = it.boundsInRoot() }
            .pressScale(source)
            .clickable(
                interactionSource = source,
                indication = null,
                role = Role.DropdownList,
                onClick = {
                    if (isOpen) {
                        picker.close()
                    } else {
                        picker.open(
                            key = key,
                            title = "Play playlist via",
                            options = buildOptions(),
                            anchor = anchor,
                            onSelect = onSelect,
                        )
                    }
                },
            ),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Space.step2),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .height(Layout.hitTarget)
                .clip(Radii.pillShape)
                .background(fill)
                .padding(start = Space.step4, end = Space.step3),
        ) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = leadingTint,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = ValenColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = ValenColors.Text2,
                modifier = Modifier
                    .size(18.dp)
                    .graphicsLayer { rotationZ = chevronAngle },
            )
        }
    }
}
