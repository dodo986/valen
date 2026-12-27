/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import android.graphics.ColorMatrixColorFilter
import android.graphics.Shader
import android.os.Build
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect

/**
 * Android blurs a layer from 12 (API 31). Below 12 the glass falls back to its near-opaque fill,
 * since an unblurred page behind chrome is unreadable.
 *
 * Uses Android's built-in static blur + saturation `RenderEffect` chain (no AGSL `RuntimeShader`
 * lens refraction pass on mobile): built once per blur/vibrancy pair, zero native uniform mutation
 * while RenderThread draws, and dramatically lower fragment load on Mali/Adreno GPUs.
 */
internal actual object GlassBlur {
    actual val supported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    // 4x downscale cuts mobile GPU blur fillrate by 16x vs native res;
    // behind a 30dp Gaussian blur high-frequency detail is already gone so the look is identical.
    actual val downscale: Float = 4f

    actual fun effect(): GlassEffect? = if (supported) AndroidGlassEffect() else null
}

/**
 * One surface's static blur + vibrancy chain built once and reused across every resize/animation
 * frame (never rebuilding native `RenderEffect`s during height springs or pours).
 */
private class AndroidGlassEffect : GlassEffect {
    private var blurRadius = -1f
    private var saturation = -1f
    private var blurred: android.graphics.RenderEffect? = null
    private var vivid: android.graphics.RenderEffect? = null
    private var chain: android.graphics.RenderEffect? = null
    private var compose: RenderEffect? = null

    override fun apply(
        width: Float,
        height: Float,
        inset: Float,
        corner: Float,
        blur: Float,
        depth: Float,
        bend: Float,
        dispersion: Float,
        vibrancy: Float,
    ): RenderEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        if (!width.isFinite() || !height.isFinite() || width < 2f || height < 2f) return null
        if (!blur.isFinite() || !vibrancy.isFinite()) return null
        return runCatching {
            val sigma = (blur / 2f)
                .let { s -> if (Build.VERSION.SDK_INT <= 34) s.coerceAtMost(54f) else s }
                .coerceAtLeast(0.5f)
            if (blurred == null || blurRadius != sigma) {
                blurred = android.graphics.RenderEffect.createBlurEffect(sigma, sigma, Shader.TileMode.CLAMP)
                blurRadius = sigma
                chain = null
            }
            if (vivid == null || saturation != vibrancy) {
                vivid = android.graphics.RenderEffect.createColorFilterEffect(
                    ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(vibrancy) }),
                )
                saturation = vibrancy
                chain = null
            }
            if (chain == null) {
                chain = android.graphics.RenderEffect.createChainEffect(blurred!!, vivid!!)
                compose = null
            }
            if (compose == null) compose = chain!!.asComposeRenderEffect()
            compose
        }.getOrNull()
    }
}