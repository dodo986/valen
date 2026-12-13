/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.lyrics

import java.io.ByteArrayOutputStream
import kotlin.math.abs

/**
 * Pure-Kotlin animated GIF89a encoder with Median-Cut global palette quantization,
 * 5-bit RGB LUT + 2x2 Bayer ordered dithering, Netscape 2.0 infinite loop, and LZW compression.
 */
internal object GifEncoder {

    class ScaledFrame(val width: Int, val height: Int, val argb: IntArray)

    fun downscaleArgb(src: IntArray, srcW: Int, srcH: Int, maxWidth: Int = 420): ScaledFrame {
        if (srcW <= maxWidth || srcW <= 0 || srcH <= 0) {
            return ScaledFrame(srcW, srcH, src)
        }
        val dstW = maxWidth
        val dstH = (srcH.toLong() * dstW / srcW).toInt().coerceAtLeast(1)
        val dst = IntArray(dstW * dstH)
        val xRatio = srcW.toFloat() / dstW
        val yRatio = srcH.toFloat() / dstH
        for (y in 0 until dstH) {
            val sy = y * yRatio
            val y0 = sy.toInt().coerceIn(0, srcH - 1)
            val y1 = (y0 + 1).coerceAtMost(srcH - 1)
            val fy = sy - y0
            val row0 = y0 * srcW
            val row1 = y1 * srcW
            val outRow = y * dstW
            for (x in 0 until dstW) {
                val sx = x * xRatio
                val x0 = sx.toInt().coerceIn(0, srcW - 1)
                val x1 = (x0 + 1).coerceAtMost(srcW - 1)
                val fx = sx - x0

                val c00 = src[row0 + x0]
                val c10 = src[row0 + x1]
                val c01 = src[row1 + x0]
                val c11 = src[row1 + x1]

                val w00 = (1f - fx) * (1f - fy)
                val w10 = fx * (1f - fy)
                val w01 = (1f - fx) * fy
                val w11 = fx * fy

                val r = (((c00 ushr 16) and 0xFF) * w00 + ((c10 ushr 16) and 0xFF) * w10 +
                    ((c01 ushr 16) and 0xFF) * w01 + ((c11 ushr 16) and 0xFF) * w11).toInt().coerceIn(0, 255)
                val g = (((c00 ushr 8) and 0xFF) * w00 + ((c10 ushr 8) and 0xFF) * w10 +
                    ((c01 ushr 8) and 0xFF) * w01 + ((c11 ushr 8) and 0xFF) * w11).toInt().coerceIn(0, 255)
                val b = ((c00 and 0xFF) * w00 + (c10 and 0xFF) * w10 +
                    (c01 and 0xFF) * w01 + (c11 and 0xFF) * w11).toInt().coerceIn(0, 255)
                dst[outRow + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return ScaledFrame(dstW, dstH, dst)
    }

    fun encode(frames: List<ScaledFrame>, delaysCs: IntArray): ByteArray {
        require(frames.isNotEmpty()) { "At least one frame required" }
        val width = frames.first().width
        val height = frames.first().height
        val palette = buildGlobalPalette(frames)
        val lut = buildRgbLut(palette)

        val out = ByteArrayOutputStream(frames.size * width * height / 4)
        // Header: GIF89a
        out.write('G'.code)
        out.write('I'.code)
        out.write('F'.code)
        out.write('8'.code)
        out.write('9'.code)
        out.write('a'.code)

        // Logical Screen Descriptor
        writeShort(out, width)
        writeShort(out, height)
        // GCT flag = 1, color resolution = 7 (8 bits), sort = 0, GCT size = 7 (2^(7+1) = 256 colors)
        out.write(0xF7)
        out.write(0) // Background color index
        out.write(0) // Pixel aspect ratio

        // Global Color Table (256 * 3 bytes)
        for (c in palette) {
            out.write((c ushr 16) and 0xFF)
            out.write((c ushr 8) and 0xFF)
            out.write(c and 0xFF)
        }

        // Netscape 2.0 Application Extension (infinite loop)
        out.write(0x21)
        out.write(0xFF)
        out.write(11)
        out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        out.write(3)
        out.write(1)
        writeShort(out, 0) // Loop count 0 = infinite
        out.write(0)

        val indexed = ByteArray(width * height)
        val bayer = intArrayOf(-6, 2, 4, -4)
        for (fIdx in frames.indices) {
            val frame = frames[fIdx]
            val delayCs = delaysCs.getOrElse(fIdx) { 8 }.coerceAtLeast(2)

            // Graphic Control Extension
            out.write(0x21)
            out.write(0xF9)
            out.write(4)
            out.write(0x04) // Disposal = 1 (do not dispose), no transparency
            writeShort(out, delayCs)
            out.write(0) // Transparent color index
            out.write(0)

            // Image Descriptor
            out.write(0x2C)
            writeShort(out, 0)
            writeShort(out, 0)
            writeShort(out, width)
            writeShort(out, height)
            out.write(0) // No local color table

            // Map ARGB -> palette index using 2x2 Bayer dithering + 5-bit LUT
            val pixels = frame.argb
            for (y in 0 until height) {
                val rowOff = y * width
                val bayerRow = (y and 1) shl 1
                for (x in 0 until width) {
                    val c = pixels[rowOff + x]
                    val d = bayer[bayerRow or (x and 1)]
                    val r = (((c ushr 16) and 0xFF) + d).coerceIn(0, 255) shr 3
                    val g = (((c ushr 8) and 0xFF) + d).coerceIn(0, 255) shr 3
                    val b = ((c and 0xFF) + d).coerceIn(0, 255) shr 3
                    indexed[rowOff + x] = lut[(r shl 10) or (g shl 5) or b]
                }
            }

            writeLzwImageData(out, indexed)
        }

        // GIF Trailer
        out.write(0x3B)
        return out.toByteArray()
    }

    private fun buildGlobalPalette(frames: List<ScaledFrame>): IntArray {
        val sample = ArrayList<Int>(4096)
        val stride = ((frames.first().argb.size * frames.size) / 3600).coerceAtLeast(1)
        var counter = 0
        for (frame in frames) {
            val px = frame.argb
            var i = 0
            while (i < px.size) {
                sample.add(px[i])
                counter++
                i += stride
            }
        }
        if (sample.isEmpty()) return IntArray(256) { 0 }

        class Box(val colors: IntArray) {
            val minR: Int
            val maxR: Int
            val minG: Int
            val maxG: Int
            val minB: Int
            val maxB: Int
            init {
                var r0 = 255; var r1 = 0
                var g0 = 255; var g1 = 0
                var b0 = 255; var b1 = 0
                for (c in colors) {
                    val r = (c ushr 16) and 0xFF
                    val g = (c ushr 8) and 0xFF
                    val b = c and 0xFF
                    if (r < r0) r0 = r; if (r > r1) r1 = r
                    if (g < g0) g0 = g; if (g > g1) g1 = g
                    if (b < b0) b0 = b; if (b > b1) b1 = b
                }
                minR = r0; maxR = r1
                minG = g0; maxG = g1
                minB = b0; maxB = b1
            }
            val spanR get() = maxR - minR
            val spanG get() = maxG - minG
            val spanB get() = maxB - minB
            val maxSpan get() = maxOf(spanR, spanG, spanB)
        }

        val boxes = ArrayList<Box>(256)
        boxes.add(Box(sample.toIntArray()))
        while (boxes.size < 256) {
            var bestIdx = -1
            var bestSpan = 0
            for (i in boxes.indices) {
                val b = boxes[i]
                if (b.colors.size > 1 && b.maxSpan > bestSpan) {
                    bestSpan = b.maxSpan
                    bestIdx = i
                }
            }
            if (bestIdx < 0) break
            val target = boxes.removeAt(bestIdx)
            val arr = target.colors.copyOf()
            val shift = when {
                target.spanR >= target.spanG && target.spanR >= target.spanB -> 16
                target.spanG >= target.spanB -> 8
                else -> 0
            }
            val sorted = arr.sortedBy { (it ushr shift) and 0xFF }.toIntArray()
            val mid = sorted.size / 2
            boxes.add(Box(sorted.copyOfRange(0, mid)))
            boxes.add(Box(sorted.copyOfRange(mid, sorted.size)))
        }

        val palette = IntArray(256)
        for (i in boxes.indices) {
            val cols = boxes[i].colors
            var sr = 0L; var sg = 0L; var sb = 0L
            for (c in cols) {
                sr += (c ushr 16) and 0xFF
                sg += (c ushr 8) and 0xFF
                sb += c and 0xFF
            }
            val n = cols.size.coerceAtLeast(1)
            val r = (sr / n).toInt().coerceIn(0, 255)
            val g = (sg / n).toInt().coerceIn(0, 255)
            val b = (sb / n).toInt().coerceIn(0, 255)
            palette[i] = (r shl 16) or (g shl 8) or b
        }
        return palette
    }

    private fun buildRgbLut(palette: IntArray): ByteArray {
        val lut = ByteArray(32 * 32 * 32)
        val pr = IntArray(256) { (palette[it] ushr 16) and 0xFF }
        val pg = IntArray(256) { (palette[it] ushr 8) and 0xFF }
        val pb = IntArray(256) { palette[it] and 0xFF }
        var idx = 0
        for (r5 in 0 until 32) {
            val r = (r5 shl 3) or 4
            for (g5 in 0 until 32) {
                val g = (g5 shl 3) or 4
                for (b5 in 0 until 32) {
                    val b = (b5 shl 3) or 4
                    var best = 0
                    var bestDist = Int.MAX_VALUE
                    for (p in 0 until 256) {
                        val dr = r - pr[p]
                        val dg = g - pg[p]
                        val db = b - pb[p]
                        val d = dr * dr + dg * dg + db * db
                        if (d < bestDist) {
                            bestDist = d
                            best = p
                        }
                    }
                    lut[idx++] = best.toByte()
                }
            }
        }
        return lut
    }

    private fun writeLzwImageData(out: ByteArrayOutputStream, pixels: ByteArray) {
        val minCodeSize = 8
        out.write(minCodeSize)

        val clearCode = 1 shl minCodeSize // 256
        val eoiCode = clearCode + 1 // 257
        val maxTableSize = 4096

        val subBlock = ByteArray(256)
        var subLen = 0
        var bitBuf = 0
        var bitCount = 0

        fun flushSubBlock() {
            if (subLen > 0) {
                out.write(subLen)
                out.write(subBlock, 0, subLen)
                subLen = 0
            }
        }

        fun emitBits(code: Int, bits: Int) {
            bitBuf = bitBuf or (code shl bitCount)
            bitCount += bits
            while (bitCount >= 8) {
                subBlock[subLen++] = (bitBuf and 0xFF).toByte()
                if (subLen == 255) flushSubBlock()
                bitBuf = bitBuf ushr 8
                bitCount -= 8
            }
        }

        val hashKeys = IntArray(5003)
        val hashVals = IntArray(5003)
        fun resetTable() {
            hashKeys.fill(-1)
        }

        var codeBits = minCodeSize + 1
        var nextCode = eoiCode + 1
        resetTable()
        emitBits(clearCode, codeBits)

        if (pixels.isNotEmpty()) {
            var prefix = pixels[0].toInt() and 0xFF
            for (i in 1 until pixels.size) {
                val c = pixels[i].toInt() and 0xFF
                val key = (prefix shl 8) or c
                var h = ((prefix shl 4) xor c) % 5003
                var found = -1
                while (hashKeys[h] != -1) {
                    if (hashKeys[h] == key) {
                        found = hashVals[h]
                        break
                    }
                    h = (h + 1) % 5003
                }
                if (found >= 0) {
                    prefix = found
                } else {
                    emitBits(prefix, codeBits)
                    if (nextCode < maxTableSize) {
                        hashKeys[h] = key
                        hashVals[h] = nextCode
                        if (nextCode == (1 shl codeBits) && codeBits < 12) {
                            codeBits++
                        }
                        nextCode++
                    } else {
                        emitBits(clearCode, codeBits)
                        resetTable()
                        codeBits = minCodeSize + 1
                        nextCode = eoiCode + 1
                    }
                    prefix = c
                }
            }
            emitBits(prefix, codeBits)
        }

        emitBits(eoiCode, codeBits)
        if (bitCount > 0) {
            subBlock[subLen++] = (bitBuf and 0xFF).toByte()
        }
        flushSubBlock()
        out.write(0) // Block terminator
    }

    private fun writeShort(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
    }
}
