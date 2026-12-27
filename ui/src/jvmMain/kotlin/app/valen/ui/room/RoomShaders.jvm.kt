/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.room

import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

/** Skia SkSL implementation of the Room CRT & curtain wind shaders on desktop (GPU & raster). */
internal actual object RoomShaders {
    private val hardwareSkia: Boolean =
        System.getProperty("skiko.renderApi")?.startsWith("SOFTWARE", ignoreCase = true) != true

    private val backdropEffect: RuntimeEffect? by lazy {
        if (!hardwareSkia) return@lazy null
        runCatching { RuntimeEffect.makeForShader(RoomBackdropShaderSrc) }
            .onFailure { System.err.println("valen: room backdrop shader did not compile: ${it.message}") }
            .getOrNull()
    }

    private val tubeEffect: RuntimeEffect? by lazy {
        if (!hardwareSkia) return@lazy null
        runCatching { RuntimeEffect.makeForShader(CrtTubeShaderSrc) }
            .onFailure { System.err.println("valen: CRT tube shader did not compile: ${it.message}") }
            .getOrNull()
    }

    actual val supported: Boolean
        get() = hardwareSkia && (backdropEffect != null || tubeEffect != null)

    actual fun backdrop(): RoomBackdropEffect? = backdropEffect?.let { SkiaRoomBackdropEffect(it) }
    actual fun tube(): CrtTubeEffect? = tubeEffect?.let { SkiaCrtTubeEffect(it) }
}

private class SkiaRoomBackdropEffect(effect: RuntimeEffect) : RoomBackdropEffect {
    private val builder = RuntimeShaderBuilder(effect)
    private var lastKey: Long = Long.MIN_VALUE
    private var cached: RenderEffect? = null

    override fun apply(
        width: Float,
        height: Float,
        time: Float,
        curtainX0: Float,
        curtainY0: Float,
        curtainX1: Float,
        curtainY1: Float,
        curtainSeamX: Float,
        spillX: Float,
        spillY: Float,
        deskX: Float,
        deskY: Float,
        spillR: Float,
        spillG: Float,
        spillB: Float,
        spillA: Float,
        flicker: Float,
    ): RenderEffect {
        val w = width.coerceAtLeast(1f)
        val h = height.coerceAtLeast(1f)
        var k = w.toInt().toLong() * 31L + h.toInt().toLong()
        k = k * 31L + (time * 30f).toInt()
        k = k * 31L + (spillR * 255f).toInt()
        k = k * 31L + (spillG * 255f).toInt()
        k = k * 31L + (spillB * 255f).toInt()
        k = k * 31L + (spillA * 255f).toInt()
        k = k * 31L + (flicker * 100f).toInt()
        val prev = cached
        if (prev != null && k == lastKey) return prev
        builder.uniform("size", w, h)
        builder.uniform("time", time)
        builder.uniform("curtainBounds", curtainX0, curtainY0, curtainX1, curtainY1)
        builder.uniform("curtainSeamX", curtainSeamX)
        builder.uniform("spillOrigin", spillX, spillY)
        builder.uniform("deskOrigin", deskX, deskY)
        builder.uniform("spillColor", spillR, spillG, spillB, spillA)
        builder.uniform("flicker", flicker)
        val built = ImageFilter.makeRuntimeShader(builder, "content", null).asComposeRenderEffect()
        lastKey = k
        cached = built
        return built
    }
}

private class SkiaCrtTubeEffect(effect: RuntimeEffect) : CrtTubeEffect {
    private val builder = RuntimeShaderBuilder(effect)
    private var lastKey: Long = Long.MIN_VALUE
    private var cached: RenderEffect? = null

    override fun apply(
        width: Float,
        height: Float,
        time: Float,
        power: Float,
        lit: Float,
        staticAmount: Float,
    ): RenderEffect {
        val w = width.coerceAtLeast(1f)
        val h = height.coerceAtLeast(1f)
        var k = w.toInt().toLong() * 31L + h.toInt().toLong()
        k = k * 31L + (time * 30f).toInt()
        k = k * 31L + (power * 255f).toInt()
        k = k * 31L + (lit * 255f).toInt()
        k = k * 31L + (staticAmount * 255f).toInt()
        val prev = cached
        if (prev != null && k == lastKey) return prev
        builder.uniform("size", w, h)
        builder.uniform("time", time)
        builder.uniform("power", power)
        builder.uniform("lit", lit)
        builder.uniform("staticAmount", staticAmount)
        val built = ImageFilter.makeRuntimeShader(builder, "content", null).asComposeRenderEffect()
        lastKey = k
        cached = built
        return built
    }
}
