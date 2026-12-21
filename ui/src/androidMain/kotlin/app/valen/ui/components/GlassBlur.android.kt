/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import android.graphics.ColorMatrixColorFilter
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect

/**
 * Android blurs a layer from 12 (API 31) and runs the lens shader from 13 (API 33). Below 12 the
 * glass falls back to its near-opaque fill, since an unblurred page behind chrome is unreadable.
 */
internal actual object GlassBlur {
    actual val supported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    // 4x downscale cuts mobile GPU blur + AGSL shader fillrate by 4x (16x vs native res);
    // behind a 30dp Gaussian blur high-frequency detail is already gone so the look is identical.
    actual val downscale: Float = 4f

    actual fun effect(): GlassEffect? = if (supported) AndroidGlassEffect() else null
}

/**
 * One surface's chain — vibrancy, blur, lens — built once. A resize only moves the lens's rect
 * and radius uniforms: the RenderEffect keeps the RuntimeShader, so the next draw reads them.
 * Rebuilding the chain per frame compiled the AGSL shader again on every frame of a menu's
 * height spring, which is what made the page switch stutter.
 */
private class AndroidGlassEffect : GlassEffect {
    private var blurRadius = -1f
    private var saturation = -1f
    private var lastDepth = Float.NaN
    private var lastBend = Float.NaN
    private var lastDispersion = Float.NaN
    private var blurred: android.graphics.RenderEffect? = null
    private var vivid: android.graphics.RenderEffect? = null
    private var shader: RuntimeShader? = null
    private var lens: android.graphics.RenderEffect? = null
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
        val sigma = (blur / 2f).let { s -> if (Build.VERSION.SDK_INT <= 34) s.coerceAtMost(54f) else s }.coerceAtLeast(0.5f)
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
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || bend <= 0f) {
            if (chain == null) {
                chain = android.graphics.RenderEffect.createChainEffect(blurred!!, vivid!!)
                compose = null
            }
            if (compose == null) compose = chain!!.asComposeRenderEffect()
            return compose
        }
        return lensOver(width, height, inset, corner, depth, bend, dispersion)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun lensOver(
        width: Float,
        height: Float,
        inset: Float,
        corner: Float,
        depth: Float,
        bend: Float,
        dispersion: Float,
    ): RenderEffect {
        if (shader == null || lastDepth != depth || lastBend != bend || lastDispersion != dispersion) {
            lastDepth = depth
            lastBend = bend
            lastDispersion = dispersion
            shader = RuntimeShader(LensShader).apply {
                setFloatUniform("depth", depth)
                setFloatUniform("bend", bend)
                setFloatUniform("disperse", dispersion)
            }
            lens = android.graphics.RenderEffect.createRuntimeShaderEffect(shader!!, "content")
            chain = null
        }
        shader!!.setFloatUniform("rect", inset, inset, width - inset, height - inset)
        shader!!.setFloatUniform("radius", corner)
        if (chain == null) {
            chain = android.graphics.RenderEffect.createChainEffect(
                lens!!,
                android.graphics.RenderEffect.createChainEffect(blurred!!, vivid!!),
            )
            compose = null
        }
        if (compose == null) compose = chain!!.asComposeRenderEffect()
        return compose!!
    }
}