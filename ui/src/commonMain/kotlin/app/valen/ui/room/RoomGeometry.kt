/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.room

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Normalized `[0..1]` rectangle inside the 16:9 Room scene coordinate space. */
@Immutable
internal data class NormRect(val x: Float, val y: Float, val w: Float, val h: Float) {
    fun inBox(originX: Float, originY: Float, boxW: Float, boxH: Float): Rect = Rect(
        left = originX + x * boxW,
        top = originY + y * boxH,
        right = originX + (x + w) * boxW,
        bottom = originY + (y + h) * boxH,
    )
}

/**
 * Measured scene geometry matching `tools/room/room_geometry.json` and the seven bundled
 * Cycles multi-pass `composeResources/drawable/room_*.webp` plates (1600×900 base scene).
 */
internal object RoomGeometry {
    const val SceneWidth = 1600f
    const val SceneHeight = 900f
    const val SceneAspect = SceneWidth / SceneHeight

    val TvShellRect = NormRect(0.41813f, 0.25889f, 0.34500f, 0.52556f)
    val TvGlassRect = NormRect(0.52312f, 0.31222f, 0.19437f, 0.27556f)

    /** Tube rendering bounds (strictly aligned behind the Cycles Holdout aperture). */
    val TubeRect = NormRect(0.52312f, 0.31111f, 0.19500f, 0.27778f)
    const val ScreenRotationY = 11.36f
    const val ScreenCameraDistance = 18f

    /** Blender 3D VHS slipcase and curved TV-crown shadow catcher. */
    val VhsRestRect = NormRect(0.54000f, 0.22778f, 0.14813f, 0.04889f)
    val VhsShadowRect = NormRect(0.51187f, 0.25778f, 0.20625f, 0.02333f)
    const val VhsTiltDeg = 0.699f

    /** Front printed spine plane normalized inside `room_vhs_case.webp`. */
    val VhsSpineLabelRect = NormRect(0.17302f, 0.13663f, 0.80551f, 0.61731f)
    const val VhsSpineTiltDeg = 0.699f

    /** Lower silver VCR fascia face (debossed wordmark + sculpted flush hardware keys). */
    val VcrFasciaRect = NormRect(0.54168f, 0.61390f, 0.16719f, 0.13688f)
    const val VcrFasciaRollDeg = 0f

    /** Closed curtain region on the left and vertical seam X for the SkSL/AGSL cloth-wind shader. */
    val CurtainBounds = NormRect(0.0f, 0.0f, 0.42486f, 0.71690f)
    const val CurtainSeamX = 0.17296f

    /** Dynamic light-spill anchors (normalized in 16:9 scene). */
    const val SpillOriginX = 0.62346f
    const val SpillOriginY = 0.45016f
    const val DeskOriginX = 0.69199f
    const val DeskOriginY = 0.83693f
}

/** Computed pixel layout for mapping the 16:9 room scene onto desktop, ultrawide, or portrait phone. */
@Immutable
internal data class RoomViewport(
    val sceneW: Float,
    val sceneH: Float,
    val originX: Float,
    val originY: Float,
    val isPortrait: Boolean,
) {
    fun rectOf(norm: NormRect): Rect = norm.inBox(originX, originY, sceneW, sceneH)
}

internal fun computeRoomViewport(
    containerW: Float,
    containerH: Float,
    leftChromePx: Float,
    topInsetPx: Float,
): RoomViewport {
    val safeW = containerW.coerceAtLeast(1f)
    val safeH = containerH.coerceAtLeast(1f)
    val isPortrait = safeH > safeW

    return if (isPortrait) {
        // Frame the CRT TV + VHS cleanly across ~94% of portrait phone width, sitting in the
        // upper-middle so the dark lower desk region holds the hybrid SeekBar & Up Next.
        val tvSpanW = RoomGeometry.TvShellRect.w
        val sceneW = (safeW * 0.94f) / tvSpanW
        val sceneH = sceneW / RoomGeometry.SceneAspect
        val tvCenterSceneX = RoomGeometry.TvShellRect.x + RoomGeometry.TvShellRect.w * 0.5f
        val originX = safeW * 0.5f - tvCenterSceneX * sceneW
        val targetTvTop = topInsetPx + safeH * 0.07f
        val originY = targetTvTop - (RoomGeometry.VhsRestRect.y * sceneH)
        RoomViewport(sceneW, sceneH, originX, originY, isPortrait = true)
    } else {
        // Cover-fit 16:9 edge-to-edge on desktop/landscape, biasing slightly so the TV centers
        // cleanly to the right of the floating liquid-glass Sidebar while curtains fill the left.
        val scale = maxOf(safeW / RoomGeometry.SceneWidth, safeH / RoomGeometry.SceneHeight)
        val sceneW = RoomGeometry.SceneWidth * scale
        val sceneH = RoomGeometry.SceneHeight * scale
        val availableCenterX = leftChromePx + (safeW - leftChromePx) * 0.52f
        val tvCenterSceneX = RoomGeometry.TvShellRect.x + RoomGeometry.TvShellRect.w * 0.51f
        val desiredOriginX = availableCenterX - tvCenterSceneX * sceneW
        val minOriginX = (safeW - sceneW).coerceAtMost(0f)
        val originX = desiredOriginX.coerceIn(minOriginX, 0f)
        val desiredOriginY = (safeH - sceneH) * 0.44f
        val minOriginY = (safeH - sceneH).coerceAtMost(0f)
        val originY = desiredOriginY.coerceIn(minOriginY, 0f)
        RoomViewport(sceneW, sceneH, originX, originY, isPortrait = false)
    }
}

internal fun Dp.toSafePx(density: Float): Float = (this.value * density).coerceAtLeast(0f)
