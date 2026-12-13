/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.sound

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.valen.core.AutoEqCatalog
import app.valen.core.AutoEqHeadphone
import app.valen.core.AutoEqTuning
import app.valen.core.EqFilterType
import app.valen.core.PARAMETRIC_EQ_MAX_BANDS
import app.valen.core.ParametricBand
import app.valen.core.ParametricEq
import app.valen.core.ParametricPreset
import app.valen.core.ParametricPresets
import app.valen.core.SoundEffects
import app.valen.ui.components.QuietButton
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

private const val MIN_HZ = 20f
private const val MAX_HZ = 20_000f
private val LOG_SPAN = ln((MAX_HZ / MIN_HZ).toDouble())

private fun hzToX(hz: Float, width: Float): Float =
    ((ln((hz.coerceIn(MIN_HZ, MAX_HZ) / MIN_HZ).toDouble()) / LOG_SPAN).toFloat() * width).coerceIn(0f, width)

private fun xToHz(x: Float, width: Float): Float {
    val t = (x / width.coerceAtLeast(1f)).coerceIn(0f, 1f)
    return (MIN_HZ * (MAX_HZ / MIN_HZ).pow(t)).coerceIn(MIN_HZ, MAX_HZ)
}

private fun dbToY(db: Float, height: Float): Float =
    ((12f - db.coerceIn(-12f, 12f)) / 24f) * height

private fun yToDb(y: Float, height: Float): Float =
    (12f - (y / height.coerceAtLeast(1f)).coerceIn(0f, 1f) * 24f).coerceIn(-12f, 12f)

/**
 * Interactive 20-band Parametric EQ + AutoEQ headphone matcher in Valen's Sound Notebook style.
 */
@Composable
internal fun ParametricEqEditor(
    eq: ParametricEq,
    autoEq: AutoEqCatalog?,
    onChange: (ParametricEq) -> Unit,
    onNotice: (String) -> Unit,
) {
    val norm = remember(eq) { eq.normalized() }
    var selected by remember { mutableIntStateOf(0) }
    if (selected !in norm.bands.indices && norm.bands.isNotEmpty()) selected = 0

    var showAutoEq by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val primary = ValenColors.Primary
    val ink = ValenColors.Text
    val hairline = ValenColors.Hairline

    val curvePath = remember { Path() }
    var hoveredBand by remember { mutableIntStateOf(-1) }
    var draggingBand by remember { mutableIntStateOf(-1) }
    val currentNorm by rememberUpdatedState(norm)
    val currentOnChange by rememberUpdatedState(onChange)
    val currentSelected by rememberUpdatedState(selected)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(196.dp)
            .clip(Radii.rowShape)
            .background(ValenColors.Surface.copy(alpha = 0.45f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 14.dp)
                .pointerInput(Unit) {
                    var lastEmptyTapMs = 0L
                    var lastEmptyTapPos = Offset.Zero
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val hitRadiusPx = 28.dp.toPx()
                        val bands = currentNorm.bands
                        val hitIdx = bands.indices
                            .map { i ->
                                val b = bands[i]
                                val dx = hzToX(b.frequency, w) - down.position.x
                                val dy = dbToY(b.gain, h) - down.position.y
                                i to (dx * dx + dy * dy)
                            }
                            .filter { it.second <= hitRadiusPx * hitRadiusPx }
                            .minByOrNull { it.second }
                            ?.first ?: -1

                        if (hitIdx >= 0) {
                            selected = hitIdx
                            draggingBand = hitIdx
                            down.consume()
                            var prevDb = bands[hitIdx].gain
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Main)
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull()
                                if (ch == null || !ch.pressed) break
                                if (ch.position != ch.previousPosition) {
                                    ch.consume()
                                    val hz = xToHz(ch.position.x, w)
                                    var db = yToDb(ch.position.y, h)
                                    if (abs(db) < 0.45f) db = 0f
                                    if ((prevDb < 0f && db >= 0f) || (prevDb > 0f && db <= 0f) || (prevDb != 0f && db == 0f)) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    prevDb = db
                                    val latest = currentNorm
                                    if (hitIdx in latest.bands.indices) {
                                        val list = latest.bands.toMutableList()
                                        list[hitIdx] = list[hitIdx].copy(frequency = hz, gain = db).normalized()
                                        currentOnChange(latest.copy(enabled = true, bands = list))
                                    }
                                }
                            }
                            draggingBand = -1
                        } else {
                            val now = System.currentTimeMillis()
                            val distSq = (down.position - lastEmptyTapPos).getDistanceSquared()
                            if (now - lastEmptyTapMs <= 340L && distSq <= 28.dp.toPx() * 28.dp.toPx()) {
                                val latest = currentNorm
                                if (latest.bands.size < PARAMETRIC_EQ_MAX_BANDS) {
                                    val hz = xToHz(down.position.x, w)
                                    val db = yToDb(down.position.y, h)
                                    val added = ParametricBand(EqFilterType.PEAKING, hz, db, 1.4f).normalized()
                                    val next = (latest.bands + added).sortedBy { it.frequency }
                                    selected = next.indexOf(added).coerceAtLeast(0)
                                    currentOnChange(latest.copy(enabled = true, bands = next))
                                }
                                lastEmptyTapMs = 0L
                            } else {
                                lastEmptyTapMs = now
                                lastEmptyTapPos = down.position
                            }
                        }
                    }
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        val hoverRadiusPx = 26.dp.toPx()
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Main)
                            val ch = ev.changes.firstOrNull() ?: continue
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            when (ev.type) {
                                PointerEventType.Move -> {
                                    val bands = currentNorm.bands
                                    hoveredBand = bands.indices
                                        .map { i ->
                                            val b = bands[i]
                                            val dx = hzToX(b.frequency, w) - ch.position.x
                                            val dy = dbToY(b.gain, h) - ch.position.y
                                            i to (dx * dx + dy * dy)
                                        }
                                        .filter { it.second <= hoverRadiusPx * hoverRadiusPx }
                                        .minByOrNull { it.second }
                                        ?.first ?: -1
                                }
                                PointerEventType.Exit -> hoveredBand = -1
                                PointerEventType.Scroll -> {
                                    val scrollY = ch.scrollDelta.y
                                    if (scrollY != 0f) {
                                        val latest = currentNorm
                                        val idx = if (hoveredBand in latest.bands.indices) hoveredBand else currentSelected
                                        if (idx in latest.bands.indices) {
                                            ch.consume()
                                            val band = latest.bands[idx]
                                            val nextQ = (band.q * (1f - scrollY * 0.12f)).coerceIn(0.2f, 10f)
                                            val list = latest.bands.toMutableList()
                                            list[idx] = band.copy(q = nextQ).normalized()
                                            currentOnChange(latest.copy(enabled = true, bands = list))
                                        }
                                    }
                                }
                                else -> Unit
                            }
                        }
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val zeroY = dbToY(0f, h)
                drawLine(hairline, Offset(0f, zeroY), Offset(w, zeroY), strokeWidth = 1.dp.toPx())
                listOf(100f, 1000f, 10_000f).forEach { mark ->
                    val x = hzToX(mark, w)
                    drawLine(hairline, Offset(x, 0f), Offset(x, h), strokeWidth = 1.dp.toPx())
                }
                curvePath.reset()
                val steps = 96
                for (s in 0..steps) {
                    val x = w * s / steps
                    val hz = xToHz(x, w)
                    val y = dbToY(norm.responseDb(hz), h)
                    if (s == 0) curvePath.moveTo(x, y) else curvePath.lineTo(x, y)
                }
                drawPath(curvePath, primary, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                norm.bands.forEachIndexed { idx, band ->
                    val cx = hzToX(band.frequency, w)
                    val cy = dbToY(band.gain, h)
                    val isSel = idx == selected
                    val isHov = idx == hoveredBand
                    if (isSel || isHov) {
                        drawCircle(
                            color = primary.copy(alpha = if (isSel) 0.24f else 0.16f),
                            radius = 12.dp.toPx(),
                            center = Offset(cx, cy),
                        )
                    }
                    drawCircle(
                        color = if (isSel) primary else ink.copy(alpha = if (isHov) 0.92f else 0.72f),
                        radius = when {
                            isSel -> 6.5.dp.toPx()
                            isHov -> 5.5.dp.toPx()
                            else -> 4.2.dp.toPx()
                        },
                        center = Offset(cx, cy),
                    )
                }
            }
        }
        val activeIdx = when {
            draggingBand in norm.bands.indices -> draggingBand
            hoveredBand in norm.bands.indices -> hoveredBand
            selected in norm.bands.indices -> selected
            else -> -1
        }
        norm.bands.getOrNull(activeIdx)?.let { b ->
            val gainStr = if (b.type == EqFilterType.HIGH_PASS || b.type == EqFilterType.LOW_PASS) {
                filterLabel(b.type)
            } else {
                val g = ((b.gain * 10f).roundToInt() / 10f)
                "${if (g > 0f) "+" else ""}$g dB"
            }
            val qStr = "Q ${((b.q * 100f).roundToInt() / 100f)}"
            Text(
                text = "${SoundEffects.hertz(b.frequency)} · $gainStr · $qStr",
                style = MaterialTheme.typography.labelSmall,
                color = ValenColors.Text,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .clip(Radii.pillShape)
                    .background(ValenColors.Background.copy(alpha = 0.75f))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }

    Spacer(Modifier.height(Space.step2))
    Text(
        "Drag dots or use sliders below. Scroll over the graph for Q; double-click to add a band.",
        style = MaterialTheme.typography.bodySmall,
        color = ValenColors.Text2,
    )
    Spacer(Modifier.height(Space.step3))

    Row(
        horizontalArrangement = Arrangement.spacedBy(Space.step2),
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    ) {
        norm.bands.forEachIndexed { i, b ->
            val active = i == selected
            Box(
                modifier = Modifier
                    .clip(Radii.pillShape)
                    .background(if (active) ValenColors.Container else ValenColors.Surface)
                    .clickable { selected = i }
                    .padding(horizontal = Space.step3, vertical = 6.dp),
            ) {
                Text(
                    SoundEffects.hertz(b.frequency),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (active) ValenColors.OnContainer else ValenColors.Text2,
                )
            }
        }
        if (norm.bands.size < PARAMETRIC_EQ_MAX_BANDS) {
            Box(
                modifier = Modifier
                    .clip(Radii.pillShape)
                    .background(ValenColors.Surface)
                    .clickable {
                        val added = ParametricBand(EqFilterType.PEAKING, freeFrequency(norm.bands), 0f, 1.4f)
                        val next = (norm.bands + added).sortedBy { it.frequency }
                        selected = next.indexOf(added).coerceAtLeast(0)
                        onChange(norm.copy(enabled = true, bands = next))
                    }
                    .padding(horizontal = Space.step3, vertical = 6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Rounded.Add, contentDescription = "Add band", tint = ValenColors.Text, modifier = Modifier.size(16.dp))
                    Text("Band", style = MaterialTheme.typography.labelMedium, color = ValenColors.Text)
                }
            }
        }
    }

    val current = norm.bands.getOrNull(selected)
    if (current != null) {
        Spacer(Modifier.height(Space.step3))
        Row(
            horizontalArrangement = Arrangement.spacedBy(Space.step2),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        ) {
            EqFilterType.entries.forEach { t ->
                val isSel = current.type == t
                Box(
                    modifier = Modifier
                        .clip(Radii.pillShape)
                        .background(if (isSel) ValenColors.Container else ValenColors.Surface)
                        .clickable {
                            val list = norm.bands.toMutableList()
                            list[selected] = current.copy(type = t).normalized()
                            onChange(norm.copy(enabled = true, bands = list))
                        }
                        .padding(horizontal = Space.step3, vertical = 5.dp),
                ) {
                    Text(filterLabel(t), style = MaterialTheme.typography.labelSmall, color = if (isSel) ValenColors.OnContainer else ValenColors.Text2)
                }
            }
            if (norm.bands.size > 1) {
                Icon(
                    Icons.Rounded.DeleteOutline,
                    contentDescription = "Remove band",
                    tint = ValenColors.Danger,
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable {
                            val list = norm.bands.toMutableList().also { it.removeAt(selected) }
                            selected = selected.coerceAtMost(list.lastIndex.coerceAtLeast(0))
                            onChange(norm.copy(bands = list))
                        }
                        .padding(4.dp),
                )
            }
        }
        Spacer(Modifier.height(Space.step2))
        val freqT = (ln((current.frequency.coerceIn(MIN_HZ, MAX_HZ) / MIN_HZ).toDouble()) / LOG_SPAN).toFloat().coerceIn(0f, 1f)
        PencilSlider(
            "Frequency",
            freqT,
            { t ->
                val nextHz = (MIN_HZ * (MAX_HZ / MIN_HZ).pow(t.coerceIn(0f, 1f))).coerceIn(MIN_HZ, MAX_HZ)
                val list = norm.bands.toMutableList()
                list[selected] = current.copy(frequency = nextHz).normalized()
                onChange(norm.copy(enabled = true, bands = list))
            },
            0f..1f,
            { t -> SoundEffects.hertz((MIN_HZ * (MAX_HZ / MIN_HZ).pow(t.coerceIn(0f, 1f))).coerceIn(MIN_HZ, MAX_HZ)) },
            rest = 0.56f,
        )
        if (current.type != EqFilterType.HIGH_PASS && current.type != EqFilterType.LOW_PASS) {
            Spacer(Modifier.height(Space.step2))
            PencilSlider(
                "Gain",
                current.gain,
                { g ->
                    val list = norm.bands.toMutableList()
                    list[selected] = current.copy(gain = g).normalized()
                    onChange(norm.copy(enabled = true, bands = list))
                },
                -12f..12f,
                { "${((it * 10f).roundToInt() / 10f)} dB" },
                rest = 0f,
                step = 0.5f,
            )
        }
        Spacer(Modifier.height(Space.step2))
        PencilSlider(
            "Q",
            current.q,
            { q ->
                val list = norm.bands.toMutableList()
                list[selected] = current.copy(q = q).normalized()
                onChange(norm.copy(enabled = true, bands = list))
            },
            0.2f..10f,
            { ((it * 100f).roundToInt() / 100f).toString() },
            rest = 1f,
            step = 0.05f,
        )
    }

    Spacer(Modifier.height(Space.step2))
    PencilSlider(
        "Preamp",
        norm.preamp,
        { p -> onChange(norm.copy(enabled = true, preamp = p)) },
        -12f..12f,
        { "${((it * 10f).roundToInt() / 10f)} dB" },
        rest = 0f,
        step = 0.5f,
    )

    Spacer(Modifier.height(Space.step3))
    Row(
        horizontalArrangement = Arrangement.spacedBy(Space.step2),
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    ) {
        ParametricPresets.all.forEach { preset ->
            QuietButton(
                label = preset.name,
                small = true,
                onClick = { onChange(ParametricEq(enabled = true, preamp = preset.preamp, bands = preset.bands).normalized()) },
            )
        }
    }

    Spacer(Modifier.height(Space.step3))
    Row(
        horizontalArrangement = Arrangement.spacedBy(Space.step2),
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    ) {
        if (autoEq != null) {
            QuietButton(
                label = if (showAutoEq) "Hide AutoEQ" else "AutoEQ headphones",
                icon = Icons.Rounded.Headphones,
                small = true,
                onClick = { showAutoEq = !showAutoEq },
            )
        }
        QuietButton(
            label = "Paste",
            icon = Icons.Rounded.ContentPaste,
            small = true,
            onClick = {
                val clip = clipboard.getText()?.text?.trim().orEmpty()
                if (clip.isEmpty()) {
                    onNotice("Clipboard is empty")
                    return@QuietButton
                }
                val parsed = runCatching { ParametricPresets.parse(clip) }.getOrNull()
                    ?: runCatching { ParametricPresets.parseAutoEq(clip) }.getOrNull()?.takeIf { it.bands.isNotEmpty() }
                if (parsed == null) {
                    onNotice("Not a valid AutoEQ or Astra preset")
                } else {
                    onChange(ParametricEq(enabled = true, preamp = parsed.preamp, bands = parsed.bands).normalized())
                    onNotice("Loaded ${parsed.name}")
                }
            },
        )
        QuietButton(
            label = "Copy JSON",
            icon = Icons.Rounded.ContentCopy,
            small = true,
            onClick = {
                val out = ParametricPresets.serialize(ParametricPreset("Valen EQ", norm.preamp, norm.bands))
                clipboard.setText(AnnotatedString(out))
                onNotice("Copied preset JSON")
            },
        )
    }

    if (showAutoEq && autoEq != null) {
        Spacer(Modifier.height(Space.step4))
        AutoEqPanel(
            autoEq = autoEq,
            onApply = { preset ->
                onChange(ParametricEq(enabled = true, preamp = preset.preamp, bands = preset.bands).normalized())
                onNotice("Applied ${preset.name}")
                showAutoEq = false
            },
        )
    }
}

@Composable
private fun AutoEqPanel(
    autoEq: AutoEqCatalog,
    onApply: (ParametricPreset) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var models by remember { mutableStateOf<List<AutoEqHeadphone>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var bands by remember { mutableIntStateOf(10) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(query) {
        loading = true
        error = null
        delay(220)
        runCatching { autoEq.search(query, 40) }
            .onSuccess { models = it; loading = false }
            .onFailure { error = it.message ?: "Could not load AutoEQ"; loading = false }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Radii.rowShape)
            .background(ValenColors.Surface.copy(alpha = 0.6f))
            .padding(Space.step4),
    ) {
        Text("AutoEQ headphone profiles", style = MaterialTheme.typography.titleSmall, color = ValenColors.Text)
        Spacer(Modifier.height(Space.step2))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            placeholder = { Text("Search model (e.g. HD 600, WH-1000XM5)") },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(Space.step2))
        Row(horizontalArrangement = Arrangement.spacedBy(Space.step2), verticalAlignment = Alignment.CenterVertically) {
            Text("Bands", style = MaterialTheme.typography.labelMedium, color = ValenColors.Text2)
            AutoEqTuning.BandChoices.forEach { count ->
                val sel = bands == count
                Box(
                    modifier = Modifier
                        .clip(Radii.pillShape)
                        .background(if (sel) ValenColors.Container else ValenColors.Surface)
                        .clickable { bands = count }
                        .padding(horizontal = Space.step3, vertical = 4.dp),
                ) {
                    Text("$count", style = MaterialTheme.typography.labelSmall, color = if (sel) ValenColors.OnContainer else ValenColors.Text2)
                }
            }
        }
        Spacer(Modifier.height(Space.step3))
        if (loading) {
            Text("Searching AutoEQ database…", style = MaterialTheme.typography.bodySmall, color = ValenColors.Text2)
        } else if (error != null) {
            Text(error!!, style = MaterialTheme.typography.bodySmall, color = ValenColors.Danger)
        } else {
            models.take(8).forEach { model ->
                val entry = model.entries.firstOrNull() ?: return@forEach
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Radii.rowShape)
                        .clickable {
                            scope.launch {
                                runCatching { autoEq.presetFor(entry.id, AutoEqTuning(bands = bands)) }
                                    .onSuccess(onApply)
                                    .onFailure { error = it.message ?: "Failed to load profile" }
                            }
                        }
                        .padding(vertical = 8.dp, horizontal = Space.step2),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(model.name, style = MaterialTheme.typography.titleSmall, color = ValenColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${model.form} · ${entry.label}", style = MaterialTheme.typography.bodySmall, color = ValenColors.Text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

private fun filterLabel(t: EqFilterType): String = when (t) {
    EqFilterType.PEAKING -> "Peak"
    EqFilterType.LOW_SHELF -> "Low shelf"
    EqFilterType.HIGH_SHELF -> "High shelf"
    EqFilterType.HIGH_PASS -> "High pass"
    EqFilterType.LOW_PASS -> "Low pass"
}

private fun freeFrequency(bands: List<ParametricBand>): Float {
    if (bands.isEmpty()) return 1000f
    val sorted = (listOf(MIN_HZ) + bands.map { it.frequency } + listOf(MAX_HZ)).sorted()
    var bestGap = 0.0
    var bestHz = 1000f
    for (i in 0 until sorted.lastIndex) {
        val a = ln(sorted[i].toDouble())
        val b = ln(sorted[i + 1].toDouble())
        if (b - a > bestGap) {
            bestGap = b - a
            bestHz = kotlin.math.exp((a + b) / 2.0).toFloat()
        }
    }
    return bestHz.coerceIn(MIN_HZ, MAX_HZ)
}
