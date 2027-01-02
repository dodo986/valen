/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.Base64

/**
 * Pure-JVM FLAC Vorbis comment & picture metadata block reader/writer.
 * Preserves STREAMINFO, SEEKTABLE, and audio frames verbatim while updating tags and cover art.
 */
object FlacTags {

    private const val BLOCK_STREAMINFO = 0
    private const val BLOCK_VORBIS_COMMENT = 4
    private const val BLOCK_PICTURE = 6
    private const val MAX_METADATA_BYTES = 32 * 1024 * 1024

    internal fun read(input: File): RawAudioTags? {
        if (!input.isFile || input.length() < 8) return null
        return runCatching {
            RandomAccessFile(input, "r").use { file ->
                val magic = ByteArray(4)
                file.seek(0)
                file.readFully(magic)
                if (String(magic, Charsets.ISO_8859_1) != "fLaC") return@use null

                var durationMs = 0L
                var tags: RawAudioTags? = null
                var picture: ByteArray? = null
                var totalRead = 4

                while (file.filePointer + 4 <= file.length()) {
                    val hdr = ByteArray(4)
                    file.readFully(hdr)
                    val isLast = (hdr[0].toInt() and 0x80) != 0
                    val type = hdr[0].toInt() and 0x7f
                    val len = ((hdr[1].toInt() and 0xff) shl 16) or
                        ((hdr[2].toInt() and 0xff) shl 8) or
                        (hdr[3].toInt() and 0xff)
                    totalRead += 4 + len
                    if (totalRead > MAX_METADATA_BYTES || file.filePointer + len > file.length()) break

                    when (type) {
                        BLOCK_STREAMINFO -> {
                            val data = ByteArray(len)
                            file.readFully(data)
                            if (data.size >= 18) {
                                val sr = ((data[10].toInt() and 0xff) shl 12) or
                                    ((data[11].toInt() and 0xff) shl 4) or
                                    ((data[12].toInt() and 0xf0) ushr 4)
                                val totalSamples = ((data[13].toLong() and 0x0f) shl 32) or
                                    ((data[14].toLong() and 0xff) shl 24) or
                                    ((data[15].toLong() and 0xff) shl 16) or
                                    ((data[16].toLong() and 0xff) shl 8) or
                                    (data[17].toLong() and 0xff)
                                if (sr > 0 && totalSamples > 0) {
                                    durationMs = (totalSamples * 1000L) / sr
                                }
                            }
                        }
                        BLOCK_VORBIS_COMMENT -> {
                            val data = ByteArray(len)
                            file.readFully(data)
                            tags = parseVorbisComments(data, 0, data.size, formatLabel = "FLAC")
                        }
                        BLOCK_PICTURE -> {
                            val data = ByteArray(len)
                            file.readFully(data)
                            if (picture == null) picture = extractPictureBytes(data)
                        }
                        else -> file.seek(file.filePointer + len)
                    }
                    if (isLast) break
                }

                val base = tags ?: RawAudioTags(formatLabel = "FLAC")
                base.copy(
                    durationMs = durationMs,
                    cover = picture ?: base.cover,
                    formatLabel = "FLAC",
                )
            }
        }.getOrNull()
    }

    fun write(input: File, output: File, tags: SongTags, cover: ByteArray?): Boolean {
        if (!input.isFile || input.length() < 8) return false
        return runCatching {
            RandomAccessFile(input, "r").use { file ->
                val magic = ByteArray(4)
                file.seek(0)
                file.readFully(magic)
                if (String(magic, Charsets.ISO_8859_1) != "fLaC") return@use false

                val preserved = ArrayList<Pair<Int, ByteArray>>()
                var totalRead = 4
                var audioStart = -1L

                while (file.filePointer + 4 <= file.length()) {
                    val hdr = ByteArray(4)
                    file.readFully(hdr)
                    val isLast = (hdr[0].toInt() and 0x80) != 0
                    val type = hdr[0].toInt() and 0x7f
                    val len = ((hdr[1].toInt() and 0xff) shl 16) or
                        ((hdr[2].toInt() and 0xff) shl 8) or
                        (hdr[3].toInt() and 0xff)
                    totalRead += 4 + len
                    if (totalRead > MAX_METADATA_BYTES || file.filePointer + len > file.length()) return@use false
                    val payload = ByteArray(len)
                    file.readFully(payload)
                    if (type != BLOCK_VORBIS_COMMENT && type != BLOCK_PICTURE) {
                        preserved += type to payload
                    }
                    if (isLast) {
                        audioStart = file.filePointer
                        break
                    }
                }
                if (audioStart < 0L) return@use false

                val blocks = ArrayList<Pair<Int, ByteArray>>(preserved.size + 2)
                blocks.addAll(preserved)
                blocks += BLOCK_VORBIS_COMMENT to buildVorbisCommentBlock(tags)
                cover?.let { blocks += BLOCK_PICTURE to buildPictureBlock(it) }

                output.outputStream().buffered().use { out ->
                    out.write("fLaC".toByteArray(Charsets.ISO_8859_1))
                    blocks.forEachIndexed { idx, (type, payload) ->
                        val isLast = idx == blocks.lastIndex
                        val len = payload.size
                        out.write((if (isLast) 0x80 else 0) or (type and 0x7f))
                        out.write((len ushr 16) and 0xff)
                        out.write((len ushr 8) and 0xff)
                        out.write(len and 0xff)
                        out.write(payload)
                    }
                    file.seek(audioStart)
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val n = file.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                    }
                }
                true
            }
        }.getOrDefault(false)
    }

    internal fun parseVorbisComments(
        data: ByteArray,
        start: Int,
        end: Int,
        formatLabel: String? = null,
    ): RawAudioTags {
        var pos = start
        fun readLe32(): Int {
            if (pos + 4 > end) return -1
            val v = (data[pos].toInt() and 0xff) or
                ((data[pos + 1].toInt() and 0xff) shl 8) or
                ((data[pos + 2].toInt() and 0xff) shl 16) or
                ((data[pos + 3].toInt() and 0xff) shl 24)
            pos += 4
            return v
        }
        val vendorLen = readLe32()
        if (vendorLen < 0 || pos + vendorLen > end) return RawAudioTags(formatLabel = formatLabel)
        pos += vendorLen
        val count = readLe32()
        if (count <= 0) return RawAudioTags(formatLabel = formatLabel)

        var title = ""
        var artist = ""
        var album = ""
        var albumArtist = ""
        var trackNumber = ""
        var discNumber = ""
        var year = ""
        var genre = ""
        var comment = ""
        var cover: ByteArray? = null

        for (i in 0 until count.coerceAtMost(4096)) {
            val len = readLe32()
            if (len < 0 || pos + len > end) break
            val entry = String(data, pos, len, Charsets.UTF_8)
            pos += len
            val eq = entry.indexOf('=')
            if (eq <= 0) continue
            val key = entry.substring(0, eq).trim().uppercase()
            val value = entry.substring(eq + 1).trim()
            when (key) {
                "TITLE" -> title = value
                "ARTIST" -> artist = value
                "ALBUM" -> album = value
                "ALBUMARTIST", "ALBUM_ARTIST" -> albumArtist = value
                "TRACKNUMBER", "TRACK" -> trackNumber = value
                "DISCNUMBER", "DISC" -> discNumber = value
                "DATE", "YEAR" -> if (year.isBlank()) year = value
                "GENRE" -> genre = value
                "COMMENT", "DESCRIPTION" -> if (comment.isBlank()) comment = value
                "METADATA_BLOCK_PICTURE" -> if (cover == null) {
                    val raw = runCatching { Base64.getDecoder().decode(value) }.getOrNull()
                    if (raw != null) cover = extractPictureBytes(raw)
                }
            }
        }
        return RawAudioTags(
            title = title,
            artist = artist,
            album = album,
            albumArtist = albumArtist,
            trackNumber = trackNumber,
            discNumber = discNumber,
            year = year,
            genre = genre,
            comment = comment,
            formatLabel = formatLabel,
            cover = cover,
        )
    }

    internal fun extractPictureBytes(block: ByteArray): ByteArray? {
        var pos = 0
        fun be32(): Int {
            if (pos + 4 > block.size) return -1
            val v = ((block[pos].toInt() and 0xff) shl 24) or
                ((block[pos + 1].toInt() and 0xff) shl 16) or
                ((block[pos + 2].toInt() and 0xff) shl 8) or
                (block[pos + 3].toInt() and 0xff)
            pos += 4
            return v
        }
        if (be32() < 0) return null // picture type
        val mimeLen = be32()
        if (mimeLen < 0 || pos + mimeLen > block.size) return null
        pos += mimeLen
        val descLen = be32()
        if (descLen < 0 || pos + descLen > block.size) return null
        pos += descLen
        pos += 16 // width, height, depth, colors
        val imgLen = be32()
        if (imgLen <= 0 || pos + imgLen > block.size) return null
        return block.copyOfRange(pos, pos + imgLen)
    }

    private fun buildVorbisCommentBlock(tags: SongTags): ByteArray {
        val comments = buildList {
            if (tags.title.isNotBlank()) add("TITLE=${tags.title}")
            if (tags.artist.isNotBlank()) add("ARTIST=${tags.artist}")
            tags.album?.takeIf { it.isNotBlank() }?.let { add("ALBUM=$it") }
            tags.albumArtist?.takeIf { it.isNotBlank() }?.let { add("ALBUMARTIST=$it") }
            tags.trackNumber?.takeIf { it.isNotBlank() }?.let { add("TRACKNUMBER=$it") }
            tags.discNumber?.takeIf { it.isNotBlank() }?.let { add("DISCNUMBER=$it") }
            tags.year?.takeIf { it.isNotBlank() }?.let { add("DATE=$it") }
            tags.genre?.takeIf { it.isNotBlank() }?.let { add("GENRE=$it") }
            tags.comment?.takeIf { it.isNotBlank() }?.let { add("COMMENT=$it") }
        }
        val b = ByteArrayOutputStream()
        fun le32(v: Int) { for (i in 0 until 4) b.write((v ushr (8 * i)) and 0xff) }
        val vendor = "Valen".toByteArray(Charsets.UTF_8)
        le32(vendor.size)
        b.write(vendor)
        le32(comments.size)
        for (c in comments) {
            val bytes = c.toByteArray(Charsets.UTF_8)
            le32(bytes.size)
            b.write(bytes)
        }
        return b.toByteArray()
    }

    private fun buildPictureBlock(image: ByteArray): ByteArray {
        val png = image.size > 3 && image[0] == 0x89.toByte() && image[1] == 'P'.code.toByte()
        val mime = (if (png) "image/png" else "image/jpeg").toByteArray(Charsets.ISO_8859_1)
        val out = ByteArrayOutputStream()
        fun be32(v: Int) {
            out.write((v ushr 24) and 0xff)
            out.write((v ushr 16) and 0xff)
            out.write((v ushr 8) and 0xff)
            out.write(v and 0xff)
        }
        be32(3) // front cover
        be32(mime.size); out.write(mime)
        be32(0) // description
        be32(0); be32(0); be32(0); be32(0)
        be32(image.size); out.write(image)
        return out.toByteArray()
    }
}
