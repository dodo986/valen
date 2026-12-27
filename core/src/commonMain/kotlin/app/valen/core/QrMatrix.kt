/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

/**
 * Pure-Kotlin ISO/IEC 18004 QR Code encoder (Byte mode, Versions 1..15, ECC levels L/M/Q/H).
 *
 * Used by `:ui` to draw Valen's themed pairing QR code on every platform with zero external
 * dependencies, and verified against ZXing's decoder in unit tests across all color presets.
 */
class QrMatrix internal constructor(
    val version: Int,
    val size: Int,
    private val modules: BooleanArray,
    private val functionModules: BooleanArray,
) {
    operator fun get(x: Int, y: Int): Boolean {
        if (x !in 0 until size || y !in 0 until size) return false
        return modules[y * size + x]
    }

    /** True if `(x, y)` is a QR structural module (finder, separator, alignment, timing, format, version). */
    fun isFunction(x: Int, y: Int): Boolean {
        if (x !in 0 until size || y !in 0 until size) return false
        return functionModules[y * size + x]
    }

    /** True if `(x, y)` lies inside one of the three 7×7 corner finder patterns. */
    fun isFinder(x: Int, y: Int): Boolean {
        val inTopLeft = x in 0..6 && y in 0..6
        val inTopRight = x in (size - 7) until size && y in 0..6
        val inBottomLeft = x in 0..6 && y in (size - 7) until size
        return inTopLeft || inTopRight || inBottomLeft
    }

    enum class EccLevel(val formatBits: Int) {
        L(1),
        M(0),
        Q(3),
        H(2),
    }

    companion object {
        private const val MIN_VERSION = 1
        private const val MAX_VERSION = 15

        // Total data codewords per (version 1..15, eccOrdinal: L=0, M=1, Q=2, H=3).
        // Exact ISO/IEC 18004 Table 7 & Table 9 specifications.
        private data class Spec(val totalCodewords: Int, val ecPerBlock: Int, val numBlocks: Int)

        private val SPECS: Array<Array<Spec>> = arrayOf(
            // L (ordinal 0)
            arrayOf(
                Spec(26, 7, 1), Spec(44, 10, 1), Spec(70, 15, 1), Spec(100, 20, 1), Spec(134, 26, 1),
                Spec(172, 18, 2), Spec(196, 20, 2), Spec(242, 24, 2), Spec(292, 30, 2), Spec(346, 18, 4),
                Spec(404, 20, 4), Spec(466, 24, 4), Spec(532, 26, 4), Spec(581, 30, 4), Spec(655, 22, 6),
            ),
            // M (ordinal 1)
            arrayOf(
                Spec(26, 10, 1), Spec(44, 16, 1), Spec(70, 26, 1), Spec(100, 18, 2), Spec(134, 24, 2),
                Spec(172, 16, 4), Spec(196, 18, 4), Spec(242, 22, 4), Spec(292, 22, 5), Spec(346, 26, 5),
                Spec(404, 30, 5), Spec(466, 22, 8), Spec(532, 22, 9), Spec(581, 24, 9), Spec(655, 24, 10),
            ),
            // Q (ordinal 2)
            arrayOf(
                Spec(26, 13, 1), Spec(44, 22, 1), Spec(70, 18, 2), Spec(100, 26, 2), Spec(134, 18, 4),
                Spec(172, 24, 4), Spec(196, 18, 6), Spec(242, 22, 6), Spec(292, 20, 8), Spec(346, 24, 8),
                Spec(404, 28, 8), Spec(466, 26, 10), Spec(532, 24, 12), Spec(581, 20, 16), Spec(655, 30, 12),
            ),
            // H (ordinal 3)
            arrayOf(
                Spec(26, 17, 1), Spec(44, 28, 1), Spec(70, 22, 2), Spec(100, 16, 4), Spec(134, 22, 4),
                Spec(172, 28, 4), Spec(196, 26, 5), Spec(242, 26, 6), Spec(292, 24, 8), Spec(346, 28, 8),
                Spec(404, 24, 11), Spec(466, 28, 11), Spec(532, 22, 16), Spec(581, 24, 16), Spec(655, 24, 18),
            ),
        )

        /** Encodes UTF-8 [text] into the smallest fitting QR code at [ecc] (default [EccLevel.H]). */
        fun encode(text: String, ecc: EccLevel = EccLevel.H): QrMatrix {
            val data = text.toByteArray(Charsets.UTF_8)
            var chosenVersion = -1
            var chosenSpec: Spec? = null
            for (v in MIN_VERSION..MAX_VERSION) {
                val spec = SPECS[ecc.ordinal][v - 1]
                val dataCapacityBytes = spec.totalCodewords - spec.ecPerBlock * spec.numBlocks
                val countBits = if (v <= 9) 8 else 16
                val neededBits = 4 + countBits + data.size * 8
                if (neededBits <= dataCapacityBytes * 8) {
                    chosenVersion = v
                    chosenSpec = spec
                    break
                }
            }
            require(chosenVersion > 0 && chosenSpec != null) {
                "QR payload too large (${data.size} bytes) for version <= $MAX_VERSION at ECC $ecc"
            }

            val spec = chosenSpec
            val dataCapacityBytes = spec.totalCodewords - spec.ecPerBlock * spec.numBlocks
            val bitBuf = BitBuffer()
            // Byte mode indicator = 0100
            bitBuf.append(0x4, 4)
            val countBits = if (chosenVersion <= 9) 8 else 16
            bitBuf.append(data.size, countBits)
            for (b in data) {
                bitBuf.append(b.toInt() and 0xFF, 8)
            }
            // Terminator (up to 4 zero bits)
            val capacityBits = dataCapacityBytes * 8
            val terminator = minOf(4, capacityBits - bitBuf.size)
            bitBuf.append(0, terminator)
            // Pad to byte boundary
            val padBits = (8 - (bitBuf.size % 8)) % 8
            bitBuf.append(0, padBits)
            // Pad bytes alternating 0xEC, 0x11
            var padByte = 0xEC
            while (bitBuf.size < capacityBits) {
                bitBuf.append(padByte, 8)
                padByte = if (padByte == 0xEC) 0x11 else 0xEC
            }
            val dataCodewords = bitBuf.toByteArray()
            val allCodewords = addEccAndInterleave(dataCodewords, spec)

            val size = chosenVersion * 4 + 17
            val baseModules = BooleanArray(size * size)
            val isFunc = BooleanArray(size * size)

            drawFunctionPatterns(chosenVersion, size, baseModules, isFunc, ecc)
            drawCodewords(size, allCodewords, baseModules, isFunc)

            // Evaluate all 8 masks and pick the lowest ISO penalty score
            var bestMask = 0
            var bestPenalty = Int.MAX_VALUE
            var bestModules = baseModules
            for (mask in 0..7) {
                val candidate = baseModules.copyOf()
                applyMask(size, candidate, isFunc, mask)
                drawFormatBits(size, candidate, isFunc, ecc, mask)
                val penalty = computePenalty(size, candidate)
                if (penalty < bestPenalty) {
                    bestPenalty = penalty
                    bestMask = mask
                    bestModules = candidate
                }
            }
            // Ensure format bits match bestMask (already drawn on bestModules)
            drawFormatBits(size, bestModules, isFunc, ecc, bestMask)
            return QrMatrix(chosenVersion, size, bestModules, isFunc)
        }

        private fun addEccAndInterleave(data: ByteArray, spec: Spec): ByteArray {
            val numBlocks = spec.numBlocks
            val ecLen = spec.ecPerBlock
            val totalCw = spec.totalCodewords
            val numShortBlocks = numBlocks - (totalCw % numBlocks)
            val shortBlockTotalLen = totalCw / numBlocks
            val shortDataLen = shortBlockTotalLen - ecLen

            val rsDivisor = rsComputeDivisor(ecLen)
            val dataBlocks = ArrayList<ByteArray>(numBlocks)
            val eccBlocks = ArrayList<ByteArray>(numBlocks)
            var offset = 0
            for (i in 0 until numBlocks) {
                val datLen = shortDataLen + if (i < numShortBlocks) 0 else 1
                val block = data.copyOfRange(offset, offset + datLen)
                offset += datLen
                dataBlocks += block
                eccBlocks += rsComputeRemainder(block, rsDivisor)
            }

            val result = ByteArray(totalCw)
            var pos = 0
            val maxDataLen = shortDataLen + if (numShortBlocks < numBlocks) 1 else 0
            for (i in 0 until maxDataLen) {
                for (b in 0 until numBlocks) {
                    if (i < dataBlocks[b].size) {
                        result[pos++] = dataBlocks[b][i]
                    }
                }
            }
            for (i in 0 until ecLen) {
                for (b in 0 until numBlocks) {
                    result[pos++] = eccBlocks[b][i]
                }
            }
            return result
        }

        private fun rsComputeDivisor(degree: Int): ByteArray {
            val result = ByteArray(degree)
            result[degree - 1] = 1
            var root = 1
            for (i in 0 until degree) {
                for (j in 0 until degree) {
                    result[j] = gfMultiply(result[j].toInt() and 0xFF, root).toByte()
                    if (j + 1 < degree) {
                        result[j] = ((result[j].toInt() and 0xFF) xor (result[j + 1].toInt() and 0xFF)).toByte()
                    }
                }
                root = gfMultiply(root, 0x02)
            }
            return result
        }

        private fun rsComputeRemainder(data: ByteArray, divisor: ByteArray): ByteArray {
            val result = ByteArray(divisor.size)
            for (b in data) {
                val factor = (b.toInt() and 0xFF) xor (result[0].toInt() and 0xFF)
                System.arraycopy(result, 1, result, 0, result.size - 1)
                result[result.size - 1] = 0
                for (i in divisor.indices) {
                    result[i] = ((result[i].toInt() and 0xFF) xor gfMultiply(divisor[i].toInt() and 0xFF, factor)).toByte()
                }
            }
            return result
        }

        private fun gfMultiply(x: Int, y: Int): Int {
            var z = 0
            for (i in 7 downTo 0) {
                z = (z shl 1) xor ((z ushr 7) * 0x11D)
                z = z xor (((y ushr i) and 1) * x)
            }
            return z
        }

        private fun setFunction(size: Int, modules: BooleanArray, isFunc: BooleanArray, x: Int, y: Int, dark: Boolean) {
            val idx = y * size + x
            modules[idx] = dark
            isFunc[idx] = true
        }

        private fun drawFunctionPatterns(
            version: Int,
            size: Int,
            modules: BooleanArray,
            isFunc: BooleanArray,
            ecc: EccLevel,
        ) {
            // Timing patterns
            for (i in 0 until size) {
                setFunction(size, modules, isFunc, 6, i, i % 2 == 0)
                setFunction(size, modules, isFunc, i, 6, i % 2 == 0)
            }
            // Three finder patterns + white separators
            drawFinderPattern(size, modules, isFunc, 3, 3)
            drawFinderPattern(size, modules, isFunc, size - 4, 3)
            drawFinderPattern(size, modules, isFunc, 3, size - 4)

            // Alignment patterns
            val alignPos = alignmentPositions(version, size)
            for (i in alignPos.indices) {
                for (j in alignPos.indices) {
                    val isCorner = (i == 0 && j == 0) ||
                        (i == 0 && j == alignPos.lastIndex) ||
                        (i == alignPos.lastIndex && j == 0)
                    if (!isCorner) {
                        drawAlignmentPattern(size, modules, isFunc, alignPos[i], alignPos[j])
                    }
                }
            }

            // Placeholder format bits (actual bits written per mask)
            drawFormatBits(size, modules, isFunc, ecc, 0)
            // Version bits for version >= 7
            if (version >= 7) {
                drawVersionBits(version, size, modules, isFunc)
            }
        }

        private fun drawFinderPattern(size: Int, modules: BooleanArray, isFunc: BooleanArray, cx: Int, cy: Int) {
            for (dy in -4..4) {
                for (dx in -4..4) {
                    val x = cx + dx
                    val y = cy + dy
                    if (x in 0 until size && y in 0 until size) {
                        val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                        setFunction(size, modules, isFunc, x, y, dist != 2 && dist != 4)
                    }
                }
            }
        }

        private fun drawAlignmentPattern(size: Int, modules: BooleanArray, isFunc: BooleanArray, cx: Int, cy: Int) {
            for (dy in -2..2) {
                for (dx in -2..2) {
                    val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                    setFunction(size, modules, isFunc, cx + dx, cy + dy, dist != 1)
                }
            }
        }

        private fun alignmentPositions(version: Int, size: Int): IntArray {
            if (version == 1) return IntArray(0)
            val numAlign = version / 7 + 2
            val step = if (version == 32) 26 else ((version * 4 + numAlign * 2 + 1) / (numAlign * 2 - 2)) * 2
            val result = IntArray(numAlign)
            result[0] = 6
            var pos = size - 7
            for (i in numAlign - 1 downTo 1) {
                result[i] = pos
                pos -= step
            }
            return result
        }

        private fun drawFormatBits(
            size: Int,
            modules: BooleanArray,
            isFunc: BooleanArray,
            ecc: EccLevel,
            mask: Int,
        ) {
            val data = (ecc.formatBits shl 3) or mask
            var rem = data
            repeat(10) {
                rem = (rem shl 1) xor ((rem ushr 9) * 0x537)
            }
            val bits = ((data shl 10) or rem) xor 0x5412

            for (i in 0..5) setFunction(size, modules, isFunc, 8, i, getBit(bits, i))
            setFunction(size, modules, isFunc, 8, 7, getBit(bits, 6))
            setFunction(size, modules, isFunc, 8, 8, getBit(bits, 7))
            setFunction(size, modules, isFunc, 7, 8, getBit(bits, 8))
            for (i in 9..14) setFunction(size, modules, isFunc, 14 - i, 8, getBit(bits, i))

            for (i in 0..7) setFunction(size, modules, isFunc, size - 1 - i, 8, getBit(bits, i))
            for (i in 8..14) setFunction(size, modules, isFunc, 8, size - 15 + i, getBit(bits, i))
            // Fixed dark module
            setFunction(size, modules, isFunc, 8, size - 8, true)
        }

        private fun drawVersionBits(version: Int, size: Int, modules: BooleanArray, isFunc: BooleanArray) {
            var rem = version
            repeat(12) {
                rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25)
            }
            val bits = (version shl 12) or rem
            for (i in 0 until 18) {
                val bit = getBit(bits, i)
                val a = size - 11 + (i % 3)
                val b = i / 3
                setFunction(size, modules, isFunc, a, b, bit)
                setFunction(size, modules, isFunc, b, a, bit)
            }
        }

        private fun drawCodewords(size: Int, data: ByteArray, modules: BooleanArray, isFunc: BooleanArray) {
            var bitIdx = 0
            val totalBits = data.size * 8
            var right = size - 1
            while (right >= 1) {
                if (right == 6) right = 5
                for (vert in 0 until size) {
                    val upward = ((right + 1) and 2) == 0
                    val y = if (upward) size - 1 - vert else vert
                    for (j in 0..1) {
                        val x = right - j
                        if (!isFunc[y * size + x]) {
                            var dark = false
                            if (bitIdx < totalBits) {
                                dark = ((data[bitIdx ushr 3].toInt() ushr (7 - (bitIdx and 7))) and 1) != 0
                                bitIdx++
                            }
                            modules[y * size + x] = dark
                        }
                    }
                }
                right -= 2
            }
        }

        private fun applyMask(size: Int, modules: BooleanArray, isFunc: BooleanArray, mask: Int) {
            for (y in 0 until size) {
                for (x in 0 until size) {
                    val idx = y * size + x
                    if (isFunc[idx]) continue
                    val invert = when (mask) {
                        0 -> (x + y) % 2 == 0
                        1 -> y % 2 == 0
                        2 -> x % 3 == 0
                        3 -> (x + y) % 3 == 0
                        4 -> (x / 3 + y / 2) % 2 == 0
                        5 -> (x * y) % 2 + (x * y) % 3 == 0
                        6 -> ((x * y) % 2 + (x * y) % 3) % 2 == 0
                        7 -> ((x + y) % 2 + (x * y) % 3) % 2 == 0
                        else -> false
                    }
                    if (invert) modules[idx] = !modules[idx]
                }
            }
        }

        private fun computePenalty(size: Int, modules: BooleanArray): Int {
            var penalty = 0
            // Rule 1: adjacent modules in row/col in same color (5+ => 3 + (len - 5))
            for (y in 0 until size) {
                var runColor = false
                var runLen = 0
                val finderHistory = IntArray(7)
                for (x in 0 until size) {
                    val c = modules[y * size + x]
                    if (c == runColor) {
                        runLen++
                        if (runLen == 5) penalty += 3 else if (runLen > 5) penalty += 1
                    } else {
                        penalty += finderPenaltyAddHistory(runLen, finderHistory, size)
                        if (!runColor) penalty += finderPenaltyCountPatterns(finderHistory) * 40
                        runColor = c
                        runLen = 1
                    }
                }
                penalty += finderPenaltyTerminateAndCount(runColor, runLen, finderHistory, size) * 40
            }
            for (x in 0 until size) {
                var runColor = false
                var runLen = 0
                val finderHistory = IntArray(7)
                for (y in 0 until size) {
                    val c = modules[y * size + x]
                    if (c == runColor) {
                        runLen++
                        if (runLen == 5) penalty += 3 else if (runLen > 5) penalty += 1
                    } else {
                        penalty += finderPenaltyAddHistory(runLen, finderHistory, size)
                        if (!runColor) penalty += finderPenaltyCountPatterns(finderHistory) * 40
                        runColor = c
                        runLen = 1
                    }
                }
                penalty += finderPenaltyTerminateAndCount(runColor, runLen, finderHistory, size) * 40
            }
            // Rule 2: 2x2 blocks of same color
            for (y in 0 until size - 1) {
                for (x in 0 until size - 1) {
                    val c = modules[y * size + x]
                    if (c == modules[y * size + x + 1] &&
                        c == modules[(y + 1) * size + x] &&
                        c == modules[(y + 1) * size + x + 1]
                    ) {
                        penalty += 3
                    }
                }
            }
            // Rule 4: balance of dark and light modules
            var dark = 0
            for (m in modules) if (m) dark++
            val total = size * size
            val k = ((kotlin.math.abs(dark * 20 - total * 10) + total - 1) / total) - 1
            penalty += k.coerceAtLeast(0) * 10
            return penalty
        }

        private fun finderPenaltyAddHistory(currentRunLen: Int, history: IntArray, size: Int): Int {
            var run = currentRunLen
            if (history[0] == 0) run += size
            System.arraycopy(history, 0, history, 1, history.size - 1)
            history[0] = run
            return 0
        }

        private fun finderPenaltyCountPatterns(h: IntArray): Int {
            val n = h[1]
            val core = n > 0 && h[2] == n && h[3] == n * 3 && h[4] == n && h[5] == n
            return (if (core && h[0] >= n * 4 && h[6] >= n) 1 else 0) +
                (if (core && h[6] >= n * 4 && h[0] >= n) 1 else 0)
        }

        private fun finderPenaltyTerminateAndCount(
            currentRunColor: Boolean,
            currentRunLen: Int,
            history: IntArray,
            size: Int,
        ): Int {
            var run = currentRunLen
            if (currentRunColor) {
                finderPenaltyAddHistory(run, history, size)
                run = 0
            }
            run += size
            finderPenaltyAddHistory(run, history, size)
            return finderPenaltyCountPatterns(history)
        }

        private fun getBit(x: Int, i: Int): Boolean = ((x ushr i) and 1) != 0

        private class BitBuffer {
            private var bytes = ByteArray(64)
            var size: Int = 0
                private set

            fun append(value: Int, bitCount: Int) {
                for (i in bitCount - 1 downTo 0) {
                    val bit = (value ushr i) and 1
                    val byteIdx = size ushr 3
                    if (byteIdx >= bytes.size) {
                        bytes = bytes.copyOf(bytes.size * 2)
                    }
                    if (bit != 0) {
                        bytes[byteIdx] = (bytes[byteIdx].toInt() or (1 shl (7 - (size and 7)))).toByte()
                    }
                    size++
                }
            }

            fun toByteArray(): ByteArray = bytes.copyOf((size + 7) ushr 3)
        }
    }
}
