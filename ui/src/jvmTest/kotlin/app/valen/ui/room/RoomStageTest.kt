/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.room

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.skiaImageFilter
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.valen.core.MusicProvider
import app.valen.core.NowPlayingStyle
import app.valen.core.PlaybackCoordinator
import app.valen.core.PlayerSnapshot
import app.valen.core.ProviderEvent
import app.valen.core.ProviderId
import app.valen.core.SessionState
import app.valen.core.SettingsStore
import app.valen.core.Track
import app.valen.ui.LocalAppScope
import app.valen.ui.screens.NowPlayingScreen
import app.valen.ui.theme.Chrome
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.ValenTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalTestApi::class)
class RoomStageTest {

    private class FakeProvider(override val id: ProviderId) : MusicProvider {
        override val session = MutableStateFlow<SessionState>(SessionState.SignedOut)
        override val player = MutableStateFlow<PlayerSnapshot?>(null)
        override val events = MutableSharedFlow<ProviderEvent>()
        override suspend fun connect() { session.value = SessionState.Connected("tester") }
        override suspend fun disconnect() { session.value = SessionState.SignedOut }
        override suspend fun search(query: String, limit: Int): List<Track> = listOf(
            Track(id, "t1", "Night Signal", "Test Artist", durationMs = 214_000L),
        )
        override suspend fun play(track: Track, startMs: Long) {
            player.value = PlayerSnapshot(track = track, isPlaying = true, durationMs = track.durationMs)
        }
        override suspend fun pause() {}
        override suspend fun resume() {}
        override suspend fun seek(positionMs: Long) {}
        override suspend fun setVolume(volume: Float) {}
        override suspend fun close() {}
    }

    private fun testCoordinator(scope: CoroutineScope): PlaybackCoordinator {
        val provider = FakeProvider(ProviderId.SOUNDCLOUD)
        val coordinator = PlaybackCoordinator(
            providers = listOf(provider),
            scope = scope,
            settingsStore = SettingsStore(read = { """{"onboarded":true,"nowPlayingStyle":"ROOM"}""" }, write = {}),
        )
        coordinator.setNowPlayingStyle(NowPlayingStyle.ROOM)
        return coordinator
    }

    @Test
    @Timeout(30, unit = TimeUnit.SECONDS)
    fun emptyRoomStageShowsTvIsOff() = runComposeUiTest {
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val coordinator = testCoordinator(appScope)
        setContent {
            ValenTheme {
                CompositionLocalProvider(
                    LocalAppScope provides appScope,
                    LocalReducedMotion provides true,
                    LocalChrome provides Chrome(start = 248.dp, bottom = 0.dp, gutter = 40.dp, compact = false),
                ) {
                    Box(Modifier.size(1280.dp, 720.dp)) {
                        NowPlayingScreen(
                            coordinator = coordinator,
                            onOpenQueue = {},
                            onBrowse = {},
                        )
                    }
                }
            }
        }
        waitForIdle()
        onNodeWithText("The TV is off").assertExists()
    }

    @Test
    @Timeout(30, unit = TimeUnit.SECONDS)
    fun roomStageComputesDistinctDesktopAndPhoneViewports() {
        val desktop = computeRoomViewport(1600f, 900f, leftChromePx = 248f, topInsetPx = 24f)
        val phone = computeRoomViewport(390f, 844f, leftChromePx = 0f, topInsetPx = 48f)
        assertEquals(false, desktop.isPortrait)
        assertEquals(true, phone.isPortrait)
        assertTrue(desktop.sceneW >= 1600f)
        assertTrue(phone.rectOf(RoomGeometry.TvShellRect).width in 350f..380f)
    }

    @Test
    @Timeout(30, unit = TimeUnit.SECONDS)
    fun roomHudControlsRenderAndOpenQueue() = runComposeUiTest {
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val coordinator = testCoordinator(appScope)
        val song = Track(ProviderId.SOUNDCLOUD, "t1", "Night Signal", "Test Artist", durationMs = 214_000L)
        runBlocking { coordinator.play(song, listOf(song)) }
        var queueOpened = false
        setContent {
            ValenTheme {
                CompositionLocalProvider(
                    LocalAppScope provides appScope,
                    LocalReducedMotion provides true,
                    LocalChrome provides Chrome(start = 248.dp, bottom = 0.dp, gutter = 40.dp, compact = false),
                ) {
                    Box(Modifier.size(1280.dp, 720.dp)) {
                        NowPlayingScreen(
                            coordinator = coordinator,
                            onOpenQueue = { queueOpened = true },
                            onBrowse = {},
                        )
                    }
                }
            }
        }
        waitForIdle()
        waitUntil(timeoutMillis = 5000) {
            runCatching { onNodeWithContentDescription("Pause").fetchSemanticsNode() }.isSuccess &&
                runCatching { onNodeWithContentDescription("Queue").fetchSemanticsNode() }.isSuccess
        }
        onNodeWithContentDescription("Queue").performClick()
        assertTrue(queueOpened)
    }

    @Test
    @Timeout(30, unit = TimeUnit.SECONDS)
    fun roomBackdropShaderProducesVisibleCurtainsAndSpill() {
        val fx = RoomShaders.backdrop()
        assertTrue(fx != null, "RoomBackdropShader must compile on Skia desktop")
        val bytes = java.nio.file.Files.readAllBytes(
            java.nio.file.Path.of("src/commonMain/composeResources/drawable/room_bg.webp"),
        )
        val spillBytes = java.nio.file.Files.readAllBytes(
            java.nio.file.Path.of("src/commonMain/composeResources/drawable/room_spill_map.webp"),
        )
        val img = org.jetbrains.skia.Image.makeFromEncoded(bytes)
        val spillImg = org.jetbrains.skia.Image.makeFromEncoded(spillBytes)
        val w = 320
        val h = 180

        fun render(spillA: Float): org.jetbrains.skia.Bitmap {
            val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(w, h)
            val canvas = surface.canvas
            val filter = fx!!.apply(
                width = w.toFloat(),
                height = h.toFloat(),
                time = 1.2f,
                curtainX0 = RoomGeometry.CurtainBounds.x,
                curtainY0 = RoomGeometry.CurtainBounds.y,
                curtainX1 = RoomGeometry.CurtainBounds.x + RoomGeometry.CurtainBounds.w,
                curtainY1 = RoomGeometry.CurtainBounds.y + RoomGeometry.CurtainBounds.h,
                curtainSeamX = RoomGeometry.CurtainSeamX,
                spillX = RoomGeometry.SpillOriginX,
                spillY = RoomGeometry.SpillOriginY,
                deskX = RoomGeometry.DeskOriginX,
                deskY = RoomGeometry.DeskOriginY,
                spillR = 0.91f,
                spillG = 0.30f,
                spillB = 0.55f,
                spillA = spillA,
                flicker = 0f,
            )!!.skiaImageFilter
            val paint = org.jetbrains.skia.Paint().apply { imageFilter = filter }
            canvas.clear(0xFF050507.toInt())
            canvas.saveLayer(org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()), paint)
            canvas.drawImageRect(img, org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()))
            if (spillA > 0f) {
                val spillPaint = org.jetbrains.skia.Paint().apply {
                    blendMode = org.jetbrains.skia.BlendMode.SCREEN
                    colorFilter = org.jetbrains.skia.ColorFilter.makeBlend(0xFFE84D8C.toInt(), org.jetbrains.skia.BlendMode.MODULATE)
                }
                canvas.drawImageRect(spillImg, org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()), spillPaint)
            }
            canvas.restore()
            return org.jetbrains.skia.Bitmap.makeFromImage(surface.makeImageSnapshot())
        }

        fun luma(argb: Int): Double {
            val r = (argb ushr 16) and 0xFF
            val g = (argb ushr 8) and 0xFF
            val b = argb and 0xFF
            return 0.299 * r + 0.587 * g + 0.114 * b
        }

        val dark = render(spillA = 0f)
        val lit = render(spillA = 0.9f)
        val seamLuma = luma(dark.getColor((RoomGeometry.CurtainSeamX * w).toInt(), (0.45f * h).toInt()))
        val wallLuma = luma(dark.getColor((0.88f * w).toInt(), (0.30f * h).toInt()))
        val deskDark = luma(dark.getColor((RoomGeometry.DeskOriginX * w).toInt(), (RoomGeometry.DeskOriginY * h).toInt()))
        val deskLit = luma(lit.getColor((RoomGeometry.DeskOriginX * w).toInt(), (RoomGeometry.DeskOriginY * h).toInt()))

        println("RoomBackdropShader check: seam=$seamLuma wall=$wallLuma deskDark=$deskDark deskLit=$deskLit")
        assertTrue(seamLuma > wallLuma + 10.0, "Moonlight curtain seam ($seamLuma) should be clearly brighter than dark wall ($wallLuma)")
        assertTrue(deskLit > deskDark + 5.0, "Dynamic raytraced desk spill ($deskLit) should visibly brighten unlit desk ($deskDark)")

        // Ensure CrtTubeShader stays strictly transparent outside its own bounds (no fullscreen bleed).
        val tubeFx = RoomShaders.tube()
        assertTrue(tubeFx != null, "CrtTubeShader must compile on Skia desktop")
        val tubeSurface = org.jetbrains.skia.Surface.makeRasterN32Premul(w, h)
        val tubeFilter = tubeFx!!.apply(
            width = 100f,
            height = 80f,
            time = 1.0f,
            power = 1.0f,
            lit = 1.0f,
            staticAmount = 0f,
        )!!.skiaImageFilter
        tubeSurface.canvas.clear(0x00000000)
        tubeSurface.canvas.saveLayer(
            org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()),
            org.jetbrains.skia.Paint().apply { imageFilter = tubeFilter },
        )
        tubeSurface.canvas.drawRect(
            org.jetbrains.skia.Rect.makeWH(100f, 80f),
            org.jetbrains.skia.Paint().apply { color = 0xFFFFFFFF.toInt() },
        )
        tubeSurface.canvas.restore()
        val tubeBmp = org.jetbrains.skia.Bitmap.makeFromImage(tubeSurface.makeImageSnapshot())
        val outsideAlpha = (tubeBmp.getColor(200, 140) ushr 24) and 0xFF
        assertEquals(0, outsideAlpha, "CrtTubeShader must output alpha=0 outside its tube bounds")
    }
}
