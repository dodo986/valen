/* SPDX-License-Identifier: GPL-3.0-only */
// Adapted from Orpheon (https://github.com/kota-zo/Orpheon), base/engine-android, `AndroidEnvironment.kt`.
// See NOTICE.
package app.valen.host.android.engine

import android.media.MediaDrm
import android.os.Build
import app.myspoti.engine.Environment
import java.security.SecureRandom
import java.util.UUID

/** Wall clock and random hex identifiers matching browser crypto outputs. */
internal object AndroidEnvironment : Environment {
    private val random = SecureRandom()

    override fun nowMs(): Long = System.currentTimeMillis()

    override fun randomHex(chars: Int): String {
        val bytes = ByteArray((chars + 1) / 2)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }.take(chars)
    }
}

/** Widevine CDM availability and diagnostics on this device. */
internal object WidevineInfo {
    val WIDEVINE_UUID: UUID = UUID.fromString("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed")

    val available: Boolean by lazy {
        runCatching { MediaDrm.isCryptoSchemeSupported(WIDEVINE_UUID) }.getOrDefault(false)
    }

    /** "L1 18.0.0@...", "L3 16.1.0", or "unavailable: <why>". Read once. */
    val summary: String by lazy {
        runCatching {
            val drm = MediaDrm(WIDEVINE_UUID)
            try {
                "${drm.getPropertyString("securityLevel")} ${drm.getPropertyString("version")}"
            } finally {
                if (Build.VERSION.SDK_INT >= 28) drm.close() else @Suppress("DEPRECATION") drm.release()
            }
        }.getOrElse { "unavailable: ${it.message ?: it.javaClass.simpleName}" }
    }
}
