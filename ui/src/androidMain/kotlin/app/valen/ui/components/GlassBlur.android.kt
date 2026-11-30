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
    private var lensKey: List<Float>? = null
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
        if (blurred == null || blurRadius != blur) {
            blurred = android.graphics.RenderEffect.createBlurEffect(blur / 2f, blur / 2f, Shader.TileMode.CLAMP)
            blurRadius = blur
            chain = null
        }
        if (vivid == null || saturation != vibrancy) {
            vivid = android.graphics.RenderEffect.createColorFilterEffect(
                ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(vibrancy) }),
            )
            saturation = vibrancy
            chain = null
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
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
        val key = listOf(depth, bend, dispersion)
        if (shader == null || lensKey != key) {
            lensKey = key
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