/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.sync

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.view.MotionEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.valen.core.SyncPairingCode
import app.valen.ui.SystemBack
import app.valen.ui.components.IconTap
import app.valen.ui.components.LinkField
import app.valen.ui.components.LiquidWait
import app.valen.ui.components.PrimaryButton
import app.valen.ui.components.QuietButton
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import app.valen.ui.typing
import app.valen.ui.util.HapticCue
import app.valen.ui.util.LocalHaptics
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlinx.coroutines.delay
import java.util.EnumMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

actual val supportsQrScanner: Boolean = true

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
    SystemBack(enabled = visible) { onDismiss() }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(Motion.enter()),
        exit = fadeOut(Motion.exit()),
    ) {
        AndroidQrScannerContent(
            statusText = statusText,
            errorText = errorText,
            busy = busy,
            onScanned = onScanned,
            onManualCode = onManualCode,
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun AndroidQrScannerContent(
    statusText: String?,
    errorText: String?,
    busy: Boolean,
    onScanned: (String) -> Unit,
    onManualCode: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptics = LocalHaptics.current
    val reduced = LocalReducedMotion.current
    val latestOnScanned by rememberUpdatedState(onScanned)

    val hasCameraFeature = remember(context) {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    }
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var permissionRequested by remember { mutableStateOf(false) }
    var manualMode by remember { mutableStateOf(!hasCameraFeature) }
    var manualInput by remember { mutableStateOf("") }
    var nonValenHint by remember { mutableStateOf<String?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var torchOn by remember { mutableStateOf(false) }
    var hasFlash by remember { mutableStateOf(false) }
    var activeCamera by remember { mutableStateOf<Camera?>(null) }
    val scanLocked = remember { AtomicBoolean(false) }

    LaunchedEffect(busy, errorText) {
        if (!busy && errorText != null) {
            // Brief cooldown so the person can read the error without re-scanning the same QR immediately.
            delay(1_800L)
            scanLocked.set(false)
        }
    }

    LaunchedEffect(nonValenHint) {
        if (nonValenHint != null) {
            delay(2_400L)
            nonValenHint = null
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
        permissionRequested = true
    }

    LaunchedEffect(hasCameraFeature, manualMode) {
        if (hasCameraFeature && !manualMode && !hasPermission && !permissionRequested) {
            permissionRequested = true
            runCatching { permLauncher.launch(Manifest.permission.CAMERA) }
        }
    }

    // Gentle stepped scan line inside viewfinder (zero frame loop under reduced motion)
    var beamProgress by remember { mutableFloatStateOf(0.5f) }
    LaunchedEffect(reduced, manualMode, hasPermission, busy) {
        if (reduced || manualMode || !hasPermission || busy) {
            beamProgress = 0.5f
            return@LaunchedEffect
        }
        var dir = 1f
        var pos = 0.15f
        while (true) {
            pos += dir * 0.032f
            if (pos >= 0.88f) {
                pos = 0.88f
                dir = -1f
            } else if (pos <= 0.12f) {
                pos = 0.12f
                dir = 1f
            }
            beamProgress = pos
            delay(48L)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ValenColors.Background),
    ) {
        if (!manualMode && hasCameraFeature && hasPermission && cameraError == null) {
            val analyzerExecutor = remember { Executors.newSingleThreadExecutor() }
            val reader = remember { ZxingFrameDecoder() }
            val disposed = remember { AtomicBoolean(false) }
            var boundProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
            var boundAnalysis by remember { mutableStateOf<ImageAnalysis?>(null) }

            DisposableEffect(Unit) {
                onDispose {
                    disposed.set(true)
                    runCatching { boundAnalysis?.clearAnalyzer() }
                    runCatching { boundProvider?.unbindAll() }
                    runCatching { analyzerExecutor.shutdown() }
                }
            }

            AndroidView(
                factory = { ctx ->
                    val previewView = PreviewView(ctx).apply {
                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                    }
                    val future = ProcessCameraProvider.getInstance(ctx)
                    future.addListener(
                        {
                            if (disposed.get() || analyzerExecutor.isShutdown) return@addListener
                            runCatching {
                                val provider = future.get()
                                if (disposed.get() || analyzerExecutor.isShutdown) return@runCatching
                                boundProvider = provider
                                val preview = Preview.Builder().build().also {
                                    it.surfaceProvider = previewView.surfaceProvider
                                }
                                val analysis = ImageAnalysis.Builder()
                                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                    .build()
                                    .also { ia ->
                                        ia.setAnalyzer(analyzerExecutor) { proxy ->
                                            try {
                                                if (!disposed.get() && !scanLocked.get()) {
                                                    val decoded = reader.decode(proxy)
                                                    if (decoded != null) {
                                                        if (SyncPairingCode.decode(decoded) != null) {
                                                            if (scanLocked.compareAndSet(false, true)) {
                                                                previewView.post {
                                                                    if (!disposed.get()) {
                                                                        runCatching { haptics.play(HapticCue.GlassSnap) }
                                                                        latestOnScanned(decoded)
                                                                    }
                                                                }
                                                            }
                                                        } else {
                                                            previewView.post {
                                                                if (!disposed.get()) {
                                                                    nonValenHint = "That's not a Valen sync QR code."
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            } catch (_: Throwable) {
                                                // Never let a malformed camera frame kill the analyzer thread.
                                            } finally {
                                                runCatching { proxy.close() }
                                            }
                                        }
                                    }
                                boundAnalysis = analysis
                                provider.unbindAll()
                                val selector = if (runCatching { provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) }.getOrDefault(false)) {
                                    CameraSelector.DEFAULT_BACK_CAMERA
                                } else {
                                    CameraSelector.DEFAULT_FRONT_CAMERA
                                }
                                val camera = provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                                activeCamera = camera
                                hasFlash = runCatching { camera.cameraInfo.hasFlashUnit() }.getOrDefault(false)
                                // Tap-to-focus on the viewfinder
                                previewView.setOnTouchListener { v, event ->
                                    if (event.action == MotionEvent.ACTION_UP) {
                                        runCatching {
                                            val point = previewView.meteringPointFactory.createPoint(event.x, event.y)
                                            val action = FocusMeteringAction.Builder(point)
                                                .setAutoCancelDuration(3, TimeUnit.SECONDS)
                                                .build()
                                            camera.cameraControl.startFocusAndMetering(action)
                                        }
                                        v.performClick()
                                    }
                                    true
                                }
                            }.onFailure { err ->
                                if (!disposed.get()) {
                                    cameraError = err.message ?: "Camera could not start."
                                }
                            }
                        },
                        ContextCompat.getMainExecutor(ctx),
                    )
                    previewView
                },
                modifier = Modifier.fillMaxSize(),
            )

            // Viewfinder vignette + themed Valen squircle frame
            val primary = ValenColors.Primary
            Canvas(modifier = Modifier.fillMaxSize()) {
                val frameSide = (minOf(size.width, size.height) * 0.68f).coerceAtMost(310.dp.toPx())
                val left = (size.width - frameSide) / 2f
                val top = (size.height - frameSide) / 2f - 28.dp.toPx()
                val rect = Rect(left, top, left + frameSide, top + frameSide)
                val cornerPx = 28.dp.toPx()
                val hole = Path().apply {
                    addRoundRect(RoundRect(rect, CornerRadius(cornerPx)))
                }
                clipPath(hole, clipOp = ClipOp.Difference) {
                    drawRect(Color.Black.copy(alpha = 0.68f))
                }
                // Corner accents
                val arm = 30.dp.toPx()
                val stroke = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                drawPath(
                    Path().apply {
                        moveTo(rect.left, rect.top + arm)
                        lineTo(rect.left, rect.top + cornerPx)
                        quadraticTo(rect.left, rect.top, rect.left + cornerPx, rect.top)
                        lineTo(rect.left + arm, rect.top)
                    },
                    color = primary,
                    style = stroke,
                )
                drawPath(
                    Path().apply {
                        moveTo(rect.right - arm, rect.top)
                        lineTo(rect.right - cornerPx, rect.top)
                        quadraticTo(rect.right, rect.top, rect.right, rect.top + cornerPx)
                        lineTo(rect.right, rect.top + arm)
                    },
                    color = primary,
                    style = stroke,
                )
                drawPath(
                    Path().apply {
                        moveTo(rect.left, rect.bottom - arm)
                        lineTo(rect.left, rect.bottom - cornerPx)
                        quadraticTo(rect.left, rect.bottom, rect.left + cornerPx, rect.bottom)
                        lineTo(rect.left + arm, rect.bottom)
                    },
                    color = primary,
                    style = stroke,
                )
                drawPath(
                    Path().apply {
                        moveTo(rect.right - arm, rect.bottom)
                        lineTo(rect.right - cornerPx, rect.bottom)
                        quadraticTo(rect.right, rect.bottom, rect.right, rect.bottom - cornerPx)
                        lineTo(rect.right, rect.bottom - arm)
                    },
                    color = primary,
                    style = stroke,
                )
                if (!reduced && !busy) {
                    val y = rect.top + rect.height * beamProgress
                    drawLine(
                        color = primary.copy(alpha = 0.72f),
                        start = Offset(rect.left + 18.dp.toPx(), y),
                        end = Offset(rect.right - 18.dp.toPx(), y),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }
        } else if (!manualMode) {
            // Permission needed or camera unavailable fallback
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(Space.step6),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Space.step3),
                    modifier = Modifier
                        .widthIn(max = 360.dp)
                        .clip(Radii.cardShape)
                        .background(ValenColors.Surface)
                        .border(1.dp, ValenColors.Hairline, Radii.cardShape)
                        .padding(Space.step6),
                ) {
                    Text(
                        text = if (cameraError != null) "Camera unavailable" else "Camera access needed",
                        style = MaterialTheme.typography.headlineSmall,
                        color = ValenColors.Text,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = cameraError
                            ?: "Valen uses your camera only to scan the sync QR code shown on your desktop.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = ValenColors.Text2,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(Space.step2))
                    if (cameraError == null && hasCameraFeature) {
                        PrimaryButton(
                            label = "Allow camera",
                            onClick = { permLauncher.launch(Manifest.permission.CAMERA) },
                        )
                        QuietButton(
                            label = "Open app settings",
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.fromParts("package", context.packageName, null),
                                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                            },
                        )
                    }
                    QuietButton(
                        label = "Enter code manually",
                        onClick = { manualMode = true },
                    )
                }
            }
        } else {
            // Manual pairing code entry view
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(Space.step6),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Space.step4),
                    modifier = Modifier
                        .widthIn(max = 420.dp)
                        .clip(Radii.cardShape)
                        .background(ValenColors.Surface)
                        .border(1.dp, ValenColors.Hairline, Radii.cardShape)
                        .padding(Space.step6),
                ) {
                    Text(
                        text = "Enter sync code",
                        style = MaterialTheme.typography.headlineSmall,
                        color = ValenColors.Text,
                    )
                    Text(
                        text = "Copy the code under the QR on desktop and paste it here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = ValenColors.Text2,
                        textAlign = TextAlign.Center,
                    )
                    LinkField(
                        value = manualInput,
                        onValueChange = { manualInput = it },
                        placeholder = "valen:s1:...",
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (!errorText.isNullOrBlank()) {
                        Text(
                            text = errorText,
                            style = MaterialTheme.typography.bodySmall,
                            color = ValenColors.Danger,
                            textAlign = TextAlign.Center,
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(Space.step2),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (hasCameraFeature) {
                            QuietButton(
                                label = "Use camera",
                                icon = Icons.Rounded.QrCodeScanner,
                                onClick = {
                                    manualMode = false
                                    scanLocked.set(false)
                                },
                            )
                        }
                        PrimaryButton(
                            label = if (busy) "Connecting…" else "Connect",
                            enabled = manualInput.isNotBlank() && !busy,
                            onClick = { onManualCode(manualInput.trim()) },
                        )
                    }
                }
            }
        }

        // Top controls bar (close + torch)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = Space.step4, vertical = Space.step3),
        ) {
            IconTap(
                icon = Icons.Rounded.Close,
                label = "Close scanner",
                onClick = onDismiss,
                tint = ValenColors.Text,
                modifier = Modifier
                    .clip(Radii.pillShape)
                    .background(ValenColors.Surface.copy(alpha = 0.86f)),
            )
            Spacer(Modifier.weight(1f))
            if (!manualMode && hasFlash && hasPermission && cameraError == null) {
                IconTap(
                    icon = if (torchOn) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                    label = if (torchOn) "Turn flashlight off" else "Turn flashlight on",
                    tint = if (torchOn) ValenColors.Primary else ValenColors.Text,
                    onClick = {
                        val next = !torchOn
                        torchOn = next
                        runCatching { activeCamera?.cameraControl?.enableTorch(next) }
                    },
                    modifier = Modifier
                        .clip(Radii.pillShape)
                        .background(ValenColors.Surface.copy(alpha = 0.86f)),
                )
            }
        }

        // Bottom status & manual toggle pill (camera mode)
        if (!manualMode) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Space.step3),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = Space.step5, vertical = Space.step6),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.step2),
                    modifier = Modifier
                        .clip(Radii.pillShape)
                        .background(ValenColors.Surface.copy(alpha = 0.92f))
                        .border(1.dp, ValenColors.Hairline, Radii.pillShape)
                        .padding(horizontal = Space.step4, vertical = Space.step2),
                ) {
                    if (busy) {
                        LiquidWait(modifier = Modifier.size(18.dp), color = ValenColors.Primary)
                    }
                    val shownMessage = errorText ?: nonValenHint ?: statusText ?: "Point at the QR code on desktop"
                    val msgColor = when {
                        errorText != null -> ValenColors.Danger
                        nonValenHint != null -> ValenColors.Primary
                        else -> ValenColors.Text
                    }
                    Text(
                        text = shownMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = msgColor,
                        textAlign = TextAlign.Center,
                    )
                }
                QuietButton(
                    label = "Enter code manually",
                    icon = Icons.Rounded.Keyboard,
                    onClick = { manualMode = true },
                )
            }
        }
    }
}

/**
 * Fast, allocation-conscious Y-plane ZXing QR decoder for CameraX `ImageProxy` frames.
 * Alternates centered crop and full frame, tries `HybridBinarizer` then `GlobalHistogramBinarizer`,
 * and periodically tests inverted luminance to handle glossy screen glare cleanly.
 */
private class ZxingFrameDecoder {
    private val frameCounter = AtomicInteger(0)
    private val reader = QRCodeReader()
    private val hints = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java).apply {
        put(DecodeHintType.POSSIBLE_FORMATS, listOf(BarcodeFormat.QR_CODE))
        put(DecodeHintType.TRY_HARDER, true)
        put(DecodeHintType.CHARACTER_SET, "UTF-8")
    }
    private var yBuffer = ByteArray(0)

    fun decode(proxy: ImageProxy): String? {
        val plane = proxy.planes.firstOrNull() ?: return null
        val w = proxy.width
        val h = proxy.height
        if (w <= 0 || h <= 0) return null

        val rowStride = plane.rowStride
        if (rowStride <= 0) return null
        val buf = plane.buffer
        val needed = w * h
        if (yBuffer.size < needed) yBuffer = ByteArray(needed)
        buf.rewind()
        val avail = buf.remaining()
        if (avail <= 0) return null
        if (rowStride == w && avail >= needed) {
            buf.get(yBuffer, 0, needed)
        } else {
            val row = ByteArray(rowStride)
            var offset = 0
            for (y in 0 until h) {
                val remaining = buf.remaining()
                if (remaining <= 0) break
                val toRead = minOf(rowStride, remaining)
                buf.get(row, 0, toRead)
                val copyLen = minOf(w, toRead)
                System.arraycopy(row, 0, yBuffer, offset, copyLen)
                if (copyLen < w) yBuffer.fill(0, offset + copyLen, offset + w)
                offset += w
            }
            if (offset < needed) yBuffer.fill(0, offset, needed)
        }

        val frame = frameCounter.incrementAndGet()
        val crop = (frame % 2 == 1)
        val left = if (crop) (w * 0.12f).toInt() else 0
        val top = if (crop) (h * 0.12f).toInt() else 0
        val cw = if (crop) (w - left * 2).coerceAtLeast(1) else w
        val ch = if (crop) (h - top * 2).coerceAtLeast(1) else h

        val source = PlanarYUVLuminanceSource(yBuffer, w, h, left, top, cw, ch, false)
        tryDecode(BinaryBitmap(HybridBinarizer(source)))?.let { return it }
        tryDecode(BinaryBitmap(GlobalHistogramBinarizer(source)))?.let { return it }
        if (frame % 4 == 0) {
            tryDecode(BinaryBitmap(HybridBinarizer(source.invert())))?.let { return it }
        }
        return null
    }

    private fun tryDecode(bitmap: BinaryBitmap): String? =
        try {
            reader.decode(bitmap, hints)?.text
        } catch (_: Exception) {
            null
        } finally {
            reader.reset()
        }
}
