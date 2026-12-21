/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.room

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect

/** Android AGSL implementation (API 33+). Older devices fall back to Compose Canvas layers. */
internal actual object RoomShaders {
    actual val supported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    actual fun backdrop(): RoomBackdropEffect? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { AndroidRoomBackdropEffect() }.getOrNull()
        } else {
            null
        }

    actual fun tube(): CrtTubeEffect? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { AndroidCrtTubeEffect() }.getOrNull()
        } else {
            null
        }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class AndroidRoomBackdropEffect : RoomBackdropEffect {
    private val shader = RuntimeShader(RoomBackdropShaderSrc)
    private var effect: RenderEffect? = null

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
        shader.setFloatUniform("size", width.coerceAtLeast(1f), height.coerceAtLeast(1f))
        shader.setFloatUniform("time", time)
        shader.setFloatUniform("curtainBounds", curtainX0, curtainY0, curtainX1, curtainY1)
        shader.setFloatUniform("curtainSeamX", curtainSeamX)
        shader.setFloatUniform("spillOrigin", spillX, spillY)
        shader.setFloatUniform("deskOrigin", deskX, deskY)
        shader.setFloatUniform("spillColor", spillR, spillG, spillB, spillA)
        shader.setFloatUniform("flicker", flicker)
        val built = effect ?: android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "content")
            .asComposeRenderEffect()
            .also { effect = it }
        return built
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class AndroidCrtTubeEffect : CrtTubeEffect {
    private val shader = RuntimeShader(CrtTubeShaderSrc)
    private var effect: RenderEffect? = null

    override fun apply(
        width: Float,
        height: Float,
        time: Float,
        power: Float,
        lit: Float,
        staticAmount: Float,
    ): RenderEffect {
        shader.setFloatUniform("size", width.coerceAtLeast(1f), height.coerceAtLeast(1f))
        shader.setFloatUniform("time", time)
        shader.setFloatUniform("power", power)
        shader.setFloatUniform("lit", lit)
        shader.setFloatUniform("staticAmount", staticAmount)
        val built = effect ?: android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "content")
            .asComposeRenderEffect()
            .also { effect = it }
        return built
    }
}
