/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import android.graphics.ColorMatrixColorFilter
import android.graphics.Shader
import android.os.Build
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect

/**
 * Android uses [GlassSurface]'s tinted frosted fill + specular rim/sheen without recording the
 * entire full-screen `Wall` into a `GraphicsLayer` and feeding it through a sibling `RenderEffect`
 * blur chain on every scroll/animation frame.
 *
 * Full-screen `backdropSource` recording broke Android HWUI's partial-damage caching (re-recording
 * and double-drawing the whole viewport on every scroll pixel and idle tick) and caused native
 * RenderThread stalls/crashes on Mali, Adreno, and Exynos GPUs across surface/lifecycle changes.
 * Desktop (Skia) retains live blurred backdrop glass.
 */
internal actual object GlassBlur {
    actual val supported: Boolean = false
    actual val downscale: Float = 4f

    actual fun effect(): GlassEffect? = null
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