package com.nexustools.knode.zlib

internal class ZstdHufTable(
    val maxBits: Int,
    val symbols: IntArray,
    val nbBits: IntArray,
    val codes: IntArray? = null,
    val codeLens: IntArray? = null
)

internal object ZstdHuffman {
    private const val MAX_HUFFMAN_BITS = 11

    fun readTable(data: ByteArray, startOffset: Int, endOffset: Int): Pair<ZstdHufTable, Int> {
        if (startOffset >= endOffset) {
            throw ZstdError.literalsHeaderWrong("Empty Huffman weights header")
        }
        val headerByte = data[startOffset].toInt() and 0xFF
        val weightsList: IntArray
        val nextOffset: Int

        if (headerByte < 128) {
            val compSize = headerByte
            if (compSize < 2 || startOffset + 1 + compSize > endOffset) {
                throw ZstdError.literalsHeaderWrong("Invalid FSE-compressed Huffman weights size: $compSize")
            }
            val fseStart = startOffset + 1
            val fseEnd = fseStart + compSize
            val (dTable, _, streamStart) = ZstdFse.readNCount(
                data = data,
                startOffset = fseStart,
                endOffset = fseEnd,
                maxSymbolValue = 12,
                maxTableLog = 6
            )
            weightsList = ZstdFse.decompressTwoState(
                data = data,
                startOffset = streamStart,
                endOffset = fseEnd,
                dTable = dTable,
                maxOutputCount = 255
            )
            nextOffset = fseEnd
        } else {
            val numWeights = headerByte - 127
            val numBytes = (numWeights + 1) ushr 1
            if (startOffset + 1 + numBytes > endOffset) {
                throw ZstdError.literalsHeaderWrong("Truncated direct Huffman weights")
            }
            weightsList = IntArray(numWeights)
            for (i in 0 until numWeights) {
                val b = data[startOffset + 1 + (i ushr 1)].toInt() and 0xFF
                weightsList[i] = if ((i and 1) == 0) (b ushr 4) and 0xF else b and 0xF
            }
            nextOffset = startOffset + 1 + numBytes
        }

        if (weightsList.isEmpty() || weightsList.size > 255) {
            throw ZstdError.literalsHeaderWrong("Invalid Huffman weight count: ${weightsList.size}")
        }

        var weightSum = 0
        for (w in weightsList) {
            if (w > MAX_HUFFMAN_BITS) {
                throw ZstdError.literalsHeaderWrong("Huffman weight $w exceeds $MAX_HUFFMAN_BITS")
            }
            if (w > 0) {
                weightSum += 1 shl (w - 1)
            }
        }
        if (weightSum <= 0) {
            throw ZstdError.literalsHeaderWrong("Zero Huffman weight sum")
        }

        val maxBits = (31 - weightSum.countLeadingZeroBits()) + 1
        if (maxBits > MAX_HUFFMAN_BITS) {
            throw ZstdError.literalsHeaderWrong("Huffman maxBits $maxBits exceeds $MAX_HUFFMAN_BITS")
        }
        val totalWeight = 1 shl maxBits
        val leftOver = totalWeight - weightSum
        if (leftOver <= 0 || (leftOver and (leftOver - 1)) != 0) {
            throw ZstdError.literalsHeaderWrong("Invalid leftover weight $leftOver for Huffman tree")
        }
        val lastWeight = (31 - leftOver.countLeadingZeroBits()) + 1

        val fullWeights = IntArray(weightsList.size + 1)
        weightsList.copyInto(fullWeights)
        fullWeights[weightsList.size] = lastWeight

        return buildTableFromWeights(fullWeights, maxBits, includeEncoderCodes = false) to nextOffset
    }

    fun buildTableFromWeights(
        weights: IntArray,
        maxBits: Int,
        includeEncoderCodes: Boolean
    ): ZstdHufTable {
        val rankCount = IntArray(maxBits + 1)
        for (w in weights) {
            if (w > 0) rankCount[w]++
        }
        val tableSize = 1 shl maxBits
        val symTable = IntArray(tableSize)
        val bitsTable = IntArray(tableSize)
        val curStart = IntArray(maxBits + 1)
        var pos = 0
        for (w in 1..maxBits) {
            curStart[w] = pos
            pos += rankCount[w] * (1 shl (w - 1))
        }
        if (pos != tableSize) {
            throw ZstdError.literalsHeaderWrong("Incomplete Huffman table ($pos != $tableSize)")
        }

        val codes = if (includeEncoderCodes) IntArray(256) else null
        val codeLens = if (includeEncoderCodes) IntArray(256) else null

        for (sym in weights.indices) {
            val w = weights[sym]
            if (w == 0) continue
            val len = maxBits + 1 - w
            val span = 1 shl (w - 1)
            val start = curStart[w]
            for (j in 0 until span) {
                symTable[start + j] = sym
                bitsTable[start + j] = len
            }
            if (codes != null && codeLens != null) {
                codes[sym] = start ushr (w - 1)
                codeLens[sym] = len
            }
            curStart[w] = start + span
        }

        return ZstdHufTable(maxBits, symTable, bitsTable, codes, codeLens)
    }

    fun decode1Stream(
        data: ByteArray,
        startOffset: Int,
        endOffset: Int,
        table: ZstdHufTable,
        regenSize: Int
    ): ByteArray {
        if (regenSize == 0) {
            if (startOffset != endOffset) {
                throw ZstdError.corruption("Non-empty Huffman stream for 0 literals")
            }
            return ByteArray(0)
        }
        val out = ByteArray(regenSize)
        decodeSingleStreamInto(data, startOffset, endOffset, table, out, 0, regenSize)
        return out
    }

    fun decode4Streams(
        data: ByteArray,
        startOffset: Int,
        endOffset: Int,
        table: ZstdHufTable,
        regenSize: Int
    ): ByteArray {
        if (regenSize < 6 || startOffset + 6 > endOffset) {
            throw ZstdError.corruption("Invalid 4-stream Huffman literals block")
        }
        val s1Size = readU16LE(data, startOffset)
        val s2Size = readU16LE(data, startOffset + 2)
        val s3Size = readU16LE(data, startOffset + 4)
        val payloadStart = startOffset + 6
        val totalPayload = endOffset - payloadStart
        val s4Size = totalPayload - s1Size - s2Size - s3Size
        if (s1Size <= 0 || s2Size <= 0 || s3Size <= 0 || s4Size <= 0) {
            throw ZstdError.corruption("Invalid 4-stream Huffman jump table sizes")
        }
        val segSize = (regenSize + 3) ushr 2
        val seg4Size = regenSize - 3 * segSize
        if (seg4Size <= 0) {
            throw ZstdError.corruption("Invalid 4-stream Huffman segment size")
        }

        val out = ByteArray(regenSize)
        val o1 = payloadStart
        val o2 = o1 + s1Size
        val o3 = o2 + s2Size
        val o4 = o3 + s3Size
        decodeSingleStreamInto(data, o1, o2, table, out, 0, segSize)
        decodeSingleStreamInto(data, o2, o3, table, out, segSize, segSize)
        decodeSingleStreamInto(data, o3, o4, table, out, segSize * 2, segSize)
        decodeSingleStreamInto(data, o4, endOffset, table, out, segSize * 3, seg4Size)
        return out
    }

    private fun decodeSingleStreamInto(
        data: ByteArray,
        startOffset: Int,
        endOffset: Int,
        table: ZstdHufTable,
        out: ByteArray,
        outOffset: Int,
        expectedCount: Int
    ) {
        val reader = ZstdBackwardBitReader(data, startOffset, endOffset)
        val maxBits = table.maxBits
        val syms = table.symbols
        val nbs = table.nbBits
        var written = 0
        while (!reader.isExhausted()) {
            if (written >= expectedCount) {
                throw ZstdError.corruption("Huffman stream produced more than $expectedCount literals")
            }
            val (peeked, avail) = reader.peekPadded(maxBits)
            val nb = nbs[peeked]
            if (nb <= 0 || nb > avail) {
                throw ZstdError.corruption("Truncated or invalid Huffman code in literals stream")
            }
            out[outOffset + written++] = syms[peeked].toByte()
            reader.consume(nb)
        }
        if (written != expectedCount) {
            throw ZstdError.corruption("Huffman stream decoded $written literals, expected $expectedCount")
        }
    }

    fun buildWeightsForLiterals(literals: ByteArray): Pair<IntArray, Int>? {
        val freq = IntArray(256)
        var maxSym = 0
        var distinct = 0
        for (b in literals) {
            val s = b.toInt() and 0xFF
            if (freq[s] == 0) distinct++
            freq[s]++
            if (s > maxSym) maxSym = s
        }
        if (distinct < 2) return null

        val codeLens = computeLengthLimitedLengths(freq, MAX_HUFFMAN_BITS)
        var maxBits = 0
        for (s in 0..maxSym) {
            if (codeLens[s] > maxBits) maxBits = codeLens[s]
        }
        if (maxBits == 0 || maxBits > MAX_HUFFMAN_BITS) return null

        val weights = IntArray(maxSym + 1)
        for (s in 0..maxSym) {
            val len = codeLens[s]
            weights[s] = if (len == 0) 0 else maxBits + 1 - len
        }
        return weights to maxBits
    }

    fun encodeWeightsDescription(weights: IntArray): ByteArray =
        encodeWeightsDescriptionOrNull(weights)
            ?: throw ZstdError.corruption("Unable to encode Huffman weights")

    fun encodeWeightsDescriptionOrNull(weights: IntArray): ByteArray? {
        val numToEncode = weights.size - 1
        var directBytes: ByteArray? = null
        if (numToEncode <= 128) {
            val packedLen = (numToEncode + 1) ushr 1
            val out = ByteArray(1 + packedLen)
            out[0] = (127 + numToEncode).toByte()
            for (i in 0 until numToEncode) {
                val w = weights[i]
                val idx = 1 + (i ushr 1)
                if ((i and 1) == 0) {
                    out[idx] = (w shl 4).toByte()
                } else {
                    out[idx] = ((out[idx].toInt() and 0xF0) or (w and 0xF)).toByte()
                }
            }
            directBytes = out
        }

        var fseBytes: ByteArray? = null
        if (numToEncode >= 4) {
            val counts = IntArray(13)
            var distinctWeights = 0
            var maxW = 0
            for (i in 0 until numToEncode) {
                val w = weights[i]
                if (counts[w] == 0) distinctWeights++
                counts[w]++
                if (w > maxW) maxW = w
            }
            if (distinctWeights >= 2) {
                val (rawNorm, tableLog) = ZstdFse.normalizeCount(counts, maxW, numToEncode, maxTableLog = 6)
                val norm = capNormalizedWeightsForTwoState(rawNorm, counts, maxW, tableLog)
                var totalSlots = 0
                for (w in 0..maxW) {
                    val n = norm[w]
                    if (n < 0) totalSlots += 1 else totalSlots += n
                }
                if (totalSlots == (1 shl tableLog)) {
                    val dTable = ZstdFse.buildDTable(norm, maxW, tableLog)
                    val cTable = ZstdFse.buildCTable(dTable, maxW)
                    val nCountHeader = ZstdFse.writeNCount(norm, maxW, tableLog)
                    val stream = ZstdFse.compressTwoState(weights, numToEncode, dTable, cTable)
                    val totalSize = nCountHeader.size + stream.size
                    if (totalSize < 128) {
                        val decoded = ZstdFse.decompressTwoState(stream, 0, stream.size, dTable, numToEncode)
                        if (decoded.size == numToEncode && (0 until numToEncode).all { idx -> decoded[idx] == weights[idx] }) {
                            val out = ByteArray(1 + totalSize)
                            out[0] = totalSize.toByte()
                            nCountHeader.copyInto(out, 1)
                            stream.copyInto(out, 1 + nCountHeader.size)
                            fseBytes = out
                        }
                    }
                }
            }
        }

        return when {
            directBytes != null && fseBytes != null -> if (fseBytes.size < directBytes.size) fseBytes else directBytes
            directBytes != null -> directBytes
            fseBytes != null -> fseBytes
            else -> null
        }
    }

    private fun capNormalizedWeightsForTwoState(
        norm: IntArray,
        counts: IntArray,
        maxW: Int,
        tableLog: Int
    ): IntArray {
        val half = 1 shl (tableLog - 1)
        val out = norm.copyOf()
        var excess = 0
        for (w in 0..maxW) {
            if (out[w] > half) {
                excess += out[w] - half
                out[w] = half
            }
        }
        if (excess > 0) {
            var remaining = excess
            while (remaining > 0) {
                var progressed = false
                for (w in 0..maxW) {
                    if (remaining == 0) break
                    if (counts[w] > 0) {
                        if (out[w] == -1 && half >= 2) {
                            out[w] = 2
                            remaining--
                            progressed = true
                        } else if (out[w] in 1 until half) {
                            out[w]++
                            remaining--
                            progressed = true
                        }
                    }
                }
                if (!progressed) break
            }
        }
        return out
    }

    fun encodeStream(literals: ByteArray, start: Int, end: Int, table: ZstdHufTable): ByteArray {
        val codes = table.codes!!
        val lens = table.codeLens!!
        val writer = ZstdBackwardBitWriter(maxOf(16, end - start))
        var i = end - 1
        while (i >= start) {
            val s = literals[i].toInt() and 0xFF
            writer.writeBits(codes[s], lens[s])
            i--
        }
        return writer.finishWithSentinel()
    }

    private fun computeLengthLimitedLengths(freq: IntArray, maxBitsLimit: Int): IntArray {
        val syms = mutableListOf<Int>()
        for (s in freq.indices) {
            if (freq[s] > 0) syms.add(s)
        }
        val n = syms.size
        // Build binary Huffman tree using simple sorted node list (n <= 256)
        val totalNodes = 2 * n - 1
        val nodeFreq = LongArray(totalNodes)
        val left = IntArray(totalNodes) { -1 }
        val right = IntArray(totalNodes) { -1 }
        val active = IntArray(n)
        for (i in 0 until n) {
            nodeFreq[i] = freq[syms[i]].toLong()
            active[i] = i
        }
        var activeCount = n
        var nextNode = n

        while (activeCount > 1) {
            // Find two smallest in active[0..activeCount-1]
            var i1 = 0
            var i2 = 1
            if (nodeFreq[active[i2]] < nodeFreq[active[i1]]) {
                i1 = 1
                i2 = 0
            }
            for (k in 2 until activeCount) {
                val f = nodeFreq[active[k]]
                if (f < nodeFreq[active[i1]]) {
                    i2 = i1
                    i1 = k
                } else if (f < nodeFreq[active[i2]]) {
                    i2 = k
                }
            }
            val n1 = active[i1]
            val n2 = active[i2]
            val parent = nextNode++
            nodeFreq[parent] = nodeFreq[n1] + nodeFreq[n2]
            left[parent] = n1
            right[parent] = n2

            val hi = maxOf(i1, i2)
            val lo = minOf(i1, i2)
            active[lo] = parent
            active[hi] = active[activeCount - 1]
            activeCount--
        }

        val depths = IntArray(totalNodes)
        val stack = IntArray(totalNodes)
        var sp = 0
        stack[sp++] = active[0]
        while (sp > 0) {
            val node = stack[--sp]
            val l = left[node]
            val r = right[node]
            if (l >= 0) {
                depths[l] = depths[node] + 1
                depths[r] = depths[node] + 1
                stack[sp++] = l
                stack[sp++] = r
            }
        }

        val lens = IntArray(256)
        var maxLen = 0
        for (i in 0 until n) {
            val d = depths[i].coerceAtMost(maxBitsLimit)
            lens[syms[i]] = d
            if (d > maxLen) maxLen = d
        }

        // Enforce exact Kraft sum == 2^maxBitsLimit if any depths were clamped
        if (maxLen > 0) {
            val target = 1 shl maxBitsLimit
            var kraft = 0
            for (s in syms) {
                kraft += 1 shl (maxBitsLimit - lens[s])
            }
            while (kraft > target) {
                // Lengthen shortest code or reduce a code < maxBitsLimit
                var bestSym = -1
                var bestLen = -1
                for (s in syms) {
                    val l = lens[s]
                    if (l < maxBitsLimit && l > bestLen) {
                        bestLen = l
                        bestSym = s
                    }
                }
                if (bestSym < 0) break
                kraft -= 1 shl (maxBitsLimit - lens[bestSym])
                lens[bestSym]++
                kraft += 1 shl (maxBitsLimit - lens[bestSym])
            }
            while (kraft < target) {
                var bestSym = -1
                var bestLen = Int.MAX_VALUE
                for (s in syms) {
                    val l = lens[s]
                    if (l > 1) {
                        val gain = 1 shl (maxBitsLimit - l)
                        if (kraft + gain <= target && l < bestLen) {
                            bestLen = l
                            bestSym = s
                        }
                    }
                }
                if (bestSym < 0) break
                kraft += 1 shl (maxBitsLimit - lens[bestSym])
                lens[bestSym]--
            }
        }
        return lens
    }

    private fun readU16LE(data: ByteArray, offset: Int): Int =
        (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8)
}
