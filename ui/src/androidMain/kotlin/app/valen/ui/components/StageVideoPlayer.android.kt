/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.abs

@Composable
actual fun StageVideoPlayer(
    url: String,
    playing: Boolean,
    positionMs: () -> Long,
    onReady: () -> Unit,
    modifier: Modifier,
) {
    val latestOnReady by rememberUpdatedState(onReady)
    val latestPlaying by rememberUpdatedState(playing)
    val latestPositionMs by rememberUpdatedState(positionMs)

    var player by remember(url) { mutableStateOf<MediaPlayer?>(null) }
    var surfaceRef by remember(url) { mutableStateOf<Surface?>(null) }
    var prepared by remember(url) { mutableStateOf(false) }
    var videoWidth by remember(url) { mutableIntStateOf(0) }
    var videoHeight by remember(url) { mutableIntStateOf(0) }

    fun releaseMedia() {
        val mp = player
        player = null
        prepared = false
        if (mp != null) {
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }
        surfaceRef?.let { runCatching { it.release() } }
        surfaceRef = null
    }

    fun applyCenterCrop(tv: TextureView, vw: Int, vh: Int) {
        val tw = tv.width
        val th = tv.height
        if (tw <= 0 || th <= 0 || vw <= 0 || vh <= 0) return
        val viewRatio = tw.toFloat() / th.toFloat()
        val videoRatio = vw.toFloat() / vh.toFloat()
        val scaleX: Float
        val scaleY: Float
        if (videoRatio > viewRatio) {
            scaleX = videoRatio / viewRatio
            scaleY = 1f
        } else {
            scaleX = 1f
            scaleY = viewRatio / videoRatio
        }
        val matrix = Matrix()
        matrix.setScale(scaleX, scaleY, tw / 2f, th / 2f)
        tv.setTransform(matrix)
    }

    LaunchedEffect(url, prepared, playing) {
        val mp = player ?: return@LaunchedEffect
        if (!prepared) return@LaunchedEffect
        runCatching {
            if (playing) {
                val targetPos = latestPositionMs()
                if (mp.duration > 0 && targetPos > 0) {
                    val wrapped = (targetPos % mp.duration.toLong()).toInt()
                    if (abs(mp.currentPosition - wrapped) > 3_500) {
                        mp.seekTo(wrapped)
                    }
                }
                if (!mp.isPlaying) mp.start()
            } else {
                if (mp.isPlaying) mp.pause()
            }
        }
    }

    DisposableEffect(url) {
        onDispose { releaseMedia() }
    }

    key(url) {
        AndroidView(
            modifier = modifier,
            factory = { context ->
                TextureView(context).apply {
                    isOpaque = false
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                            releaseMedia()
                            val mp = MediaPlayer()
                            val winSurface = Surface(surface)
                            player = mp
                            surfaceRef = winSurface
                            runCatching {
                                mp.setSurface(winSurface)
                                mp.setDataSource(url)
                                mp.isLooping = true
                                mp.setVolume(0f, 0f)
                                mp.setOnVideoSizeChangedListener { _, w, h ->
                                    videoWidth = w
                                    videoHeight = h
                                    applyCenterCrop(this@apply, w, h)
                                }
                                mp.setOnInfoListener { _, what, _ ->
                                    if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                                        latestOnReady()
                                    }
                                    false
                                }
                                mp.setOnPreparedListener { readyPlayer ->
                                    if (player !== readyPlayer) return@setOnPreparedListener
                                    prepared = true
                                    val targetPos = latestPositionMs()
                                    runCatching {
                                        if (readyPlayer.duration > 0 && targetPos > 0) {
                                            readyPlayer.seekTo((targetPos % readyPlayer.duration.toLong()).toInt())
                                        }
                                        if (latestPlaying) readyPlayer.start()
                                    }
                                    latestOnReady()
                                }
                                mp.setOnErrorListener { failedPlayer, _, _ ->
                                    if (player === failedPlayer) releaseMedia()
                                    true
                                }
                                mp.prepareAsync()
                            }.onFailure {
                                if (player === mp) releaseMedia()
                            }
                        }

                        override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                            applyCenterCrop(this@apply, videoWidth, videoHeight)
                        }

                        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                            releaseMedia()
                            return true
                        }

                        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                    }
                }
            },
            update = { tv ->
                applyCenterCrop(tv, videoWidth, videoHeight)
            },
        )
    }
}
