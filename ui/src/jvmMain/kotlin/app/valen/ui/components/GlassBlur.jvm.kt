/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import org.jetbrains.skia.ColorFilter
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import kotlin.math.roundToInt

/** Skia does both halves on the desktop: a blur, then the lens shader over the blurred page. */
internal actual object GlassBlur {
    actual val supported: Boolean =
        System.getProperty("skiko.renderApi")?.startsWith("SOFTWARE", ignoreCase = true) != true
    // Half-res blur (4x fewer shaded pixels): visually identical behind a 30dp Gaussian blur and
    // dramatically smoother on integrated GPUs and low-end laptops.
    actual val downscale: Float = 2f

    private val lens: RuntimeEffect? by lazy {
        runCatching { RuntimeEffect.makeForShader(LensShader) }
            .onFailure { System.err.println("valen: the glass rim shader did not compile: ${it.message}") }
            .getOrNull()
    }

    actual fun effect(): GlassEffect? = if (supported) SkiaGlassEffect(lens) else null
}

/** One surface's effect: the blur, vibrancy filter and shader builder are reused across resizes. */
private class SkiaGlassEffect(private val lens: RuntimeEffect?) : GlassEffect {
    private var blurRadius = -1f
    private var saturation = -1f
    private var blurred: ImageFilter? = null
    private var vivid: ColorFilter? = null
    private val builder: RuntimeShaderBuilder? = lens?.let { RuntimeShaderBuilder(it) }
    private var keyW = Int.MIN_VALUE
    private var keyH = Int.MIN_VALUE
    private var keyInset = -1f
    private var keyCorner = -1f
    private var keyDepth = -1f
    private var keyBend = -1f
    private var keyDispersion = -1f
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
            keyW = Int.MIN_VALUE
        }
        if (vivid == null || saturation != vibrancy) {
            val matrix = androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(vibrancy) }
            vivid = ColorFilter.makeMatrix(org.jetbrains.skia.ColorMatrix(matrix.values))
            saturation = vibrancy
            keyW = Int.MIN_VALUE
        }
        val qw = width.roundToInt()
        val qh = height.roundToInt()
        if (qw == keyW && qh == keyH && inset == keyInset && corner == keyCorner &&
            depth == keyDepth && bend == keyBend && dispersion == keyDispersion && compose != null
        ) {
            return compose
        }
        keyW = qw; keyH = qh; keyInset = inset; keyCorner = corner
        keyDepth = depth; keyBend = bend; keyDispersion = dispersion
        val inner = ImageFilter.makeColorFilter(vivid!!, blurred!!, null)
        val b = builder
        if (b == null || bend <= 0f) {
            compose = inner.asComposeRenderEffect()
            return compose
        }
        b.uniform("rect", inset, inset, qw - inset, qh - inset)
        b.uniform("radius", corner)
        b.uniform("depth", depth)
        b.uniform("bend", bend)
        b.uniform("disperse", dispersion)
        compose = ImageFilter.makeRuntimeShader(b, "content", inner).asComposeRenderEffect()
        return compose
    }
}