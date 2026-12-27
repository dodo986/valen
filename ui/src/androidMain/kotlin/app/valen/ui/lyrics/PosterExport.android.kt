/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.lyrics

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

@Composable
actual fun rememberPosterExporter(): PosterExporter {
    val context = LocalContext.current.applicationContext
    return remember(context) { AndroidPosterExporter(context) }
}

private class AndroidPosterExporter(private val context: Context) : PosterExporter {
    override val canNativeShare: Boolean = true

    // A phone has no FFmpeg and no video encoder of its own yet: the studio offers no Video format.
    override val canVideo: Boolean = false

    override suspend fun extractArgbPixels(bitmap: ImageBitmap): IntArray = withContext(Dispatchers.Default) {
        val androidBmp = bitmap.asAndroidBitmap()
        val software = if (androidBmp.config == Bitmap.Config.HARDWARE) {
            androidBmp.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            androidBmp
        }
        try {
            val w = software.width
            val h = software.height
            IntArray(w * h).also { software.getPixels(it, 0, w, 0, 0, w, h) }
        } finally {
            if (software !== androidBmp) software.recycle()
        }
    }

    override suspend fun copyImage(bitmap: ImageBitmap): Boolean = withContext(Dispatchers.IO) {
        val bytes = encodePng(bitmap) ?: return@withContext false
        copyBytesUri(bytes, "poster-copy", "png")
    }

    override suspend fun saveImage(bitmap: ImageBitmap, fileNameBase: String): String? = withContext(Dispatchers.IO) {
        val bytes = encodePng(bitmap) ?: return@withContext null
        saveBytesToMediaStore(bytes, fileNameBase, "png", "image/png")
    }

    override suspend fun shareImage(bitmap: ImageBitmap, subject: String, fileNameBase: String): Boolean =
        withContext(Dispatchers.IO) {
            val bytes = encodePng(bitmap) ?: return@withContext false
            shareBytesUri(bytes, subject, fileNameBase, "png", "image/png")
        }

    override suspend fun copyGif(gifBytes: ByteArray, fileNameBase: String): Boolean = withContext(Dispatchers.IO) {
        copyBytesUri(gifBytes, fileNameBase, "gif")
    }

    override suspend fun saveGif(gifBytes: ByteArray, fileNameBase: String): String? = withContext(Dispatchers.IO) {
        saveBytesToMediaStore(gifBytes, fileNameBase, "gif", "image/gif")
    }

    override suspend fun shareGif(gifBytes: ByteArray, subject: String, fileNameBase: String): Boolean =
        withContext(Dispatchers.IO) {
            shareBytesUri(gifBytes, subject, fileNameBase, "gif", "image/gif")
        }

    override suspend fun pngBytes(bitmap: ImageBitmap): ByteArray? = withContext(Dispatchers.IO) {
        encodePng(bitmap)
    }

    // Never asked: `canVideo` is false, so the studio offers no video to encode here.
    override suspend fun encodeVideoPoster(
        frames: List<ByteArray>,
        fps: Int,
        window: PosterWindow,
        audioPath: String,
        title: String,
        artist: String,
    ): ByteArray? = null

    override suspend fun saveVideo(videoBytes: ByteArray, fileNameBase: String): String? = null

    override suspend fun copyVideo(videoBytes: ByteArray, fileNameBase: String): Boolean = false

    override suspend fun shareVideo(videoBytes: ByteArray, subject: String, fileNameBase: String): Boolean = false

    private suspend fun copyBytesUri(bytes: ByteArray, fileNameBase: String, ext: String): Boolean {
        val uri = writeCachePosterUri(bytes, fileNameBase, ext) ?: return false
        return withContext(Dispatchers.Main) {
            runCatching {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    ?: return@runCatching false
                clipboard.setPrimaryClip(ClipData.newUri(context.contentResolver, "Valen Lyric Poster", uri))
                true
            }.getOrDefault(false)
        }
    }

    private fun saveBytesToMediaStore(
        bytes: ByteArray,
        fileNameBase: String,
        ext: String,
        mimeType: String,
    ): String? {
        val displayName = "$fileNameBase-${System.currentTimeMillis() / 1000}.$ext"
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return saveBytesLegacy(bytes, displayName, mimeType)
        }
        val relativeDir = "${Environment.DIRECTORY_PICTURES}/Valen"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            put(MediaStore.Images.Media.RELATIVE_PATH, relativeDir)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        val saved = runCatching {
            resolver.openOutputStream(uri)?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: error("Cannot open MediaStore stream")
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            true
        }.getOrDefault(false)
        if (!saved) {
            runCatching { resolver.delete(uri, null, null) }
            return null
        }
        return "Pictures/Valen/$displayName"
    }

    @Suppress("DEPRECATION")
    private fun saveBytesLegacy(bytes: ByteArray, displayName: String, mimeType: String): String? {
        val publicDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Valen")
        val target = runCatching {
            if (publicDir.isDirectory || publicDir.mkdirs()) File(publicDir, displayName) else null
        }.getOrNull()?.takeIf { candidate ->
            runCatching {
                candidate.writeBytes(bytes)
                MediaScannerConnection.scanFile(context, arrayOf(candidate.absolutePath), arrayOf(mimeType), null)
                true
            }.getOrDefault(false)
        }
        if (target != null) return "Pictures/Valen/$displayName"
        val fallbackDir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: return null, "Valen")
        return runCatching {
            fallbackDir.mkdirs()
            val file = File(fallbackDir, displayName)
            file.writeBytes(bytes)
            file.absolutePath
        }.getOrNull()
    }

    private suspend fun shareBytesUri(
        bytes: ByteArray,
        subject: String,
        fileNameBase: String,
        ext: String,
        mimeType: String,
    ): Boolean {
        val uri = writeCachePosterUri(bytes, fileNameBase, ext) ?: return false
        return withContext(Dispatchers.Main) {
            runCatching {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = mimeType
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, subject)
                    clipData = ClipData.newRawUri(subject, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(
                    Intent.createChooser(send, "Share lyric poster")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
                true
            }.getOrDefault(false)
        }
    }

    private fun encodePng(bitmap: ImageBitmap): ByteArray? = runCatching {
        val androidBmp = bitmap.asAndroidBitmap()
        val software = if (androidBmp.config == Bitmap.Config.HARDWARE) {
            androidBmp.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            androidBmp
        }
        try {
            ByteArrayOutputStream().use { out ->
                if (!software.compress(Bitmap.CompressFormat.PNG, 100, out)) return@runCatching null
                out.toByteArray()
            }
        } finally {
            if (software !== androidBmp) software.recycle()
        }
    }.getOrNull()

    private fun writeCachePosterUri(bytes: ByteArray, fileNameBase: String, ext: String): Uri? = runCatching {
        val dir = File(context.cacheDir, "posters").apply { mkdirs() }
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(8)?.forEach { runCatching { it.delete() } }
        val file = File(dir, "$fileNameBase-${System.currentTimeMillis()}.$ext")
        file.writeBytes(bytes)
        FileProvider.getUriForFile(context, "${context.packageName}.posterprovider", file)
    }.getOrNull()
}
