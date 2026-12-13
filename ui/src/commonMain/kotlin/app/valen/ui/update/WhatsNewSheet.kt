/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.update

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.valen.core.PlaybackCoordinator
import app.valen.core.ValenVersion
import app.valen.ui.SystemBack
import app.valen.ui.components.GlassSurface
import app.valen.ui.components.IconTap
import app.valen.ui.components.PrimaryButton
import app.valen.ui.components.QuietButton
import app.valen.ui.components.Tag
import app.valen.ui.components.rememberInteraction
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import valen.ui.generated.resources.Res
import valen.ui.generated.resources.whatsnew_crossfade
import valen.ui.generated.resources.whatsnew_poster
import valen.ui.generated.resources.whatsnew_sound
import valen.ui.generated.resources.whatsnew_stage

internal object WhatsNewRelease {
    const val VERSION = "1.0.0-beta.2"

    fun shouldAutoShow(currentVersion: String, lastSeenVersion: String?): Boolean {
        if (lastSeenVersion == VERSION) return false
        val target = ValenVersion.parse(VERSION)?.code ?: return false
        val current = ValenVersion.parse(currentVersion)?.code ?: return false
        return current >= target
    }
}

@Stable
class WhatsNewState {
    var visible by mutableStateOf(false)
        private set

    fun show() {
        visible = true
    }

    fun dismiss() {
        visible = false
    }
}

val LocalWhatsNew = staticCompositionLocalOf { WhatsNewState() }

private data class WhatsNewPage(
    val title: String,
    val bullets: List<String>,
    val image: DrawableResource,
    val imageDescription: String,
)

private val Beta2Pages = listOf(
    WhatsNewPage(
        title = "New Now Playing stage",
        bullets = listOf(
            "Full-bleed blurred artwork backdrop and lightweight music videos right beside your lyrics.",
            "Switch between Spotify, YouTube Music, and SoundCloud on the fly — or bring back Classic layout anytime in Settings.",
        ),
        image = Res.drawable.whatsnew_stage,
        imageDescription = "Valen Immersive Now Playing stage with blurred backdrop, source switcher, and graffiti lyrics",
    ),
    WhatsNewPage(
        title = "Graffiti lyrics & Poster Studio",
        bullets = listOf(
            "Smoother lyrics motion, 5 animated graffiti breaks, 7 new word marks, and inline translation.",
            "Turn your favorite lines into Valen posters or looping animated GIFs — ready to copy, save, or share.",
        ),
        image = Res.drawable.whatsnew_poster,
        imageDescription = "Valen liquid-glass Lyric Poster Studio with graffiti word marks",
    ),
    WhatsNewPage(
        title = "Crossfade, Crossmix & Customizability",
        bullets = listOf(
            "Real equal-power Crossfade and DJ Crossmix on desktop and Android, with gapless album support.",
            "12 accent color presets, motion & blur controls, and a cleaner searchable Settings.",
        ),
        image = Res.drawable.whatsnew_crossfade,
        imageDescription = "Valen Customizability settings showing the Crossfade and graffiti Crossmix preview",
    ),
    WhatsNewPage(
        title = "Pro sound, casting & speed",
        bullets = listOf(
            "Interactive Parametric EQ with AutoEQ headphone presets, per-song tuning, and Chromecast / DLNA casting.",
            "Lower RAM & CPU usage, smoother animations, cross-provider playlists, and an Android home-screen widget.",
        ),
        image = Res.drawable.whatsnew_sound,
        imageDescription = "Valen Sound notebook with 10-band and Parametric EQ",
    ),
)

@Composable
fun WhatsNewHost(
    coordinator: PlaybackCoordinator,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val state = LocalWhatsNew.current
    var mounted by remember { mutableStateOf(false) }
    if (state.visible) mounted = true
    if (!mounted) return

    val dismissAndSave = {
        coordinator.markVersionSeen(WhatsNewRelease.VERSION)
        state.dismiss()
    }

    SystemBack(enabled = state.visible, onBack = dismissAndSave)

    WhatsNewModal(
        open = state.visible,
        compact = compact,
        onDismiss = dismissAndSave,
        onGone = { if (!state.visible) mounted = false },
    )
}

@Composable
private fun WhatsNewModal(
    open: Boolean,
    compact: Boolean,
    onDismiss: () -> Unit,
    onGone: () -> Unit,
) {
    val reduced = LocalReducedMotion.current
    val progress = remember { Animatable(0f) }
    val scrimAlpha = remember { Animatable(0f) }
    var openedSweep by remember { mutableIntStateOf(0) }
    var pageIndex by remember { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }

    LaunchedEffect(open) {
        if (open) {
            pageIndex = 0
            runCatching { focus.requestFocus() }
            if (reduced) {
                scrimAlpha.snapTo(1f)
                progress.snapTo(1f)
            } else {
                coroutineScope {
                    launch { scrimAlpha.animateTo(1f, Motion.fade()) }
                    launch { progress.animateTo(1f, spring(dampingRatio = 0.78f, stiffness = 420f)) }
                    launch {
                        delay(70L)
                        openedSweep++
                    }
                }
            }
        } else {
            coroutineScope {
                launch { scrimAlpha.animateTo(0f, Motion.fade()) }
                launch { progress.animateTo(0f, if (reduced) Motion.fade() else Motion.exit()) }
            }
            onGone()
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (ev.key) {
                    Key.Escape -> {
                        onDismiss()
                        true
                    }
                    Key.DirectionRight -> {
                        if (pageIndex < Beta2Pages.lastIndex) pageIndex++
                        true
                    }
                    Key.DirectionLeft -> {
                        if (pageIndex > 0) pageIndex--
                        true
                    }
                    else -> false
                }
            }
            .drawWithContent {
                val a = scrimAlpha.value.coerceIn(0f, 1f) * 0.48f
                if (a > 0f) drawRect(Color.Black.copy(alpha = a))
                drawContent()
            }
            .clickable(
                interactionSource = rememberInteraction(),
                indication = null,
                onClick = onDismiss,
            )
            .padding(if (compact) Space.step3 else Space.step6),
    ) {
        GlassSurface(
            shape = Radii.cardShape,
            corner = Radii.card,
            sweepKey = openedSweep + pageIndex,
            modifier = Modifier
                .widthIn(max = 840.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    val p = progress.value
                    alpha = p.coerceIn(0f, 1f)
                    val s = lerp(0.92f, 1f, p)
                    scaleX = s
                    scaleY = s
                    translationY = (1f - p) * 24.dp.toPx()
                }
                .clickable(
                    interactionSource = rememberInteraction(),
                    indication = null,
                    onClick = {},
                ),
        ) {
            val page = Beta2Pages[pageIndex]
            Column(
                verticalArrangement = Arrangement.spacedBy(if (compact) Space.step3 else Space.step4),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(if (compact) Space.step4 else Space.step6),
            ) {
                // Header
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.step3),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Tag(
                        ink = ValenColors.Text,
                        mist = ValenColors.Primary,
                        animate = false,
                        modifier = Modifier.width(if (compact) 40.dp else 46.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Space.step2),
                        ) {
                            Text(
                                text = "What's new in Beta 2",
                                style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
                                color = ValenColors.Text,
                            )
                            if (!compact) {
                                Box(
                                    modifier = Modifier
                                        .clip(Radii.pillShape)
                                        .background(ValenColors.Primary.copy(alpha = 0.16f))
                                        .border(1.dp, ValenColors.Primary.copy(alpha = 0.35f), Radii.pillShape)
                                        .padding(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        text = "New since Beta 1",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ValenColors.Primary,
                                    )
                                }
                            }
                        }
                    }
                    IconTap(
                        icon = Icons.Rounded.Close,
                        label = "Close what's new",
                        onClick = onDismiss,
                        tint = ValenColors.Text2,
                        iconSize = 22.dp,
                    )
                }

                // Hero Screenshot + Short Human Copy
                AnimatedContent(
                    targetState = pageIndex,
                    transitionSpec = {
                        val forward = targetState >= initialState
                        if (reduced) {
                            fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
                        } else {
                            (slideInHorizontally(Motion.enter()) { w -> if (forward) w / 6 else -w / 6 } + fadeIn(Motion.enter())) togetherWith
                                (slideOutHorizontally(Motion.exit()) { w -> if (forward) -w / 8 else w / 8 } + fadeOut(Motion.exit()))
                        }
                    },
                    label = "whatsNewPage",
                ) { idx ->
                    val current = Beta2Pages[idx]
                    Column(verticalArrangement = Arrangement.spacedBy(Space.step3)) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(16f / 10f)
                                .clip(Radii.rowShape)
                                .border(1.dp, Color.White.copy(alpha = 0.14f), Radii.rowShape),
                        ) {
                            Image(
                                painter = painterResource(current.image),
                                contentDescription = current.imageDescription,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(Space.step2)) {
                            Text(
                                text = current.title,
                                style = MaterialTheme.typography.titleLarge,
                                color = ValenColors.Text,
                            )
                            current.bullets.forEach { bullet ->
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(Space.step2),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = "—",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = ValenColors.Primary,
                                    )
                                    Text(
                                        text = bullet,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = ValenColors.Text2,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }

                // Footer: progress pills + navigation
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth().padding(top = Space.step1),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.step1)) {
                        Beta2Pages.indices.forEach { idx ->
                            val selected = idx == pageIndex
                            val w by animateDpAsState(if (selected) 24.dp else 8.dp, Motion.lean(), label = "pillW")
                            val col by animateColorAsState(
                                if (selected) ValenColors.Primary else Color.White.copy(alpha = 0.24f),
                                Motion.fade(),
                                label = "pillCol",
                            )
                            Box(
                                modifier = Modifier
                                    .width(w)
                                    .height(8.dp)
                                    .clip(Radii.pillShape)
                                    .background(col)
                                    .clickable { pageIndex = idx },
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(Space.step2)) {
                        if (pageIndex > 0) {
                            QuietButton(
                                label = "Back",
                                onClick = { pageIndex-- },
                            )
                        }
                        if (pageIndex < Beta2Pages.lastIndex) {
                            PrimaryButton(
                                label = "Next",
                                onClick = { pageIndex++ },
                            )
                        } else {
                            PrimaryButton(
                                label = "Start listening",
                                onClick = onDismiss,
                            )
                        }
                    }
                }
            }
        }
    }
}
