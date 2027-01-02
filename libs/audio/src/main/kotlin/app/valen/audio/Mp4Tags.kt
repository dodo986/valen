/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/**
 * An MP4 (`.m4a`) given iTunes-style tags and a cover (`moov/udta/meta/ilst`), the rest of the
 * file copied byte for byte, plus a pure-JVM tag reader. When the `moov` comes before the audio,
 * the chunk offsets are moved by the size it grew. A fragmented MP4 (HLS, DASH) is refused: it is
 * re-muxed first.
 */
object Mp4Tags {

    private class Box(val type: String, val start: Long, val header: Int, val size: Long) {
        val end get() = start + size
    }

    fun write(input: File, output: File, tags: SongTags, cover: ByteArray?): Boolean {
        RandomAccessFile(input, "r").use { file ->
            val top = boxes(file, 0, file.length())
            if (top.any { it.type == "moof" }) return false
            val moov = top.firstOrNull { it.type == "moov" } ?: return false
            val mdat = top.firstOrNull { it.type == "mdat" } ?: return false
            if (moov.size > MAX_MOOV) return false
            val old = ByteArray(moov.size.toInt()).also { file.seek(moov.start); file.readFully(it) }
            val rebuilt = rebuildMoov(old, ilst(tags, cover))
            val delta = rebuilt.size - old.size
            if (moov.start < mdat.start && delta != 0) shiftOffsets(rebuilt, delta.toLong()) ?: return false
            output.outputStream().buffered().use { out ->
                val buffer = ByteArray(256 * 1024)
                for (box in top) {
                    if (box === moov) {
                        out.write(rebuilt)
                        continue
                    }
                    file.seek(box.start)
                    var left = box.size
                    while (left > 0) {
                        val n = file.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        left -= n
                    }
                }
            }
        }
        return true
    }

    /** Reads iTunes `moov/udta/meta/ilst` tags and cover from an MP4/M4A file; null if unreadable. */
    internal fun read(input: File): RawAudioTags? {
        if (!input.isFile || input.length() < 16) return null
        return runCatching {
            RandomAccessFile(input, "r").use { file ->
                val top = boxes(file, 0, file.length())
                val moov = top.firstOrNull { it.type == "moov" } ?: return@use null
                if (moov.size > MAX_MOOV) return@use null
                val buf = ByteArray(moov.size.toInt()).also { file.seek(moov.start); file.readFully(it) }
                val moovHeader = if (ByteBuffer.wrap(buf, 0, 4).int == 1) 16 else 8
                val moovChildren = children(buf, moovHeader, buf.size)
                val durationMs = parseMvhdDurationMs(buf, moovChildren)
                val udta = moovChildren.firstOrNull { it.type == "udta" }
                    ?: return@use RawAudioTags(durationMs = durationMs, formatLabel = "M4A")
                val meta = children(buf, udta.start.toInt() + udta.header, udta.end.toInt())
                    .firstOrNull { it.type == "meta" }
                    ?: return@use RawAudioTags(durationMs = durationMs, formatLabel = "M4A")
                // `meta` is a FullBox (4 bytes version + flags before child boxes).
                val metaChildrenStart = meta.start.toInt() + meta.header + 4
                if (metaChildrenStart > meta.end.toInt()) {
                    return@use RawAudioTags(durationMs = durationMs, formatLabel = "M4A")
                }
                val ilst = children(buf, metaChildrenStart, meta.end.toInt())
                    .firstOrNull { it.type == "ilst" }
                    ?: return@use RawAudioTags(durationMs = durationMs, formatLabel = "M4A")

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

                for (atom in children(buf, ilst.start.toInt() + ilst.header, ilst.end.toInt())) {
                    val dataBox = children(buf, atom.start.toInt() + atom.header, atom.end.toInt())
                        .firstOrNull { it.type == "data" } ?: continue
                    val payloadStart = dataBox.start.toInt() + dataBox.header + 8
                    val payloadEnd = dataBox.end.toInt()
                    if (payloadStart > payloadEnd) continue
                    val payloadLen = payloadEnd - payloadStart
                    when (atom.type) {
                        "©nam" -> title = String(buf, payloadStart, payloadLen, Charsets.UTF_8).trim()
                        "©ART" -> artist = String(buf, payloadStart, payloadLen, Charsets.UTF_8).trim()
                        "©alb" -> album = String(buf, payloadStart, payloadLen, Charsets.UTF_8).trim()
                        "aART" -> albumArtist = String(buf, payloadStart, payloadLen, Charsets.UTF_8).trim()
                        "©day" -> year = String(buf, payloadStart, payloadLen, Charsets.UTF_8).trim()
                        "©gen" -> genre = String(buf, payloadStart, payloadLen, Charsets.UTF_8).trim()
                        "©cmt" -> comment = String(buf, payloadStart, payloadLen, Charsets.UTF_8).trim()
                        "trkn" -> trackNumber = parsePairIndex(buf, payloadStart, payloadLen)
                        "disk" -> discNumber = parsePairIndex(buf, payloadStart, payloadLen)
                        "covr" -> if (cover == null && payloadLen > 0) cover = buf.copyOfRange(payloadStart, payloadEnd)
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
                    durationMs = durationMs,
                    formatLabel = "M4A",
                    cover = cover,
                )
            }
        }.getOrNull()
    }

    private fun parseMvhdDurationMs(buf: ByteArray, moovChildren: List<Box>): Long {
        val mvhd = moovChildren.firstOrNull { it.type == "mvhd" } ?: return 0L
        val s = mvhd.start.toInt() + mvhd.header
        if (s + 20 > mvhd.end.toInt()) return 0L
        val version = buf[s].toInt() and 0xff
        val bb = ByteBuffer.wrap(buf)
        return if (version == 1 && s + 32 <= mvhd.end.toInt()) {
            val timescale = bb.getInt(s + 20).toLong() and 0xffffffffL
            val duration = bb.getLong(s + 24)
            if (timescale > 0 && duration > 0) (duration * 1000L) / timescale else 0L
        } else {
            val timescale = bb.getInt(s + 12).toLong() and 0xffffffffL
            val duration = bb.getInt(s + 16).toLong() and 0xffffffffL
            if (timescale > 0 && duration > 0) (duration * 1000L) / timescale else 0L
        }
    }

    private fun parsePairIndex(buf: ByteArray, start: Int, len: Int): String {
        if (len < 4) return ""
        val num = ByteBuffer.wrap(buf, start + 2, 2).short.toInt() and 0xffff
        if (num <= 0) return ""
        val total = if (len >= 6) ByteBuffer.wrap(buf, start + 4, 2).short.toInt() and 0xffff else 0
        return if (total > 0) "$num/$total" else num.toString()
    }

    private fun boxes(file: RandomAccessFile, from: Long, to: Long): List<Box> {
        val list = ArrayList<Box>()
        var p = from
        val head = ByteArray(16)
        while (p + 8 <= to) {
            file.seek(p)
            file.readFully(head, 0, 8)
            var size = ByteBuffer.wrap(head, 0, 4).int.toLong() and 0xffffffffL
            val type = String(head, 4, 4, Charsets.ISO_8859_1)
            var header = 8
            if (size == 1L) {
                file.readFully(head, 8, 8)
                size = ByteBuffer.wrap(head, 8, 8).long
                header = 16
            } else if (size == 0L) {
                size = to - p
            }
            if (size < header || p + size > to) throw IllegalStateException("bad box $type")
            list += Box(type, p, header, size)
            p += size
        }
        return list
    }

    private fun children(b: ByteArray, from: Int, to: Int): List<Box> {
        val list = ArrayList<Box>()
        var p = from
        while (p + 8 <= to) {
            var size = ByteBuffer.wrap(b, p, 4).int.toLong() and 0xffffffffL
            val type = String(b, p + 4, 4, Charsets.ISO_8859_1)
            var header = 8
            if (size == 1L) { size = ByteBuffer.wrap(b, p + 8, 8).long; header = 16 }
            else if (size == 0L) size = (to - p).toLong()
            if (size < header || p + size > to) throw IllegalStateException("bad box $type")
            list += Box(type, p.toLong(), header, size)
            p += size.toInt()
        }
        return list
    }

    /** The `moov` with its `udta` replaced by one holding Valen's tags. */
    private fun rebuildMoov(moov: ByteArray, ilst: ByteArray): ByteArray {
        val header = if ((ByteBuffer.wrap(moov, 0, 4).int) == 1) 16 else 8
        val body = ByteArrayOutputStream()
        for (c in children(moov, header, moov.size)) {
            if (c.type == "udta") continue
            body.write(moov, c.start.toInt(), c.size.toInt())
        }
        body.write(box("udta", box("meta", ByteArray(4) + box("hdlr", hdlr()) + ilst)))
        return box("moov", body.toByteArray())
    }

    private fun hdlr(): ByteArray {
        val b = ByteArrayOutputStream()
        b.write(ByteArray(4)) // version, flags
        b.write(ByteArray(4)) // pre_defined
        b.write("mdir".toByteArray())
        b.write("appl".toByteArray())
        b.write(ByteArray(8))
        b.write(0) // empty name
        return b.toByteArray()
    }

    private fun ilst(tags: SongTags, cover: ByteArray?): ByteArray {
        val b = ByteArrayOutputStream()
        fun text(type: String, value: String?) {
            if (value.isNullOrBlank()) return
            b.write(box(type, data(1, value.toByteArray(Charsets.UTF_8))))
        }
        fun pair(type: String, value: String?, byteLen: Int) {
            if (value.isNullOrBlank()) return
            val parts = value.trim().split('/')
            val num = parts.getOrNull(0)?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: return
            val total = parts.getOrNull(1)?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: 0
            val payload = ByteBuffer.allocate(byteLen)
            payload.putShort(0)
            payload.putShort(num.coerceAtMost(0xffff).toShort())
            payload.putShort(total.coerceAtMost(0xffff).toShort())
            if (byteLen >= 8) payload.putShort(0)
            b.write(box(type, data(0, payload.array())))
        }
        text("©nam", tags.title)
        text("©ART", tags.artist)
        text("©alb", tags.album)
        text("aART", tags.albumArtist)
        pair("trkn", tags.trackNumber, 8)
        pair("disk", tags.discNumber, 6)
        text("©day", tags.year)
        text("©gen", tags.genre)
        text("©cmt", tags.comment)
        cover?.let {
            val png = it.size > 3 && it[0] == 0x89.toByte() && it[1] == 'P'.code.toByte()
            b.write(box("covr", data(if (png) 14 else 13, it)))
        }
        return box("ilst", b.toByteArray())
    }

    private fun data(kind: Int, payload: ByteArray): ByteArray =
        box("data", ByteBuffer.allocate(8).putInt(kind).putInt(0).array() + payload)

    private fun box(type: String, payload: ByteArray): ByteArray {
        val bytes = ByteBuffer.allocate(8 + payload.size)
        bytes.putInt(8 + payload.size)
        bytes.put(type.toByteArray(Charsets.ISO_8859_1))
        bytes.put(payload)
        return bytes.array()
    }

    /** Every `stco`/`co64` in the moov moved by [delta]; null when one would overflow. */
    private fun shiftOffsets(moov: ByteArray, delta: Long): Unit? {
        val containers = setOf("moov", "trak", "mdia", "minf", "stbl")
        fun visit(from: Int, to: Int): Boolean {
            for (c in children(moov, from, to)) {
                val s = c.start.toInt()
                val dataStart = s + c.header
                when (c.type) {
                    in containers -> if (!visit(dataStart, (c.start + c.size).toInt())) return false
                    "stco" -> {
                        val n = ByteBuffer.wrap(moov, dataStart + 4, 4).int
                        val buf = ByteBuffer.wrap(moov)
                        for (i in 0 until n) {
                            val at = dataStart + 8 + i * 4
                            val v = (buf.getInt(at).toLong() and 0xffffffffL) + delta
                            if (v > 0xffffffffL || v < 0) return false
                            buf.putInt(at, v.toInt())
                        }
                    }
                    "co64" -> {
                        val n = ByteBuffer.wrap(moov, dataStart + 4, 4).int
                        val buf = ByteBuffer.wrap(moov)
                        for (i in 0 until n) {
                            val at = dataStart + 8 + i * 8
                            buf.putLong(at, buf.getLong(at) + delta)
                        }
                    }
                }
            }
            return true
        }
        return if (visit(0, moov.size)) Unit else null
    }

    private const val MAX_MOOV = 64L * 1024 * 1024
}
