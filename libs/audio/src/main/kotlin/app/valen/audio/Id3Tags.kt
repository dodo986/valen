/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.Charset

/** An MP3 given an ID3v2.3 tag (text frames, comment, cover) in place of any it had, plus pure-JVM reader. */
object Id3Tags {

    private const val MAX_TAG_BYTES = 32 * 1024 * 1024

    fun write(input: File, output: File, tags: SongTags, cover: ByteArray?): Boolean {
        RandomAccessFile(input, "r").use { file ->
            val skip = existing(file)
            val frames = ByteArrayOutputStream()
            text(frames, "TIT2", tags.title)
            text(frames, "TPE1", tags.artist)
            text(frames, "TALB", tags.album)
            text(frames, "TPE2", tags.albumArtist)
            text(frames, "TRCK", tags.trackNumber)
            text(frames, "TPOS", tags.discNumber)
            text(frames, "TYER", tags.year)
            text(frames, "TCON", tags.genre)
            tags.comment?.takeIf { it.isNotBlank() }?.let { comment ->
                val b = ByteArrayOutputStream()
                b.write(1)
                b.write("eng".toByteArray())
                b.write(utf16("")); b.write(0); b.write(0)
                b.write(utf16(comment))
                frame(frames, "COMM", b.toByteArray())
            }
            cover?.let { image ->
                val png = image.size > 3 && image[0] == 0x89.toByte() && image[1] == 'P'.code.toByte()
                val b = ByteArrayOutputStream()
                b.write(0)
                b.write((if (png) "image/png" else "image/jpeg").toByteArray())
                b.write(0)
                b.write(3) // front cover
                b.write(0) // no description
                b.write(image)
                frame(frames, "APIC", b.toByteArray())
            }
            val body = frames.toByteArray()
            output.outputStream().buffered().use { out ->
                out.write("ID3".toByteArray())
                out.write(byteArrayOf(3, 0, 0))
                out.write(syncsafe(body.size))
                out.write(body)
                file.seek(skip)
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    val n = file.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                }
            }
        }
        return true
    }

    /** Reads ID3v2.2 / v2.3 / v2.4 tags and front cover from [input]; null when none is present. */
    internal fun read(input: File): RawAudioTags? {
        if (!input.isFile || input.length() < 10) return null
        return runCatching {
            RandomAccessFile(input, "r").use { file ->
                val head = ByteArray(10)
                file.seek(0)
                file.readFully(head)
                if (head[0] != 'I'.code.toByte() || head[1] != 'D'.code.toByte() || head[2] != '3'.code.toByte()) {
                    return@use null
                }
                val major = head[3].toInt() and 0xff
                val flags = head[5].toInt() and 0xff
                val size = readSyncsafe(head, 6)
                if (size <= 0 || size > MAX_TAG_BYTES || 10L + size > file.length()) return@use null
                val body = ByteArray(size)
                file.readFully(body)

                var pos = 0
                if ((flags and 0x40) != 0 && major >= 3 && body.size >= 4) {
                    val extSize = if (major == 4) readSyncsafe(body, 0) else readInt32(body, 0)
                    pos = if (major == 4) extSize else (4 + extSize)
                }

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

                while (pos < body.size) {
                    if (body[pos] == 0.toByte()) break
                    val id: String
                    val frameSize: Int
                    val headerSize: Int
                    if (major == 2) {
                        if (pos + 6 > body.size) break
                        id = String(body, pos, 3, Charsets.ISO_8859_1)
                        frameSize = ((body[pos + 3].toInt() and 0xff) shl 16) or
                            ((body[pos + 4].toInt() and 0xff) shl 8) or
                            (body[pos + 5].toInt() and 0xff)
                        headerSize = 6
                    } else {
                        if (pos + 10 > body.size) break
                        id = String(body, pos, 4, Charsets.ISO_8859_1)
                        frameSize = if (major == 4) readSyncsafe(body, pos + 4) else readInt32(body, pos + 4)
                        headerSize = 10
                    }
                    if (frameSize <= 0 || pos + headerSize + frameSize > body.size) break
                    val dataStart = pos + headerSize
                    val dataEnd = dataStart + frameSize
                    pos = dataEnd

                    when (id) {
                        "TIT2", "TT2" -> title = decodeTextFrame(body, dataStart, dataEnd)
                        "TPE1", "TP1" -> artist = decodeTextFrame(body, dataStart, dataEnd)
                        "TALB", "TAL" -> album = decodeTextFrame(body, dataStart, dataEnd)
                        "TPE2", "TP2" -> albumArtist = decodeTextFrame(body, dataStart, dataEnd)
                        "TRCK", "TRK" -> trackNumber = decodeTextFrame(body, dataStart, dataEnd)
                        "TPOS", "TPA" -> discNumber = decodeTextFrame(body, dataStart, dataEnd)
                        "TYER", "TDRC", "TYE" -> if (year.isBlank()) year = decodeTextFrame(body, dataStart, dataEnd)
                        "TCON", "TCO" -> genre = decodeTextFrame(body, dataStart, dataEnd)
                        "COMM", "COM" -> if (comment.isBlank()) comment = decodeCommentFrame(body, dataStart, dataEnd)
                        "APIC" -> if (cover == null) cover = decodeApicFrame(body, dataStart, dataEnd)
                    }
                }
                RawAudioTags(
                    title = title,
                    artist = artist,
                    album = album,
                    albumArtist = albumArtist,
                    trackNumber = trackNumber,
                    discNumber = discNumber,
                    year = year,
                    genre = genre,
                    comment = comment,
                    formatLabel = "MP3",
                    cover = cover,
                )
            }
        }.getOrNull()
    }

    private fun decodeTextFrame(buf: ByteArray, start: Int, end: Int): String {
        if (end - start <= 1) return ""
        val enc = buf[start].toInt() and 0xff
        return decodeString(buf, start + 1, end, enc).trimEnd('\u0000').trim()
    }

    private fun decodeCommentFrame(buf: ByteArray, start: Int, end: Int): String {
        if (end - start <= 4) return ""
        val enc = buf[start].toInt() and 0xff
        val descStart = start + 4 // encoding (1) + language (3)
        val afterDesc = skipTerminated(buf, descStart, end, enc)
        if (afterDesc >= end) return ""
        return decodeString(buf, afterDesc, end, enc).trimEnd('\u0000').trim()
    }

    private fun decodeApicFrame(buf: ByteArray, start: Int, end: Int): ByteArray? {
        if (end - start <= 4) return null
        val enc = buf[start].toInt() and 0xff
        var p = start + 1
        while (p < end && buf[p] != 0.toByte()) p++
        p++ // NUL after MIME
        if (p >= end) return null
        p++ // picture type
        p = skipTerminated(buf, p, end, enc)
        if (p >= end) return null
        return buf.copyOfRange(p, end).takeIf { it.isNotEmpty() }
    }

    private fun skipTerminated(buf: ByteArray, start: Int, end: Int, enc: Int): Int {
        var p = start
        return if (enc == 1 || enc == 2) {
            while (p + 1 < end) {
                if (buf[p] == 0.toByte() && buf[p + 1] == 0.toByte()) return p + 2
                p += 2
            }
            end
        } else {
            while (p < end && buf[p] != 0.toByte()) p++
            (p + 1).coerceAtMost(end)
        }
    }

    private fun decodeString(buf: ByteArray, start: Int, end: Int, enc: Int): String {
        val len = end - start
        if (len <= 0) return ""
        return when (enc) {
            0 -> String(buf, start, len, Charsets.ISO_8859_1)
            1 -> {
                if (len >= 2) {
                    val b0 = buf[start].toInt() and 0xff
                    val b1 = buf[start + 1].toInt() and 0xff
                    when {
                        b0 == 0xFF && b1 == 0xFE -> String(buf, start + 2, len - 2, Charsets.UTF_16LE)
                        b0 == 0xFE && b1 == 0xFF -> String(buf, start + 2, len - 2, Charsets.UTF_16BE)
                        else -> String(buf, start, len, Charset.forName("UTF-16"))
                    }
                } else ""
            }
            2 -> String(buf, start, len, Charsets.UTF_16BE)
            3 -> String(buf, start, len, Charsets.UTF_8)
            else -> String(buf, start, len, Charsets.UTF_8)
        }
    }

    private fun readSyncsafe(b: ByteArray, offset: Int): Int =
        ((b[offset].toInt() and 0x7f) shl 21) or
            ((b[offset + 1].toInt() and 0x7f) shl 14) or
            ((b[offset + 2].toInt() and 0x7f) shl 7) or
            (b[offset + 3].toInt() and 0x7f)

    private fun readInt32(b: ByteArray, offset: Int): Int =
        ((b[offset].toInt() and 0xff) shl 24) or
            ((b[offset + 1].toInt() and 0xff) shl 16) or
            ((b[offset + 2].toInt() and 0xff) shl 8) or
            (b[offset + 3].toInt() and 0xff)

    /** The bytes of an ID3v2 tag at the start of the file, footer included; 0 when there is none. */
    private fun existing(file: RandomAccessFile): Long {
        if (file.length() < 10) return 0
        val head = ByteArray(10)
        file.seek(0)
        file.readFully(head)
        if (head[0] != 'I'.code.toByte() || head[1] != 'D'.code.toByte() || head[2] != '3'.code.toByte()) return 0
        val size = readSyncsafe(head, 6)
        val footer = if (head[5].toInt() and 0x10 != 0) 10 else 0
        return (10L + size + footer).coerceAtMost(file.length())
    }

    private fun text(out: ByteArrayOutputStream, id: String, value: String?) {
        if (value.isNullOrBlank()) return
        frame(out, id, byteArrayOf(1) + utf16(value))
    }

    private fun frame(out: ByteArrayOutputStream, id: String, payload: ByteArray) {
        out.write(id.toByteArray(Charsets.ISO_8859_1))
        val n = payload.size
        out.write(byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte()))
        out.write(byteArrayOf(0, 0))
        out.write(payload)
    }

    /** UTF-16 with its byte-order mark, as ID3v2.3 wants for anything outside Latin-1. */
    private fun utf16(s: String): ByteArray = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + s.toByteArray(Charsets.UTF_16LE)

    private fun syncsafe(n: Int): ByteArray =
        byteArrayOf((n ushr 21 and 0x7f).toByte(), (n ushr 14 and 0x7f).toByte(), (n ushr 7 and 0x7f).toByte(), (n and 0x7f).toByte())
}
