/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.sync

import androidx.compose.runtime.Composable

/** True on platforms with a built-in live camera QR code scanner (Android). */
expect val supportsQrScanner: Boolean

/**
 * Full-screen built-in QR code scanner (CameraX + ZXing on Android; manual code entry modal on
 * desktop or devices without a camera).
 */
@Composable
expect fun QrScannerOverlay(
    visible: Boolean,
    statusText: String?,
    errorText: String?,
    busy: Boolean,
    onScanned: (String) -> Unit,
    onManualCode: (String) -> Unit,
    onDismiss: () -> Unit,
)
