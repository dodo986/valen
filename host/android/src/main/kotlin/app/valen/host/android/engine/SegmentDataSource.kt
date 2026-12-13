/* SPDX-License-Identifier: GPL-3.0-only */
// Adapted from Orpheon (https://github.com/kota-zo/Orpheon), base/engine-android, `SegmentDataSource.kt`.
// See NOTICE.
package app.valen.host.android.engine

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import app.myspoti.engine.Http
import app.myspoti.engine.HttpRequest
import app.myspoti.engine.PlayableMedia
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * One audio file on Spotify's CDN, fetched in the Web Player's exact range chunks:
 * init (`0..firstSegmentOffset-1`), then one seektable fragment per request.
 */
internal class CdnItem(
    val media: PlayableMedia,
    private val http: Http,
    private val log: (String) -> Unit,
) {
    val uri: Uri by lazy { Uri.parse("valen-cdn://audio/${media.fileId}") }

    private val bounds: LongArray = buildList {
        add(0L)
        if (media.firstSegmentOffset > 0) add(media.firstSegmentOffset)
        media.segments.forEach { if (it.byteRange.first > last()) add(it.byteRange.first) }
        media.segments.lastOrNull()?.let { add(it.byteRange.last + 1) }
    }.toLongArray()

    val length: Long = if (media.segments.isEmpty()) C.LENGTH_UNSET.toLong() else bounds.last()

    private val ready = ConcurrentHashMap<Long, ByteArray>()
    @Volatile var prefetchJob: Deferred<Unit>? = null
    @Volatile private var urlIndex = 0

    @Volatile var loadedAtMs = 0L
    val totalBytes = AtomicLong()
    val segmentsFetched = AtomicInteger()
    val fetchMs = AtomicLong()
    @Volatile var firstBytesLatencyMs = 0L

    fun chunkAt(position: Long): LongRange {
        if (length == C.LENGTH_UNSET.toLong() || bounds.size < 2) return position..Long.MAX_VALUE
        val i = bounds.indexOfLast { it <= position }.coerceIn(0, bounds.size - 2)
        return bounds[i] until bounds[i + 1]
    }

    suspend fun prefetch() {
        if (length == C.LENGTH_UNSET.toLong()) return
        for (start in bounds.take(minOf(2, bounds.size - 1))) {
            if (ready.containsKey(start)) continue
            ready[start] = fetch(chunkAt(start), prefetch = true)
        }
    }

    fun takeReady(start: Long): ByteArray? = ready.remove(start)
    fun peekInit(): ByteArray? = ready[0L]

    fun cancel() {
        prefetchJob?.cancel()
        prefetchJob = null
        ready.clear()
    }

    suspend fun fetch(range: LongRange, prefetch: Boolean = false): ByteArray {
        val urls = validCdnUrls(media.cdnUrls)
        if (urls.isEmpty()) throw IOException("no valid CDN URLs for ${media.fileId}")
        var last: Exception? = null
        repeat(urls.size) { attempt ->
            val i = (urlIndex + attempt) % urls.size
            val url = urls[i]
            val rangeHeader = if (range.last == Long.MAX_VALUE) "bytes=${range.first}-" else "bytes=${range.first}-${range.last}"
            val t0 = System.currentTimeMillis()
            try {
                val r = http.request(HttpRequest("GET", url, media.cdnHeaders + ("range" to rangeHeader)))
                val ms = System.currentTimeMillis() - t0
                val host = url.substringAfter("://").substringBefore('/')
                log("cdn $rangeHeader -> ${r.status} ${r.body.size} B in $ms ms ($host${if (prefetch) ", preload" else ""})")
                val body = when (r.status) {
                    206 -> r.body
                    200 -> {
                        val from = range.first.toInt().coerceIn(0, r.body.size)
                        val to = if (range.last == Long.MAX_VALUE) r.body.size else (range.last + 1).toInt().coerceIn(from, r.body.size)
                        r.body.copyOfRange(from, to)
                    }
                    else -> throw IOException("HTTP ${r.status}")
                }
                urlIndex = i
                totalBytes.addAndGet(body.size.toLong())
                fetchMs.addAndGet(ms)
                if (range.first >= media.firstSegmentOffset && media.firstSegmentOffset > 0) segmentsFetched.incrementAndGet()
                if (firstBytesLatencyMs == 0L && loadedAtMs > 0 && !prefetch) {
                    firstBytesLatencyMs = System.currentTimeMillis() - loadedAtMs
                }
                return body
            } catch (e: InterruptedException) {
                throw InterruptedIOException("cdn fetch interrupted")
            } catch (e: Exception) {
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                log("cdn $rangeHeader failed on ${url.substringAfter("://").substringBefore('/')}: ${e.message}")
                last = e
            }
        }
        throw IOException("every CDN URL failed for ${media.fileId}: ${last?.message}", last)
    }

    fun bandwidthBps(): Long = fetchMs.get().takeIf { it > 0 }?.let { totalBytes.get() * 8_000 / it } ?: 0
}

internal fun validCdnUrls(urls: List<String>): List<String> =
    urls.map { it.trim() }
        .filter { url ->
            url.isNotEmpty() &&
                (url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)) &&
                url.none { it.isWhitespace() }
        }

@OptIn(UnstableApi::class)
internal class SegmentDataSource(private val items: (Uri) -> CdnItem?) : BaseDataSource(true) {
    private var item: CdnItem? = null
    private var spec: DataSpec? = null
    private var buffer = ByteArray(0)
    private var bufferAt = 0
    private var position = 0L
    private var remaining = 0L

    override fun open(dataSpec: DataSpec): Long {
        val it = items(dataSpec.uri) ?: throw IOException("unknown item ${dataSpec.uri}")
        item = it
        spec = dataSpec
        transferInitializing(dataSpec)
        position = dataSpec.position
        val end = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            position + dataSpec.length
        } else if (it.length != C.LENGTH_UNSET.toLong()) {
            it.length
        } else {
            Long.MAX_VALUE
        }
        remaining = end - position
        load(it)
        transferStarted(dataSpec)
        return if (end == Long.MAX_VALUE) C.LENGTH_UNSET.toLong() else remaining
    }

    private fun load(it: CdnItem) {
        val chunk = it.chunkAt(position)
        if (position == chunk.first) {
            it.prefetchJob?.let { job -> if (job.isActive) runCatching { runBlocking { job.await() } } }
            it.takeReady(chunk.first)?.let { bytes ->
                buffer = bytes
                bufferAt = 0
                return
            }
        }
        val last = if (remaining == Long.MAX_VALUE) chunk.last else minOf(chunk.last, position + remaining - 1)
        buffer = try {
            runBlocking { it.fetch(position..last) }
        } catch (e: InterruptedException) {
            throw InterruptedIOException("cdn fetch interrupted")
        }
        bufferAt = 0
        if (buffer.isEmpty()) throw IOException("empty CDN answer at $position")
    }

    override fun read(target: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining <= 0) return C.RESULT_END_OF_INPUT
        val it = item ?: throw IOException("not open")
        if (bufferAt >= buffer.size) {
            if (it.length != C.LENGTH_UNSET.toLong() && position >= it.length) return C.RESULT_END_OF_INPUT
            load(it)
        }
        val n = minOf(length.toLong(), (buffer.size - bufferAt).toLong(), remaining).toInt()
        System.arraycopy(buffer, bufferAt, target, offset, n)
        bufferAt += n
        position += n
        remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = spec?.uri

    override fun close() {
        if (spec != null) {
            spec = null
            item = null
            buffer = ByteArray(0)
            transferEnded()
        }
    }

    class Factory(private val items: (Uri) -> CdnItem?) : DataSource.Factory {
        override fun createDataSource(): DataSource = SegmentDataSource(items)
    }
}

/** Extracts the Widevine `pssh` box inside an MP4 init chunk (`moov`), or null. */
internal fun widevinePssh(init: ByteArray): ByteArray? {
    fun u32(at: Int) = ((init[at].toLong() and 0xff) shl 24) or
        ((init[at + 1].toLong() and 0xff) shl 16) or
        ((init[at + 2].toLong() and 0xff) shl 8) or
        (init[at + 3].toLong() and 0xff)

    fun type(at: Int) = String(init, at + 4, 4, Charsets.ISO_8859_1)
    val systemId = byteArrayOf(
        0xed.toByte(), 0xef.toByte(), 0x8b.toByte(), 0xa9.toByte(), 0x79, 0xd6.toByte(), 0x4a, 0xce.toByte(),
        0xa3.toByte(), 0xc8.toByte(), 0x27, 0xdc.toByte(), 0xd5.toByte(), 0x1d, 0x21, 0xed.toByte(),
    )
    fun scan(from: Int, to: Int): ByteArray? {
        var at = from
        while (at + 8 <= to) {
            val size = u32(at).toInt()
            if (size < 8 || at + size > to) return null
            when (type(at)) {
                "moov" -> scan(at + 8, at + size)?.let { return it }
                "pssh" -> if (size >= 28 && init.copyOfRange(at + 12, at + 28).contentEquals(systemId)) {
                    return init.copyOfRange(at, at + size)
                }
            }
            at += size
        }
        return null
    }
    return scan(0, init.size)
}
