/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.room

/**
 * Android uses the built-in raytraced `room_spill_map` Canvas light bounce and CRT glass plates
 * without per-frame AGSL `RuntimeShader` `RenderEffect` churn (which caused native RenderThread
 * stalls and crashes on Mali GPUs at 30-60 RenderEffect rebuilds/sec). Desktop retains full SkSL.
 */
internal actual object RoomShaders {
    actual val supported: Boolean = false
    actual fun backdrop(): RoomBackdropEffect? = null
    actual fun tube(): CrtTubeEffect? = null
}
