/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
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
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

private val StageVideoExecutor = Executors.newSingleThreadExecutor { r ->
    Thread(r, "valen-stage-video").apply { isDaemon = true }
}

private val StageVideoMain = Handler(Looper.getMainLooper())

/**
 * Owns one MediaPlayer + its Surface + optional detached SurfaceTexture so every native call
 * (setup, playback control, teardown) executes strictly sequentially on [StageVideoExecutor] and
 * releases at most once. Eliminates native libmedia/BufferQueue UAF & deadlocks.
 */
private class StageVideoSession(
    val gen: Int,
    val mp: MediaPlayer,
    val winSurface: Surface,
) {
    val released = AtomicBoolean(false)

    @Volatile
    var prepared = false

    fun releaseOnExecutor(textureToRelease: SurfaceTexture? = null) {
        if (!released.compareAndSet(false, true)) {
            if (textureToRelease != null) {
                StageVideoExecutor.execute { runCatching { textureToRelease.release() } }
            }
            return
        }
        prepared = false
        StageVideoExecutor.execute {
            runCatching { mp.setOnPreparedListener(null) }
            runCatching { mp.setOnErrorListener(null) }
            runCatching { mp.setOnInfoListener(null) }
            runCatching { mp.setOnVideoSizeChangedListener(null) }
            runCatching { mp.setSurface(null) }
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
            runCatching { winSurface.release() }
            if (textureToRelease != null) {
                runCatching { textureToRelease.release() }
            }
        }
    }
}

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

    var session by remember(url) { mutableStateOf<StageVideoSession?>(null) }
    var prepared by remember(url) { mutableStateOf(false) }
    var videoWidth by remember(url) { mutableIntStateOf(0) }
    var videoHeight by remember(url) { mutableIntStateOf(0) }
    val generation = remember(url) { AtomicInteger(0) }
    val surfaceDead = remember(url) { AtomicBoolean(false) }

    fun releaseMedia(textureToRelease: SurfaceTexture? = null) {
        generation.incrementAndGet()
        val current = session
        session = null
        prepared = false
        if (current != null) {
            current.releaseOnExecutor(textureToRelease)
        } else if (textureToRelease != null) {
            StageVideoExecutor.execute { runCatching { textureToRelease.release() } }
        }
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

    LaunchedEffect(url, session, prepared, playing) {
        val active = session ?: return@LaunchedEffect
        if (!prepared || active.released.get()) return@LaunchedEffect
        val wantPlay = playing
        val targetPos = latestPositionMs()
        StageVideoExecutor.execute {
            if (active.released.get() || !active.prepared) return@execute
            val mp = active.mp
            runCatching {
                if (wantPlay) {
                    val dur = mp.duration
                    if (dur > 0 && targetPos > 0) {
                        val wrapped = (targetPos % dur.toLong()).toInt()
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
                            surfaceDead.set(false)
                            val gen = generation.incrementAndGet()
                            val newSession = StageVideoSession(
                                gen = gen,
                                mp = MediaPlayer(),
                                winSurface = Surface(surface),
                            )
                            session = newSession
                            val textureView = this@apply
                            // All setup, callbacks, and teardown execute sequentially on StageVideoExecutor.
                            StageVideoExecutor.execute {
                                if (generation.get() != gen || surfaceDead.get() || newSession.released.get()) {
                                    newSession.releaseOnExecutor()
                                    return@execute
                                }
                                val mp = newSession.mp
                                runCatching {
                                    mp.setSurface(newSession.winSurface)
                                    mp.setDataSource(url)
                                    mp.isLooping = true
                                    mp.setVolume(0f, 0f)
                                    mp.setOnVideoSizeChangedListener { _, w, h ->
                                        StageVideoMain.post {
                                            if (generation.get() != gen || surfaceDead.get() || newSession.released.get()) return@post
                                            videoWidth = w
                                            videoHeight = h
                                            applyCenterCrop(textureView, w, h)
                                        }
                                    }
                                    mp.setOnInfoListener { _, what, _ ->
                                        if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                                            StageVideoMain.post {
                                                if (generation.get() == gen && !surfaceDead.get() && !newSession.released.get()) {
                                                    latestOnReady()
                                                }
                                            }
                                        }
                                        false
                                    }
                                    mp.setOnPreparedListener { readyPlayer ->
                                        StageVideoExecutor.execute {
                                            if (generation.get() != gen || surfaceDead.get() || newSession.released.get()) return@execute
                                            newSession.prepared = true
                                            val targetPos = latestPositionMs()
                                            val wantPlay = latestPlaying
                                            runCatching {
                                                val dur = readyPlayer.duration
                                                if (dur > 0 && targetPos > 0) {
                                                    readyPlayer.seekTo((targetPos % dur.toLong()).toInt())
                                                }
                                                if (wantPlay) readyPlayer.start()
                                            }
                                            StageVideoMain.post {
                                                if (generation.get() == gen && !surfaceDead.get() && session === newSession) {
                                                    prepared = true
                                                    latestOnReady()
                                                }
                                            }
                                        }
                                    }
                                    mp.setOnErrorListener { _, _, _ ->
                                        StageVideoMain.post {
                                            if (generation.get() == gen && session === newSession) releaseMedia()
                                        }
                                        true
                                    }
                                    if (generation.get() != gen || surfaceDead.get() || newSession.released.get()) {
                                        newSession.releaseOnExecutor()
                                        return@runCatching
                                    }
                                    mp.prepareAsync()
                                }.onFailure {
                                    newSession.releaseOnExecutor()
                                    StageVideoMain.post {
                                        if (generation.get() == gen && session === newSession) {
                                            session = null
                                            prepared = false
                                        }
                                    }
                                }
                            }
                        }

                        override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                            applyCenterCrop(this@apply, videoWidth, videoHeight)
                        }

                        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                            surfaceDead.set(true)
                            // Return false so TextureView does NOT destroy the native SurfaceTexture
                            // before StageVideoExecutor detaches & releases MediaPlayer!
                            releaseMedia(textureToRelease = surface)
                            return false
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
