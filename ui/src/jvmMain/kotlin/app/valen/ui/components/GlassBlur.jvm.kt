/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import org.jetbrains.skia.ColorFilter
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

/** Skia does both halves on the desktop: a blur, then the lens shader over the blurred page. */
internal actual object GlassBlur {
    actual val supported: Boolean = true

    private val lens: RuntimeEffect? by lazy {
        runCatching { RuntimeEffect.makeForShader(LensShader) }
            .onFailure { System.err.println("valen: the glass rim shader did not compile: ${it.message}") }
            .getOrNull()
    }

    actual fun effect(): GlassEffect? = SkiaGlassEffect(lens)
}

/** One surface's effect: the blur and the vibrancy filter are kept; only the lens is rebuilt on a resize. */
private class SkiaGlassEffect(private val lens: RuntimeEffect?) : GlassEffect {
    private var blurRadius = -1f
    private var saturation = -1f
    private var blurred: ImageFilter? = null
    private var vivid: ColorFilter? = null
    private var key: List<Float>? = null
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
        if (blurred == null || blurRadius != blur) {
            blurred = ImageFilter.makeBlur(blur / 2f, blur / 2f, FilterTileMode.CLAMP)
            blurRadius = blur
            key = null
        }
        if (vivid == null || saturation != vibrancy) {
            val matrix = androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(vibrancy) }
            vivid = ColorFilter.makeMatrix(org.jetbrains.skia.ColorMatrix(matrix.values))
            saturation = vibrancy
            key = null
        }
        val next = listOf(width, height, inset, corner, depth, bend, dispersion)
        if (next == key && compose != null) return compose
        key = next
        val inner = ImageFilter.makeColorFilter(vivid!!, blurred!!, null)
        val effect = lens
        if (effect == null) {
            compose = inner.asComposeRenderEffect()
            return compose
        }
        val builder = RuntimeShaderBuilder(effect)
        builder.uniform("rect", inset, inset, width - inset, height - inset)
        builder.uniform("radius", corner)
        builder.uniform("depth", depth)
        builder.uniform("bend", bend)
        builder.uniform("disperse", dispersion)
        compose = ImageFilter.makeRuntimeShader(builder, "content", inner).asComposeRenderEffect()
        return compose
    }
}