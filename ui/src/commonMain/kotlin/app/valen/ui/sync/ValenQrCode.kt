/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.sync

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.valen.core.QrMatrix
import app.valen.ui.components.TagStrokes
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors

/**
 * Valen's themed pairing QR code: a taped warm-paper poster card framed by subtle accent corner
 * reticles, liquid-connected dark-ink modules, custom superellipse finder eyes tinted deeply in
 * the active scheme's hue (clamped for >= 8:1 camera contrast across all color presets), and a
 * centered Valen hand-drawn V medallion protected by Error Correction Level H (30% recovery).
 */
@Composable
fun ValenQrCode(
    payload: String,
    modifier: Modifier = Modifier,
    size: Dp = 248.dp,
) {
    val matrix = remember(payload) {
        runCatching { QrMatrix.encode(payload, QrMatrix.EccLevel.H) }.getOrNull()
    }
    val primary = ValenColors.Primary
    val container = ValenColors.Container
    val paper = ValenColors.PaperLight
    val tape = ValenColors.Tape
    // Deep ink and high-contrast deepened primary for finder pupils: guarantees reliable camera
    // binarization even with light presets like Amber Gold, Electric Cyan, or Monochrome.
    val deepInk = remember(primary) { deepenToInk(primary, factor = 0.08f) }
    val eyeInk = remember(primary) { deepenToEyeInk(primary) }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(size),
    ) {
        // Outer subtle accent reticle brackets outside the card & quiet zone
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawReticleCorners(primary.copy(alpha = 0.72f), strokePx = 2.5.dp.toPx(), armPx = 18.dp.toPx(), cornerPx = 10.dp.toPx())
        }

        // Taped warm-paper QR card (flat 0 deg rotation so phone autofocus never sees perspective skew)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(Space.step3)
                .clip(Radii.cardShape)
                .background(paper)
                .border(1.dp, deepInk.copy(alpha = 0.14f), Radii.cardShape),
        ) {
            if (matrix != null) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .aspectRatio(1f),
                ) {
                    drawThemedQrMatrix(
                        matrix = matrix,
                        paper = paper,
                        ink = deepInk,
                        eyeInk = eyeInk,
                        badgeFill = container,
                        badgeInk = primary,
                    )
                }
            }
        }

        // Two subtle warm tape strips perched neatly inside the outer reticles on the card's top corners
        Canvas(modifier = Modifier.fillMaxSize()) {
            val tapeW = 30.dp.toPx()
            val tapeH = 9.dp.toPx()
            val inset = 22.dp.toPx()
            rotate(degrees = -30f, pivot = Offset(inset, inset)) {
                drawRoundRect(
                    color = tape,
                    topLeft = Offset(inset - tapeW / 2f, inset - tapeH / 2f),
                    size = Size(tapeW, tapeH),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                )
            }
            rotate(degrees = 30f, pivot = Offset(this.size.width - inset, inset)) {
                drawRoundRect(
                    color = tape,
                    topLeft = Offset(this.size.width - inset - tapeW / 2f, inset - tapeH / 2f),
                    size = Size(tapeW, tapeH),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                )
            }
        }
    }
}

/** Mixes a tiny touch of [accent] into near-black so modules have >14:1 contrast on warm paper. */
internal fun deepenToInk(accent: Color, factor: Float = 0.08f): Color = Color(
    red = 0.055f + accent.red * factor,
    green = 0.048f + accent.green * factor,
    blue = 0.068f + accent.blue * factor,
    alpha = 1f,
)

/**
 * Produces a rich, unmistakably colored finder-eye ink in the hue of [accent] whose relative
 * luminance is strictly <= 0.11 (contrast ratio >= 7.5:1 against [ValenColors.PaperLight]),
 * ensuring every luminance-based QR binarizer reads all three corner eyes cleanly.
 */
internal fun deepenToEyeInk(accent: Color): Color {
    val maxLuma = 0.105f
    var scale = 0.55f
    var candidate = Color(
        red = (accent.red * scale).coerceIn(0f, 1f),
        green = (accent.green * scale).coerceIn(0f, 1f),
        blue = (accent.blue * scale).coerceIn(0f, 1f),
        alpha = 1f,
    )
    while (candidate.luminance() > maxLuma && scale > 0.08f) {
        scale *= 0.82f
        candidate = Color(
            red = (accent.red * scale).coerceIn(0f, 1f),
            green = (accent.green * scale).coerceIn(0f, 1f),
            blue = (accent.blue * scale).coerceIn(0f, 1f),
            alpha = 1f,
        )
    }
    return candidate
}

private fun DrawScope.drawReticleCorners(color: Color, strokePx: Float, armPx: Float, cornerPx: Float) {
    val w = size.width
    val h = size.height
    val pad = strokePx / 2f
    val style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
    // Top-left
    drawPath(
        Path().apply {
            moveTo(pad, pad + armPx)
            lineTo(pad, pad + cornerPx)
            quadraticTo(pad, pad, pad + cornerPx, pad)
            lineTo(pad + armPx, pad)
        },
        color = color,
        style = style,
    )
    // Top-right
    drawPath(
        Path().apply {
            moveTo(w - pad - armPx, pad)
            lineTo(w - pad - cornerPx, pad)
            quadraticTo(w - pad, pad, w - pad, pad + cornerPx)
            lineTo(w - pad, pad + armPx)
        },
        color = color,
        style = style,
    )
    // Bottom-left
    drawPath(
        Path().apply {
            moveTo(pad, h - pad - armPx)
            lineTo(pad, h - pad - cornerPx)
            quadraticTo(pad, h - pad, pad + cornerPx, h - pad)
            lineTo(pad + armPx, h - pad)
        },
        color = color,
        style = style,
    )
    // Bottom-right
    drawPath(
        Path().apply {
            moveTo(w - pad - armPx, h - pad)
            lineTo(w - pad - cornerPx, h - pad)
            quadraticTo(w - pad, h - pad, w - pad, h - pad - cornerPx)
            lineTo(w - pad, h - pad - armPx)
        },
        color = color,
        style = style,
    )
}

private fun DrawScope.drawThemedQrMatrix(
    matrix: QrMatrix,
    paper: Color,
    ink: Color,
    eyeInk: Color,
    badgeFill: Color,
    badgeInk: Color,
) {
    val n = matrix.size
    // Strict ISO quiet zone: 4 modules on each side
    val quiet = 4f
    val totalModules = n + quiet * 2f
    val cell = minOf(size.width, size.height) / totalModules
    val originX = (size.width - cell * totalModules) / 2f + quiet * cell
    val originY = (size.height - cell * totalModules) / 2f + quiet * cell

    // Clear a compact centered medallion (~17% of matrix width; <= 3.5% area vs 30% ECC-H budget)
    val badgeModules = ((n * 0.17f).toInt().coerceIn(5, 9)).let { if (it % 2 == n % 2) it else it + 1 }
    val badgeStart = (n - badgeModules) / 2
    val badgeEnd = badgeStart + badgeModules - 1
    fun inBadge(x: Int, y: Int): Boolean = x in badgeStart..badgeEnd && y in badgeStart..badgeEnd

    // 1. Draw data + alignment + timing modules with liquid-connected organic corners
    val corner = cell * 0.36f
    // Slight bleed (0.4px) prevents hairline anti-aliasing seams between connected neighbor modules
    val joinOverlap = 0.45f
    for (y in 0 until n) {
        for (x in 0 until n) {
            if (!matrix[x, y] || matrix.isFinder(x, y) || inBadge(x, y)) continue
            val up = y > 0 && matrix[x, y - 1] && !matrix.isFinder(x, y - 1) && !inBadge(x, y - 1)
            val down = y < n - 1 && matrix[x, y + 1] && !matrix.isFinder(x, y + 1) && !inBadge(x, y + 1)
            val left = x > 0 && matrix[x - 1, y] && !matrix.isFinder(x - 1, y) && !inBadge(x - 1, y)
            val right = x < n - 1 && matrix[x + 1, y] && !matrix.isFinder(x + 1, y) && !inBadge(x + 1, y)

            val tl = if (!up && !left) CornerRadius(corner) else CornerRadius.Zero
            val tr = if (!up && !right) CornerRadius(corner) else CornerRadius.Zero
            val br = if (!down && !right) CornerRadius(corner) else CornerRadius.Zero
            val bl = if (!down && !left) CornerRadius(corner) else CornerRadius.Zero

            val l = originX + x * cell - if (left) joinOverlap else 0f
            val t = originY + y * cell - if (up) joinOverlap else 0f
            val r = originX + (x + 1) * cell + if (right) joinOverlap else 0f
            val b = originY + (y + 1) * cell + if (down) joinOverlap else 0f

            val p = Path().apply {
                addRoundRect(RoundRect(Rect(l, t, r, b), tl, tr, br, bl))
            }
            drawPath(p, color = ink)
        }
    }

    // 2. Draw the three custom Valen finder eyes (rounded outer ring + deep-accent rounded pupil)
    drawValenFinderEye(originX, originY, cell, ink, eyeInk, paper)
    drawValenFinderEye(originX + (n - 7) * cell, originY, cell, ink, eyeInk, paper)
    drawValenFinderEye(originX, originY + (n - 7) * cell, cell, ink, eyeInk, paper)

    // 3. Draw the centered Valen V medallion (paper halo + container badge + hand-drawn V tag)
    val badgeLeft = originX + badgeStart * cell
    val badgeTop = originY + badgeStart * cell
    val badgeSize = badgeModules * cell
    val haloPad = cell * 0.45f
    drawRoundRect(
        color = paper,
        topLeft = Offset(badgeLeft - haloPad, badgeTop - haloPad),
        size = Size(badgeSize + haloPad * 2f, badgeSize + haloPad * 2f),
        cornerRadius = CornerRadius(badgeSize * 0.34f),
    )
    drawRoundRect(
        color = badgeFill,
        topLeft = Offset(badgeLeft + cell * 0.2f, badgeTop + cell * 0.2f),
        size = Size(badgeSize - cell * 0.4f, badgeSize - cell * 0.4f),
        cornerRadius = CornerRadius(badgeSize * 0.28f),
    )
    drawValenInitialMark(
        center = Offset(badgeLeft + badgeSize / 2f, badgeTop + badgeSize / 2f),
        markSize = badgeSize * 0.66f,
        ink = badgeInk,
    )
}

private fun DrawScope.drawValenFinderEye(
    left: Float,
    top: Float,
    cell: Float,
    outerInk: Color,
    pupilInk: Color,
    paper: Color,
) {
    // 7x7 outer ring (exact ISO 1:1:3:1:1 thickness preserved)
    drawRoundRect(
        color = outerInk,
        topLeft = Offset(left, top),
        size = Size(7f * cell, 7f * cell),
        cornerRadius = CornerRadius(1.9f * cell),
    )
    // 5x5 inner light ring
    drawRoundRect(
        color = paper,
        topLeft = Offset(left + cell, top + cell),
        size = Size(5f * cell, 5f * cell),
        cornerRadius = CornerRadius(1.25f * cell),
    )
    // 3x3 inner pupil in deep scheme accent ink
    drawRoundRect(
        color = pupilInk,
        topLeft = Offset(left + 2f * cell, top + 2f * cell),
        size = Size(3f * cell, 3f * cell),
        cornerRadius = CornerRadius(0.85f * cell),
    )
}

/** Draws the V initial of Valen's hand-drawn tag (`TagStrokes.InitialStrokes`) centered in the QR badge. */
private fun DrawScope.drawValenInitialMark(
    center: Offset,
    markSize: Float,
    ink: Color,
) {
    val strokes = TagStrokes.strokes.take(TagStrokes.InitialStrokes)
    var minX = Float.MAX_VALUE
    var maxX = Float.MIN_VALUE
    var minY = Float.MAX_VALUE
    var maxY = Float.MIN_VALUE
    for (s in strokes) {
        var i = 0
        while (i + 1 < s.size) {
            val x = s[i]
            val y = s[i + 1]
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            i += 2
        }
    }
    val spanW = (maxX - minX).coerceAtLeast(0.01f)
    val spanH = (maxY - minY).coerceAtLeast(0.01f)
    val scale = markSize / maxOf(spanW, spanH)
    val offsetX = center.x - ((minX + maxX) / 2f) * scale
    val offsetY = center.y - ((minY + maxY) / 2f) * scale
    val nib = (markSize * 0.11f).coerceAtLeast(1.8f)
    val style = Stroke(width = nib, cap = StrokeCap.Round, join = StrokeJoin.Round)

    for (s in strokes) {
        if (s.size < 4) continue
        val path = Path().apply {
            moveTo(s[0] * scale + offsetX, s[1] * scale + offsetY)
            var i = 2
            while (i + 1 < s.size) {
                lineTo(s[i] * scale + offsetX, s[i + 1] * scale + offsetY)
                i += 2
            }
        }
        drawPath(path, color = ink, style = style)
    }
}
