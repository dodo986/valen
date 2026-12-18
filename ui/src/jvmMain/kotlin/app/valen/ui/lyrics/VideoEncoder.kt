/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.lyrics

import app.valen.core.Programs
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * The video poster's encoder: Valen's FFmpeg — already the player's, and bundled with the Windows
 * install — turns the captured frames and a slice of the song into one MP4. Nothing here is clever:
 * the frames are drawn, the cut is the lyric window. The command's shape is pinned by
 * `VideoEncoderTest`, because a quietly wrong flag makes a video that plays nowhere.
 */
internal object VideoEncoder {

    /** This machine's FFmpeg, or null: the bundled one on Windows first, then `PATH`. */
    fun ffmpeg(): String? = Programs.findString("ffmpeg", "VALEN_FFMPEG_BIN")

    /** Seconds for FFmpeg's clocks: three decimals, always a dot, whatever the machine's locale. */
    private fun seconds(ms: Long): String = String.format(Locale.ROOT, "%.3f", ms / 1000.0)

    /**
     * The whole command. Frames come in at [fps] from `framePattern`; the song is cut from
     * [window]'s start for its length (a little over, so the fade has room), padded with silence
     * if the file runs short, faded out at the end, and the result is a faststart MP4 anyone can
     * post. H.264 needs even dimensions, hence the scale.
     */
    fun command(
        ffmpeg: String,
        framePattern: String,
        fps: Int,
        audio: String,
        window: PosterWindow,
        title: String,
        artist: String,
        out: String,
    ): List<String> {
        val len = window.lengthMs
        val fadeStart = (len - 350L).coerceAtLeast(0L)
        return listOf(
            ffmpeg, "-y", "-loglevel", "error",
            "-framerate", fps.toString(), "-start_number", "0", "-i", framePattern,
            "-ss", seconds(window.startMs), "-t", seconds(len + 500L), "-i", audio,
            "-map", "0:v:0", "-map", "1:a:0",
            "-vf", "scale=trunc(iw/2)*2:trunc(ih/2)*2",
            "-c:v", "libx264", "-preset", "veryfast", "-crf", "22", "-pix_fmt", "yuv420p",
            "-r", fps.toString(),
            "-c:a", "aac", "-b:a", "192k",
            "-af", "apad,afade=t=out:st=${seconds(fadeStart)}:d=0.35",
            "-t", seconds(len),
            "-movflags", "+faststart",
            "-metadata", "title=$title",
            "-metadata", "artist=$artist",
            out,
        )
    }

    /**
     * Runs [command]; true when FFmpeg exited 0 and left a non-empty [out]. FFmpeg's last words
     * (its error log) go to [stderrTail], for a log and never for a person's eyes. The log is read
     * on its own thread so a talkative failure cannot fill the pipe and wedge the process.
     */
    fun run(command: List<String>, out: File, stderrTail: (String) -> Unit): Boolean {
        val proc = runCatching {
            ProcessBuilder(command)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start()
        }.getOrNull() ?: return false
        val log = StringBuilder()
        val reader = thread(start = true, isDaemon = true) {
            runCatching {
                proc.errorStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        if (log.length > 8000) log.setLength(0)
                        log.appendLine(line)
                    }
                }
            }
        }
        val finished = runCatching { proc.waitFor(5, TimeUnit.MINUTES) }.getOrDefault(false)
        if (!finished) {
            runCatching { proc.destroyForcibly() }
            return false
        }
        runCatching { reader.join(2000) }
        val tail = log.toString().trim()
        if (tail.isNotEmpty()) stderrTail(tail.takeLast(4000))
        return proc.exitValue() == 0 && out.isFile && out.length() > 0
    }
}