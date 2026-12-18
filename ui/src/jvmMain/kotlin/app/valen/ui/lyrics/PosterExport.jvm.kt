/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.lyrics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import app.valen.core.Programs
import app.valen.ui.shortFolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.awt.Image as AwtImage
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

@Composable
actual fun rememberPosterExporter(): PosterExporter = remember { JvmPosterExporter() }

private class JvmPosterExporter : PosterExporter {
    override val canNativeShare: Boolean = false

    /** A video poster is FFmpeg's: this machine's, or the one bundled beside a Windows install. */
    override val canVideo: Boolean by lazy { VideoEncoder.ffmpeg() != null }

    override suspend fun extractArgbPixels(bitmap: ImageBitmap): IntArray =
        IntArray(bitmap.width * bitmap.height).also { bitmap.readPixels(it) }

    override suspend fun copyImage(bitmap: ImageBitmap): Boolean = withContext(Dispatchers.IO) {
        val bytes = encodePng(bitmap) ?: return@withContext false
        if (copyViaLinuxClipboard(bytes, "image/png")) return@withContext true
        runCatching {
            val buffered = ImageIO.read(ByteArrayInputStream(bytes)) ?: return@runCatching false
            Toolkit.getDefaultToolkit().systemClipboard.setContents(ImageTransferable(buffered), null)
            true
        }.getOrDefault(false)
    }

    override suspend fun saveImage(bitmap: ImageBitmap, fileNameBase: String): String? = withContext(Dispatchers.IO) {
        val bytes = encodePng(bitmap) ?: return@withContext null
        val dir = posterDir()
        val file = uniqueFile(dir, fileNameBase, "png")
        runCatching {
            file.writeBytes(bytes)
            shortFolder(file.absolutePath)
        }.getOrNull()
    }

    override suspend fun shareImage(bitmap: ImageBitmap, subject: String, fileNameBase: String): Boolean = false

    override suspend fun copyGif(gifBytes: ByteArray, fileNameBase: String): Boolean =
        copyCachedFile(gifBytes, fileNameBase, "gif")

    override suspend fun saveGif(gifBytes: ByteArray, fileNameBase: String): String? =
        saveCachedFile(gifBytes, fileNameBase, "gif")

    override suspend fun shareGif(gifBytes: ByteArray, subject: String, fileNameBase: String): Boolean = false

    override suspend fun pngBytes(bitmap: ImageBitmap): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            Image.makeFromBitmap(bitmap.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)?.bytes
        }.getOrNull()
    }

    override suspend fun encodeVideoPoster(
        frames: List<ByteArray>,
        fps: Int,
        window: PosterWindow,
        audioPath: String,
        title: String,
        artist: String,
    ): ByteArray? = withContext(Dispatchers.IO) {
        val ffmpeg = VideoEncoder.ffmpeg() ?: return@withContext null
        val audio = File(audioPath).takeIf { it.isFile } ?: return@withContext null
        if (frames.isEmpty()) return@withContext null
        val dir = runCatching { java.nio.file.Files.createTempDirectory("valen-video").toFile() }.getOrNull()
            ?: return@withContext null
        try {
            frames.forEachIndexed { i, png ->
                File(dir, String.format(java.util.Locale.ROOT, "frame-%04d.png", i)).writeBytes(png)
            }
            val out = File(dir, "poster.mp4")
            val ok = VideoEncoder.run(
                VideoEncoder.command(
                    ffmpeg = ffmpeg,
                    framePattern = File(dir, "frame-%04d.png").absolutePath,
                    fps = fps,
                    audio = audio.absolutePath,
                    window = window,
                    title = title,
                    artist = artist,
                    out = out.absolutePath,
                ),
                out,
            ) { log -> System.err.println("valen: video poster encoder said: $log") }
            if (!ok) null else out.readBytes()
        } catch (_: Exception) {
            null
        } finally {
            runCatching { dir.deleteRecursively() }
        }
    }

    override suspend fun saveVideo(videoBytes: ByteArray, fileNameBase: String): String? =
        saveCachedFile(videoBytes, fileNameBase, "mp4")

    override suspend fun copyVideo(videoBytes: ByteArray, fileNameBase: String): Boolean =
        copyCachedFile(videoBytes, fileNameBase, "mp4")

    override suspend fun shareVideo(videoBytes: ByteArray, subject: String, fileNameBase: String): Boolean = false

    /** The file on the clipboard: its address as a URI list, or the file itself where that fails. */
    private suspend fun copyCachedFile(bytes: ByteArray, fileNameBase: String, ext: String): Boolean =
        withContext(Dispatchers.IO) {
            val dir = clipboardCacheDir()
            val cachedFile = File(dir, "$fileNameBase-${System.currentTimeMillis()}.$ext")
            val written = runCatching { cachedFile.writeBytes(bytes); true }.getOrDefault(false)
            if (!written) return@withContext false
            val uriList = "${cachedFile.toURI().toASCIIString()}\r\n".toByteArray(Charsets.UTF_8)
            if (copyViaLinuxClipboard(uriList, "text/uri-list")) return@withContext true
            runCatching {
                Toolkit.getDefaultToolkit().systemClipboard.setContents(FileListTransferable(listOf(cachedFile)), null)
                true
            }.getOrDefault(false)
        }

    private suspend fun saveCachedFile(bytes: ByteArray, fileNameBase: String, ext: String): String? =
        withContext(Dispatchers.IO) {
            val dir = posterDir()
            val file = uniqueFile(dir, fileNameBase, ext)
            runCatching {
                file.writeBytes(bytes)
                shortFolder(file.absolutePath)
            }.getOrNull()
        }

    private fun clipboardCacheDir(): File {
        val home = System.getProperty("user.home").orEmpty().ifBlank { "." }
        val dir = File(home, ".cache/valen/posters").takeIf { it.exists() || it.mkdirs() }
            ?: File(System.getProperty("java.io.tmpdir"), "valen-posters").apply { mkdirs() }
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(12)?.forEach { runCatching { it.delete() } }
        return dir
    }

    private fun posterDir(): File {
        val home = System.getProperty("user.home").orEmpty().ifBlank { "." }
        return File(home, "Pictures/Valen").takeIf { it.exists() || it.mkdirs() }
            ?: File(home, "ValenPosters").apply { mkdirs() }
    }

    private fun encodePng(bitmap: ImageBitmap): ByteArray? = runCatching {
        Image.makeFromBitmap(bitmap.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)?.bytes
    }.getOrNull()

    private fun copyViaLinuxClipboard(bytes: ByteArray, mimeType: String): Boolean {
        val wayland = !System.getenv("WAYLAND_DISPLAY").isNullOrBlank()
        val commands = buildList {
            if (wayland) add(listOf("wl-copy", "--type", mimeType))
            add(listOf("xclip", "-selection", "clipboard", "-t", mimeType, "-i"))
            if (!wayland) add(listOf("wl-copy", "--type", mimeType))
        }
        for (cmd in commands) {
            val program = Programs.find(cmd.first()) ?: continue
            val copied = runCatching {
                val proc = ProcessBuilder(listOf(program.toString()) + cmd.drop(1))
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .also {
                        it.environment().remove("LD_LIBRARY_PATH")
                        it.environment().remove("LD_PRELOAD")
                    }
                    .start()
                proc.outputStream.use { it.write(bytes) }
                val finished = proc.waitFor(3, TimeUnit.SECONDS)
                if (cmd.first() == "xclip") {
                    // xclip forks into background to own the X11 selection; exit 0 or still-running fork is success.
                    !finished || proc.exitValue() == 0
                } else {
                    finished && proc.exitValue() == 0
                }
            }.getOrDefault(false)
            if (copied) return true
        }
        return false
    }

    private fun uniqueFile(dir: File, base: String, ext: String): File {
        var candidate = File(dir, "$base.$ext")
        var suffix = 2
        while (candidate.exists()) {
            candidate = File(dir, "$base-$suffix.$ext")
            suffix++
        }
        return candidate
    }
}

private class ImageTransferable(private val image: AwtImage) : Transferable {
    override fun getTransferDataFlavors(): Array<DataFlavor> = arrayOf(DataFlavor.imageFlavor)
    override fun isDataFlavorSupported(flavor: DataFlavor): Boolean = flavor == DataFlavor.imageFlavor
    override fun getTransferData(flavor: DataFlavor): Any {
        if (flavor != DataFlavor.imageFlavor) throw UnsupportedFlavorException(flavor)
        return image
    }
}

private class FileListTransferable(private val files: List<File>) : Transferable {
    override fun getTransferDataFlavors(): Array<DataFlavor> = arrayOf(DataFlavor.javaFileListFlavor)
    override fun isDataFlavorSupported(flavor: DataFlavor): Boolean = flavor == DataFlavor.javaFileListFlavor
    override fun getTransferData(flavor: DataFlavor): Any {
        if (flavor != DataFlavor.javaFileListFlavor) throw UnsupportedFlavorException(flavor)
        return files
    }
}
