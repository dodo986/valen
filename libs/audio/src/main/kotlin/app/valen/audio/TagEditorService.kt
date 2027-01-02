/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import app.valen.core.EditableTags
import app.valen.core.ProviderId
import app.valen.core.TagEditorController
import app.valen.core.TagMatchCandidate
import app.valen.core.Track
import app.valen.core.fileTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Reads and atomically writes metadata tags for local/downloaded audio files (using FFmpeg/ffprobe
 * on desktop with pure-JVM ID3v2 / MP4 / Ogg / FLAC fallbacks for Android), and queries
 * MusicBrainz + Cover Art Archive for auto-tag candidates.
 */
class TagEditorService(
    private val http: OkHttpClient = DiskAudioCache.defaultHttp(),
    private val ffprobe: String? = DiskShelf.tool("ffprobe", "VALEN_FFPROBE_BIN"),
    private val ffmpeg: String? = DiskShelf.tool("ffmpeg", "VALEN_FFMPEG_BIN"),
    private val coversDir: File? = null,
    private val musicBrainzBaseUrl: String = DEFAULT_MUSICBRAINZ_URL,
    private val coverArtBaseUrl: String = DEFAULT_COVER_ART_URL,
) : TagEditorController {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override suspend fun readTags(path: String): Result<EditableTags> = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(path)
            if (!file.isFile) throw FileNotFoundException("File not found: $path")
            val fromProbe = ffprobe?.let { runCatching { readViaFfprobe(it, file) }.getOrNull() }
            if (fromProbe != null) return@runCatching fromProbe

            val raw = readPureJvm(file)
            val fallback = nameFallback(file)
            val coverUri = raw?.cover?.let { writeCoverPreview(file, it) } ?: folderCover(file.parentFile)
            val extLabel = file.extension.uppercase().ifEmpty { null }
            EditableTags(
                path = file.absolutePath,
                title = raw?.title?.ifBlank { null } ?: fallback.first,
                artist = raw?.artist?.ifBlank { null } ?: fallback.second,
                album = raw?.album.orEmpty(),
                albumArtist = raw?.albumArtist.orEmpty(),
                trackNumber = raw?.trackNumber.orEmpty(),
                discNumber = raw?.discNumber.orEmpty(),
                year = raw?.year.orEmpty(),
                genre = raw?.genre.orEmpty(),
                comment = raw?.comment.orEmpty(),
                artworkUrl = coverUri,
                formatLabel = raw?.formatLabel ?: extLabel,
            )
        }
    }

    override suspend fun writeTags(tags: EditableTags): Result<Track> = withContext(Dispatchers.IO) {
        runCatching {
            val target = File(tags.path)
            if (!target.isFile) throw FileNotFoundException("File not found: ${tags.path}")
            val songTags = SongTags(
                title = tags.title.trim(),
                artist = tags.artist.trim(),
                album = tags.album.trim().ifEmpty { null },
                comment = tags.comment.trim().ifEmpty { null },
                albumArtist = tags.albumArtist.trim().ifEmpty { null },
                trackNumber = tags.trackNumber.trim().ifEmpty { null },
                discNumber = tags.discNumber.trim().ifEmpty { null },
                year = tags.year.trim().ifEmpty { null },
                genre = tags.genre.trim().ifEmpty { null },
            )
            val existingCover: ByteArray? = when {
                tags.removeCover -> null
                tags.newCoverBytes != null -> tags.newCoverBytes
                else -> readPureJvm(target)?.cover ?: extractCoverViaFfmpeg(target)
            }
            val tmp = File(target.parentFile, ".${target.name}.valen-tag.tmp")
            try {
                val ext = target.extension.lowercase()
                val wrote = (ffmpeg != null && writeViaFfmpeg(ffmpeg, target, tmp, ext, songTags, existingCover, tags.removeCover)) ||
                    writePureJvm(target, tmp, ext, songTags, existingCover)
                if (!wrote || !tmp.isFile || tmp.length() == 0L) {
                    throw IOException("Could not write tags for ${target.name}")
                }
                SongFinisher.move(tmp, target)
            } finally {
                if (tmp.exists()) tmp.delete()
            }

            val updatedTags = readTags(target.absolutePath).getOrNull()
            val durationMs = probeDurationMs(target)
            val artworkUrl = when {
                tags.removeCover -> folderCover(target.parentFile)
                tags.newCoverBytes != null -> writeCoverPreview(target, tags.newCoverBytes!!)
                else -> updatedTags?.artworkUrl ?: tags.artworkUrl
            }
            Track(
                provider = ProviderId.LOCAL,
                id = target.absolutePath,
                title = tags.title.trim().ifBlank { fileTitle(target.path) },
                artist = tags.artist.trim(),
                album = tags.album.trim().ifEmpty { null },
                artworkUrl = artworkUrl,
                durationMs = durationMs,
            )
        }
    }

    override suspend fun lookupAutoTags(
        title: String,
        artist: String,
        durationMs: Long,
    ): Result<List<TagMatchCandidate>> = withContext(Dispatchers.IO) {
        runCatching {
            val qTitle = title.trim()
            val qArtist = artist.trim()
            if (qTitle.isEmpty() && qArtist.isEmpty()) return@runCatching emptyList()

            val clauses = buildList {
                if (qTitle.isNotEmpty()) add("recording:\"${escapeLucene(qTitle)}\"")
                if (qArtist.isNotEmpty()) add("artist:\"${escapeLucene(qArtist)}\"")
            }.joinToString(" AND ")

            val base = musicBrainzBaseUrl.trim().trimEnd('/').toHttpUrlOrNull()
                ?: throw IllegalArgumentException("Invalid MusicBrainz URL")
            val url = base.newBuilder()
                .addPathSegments("ws/2/recording/")
                .addQueryParameter("query", clauses)
                .addQueryParameter("fmt", "json")
                .addQueryParameter("limit", "8")
                .build()

            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .get()
                .build()

            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) throw IOException("MusicBrainz HTTP ${res.code}")
                val body = res.body?.string().orEmpty()
                parseMusicBrainzRecordings(body, durationMs)
            }
        }
    }

    override suspend fun fetchCoverBytes(url: String): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = url.trim()
            if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) {
                throw IllegalArgumentException("Cover URL must be HTTP or HTTPS")
            }
            val req = Request.Builder()
                .url(clean)
                .header("User-Agent", USER_AGENT)
                .get()
                .build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) throw IOException("Cover fetch HTTP ${res.code}")
                val body = res.body ?: throw IOException("Empty cover response")
                val declared = body.contentLength()
                if (declared > MAX_COVER_BYTES) throw IOException("Cover image exceeds 5 MB limit")
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                body.byteStream().use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_COVER_BYTES) throw IOException("Cover image exceeds 5 MB limit")
                        out.write(buf, 0, n)
                    }
                }
                val bytes = out.toByteArray()
                if (bytes.isEmpty()) throw IOException("Empty cover image")
                bytes
            }
        }
    }

    internal fun parseMusicBrainzRecordings(body: String, targetDurationMs: Long = 0L): List<TagMatchCandidate> {
        if (body.isBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return emptyList()
        val recs = root["recordings"] as? JsonArray ?: return emptyList()
        val coverBase = coverArtBaseUrl.trim().trimEnd('/')
        val out = ArrayList<TagMatchCandidate>(recs.size)

        for (el in recs) {
            val rec = el as? JsonObject ?: continue
            val recTitle = rec["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (recTitle.isEmpty()) continue
            val recArtist = formatArtistCredit(rec["artist-credit"] as? JsonArray)
            val score = rec["score"]?.jsonPrimitive?.intOrNull ?: 0
            val lengthMs = rec["length"]?.jsonPrimitive?.longOrNull ?: 0L

            val releases = rec["releases"] as? JsonArray
            val bestRelease = pickBestRelease(releases)
            val releaseId = bestRelease?.get("id")?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }
            val album = bestRelease?.get("title")?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }
            val albumArtist = formatArtistCredit(bestRelease?.get("artist-credit") as? JsonArray).ifBlank { null }
                ?: recArtist.ifBlank { null }
            val year = bestRelease?.get("date")?.jsonPrimitive?.contentOrNull?.trim()
                ?.take(4)?.takeIf { it.length == 4 && it.all(Char::isDigit) }

            val media = (bestRelease?.get("media") as? JsonArray)?.firstOrNull() as? JsonObject
            val discNumber = media?.get("position")?.jsonPrimitive?.intOrNull?.takeIf { it > 0 }?.toString()
            val trackCount = media?.get("track-count")?.jsonPrimitive?.intOrNull?.takeIf { it > 0 }
            val firstTrack = (media?.get("track") as? JsonArray)?.firstOrNull() as? JsonObject
            val rawTrackNum = firstTrack?.get("number")?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }
                ?: firstTrack?.get("position")?.jsonPrimitive?.intOrNull?.takeIf { it > 0 }?.toString()
            val trackNumber = when {
                rawTrackNum != null && trackCount != null -> "$rawTrackNum/$trackCount"
                rawTrackNum != null -> rawTrackNum
                else -> null
            }

            val genre = bestGenre(rec["tags"] as? JsonArray)
            val coverUrl = releaseId?.let { "$coverBase/release/$it/front-500" }

            out += TagMatchCandidate(
                title = recTitle,
                artist = recArtist,
                album = album,
                albumArtist = albumArtist,
                year = year,
                trackNumber = trackNumber,
                discNumber = discNumber,
                genre = genre,
                coverUrl = coverUrl,
                durationMs = lengthMs,
                score = score,
                source = "MusicBrainz",
            )
        }

        return out.sortedWith(
            compareByDescending<TagMatchCandidate> { it.score }
                .thenBy { c ->
                    if (targetDurationMs > 0L && c.durationMs > 0L) abs(c.durationMs - targetDurationMs) else Long.MAX_VALUE
                },
        )
    }

    private fun pickBestRelease(releases: JsonArray?): JsonObject? {
        if (releases == null || releases.isEmpty()) return null
        val objects = releases.mapNotNull { it as? JsonObject }
        return objects.firstOrNull { rel ->
            rel["status"]?.jsonPrimitive?.contentOrNull.equals("Official", ignoreCase = true) &&
                !rel["date"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()
        } ?: objects.firstOrNull { rel ->
            rel["status"]?.jsonPrimitive?.contentOrNull.equals("Official", ignoreCase = true)
        } ?: objects.firstOrNull()
    }

    private fun formatArtistCredit(credits: JsonArray?): String {
        if (credits == null || credits.isEmpty()) return ""
        val sb = StringBuilder()
        for (el in credits) {
            val obj = el as? JsonObject ?: continue
            val name = obj["name"]?.jsonPrimitive?.contentOrNull
                ?: (obj["artist"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull
                ?: continue
            sb.append(name)
            obj["joinphrase"]?.jsonPrimitive?.contentOrNull?.let { sb.append(it) }
        }
        return sb.toString().trim()
    }

    private fun bestGenre(tags: JsonArray?): String? {
        if (tags == null || tags.isEmpty()) return null
        val best = tags.mapNotNull { it as? JsonObject }
            .maxByOrNull { it["count"]?.jsonPrimitive?.intOrNull ?: 0 }
            ?.get("name")?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }
            ?: return null
        return best.split(' ').joinToString(" ") { w ->
            w.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }
    }

    private fun escapeLucene(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"")

    // ---- FFprobe / FFmpeg paths ----

    private fun readViaFfprobe(bin: String, file: File): EditableTags? {
        val process = ProcessBuilder(
            bin, "-v", "quiet", "-print_format", "json", "-show_format", "-show_streams", "file:" + file.absolutePath,
        ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val out = process.inputStream.bufferedReader().readText()
        if (!process.waitFor(15, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return null
        }
        val probe = runCatching { json.parseToJsonElement(out).jsonObject }.getOrNull() ?: return null
        val formatObj = probe["format"] as? JsonObject
        val streams = probe["streams"] as? JsonArray
        val audioStream = streams?.firstOrNull { el ->
            (el as? JsonObject)?.get("codec_type")?.jsonPrimitive?.contentOrNull == "audio"
        } as? JsonObject
        val formatTags = formatObj?.get("tags") as? JsonObject
        val streamTags = audioStream?.get("tags") as? JsonObject

        fun tag(vararg names: String): String {
            for (source in listOfNotNull(formatTags, streamTags)) {
                source.entries.firstOrNull { (k, _) -> names.any { k.equals(it, ignoreCase = true) } }
                    ?.value?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                    ?.let { return it }
            }
            return ""
        }

        val embeddedPic = streams?.any { el ->
            val o = el as? JsonObject ?: return@any false
            o["codec_type"]?.jsonPrimitive?.contentOrNull == "video" &&
                ((o["disposition"] as? JsonObject)?.get("attached_pic")?.jsonPrimitive?.intOrNull == 1)
        } == true
        val coverUrl = (if (embeddedPic) extractCoverUriViaFfmpeg(file) else null)
            ?: folderCover(file.parentFile)

        val codec = audioStream?.get("codec_name")?.jsonPrimitive?.contentOrNull?.uppercase()
        val sampleRate = audioStream?.get("sample_rate")?.jsonPrimitive?.contentOrNull?.toIntOrNull()
        val bitrate = (audioStream?.get("bit_rate") ?: formatObj?.get("bit_rate"))
            ?.jsonPrimitive?.contentOrNull?.toLongOrNull()?.let { (it / 1000L).toInt() }
        val formatLabel = buildList {
            codec?.let { add(it) }
            sampleRate?.takeIf { it > 0 }?.let { add("${it / 1000} kHz") }
            bitrate?.takeIf { it > 0 }?.let { add("$it kbps") }
        }.joinToString(" · ").ifEmpty { file.extension.uppercase().ifEmpty { null } }

        val fallback = nameFallback(file)
        return EditableTags(
            path = file.absolutePath,
            title = tag("title").ifBlank { fallback.first },
            artist = tag("artist").ifBlank { fallback.second },
            album = tag("album"),
            albumArtist = tag("album_artist", "albumartist"),
            trackNumber = tag("track", "tracknumber"),
            discNumber = tag("disc", "discnumber"),
            year = tag("date", "year", "tyer"),
            genre = tag("genre"),
            comment = tag("comment", "description"),
            artworkUrl = coverUrl,
            formatLabel = formatLabel,
        )
    }

    private fun writeViaFfmpeg(
        bin: String,
        input: File,
        output: File,
        ext: String,
        tags: SongTags,
        cover: ByteArray?,
        removeCover: Boolean,
    ): Boolean {
        val meta = File(input.parentFile, ".${input.name}.valen.ffmeta")
        val coverFile = cover?.let { File(input.parentFile, ".${input.name}.valen.cover").apply { writeBytes(it) } }
        try {
            val values = linkedMapOf(
                "title" to tags.title,
                "artist" to tags.artist,
                "album" to (tags.album ?: ""),
                "album_artist" to (tags.albumArtist ?: ""),
                "track" to (tags.trackNumber ?: ""),
                "disc" to (tags.discNumber ?: ""),
                "date" to (tags.year ?: ""),
                "genre" to (tags.genre ?: ""),
                "comment" to (tags.comment ?: ""),
            )
            if (ext == "opus" || ext == "ogg" || ext == "oga") {
                if (cover != null) {
                    values["METADATA_BLOCK_PICTURE"] = DiskShelf.pictureBlock(cover)
                }
            }
            meta.writeText(
                ";FFMETADATA1\n" + values.filterValues { it.isNotBlank() }.entries
                    .joinToString("") { (k, v) -> "$k=${escapeMeta(v)}\n" },
            )
            val cmd = mutableListOf(bin, "-v", "error", "-y", "-i", "file:" + input.absolutePath, "-f", "ffmetadata", "-i", meta.absolutePath)
            val attachPic = coverFile != null && (ext == "mp3" || ext == "m4a" || ext == "mp4" || ext == "flac")
            if (attachPic) {
                cmd += listOf("-i", "file:" + coverFile!!.absolutePath)
            }
            cmd += listOf("-map", "0:a:0")
            if (attachPic) {
                cmd += listOf("-map", "2:0", "-disposition:v:0", "attached_pic")
            } else if (!removeCover && cover == null && (ext == "mp3" || ext == "m4a" || ext == "mp4" || ext == "flac")) {
                cmd += listOf("-map", "0:v?")
            }
            cmd += listOf("-map_metadata", "1", "-c", "copy")
            cmd += when (ext) {
                "m4a", "mp4" -> listOf("-movflags", "+faststart", "-f", "ipod")
                "mp3" -> listOf("-id3v2_version", "3", "-f", "mp3")
                "opus" -> listOf("-f", "opus")
                "ogg", "oga" -> listOf("-f", "ogg")
                "flac" -> listOf("-f", "flac")
                "wav" -> listOf("-f", "wav")
                else -> listOf("-f", "matroska")
            }
            cmd += output.absolutePath
            val process = ProcessBuilder(cmd)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start()
            val done = process.waitFor(2, TimeUnit.MINUTES)
            if (!done) process.destroyForcibly()
            return done && process.exitValue() == 0 && output.isFile && output.length() > 0L
        } catch (_: Exception) {
            return false
        } finally {
            meta.delete()
            coverFile?.delete()
        }
    }

    private fun extractCoverViaFfmpeg(file: File): ByteArray? {
        val bin = ffmpeg ?: return null
        val tmp = File.createTempFile("valen-cover-", ".img")
        return try {
            val p = ProcessBuilder(
                bin, "-v", "quiet", "-y", "-i", "file:" + file.absolutePath,
                "-map", "0:v:0", "-frames:v", "1", "-c", "copy", "-f", "image2", tmp.absolutePath,
            ).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            if (p.waitFor(15, TimeUnit.SECONDS) && p.exitValue() == 0 && tmp.length() > 0L) tmp.readBytes() else null
        } catch (_: Exception) {
            null
        } finally {
            tmp.delete()
        }
    }

    private fun extractCoverUriViaFfmpeg(file: File): String? {
        val bytes = extractCoverViaFfmpeg(file) ?: return null
        return writeCoverPreview(file, bytes)
    }

    // ---- Pure-JVM fallback paths ----

    private fun readPureJvm(file: File): RawAudioTags? {
        val ext = file.extension.lowercase()
        val sniffed = runCatching { AudioSniff.probe(file, 0L).container }.getOrNull()
        return when {
            sniffed == "mp3" || ext == "mp3" -> Id3Tags.read(file)
            sniffed == "mp4" || ext == "m4a" || ext == "mp4" -> Mp4Tags.read(file)
            sniffed == "flac" || ext == "flac" -> FlacTags.read(file)
            sniffed == "ogg" || ext == "opus" || ext == "ogg" || ext == "oga" -> OggOpus.readTags(file)
            else -> Id3Tags.read(file) ?: Mp4Tags.read(file) ?: FlacTags.read(file) ?: OggOpus.readTags(file)
        }
    }

    private fun writePureJvm(input: File, output: File, ext: String, tags: SongTags, cover: ByteArray?): Boolean {
        val sniffed = runCatching { AudioSniff.probe(input, 0L).container }.getOrNull()
        return when {
            sniffed == "mp3" || ext == "mp3" -> Id3Tags.write(input, output, tags, cover)
            sniffed == "mp4" || ext == "m4a" || ext == "mp4" -> Mp4Tags.write(input, output, tags, cover)
            sniffed == "flac" || ext == "flac" -> FlacTags.write(input, output, tags, cover)
            sniffed == "ogg" || ext == "opus" -> OggOpus.rewriteTags(input, output, tags, cover)
            else -> false
        }
    }

    private fun probeDurationMs(file: File): Long {
        ffprobe?.let { bin ->
            val sec = runCatching {
                val p = ProcessBuilder(bin, "-v", "quiet", "-show_entries", "format=duration", "-of", "default=nw=1:nk=1", "file:" + file.absolutePath)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start()
                val text = p.inputStream.bufferedReader().readText().trim()
                if (p.waitFor(10, TimeUnit.SECONDS)) text.toDoubleOrNull() else null
            }.getOrNull()
            if (sec != null && sec > 0) return (sec * 1000.0).toLong()
        }
        return readPureJvm(file)?.durationMs ?: 0L
    }

    private fun writeCoverPreview(file: File, bytes: ByteArray): String? = runCatching {
        val dir = coversDir ?: File(System.getProperty("java.io.tmpdir"), "valen-tag-covers")
        dir.mkdirs()
        val ext = if (bytes.size > 3 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte()) "png" else "jpg"
        val out = File(dir, sha1("${file.absolutePath}|${file.lastModified()}|${bytes.size}") + ".$ext")
        if (!out.isFile || out.length() != bytes.size.toLong()) out.writeBytes(bytes)
        out.toURI().toString()
    }.getOrNull()

    private fun folderCover(folder: File?): String? {
        val files = folder?.listFiles()?.filter { it.isFile && it.extension.lowercase() in PICTURE_EXTS } ?: return null
        for (name in FOLDER_PICTURES) {
            files.firstOrNull { it.nameWithoutExtension.equals(name, ignoreCase = true) }?.let { return it.toURI().toString() }
        }
        return null
    }

    private fun nameFallback(file: File): Pair<String, String> {
        val base = file.nameWithoutExtension.replace('_', ' ').trim()
        val dash = base.indexOf(" - ")
        val (artist, title) = if (dash > 0) {
            base.substring(0, dash).trim() to base.substring(dash + 3).trim()
        } else {
            "" to base
        }
        val cleanTitle = title.replace(Regex("^\\d{1,3}[ .\\-]+"), "").ifBlank { title }
        val cleanArtist = artist.replace(Regex("^\\d{1,3}[ .\\-]+"), "")
        return cleanTitle to cleanArtist
    }

    private fun escapeMeta(v: String): String =
        v.replace("\\", "\\\\").replace("=", "\\=").replace(";", "\\;").replace("#", "\\#").replace("\n", "\\\n")

    private fun sha1(text: String): String =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    companion object {
        const val DEFAULT_MUSICBRAINZ_URL = "https://musicbrainz.org"
        const val DEFAULT_COVER_ART_URL = "https://coverartarchive.org"
        const val MAX_COVER_BYTES = 5L * 1024 * 1024
        private const val USER_AGENT = "Valen/1.0 (https://github.com/dodo986/valen)"
        private val FOLDER_PICTURES = listOf("cover", "folder", "front", "album", "artwork")
        private val PICTURE_EXTS = setOf("jpg", "jpeg", "png", "webp")
    }
}
