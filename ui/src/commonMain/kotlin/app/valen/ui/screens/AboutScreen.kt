/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.valen.core.Contributor
import app.valen.core.Contributors
import app.valen.ui.components.Artwork
import app.valen.ui.components.ContentColumn
import app.valen.ui.components.ItemArrival
import app.valen.ui.components.KineticText
import app.valen.ui.components.PageBottom
import app.valen.ui.components.PageTop
import app.valen.ui.components.PrimaryButton
import app.valen.ui.components.QuietButton
import app.valen.ui.components.ScrollPage
import app.valen.ui.components.arrive
import app.valen.ui.components.hoverLift
import app.valen.ui.components.pasted
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.tap
import app.valen.ui.components.tilt
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.Squircle
import app.valen.ui.theme.ValenColors
import app.valen.ui.theme.timeStyle
import org.jetbrains.compose.resources.painterResource
import valen.ui.generated.resources.Res
import valen.ui.generated.resources.bade_profile

private const val GitHub = "https://github.com/dodo986"
private const val RepoUrl = "https://github.com/dodo986/valen"

/** The developer's picture, as GitHub has it now; the day in the address keeps it fresh daily. */
private fun githubAvatar(): String = "$GitHub.png?size=320&d=${System.currentTimeMillis() / 86_400_000L}"

/**
 * Who made Valen: two balanced editorial cards for the makers, followed by the open-source
 * contributors list sorted periodically by lines of code.
 */
@Composable
fun AboutScreen(
    modifier: Modifier = Modifier,
    version: String = "",
    contributors: List<Contributor>? = null,
    refreshContributors: Boolean = true,
) {
    val uri = LocalUriHandler.current
    var liveContributors by remember(contributors) {
        mutableStateOf(contributors ?: Contributors.cachedOrBundled())
    }
    LaunchedEffect(contributors, refreshContributors) {
        if (contributors == null && refreshContributors) {
            val fresh = Contributors.loadFresh()
            if (fresh.isNotEmpty()) liveContributors = fresh
        }
    }
    val shownContributors = contributors ?: liveContributors

    ScrollPage(key = "about", modifier = modifier.fillMaxSize()) {
        PageTop()
        ContentColumn {
            AboutHeader(version = version, onOpenRepo = { openLink(uri, RepoUrl) })
            Spacer(Modifier.height(Space.step8))

            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val side = maxWidth >= 780.dp
                val cardWidth = if (side) (maxWidth - Space.step5) / 2 else maxWidth
                val compactCardHeader = cardWidth < 360.dp
                val dodo: @Composable (Modifier) -> Unit = { m ->
                    MakerCard(
                        name = "dodo986",
                        shadow = "erdem",
                        roles = listOf("Main Developer", "Ui / Ux", "Maintainer", "Every other shit"),
                        picture = {
                            Artwork(
                                url = githubAvatar(),
                                shape = CircleShape,
                                iconSize = 34.dp,
                                modifier = Modifier.fillMaxSize(),
                            )
                        },
                        index = 2,
                        compactHeader = compactCardHeader,
                        action = {
                            PrimaryButton(
                                label = "GitHub",
                                icon = Icons.AutoMirrored.Rounded.OpenInNew,
                                small = true,
                                onClick = { openLink(uri, GitHub) },
                            )
                        },
                        modifier = m,
                    )
                }
                val valen: @Composable (Modifier) -> Unit = { m ->
                    val painter: Painter = painterResource(Res.drawable.bade_profile)
                    MakerCard(
                        name = "Valen",
                        shadow = "bade",
                        roles = listOf("Art", "Inspiration", "Existing", "Overall best person", "Motivation"),
                        picture = {
                            Image(
                                painter = painter,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        },
                        index = 4,
                        compactHeader = compactCardHeader,
                        action = null,
                        modifier = m,
                    )
                }
                if (side) {
                    val density = LocalDensity.current
                    var equalHeightPx by remember(cardWidth) { mutableStateOf(0) }
                    val equalMin = with(density) { equalHeightPx.toDp() }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(Space.step5),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        dodo(
                            Modifier
                                .weight(1f)
                                .heightIn(min = equalMin)
                                .onSizeChanged { if (it.height > equalHeightPx) equalHeightPx = it.height },
                        )
                        valen(
                            Modifier
                                .weight(1f)
                                .heightIn(min = equalMin)
                                .onSizeChanged { if (it.height > equalHeightPx) equalHeightPx = it.height },
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(Space.step4)) {
                        dodo(Modifier.fillMaxWidth())
                        valen(Modifier.fillMaxWidth())
                    }
                }
            }

            if (shownContributors.isNotEmpty()) {
                Spacer(Modifier.height(Space.step10))
                ContributorsSection(
                    contributors = shownContributors,
                    uri = uri,
                    startIndex = 7,
                )
            }
        }
        PageBottom()
    }
}

@Composable
private fun AboutHeader(version: String, onOpenRepo: () -> Unit) {
    val compact = LocalChrome.current.compact
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth < 520.dp
        val titleBlock: @Composable (Modifier) -> Unit = { m ->
            Column(modifier = m) {
                KineticText(
                    text = "About",
                    style = if (compact) MaterialTheme.typography.displaySmall else MaterialTheme.typography.displayMedium,
                    color = ValenColors.Text,
                    underline = ValenColors.Primary,
                )
                Spacer(Modifier.height(Space.step2))
                Text(
                    text = "Valen $version · GPL-3.0",
                    style = MaterialTheme.typography.bodyMedium,
                    color = ValenColors.Text2,
                    modifier = Modifier.arrive(1),
                )
            }
        }
        if (stacked) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.step4)) {
                titleBlock(Modifier.fillMaxWidth())
                Box(Modifier.arrive(1)) {
                    QuietButton(
                        label = "Repository",
                        icon = Icons.AutoMirrored.Rounded.OpenInNew,
                        small = true,
                        onClick = onOpenRepo,
                    )
                }
            }
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step4),
                modifier = Modifier.fillMaxWidth(),
            ) {
                titleBlock(Modifier.weight(1f))
                Box(Modifier.arrive(1)) {
                    QuietButton(
                        label = "Repository",
                        icon = Icons.AutoMirrored.Rounded.OpenInNew,
                        small = true,
                        onClick = onOpenRepo,
                    )
                }
            }
        }
    }
}

/** Opens [url] in the browser; on a desktop that cannot hand it over, through `xdg-open`. */
internal fun openLink(handler: UriHandler, url: String) {
    runCatching { handler.openUri(url) }.onFailure {
        runCatching { ProcessBuilder("xdg-open", url).start() }
    }
}

/**
 * Editorial credit card: portrait in an accented ring, primary name with secondary name beside/under
 * it, a hairline separator, and tactile role pills.
 */
@Composable
private fun MakerCard(
    name: String,
    shadow: String,
    roles: List<String>,
    picture: @Composable () -> Unit,
    index: Int,
    compactHeader: Boolean,
    action: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val source = rememberInteraction()
    val tint = ValenColors.Primary
    val cardShape = Radii.cardShape
    Column(
        verticalArrangement = Arrangement.spacedBy(Space.step5),
        modifier = modifier
            .arrive(index, ItemArrival.Slap)
            .pasted(seed = name.hashCode(), source = source)
            .hoverLift(source)
            .clip(cardShape)
            .background(ValenColors.Surface)
            .drawBehind {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(tint.copy(alpha = 0.09f), Color.Transparent),
                        center = Offset(size.width * 0.18f, size.height * 0.14f),
                        radius = size.maxDimension * 0.72f,
                    ),
                )
            }
            .border(1.dp, ValenColors.Hairline, cardShape)
            .padding(Space.step6),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.step4), modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step4),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(88.dp)
                        .tilt()
                        .border(2.5.dp, ValenColors.Primary, CircleShape)
                        .padding(5.dp)
                        .clip(CircleShape)
                        .background(ValenColors.Container),
                ) {
                    picture()
                }
                Column(
                    verticalArrangement = Arrangement.spacedBy(Space.step1),
                    modifier = Modifier.weight(1f).arrive(index + 1),
                ) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.displaySmall,
                        color = ValenColors.Text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = shadow,
                        style = MaterialTheme.typography.titleMedium,
                        color = ValenColors.Primary.copy(alpha = 0.7f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (action != null && !compactHeader) {
                    Box(Modifier.arrive(index + 2)) { action() }
                }
            }
            if (action != null && compactHeader) {
                Box(Modifier.arrive(index + 2)) { action() }
            }
        }

        Box(Modifier.fillMaxWidth().height(1.dp).background(ValenColors.Hairline))

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Space.step2),
            verticalArrangement = Arrangement.spacedBy(Space.step2),
            modifier = Modifier.fillMaxWidth(),
        ) {
            roles.forEachIndexed { i, role ->
                RolePill(
                    label = role,
                    modifier = Modifier.arrive(index + 2 + i, ItemArrival.Swing),
                )
            }
        }
    }
}

@Composable
private fun RolePill(label: String, modifier: Modifier = Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.step2),
        modifier = modifier
            .clip(Radii.pillShape)
            .background(ValenColors.Surface2)
            .border(1.dp, ValenColors.Hairline, Radii.pillShape)
            .padding(horizontal = Space.step3, vertical = 7.dp),
    ) {
        Box(
            Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(ValenColors.Primary),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = ValenColors.Text,
        )
    }
}

@Composable
private fun ContributorsSection(
    contributors: List<Contributor>,
    uri: UriHandler,
    startIndex: Int,
) {
    val maxAdditions = contributors.maxOfOrNull { it.additions }?.coerceAtLeast(1L) ?: 1L
    Column(verticalArrangement = Arrangement.spacedBy(Space.step4), modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .height(Layout.hitTarget)
                .arrive(startIndex, ItemArrival.Swing),
        ) {
            Text(
                text = "Contributors",
                style = MaterialTheme.typography.headlineMedium,
                color = ValenColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "Sorted by lines of code",
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text3,
            )
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val cols = when {
                maxWidth >= 960.dp -> contributors.size.coerceIn(1, 3)
                maxWidth >= 560.dp -> contributors.size.coerceIn(1, 2)
                else -> 1
            }
            val rows = contributors.chunked(cols)
            Column(verticalArrangement = Arrangement.spacedBy(Space.step4), modifier = Modifier.fillMaxWidth()) {
                rows.forEachIndexed { rowIdx, row ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(Space.step4),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        row.forEachIndexed { colIdx, contributor ->
                            val rank = rowIdx * cols + colIdx + 1
                            ContributorCard(
                                contributor = contributor,
                                rank = rank,
                                maxAdditions = maxAdditions,
                                index = startIndex + rank,
                                onClick = { openLink(uri, contributor.profileUrl) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(cols - row.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContributorCard(
    contributor: Contributor,
    rank: Int,
    maxAdditions: Long,
    index: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = rememberInteraction()
    val shape = remember { Squircle(22.dp) }
    val ringColor = if (rank == 1) ValenColors.Primary.copy(alpha = 0.65f) else ValenColors.Hairline
    val fillFraction = (contributor.additions.toFloat() / maxAdditions.toFloat()).coerceIn(0.08f, 1f)
    Column(
        verticalArrangement = Arrangement.spacedBy(Space.step3),
        modifier = modifier
            .arrive(index, ItemArrival.Slap)
            .hoverLift(source)
            .clip(shape)
            .background(ValenColors.Surface)
            .border(1.dp, ValenColors.Hairline, shape)
            .tap(onClick = onClick, shape = shape, source = source)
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
                    .size(52.dp)
                    .border(2.dp, ringColor, CircleShape)
                    .padding(3.dp)
                    .clip(CircleShape)
                    .background(ValenColors.Container),
            ) {
                Artwork(
                    url = contributor.avatarUrl,
                    shape = CircleShape,
                    iconSize = 22.dp,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(Space.step1),
                modifier = Modifier.weight(1f),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.step2),
                ) {
                    Text(
                        text = contributor.login,
                        style = MaterialTheme.typography.titleMedium,
                        color = ValenColors.Text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(
                        text = "#$rank",
                        style = timeStyle(),
                        color = if (rank == 1) ValenColors.Primary else ValenColors.Text3,
                        modifier = Modifier
                            .clip(Radii.pillShape)
                            .background(ValenColors.Surface2)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.step2),
                ) {
                    Text(
                        text = "+${formatCount(contributor.additions)}",
                        style = timeStyle(),
                        color = ValenColors.Success,
                    )
                    Text(
                        text = "-${formatCount(contributor.deletions)}",
                        style = timeStyle(),
                        color = ValenColors.Danger.copy(alpha = 0.85f),
                    )
                    val commitLabel = if (contributor.commits == 1) "1 commit" else "${formatCount(contributor.commits.toLong())} commits"
                    Text(
                        text = commitLabel,
                        style = timeStyle(),
                        color = ValenColors.Text3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                contentDescription = null,
                tint = ValenColors.Text3,
                modifier = Modifier.size(16.dp),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(Radii.pillShape)
                .background(ValenColors.Surface2),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fillFraction)
                    .fillMaxHeight()
                    .clip(Radii.pillShape)
                    .background(ValenColors.Primary),
            )
        }
    }
}

internal fun formatCount(n: Long): String {
    val digits = n.toString()
    if (digits.length <= 3) return digits
    val out = StringBuilder(digits.length + digits.length / 3)
    var count = 0
    for (i in digits.length - 1 downTo 0) {
        if (count > 0 && count % 3 == 0) out.append(',')
        out.append(digits[i])
        count++
    }
    return out.reverse().toString()
}
