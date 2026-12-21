/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.room

import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

/** Skia SkSL implementation of the Room CRT & curtain wind shaders on desktop (GPU & raster). */
internal actual object RoomShaders {
    private val backdropEffect: RuntimeEffect? by lazy {
        runCatching { RuntimeEffect.makeForShader(RoomBackdropShaderSrc) }
            .onFailure { System.err.println("valen: room backdrop shader did not compile: ${it.message}") }
            .getOrNull()
    }

    private val tubeEffect: RuntimeEffect? by lazy {
        runCatching { RuntimeEffect.makeForShader(CrtTubeShaderSrc) }
            .onFailure { System.err.println("valen: CRT tube shader did not compile: ${it.message}") }
            .getOrNull()
    }

    actual val supported: Boolean
        get() = backdropEffect != null || tubeEffect != null

    actual fun backdrop(): RoomBackdropEffect? = backdropEffect?.let { SkiaRoomBackdropEffect(it) }
    actual fun tube(): CrtTubeEffect? = tubeEffect?.let { SkiaCrtTubeEffect(it) }
}

private class SkiaRoomBackdropEffect(effect: RuntimeEffect) : RoomBackdropEffect {
    private val builder = RuntimeShaderBuilder(effect)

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
        builder.uniform("size", width.coerceAtLeast(1f), height.coerceAtLeast(1f))
        builder.uniform("time", time)
        builder.uniform("curtainBounds", curtainX0, curtainY0, curtainX1, curtainY1)
        builder.uniform("curtainSeamX", curtainSeamX)
        builder.uniform("spillOrigin", spillX, spillY)
        builder.uniform("deskOrigin", deskX, deskY)
        builder.uniform("spillColor", spillR, spillG, spillB, spillA)
        builder.uniform("flicker", flicker)
        val filter = ImageFilter.makeRuntimeShader(builder, "content", null)
        return filter.asComposeRenderEffect()
    }
}

private class SkiaCrtTubeEffect(effect: RuntimeEffect) : CrtTubeEffect {
    private val builder = RuntimeShaderBuilder(effect)

    override fun apply(
        width: Float,
        height: Float,
        time: Float,
        power: Float,
        lit: Float,
        staticAmount: Float,
    ): RenderEffect {
        builder.uniform("size", width.coerceAtLeast(1f), height.coerceAtLeast(1f))
        builder.uniform("time", time)
        builder.uniform("power", power)
        builder.uniform("lit", lit)
        builder.uniform("staticAmount", staticAmount)
        val filter = ImageFilter.makeRuntimeShader(builder, "content", null)
        return filter.asComposeRenderEffect()
    }
}
