/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.nav

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.valen.ui.Route
import app.valen.ui.components.GlassSurface
import app.valen.ui.components.PrivateModeEye
import app.valen.ui.components.ProfileAvatar
import app.valen.ui.components.Tag
import app.valen.ui.components.pressScale
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.tap
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors

/**
 * Variation 4 — "Unified Dock / The Console": zero sidebar, zero top bar.
 * Both navigation and playback live as twin floating liquid-glass capsules along the bottom edge,
 * keeping the top and sides of every screen completely open wall.
 *
 * Uses [HorizontalBarTrack] so the active droplet and cursor-following hover lens glide seamlessly
 * across every control. When entering `NowPlaying` (`onStage = true`), the compact nav capsule
 * glides smoothly into the horizontal center as the player capsule collapses beside it.
 */
@Composable
internal fun UnifiedDockChrome(
    model: WideNavModel,
    crate: CrateState,
    docked: Boolean,
    onStage: Boolean,
    playerContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    alignEnd: Boolean = false,
) {
    val reduced = LocalReducedMotion.current
    val playlistOpen = model.current == Route.Playlists && model.activePlaylistKey != null
    val activeId = barActiveIdOf(model.current, playlistOpen, crateOpen = crate.open)
    var replay by remember { mutableIntStateOf(0) }
    val tagSource = rememberInteraction()
    // Glides smoothly to the right when paired with the Room TV scene so it never clashes with the
    // centered CRT desk transport & seek bar.
    val horizontalBias by animateFloatAsState(
        targetValue = if (alignEnd) 1f else 0f,
        animationSpec = if (reduced) Motion.fade() else Motion.liquid(),
        label = "unifiedDockHorizontalBias",
    )

    Box(
        contentAlignment = BiasAlignment(horizontalBias, 1f),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Layout.chromeInset, vertical = Space.step4),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(if (docked) Layout.chromeInset else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.widthIn(max = 1480.dp),
        ) {
            GlassSurface(
                shape = Radii.pillShape,
                modifier = Modifier
                    .shadow(
                        elevation = 18.dp,
                        shape = Radii.pillShape,
                        ambientColor = Color.Black.copy(alpha = 0.48f),
                        spotColor = Color.Black.copy(alpha = 0.58f),
                    )
                    .height(Layout.unifiedNavHeight),
            ) {
                HorizontalBarTrack(
                    activeId = activeId,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .height(Layout.unifiedNavHeight)
                        .padding(horizontal = Space.step3),
                ) { bar ->
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(40.dp)
                            .barSlot(bar, "v")
                            .tap(
                                onClick = {
                                    replay++
                                    model.onNavigate(Route.Home)
                                },
                                shape = CircleShape,
                                rest = Color.Transparent,
                                source = tagSource,
                            )
                            .semantics { contentDescription = "Home" },
                    ) {
                        Tag(
                            ink = ValenColors.Primary,
                            mist = ValenColors.Primary,
                            initial = true,
                            replay = replay,
                            source = tagSource,
                            modifier = Modifier.height(22.dp),
                        )
                    }

                    HorizontalNavTabItems(
                        current = model.current,
                        geometry = bar,
                        onNavigate = model.onNavigate,
                        showLabels = !docked && !onStage && !model.compactWidth,
                        playlistsAccented = playlistOpen,
                    )

                    if (model.showPlaylists && model.playlists.isNotEmpty()) {
                        val crateSrc = rememberInteraction()
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(40.dp)
                                .barSlot(bar, "crate")
                                .onGloballyPositioned { crate.anchor = it.boundsInRoot() }
                                .pressScale(crateSrc)
                                .tap(
                                    onClick = { crate.toggle() },
                                    shape = CircleShape,
                                    rest = Color.Transparent,
                                    source = crateSrc,
                                )
                                .semantics { contentDescription = "Open quick lists" },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.LibraryMusic,
                                contentDescription = null,
                                tint = when {
                                    crate.open -> ValenColors.OnContainer
                                    playlistOpen -> ValenColors.Primary
                                    else -> ValenColors.Text2
                                },
                                modifier = Modifier.size(20.dp),
                            )
                            if (playlistOpen && !crate.open) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(bottom = 3.dp)
                                        .size(4.dp)
                                        .clip(CircleShape)
                                        .background(ValenColors.Primary),
                                )
                            }
                        }
                    }

                    Spacer(Modifier.width(2.dp))
                    Box(Modifier.width(1.dp).height(24.dp).background(ValenColors.Hairline))
                    Spacer(Modifier.width(2.dp))

                    PrivateModeEye(
                        checked = model.privateMode,
                        onChange = model.onPrivateMode,
                        modifier = Modifier.barSlot(bar, "private").size(40.dp),
                    )
                    val profileSrc = rememberInteraction()
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(40.dp)
                            .barSlot(bar, "profile")
                            .then(
                                if (model.current == Route.Profile) Modifier.border(1.5.dp, ValenColors.Primary.copy(alpha = 0.75f), CircleShape)
                                else Modifier,
                            )
                            .pressScale(profileSrc)
                            .tap(
                                onClick = { model.onNavigate(Route.Profile) },
                                shape = CircleShape,
                                rest = Color.Transparent,
                                role = Role.Tab,
                                source = profileSrc,
                            ),
                    ) {
                        ProfileAvatar(avatar = model.avatar, condensed = true)
                    }
                    NavSettingsButton(
                        selected = model.current == Route.Settings,
                        onClick = { model.onNavigate(Route.Settings) },
                        modifier = Modifier.barSlot(bar, "settings"),
                    )
                }
            }

            AnimatedVisibility(
                visible = docked,
                enter = fadeIn(Motion.fade()) + expandHorizontally(Motion.liquid(), expandFrom = Alignment.Start),
                exit = fadeOut(Motion.fade()) + shrinkHorizontally(Motion.liquid(), shrinkTowards = Alignment.Start),
                modifier = Modifier.weight(1f, fill = false),
            ) {
                playerContent()
            }
        }
    }
}
