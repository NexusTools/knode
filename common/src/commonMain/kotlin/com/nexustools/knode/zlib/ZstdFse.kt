package com.nexustools.knode.zlib

import com.nexustools.knode.exception.KNodeSystemException

internal object ZstdError {
    fun prefixUnknown(message: String): KNodeSystemException =
        KNodeSystemException(code = "ZSTD_error_prefix_unknown", errno = 10, syscall = "zstdDecompress", message = message)

    fun frameUnsupported(message: String): KNodeSystemException =
        KNodeSystemException(code = "ZSTD_error_frameParameter_unsupported", errno = 14, syscall = "zstdDecompress", message = message)

    fun windowTooLarge(message: String): KNodeSystemException =
        KNodeSystemException(code = "ZSTD_error_frameParameter_windowTooLarge", errno = 16, syscall = "zstdDecompress", message = message)

    fun corruption(message: String): KNodeSystemException =
        KNodeSystemException(code = "ZSTD_error_corruption_detected", errno = 20, syscall = "zstdDecompress", message = message)

    fun checksumWrong(message: String): KNodeSystemException =
        KNodeSystemException(code = "ZSTD_error_checksum_wrong", errno = 22, syscall = "zstdDecompress", message = message)

    fun literalsHeaderWrong(message: String): KNodeSystemException =
        KNodeSystemException(code = "ZSTD_error_literals_headerWrong", errno = 24, syscall = "zstdDecompress", message = message)

    fun dictionaryCorrupted(message: String): KNodeSystemException =
        KNodeSystemException(code = "ZSTD_error_dictionary_corrupted", errno = 30, syscall = "zstdDecompress", message = message)

    fun dictionaryWrong(message: String): KNodeSystemException =
        KNodeSystemException(code = "ZSTD_error_dictionary_wrong", errno = 32, syscall = "zstdDecompress", message = message)

    fun parameterOutOfBound(message: String): KNodeSystemException =
        KNodeSystemException(code = "ZSTD_error_parameter_outOfBound", errno = 42, syscall = "zstdCompress", message = message)

    fun maxOutputExceeded(maxOutputLength: Int): KNodeSystemException =
        KNodeSystemException(
            code = "ERR_BUFFER_TOO_LARGE",
            errno = -7,
            syscall = "zstdDecompress",
            message = "Cannot create a Buffer larger than $maxOutputLength bytes"
        )
}

internal class ZstdFseDTable(
    val tableLog: Int,
    val symbol: IntArray,
    val nbBits: IntArray,
    val baseline: IntArray
)

internal class ZstdFseCTable(
    val dTable: ZstdFseDTable,
    private val stateBySym: Array<IntArray?>
) {
    fun firstStateForSymbol(sym: Int): Int {
        val states = stateBySym[sym]
        if (states != null) return states[0]
        throw IllegalStateException("Symbol $sym has no state in FSE table")
    }

    fun encode(sym: Int, targetState: Int): Int {
        val states = stateBySym[sym]
            ?: throw IllegalStateException("Symbol $sym has no state in FSE table")
        return states[targetState]
    }
}

internal class ZstdForwardBitReader(
    private val data: ByteArray,
    private val startOffset: Int,
    private val endOffset: Int
) {
    private var bytePos = startOffset
    private var bitBuf = 0L
    private var bitCount = 0

    fun ensure(n: Int) {
        while (bitCount < n && bytePos < endOffset) {
            bitBuf = bitBuf or ((data[bytePos++].toLong() and 0xFFL) shl bitCount)
            bitCount += 8
        }
    }

    fun peekBits(n: Int): Int {
        if (n == 0) return 0
        ensure(n)
        if (bitCount < n) throw ZstdError.corruption("Unexpected end of forward FSE header bitstream")
        return (bitBuf and ((1L shl n) - 1L)).toInt()
    }

    fun readBits(n: Int): Int {
        if (n == 0) return 0
        val v = peekBits(n)
        consume(n)
        return v
    }

    fun consume(n: Int) {
        bitBuf = bitBuf ushr n
        bitCount -= n
    }

    fun bytesConsumed(): Int {
        val unusedWholeBytes = bitCount / 8
        return (bytePos - unusedWholeBytes) - startOffset
    }
}

internal class ZstdForwardBitWriter(initialCapacity: Int = 64) {
    private var buffer = ByteArray(initialCapacity)
    private var bytePos = 0
    private var bitBuf = 0L
    private var bitCount = 0

    fun writeBits(value: Int, count: Int) {
        if (count == 0) return
        val mask = (1L shl count) - 1L
        bitBuf = bitBuf or ((value.toLong() and mask) shl bitCount)
        bitCount += count
        while (bitCount >= 8) {
            appendByte((bitBuf and 0xFFL).toByte())
            bitBuf = bitBuf ushr 8
            bitCount -= 8
        }
    }

    fun alignToByte(): ByteArray {
        if (bitCount > 0) {
            appendByte((bitBuf and 0xFFL).toByte())
            bitBuf = 0L
            bitCount = 0
        }
        return buffer.copyOf(bytePos)
    }

    private fun appendByte(b: Byte) {
        if (bytePos >= buffer.size) {
            buffer = buffer.copyOf(buffer.size * 2)
        }
        buffer[bytePos++] = b
    }
}

internal class ZstdBackwardBitReader(
    private val data: ByteArray,
    private val startOffset: Int,
    endOffset: Int
) {
    private var bytePos: Int
    private var bitBuf: ULong
    private var bitsInBuf: Int

    init {
        if (endOffset <= startOffset) {
            throw ZstdError.corruption("Empty backward Zstd bitstream")
        }
        bytePos = endOffset - 1
        val lastByte = data[bytePos].toInt() and 0xFF
        if (lastByte == 0) {
            throw ZstdError.corruption("Invalid Zstd backward bitstream sentinel byte 0x00")
        }
        val highBit = 31 - lastByte.countLeadingZeroBits()
        bitBuf = (lastByte and ((1 shl highBit) - 1)).toULong()
        bitsInBuf = highBit
        reload()
    }

    fun reload() {
        while (bytePos > startOffset && bitsInBuf <= 56) {
            bytePos--
            val b = (data[bytePos].toInt() and 0xFF).toULong()
            bitBuf = (bitBuf shl 8) or b
            bitsInBuf += 8
        }
    }

    fun readBits(count: Int): Int {
        if (count == 0) return 0
        reload()
        if (count > bitsInBuf) {
            throw ZstdError.corruption("Truncated Zstd backward bitstream (requested $count bits, have $bitsInBuf)")
        }
        bitsInBuf -= count
        val mask = if (count == 32) 0xFFFFFFFFUL else ((1UL shl count) - 1UL)
        val v = ((bitBuf shr bitsInBuf) and mask).toInt()
        bitBuf = if (bitsInBuf == 0) 0UL else (bitBuf and ((1UL shl bitsInBuf) - 1UL))
        return v
    }

    fun readBitsLong(count: Int): Long {
        if (count == 0) return 0L
        reload()
        if (count > bitsInBuf) {
            throw ZstdError.corruption("Truncated Zstd backward bitstream (requested $count bits, have $bitsInBuf)")
        }
        bitsInBuf -= count
        val mask = if (count == 64) ULong.MAX_VALUE else ((1UL shl count) - 1UL)
        val v = ((bitBuf shr bitsInBuf) and mask).toLong()
        bitBuf = if (bitsInBuf == 0) 0UL else (bitBuf and ((1UL shl bitsInBuf) - 1UL))
        return v
    }

    fun readBitsOrNegative(count: Int): Int {
        reload()
        if (count == 0) {
            return if (bitsInBuf == 0 && bytePos == startOffset) -1 else 0
        }
        if (count > bitsInBuf) {
            return -1
        }
        bitsInBuf -= count
        val mask = if (count == 32) 0xFFFFFFFFUL else ((1UL shl count) - 1UL)
        val v = ((bitBuf shr bitsInBuf) and mask).toInt()
        bitBuf = if (bitsInBuf == 0) 0UL else (bitBuf and ((1UL shl bitsInBuf) - 1UL))
        return v
    }

    fun peekPadded(maxBits: Int): Pair<Int, Int> {
        reload()
        val avail = bitsInBuf
        if (avail == 0) return 0 to 0
        val mask = (1UL shl maxBits) - 1UL
        val peeked = if (avail >= maxBits) {
            ((bitBuf shr (avail - maxBits)) and mask).toInt()
        } else {
            ((bitBuf and ((1UL shl avail) - 1UL)) shl (maxBits - avail)).toInt()
        }
        return peeked to avail
    }

    fun consume(count: Int) {
        bitsInBuf -= count
        bitBuf = if (bitsInBuf == 0) 0UL else (bitBuf and ((1UL shl bitsInBuf) - 1UL))
    }

    fun isExhausted(): Boolean {
        reload()
        return bitsInBuf == 0 && bytePos == startOffset
    }

    fun remainingBitsCount(): Int {
        reload()
        return bitsInBuf + (bytePos - startOffset) * 8
    }
}

internal class ZstdBackwardBitWriter(initialCapacity: Int = 128) {
    private var buffer = ByteArray(initialCapacity)
    private var bytePos = 0
    private var bitBuf = 0UL
    private var bitCount = 0

    fun writeBits(value: Int, count: Int) {
        if (count == 0) return
        val mask = if (count == 32) 0xFFFFFFFFUL else ((1UL shl count) - 1UL)
        bitBuf = bitBuf or ((value.toULong() and mask) shl bitCount)
        bitCount += count
        while (bitCount >= 8) {
            appendByte((bitBuf and 0xFFUL).toByte())
            bitBuf = bitBuf shr 8
            bitCount -= 8
        }
    }

    fun writeBitsLong(value: Long, count: Int) {
        if (count == 0) return
        if (count <= 32) {
            writeBits(value.toInt(), count)
            return
        }
        val low = (value and 0xFFFFFFFFL).toInt()
        val high = (value ushr 32).toInt()
        writeBits(low, 32)
        writeBits(high, count - 32)
    }

    fun finishWithSentinel(): ByteArray {
        writeBits(1, 1)
        if (bitCount > 0) {
            appendByte((bitBuf and 0xFFUL).toByte())
            bitBuf = 0UL
            bitCount = 0
        }
        return buffer.copyOf(bytePos)
    }

    private fun appendByte(b: Byte) {
        if (bytePos >= buffer.size) {
            buffer = buffer.copyOf(buffer.size * 2)
        }
        buffer[bytePos++] = b
    }
}

internal object ZstdFse {
    private val PREDEFINED_LL_NORM = intArrayOf(
        4, 3, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 1, 1, 1,
        2, 2, 2, 2, 2, 2, 2, 2, 2, 3, 2, 1, 1, 1, 1, 1,
        -1, -1, -1, -1
    )
    private val PREDEFINED_ML_NORM = intArrayOf(
        1, 4, 3, 2, 2, 2, 2, 2, 2, 1, 1, 1, 1, 1, 1, 1,
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, -1, -1,
        -1, -1, -1, -1, -1
    )
    private val PREDEFINED_OF_NORM = intArrayOf(
        1, 1, 1, 1, 1, 1, 2, 2, 2, 1, 1, 1, 1, 1, 1, 1,
        1, 1, 1, 1, 1, 1, 1, 1, -1, -1, -1, -1, -1
    )

    val PREDEFINED_LL_DTABLE: ZstdFseDTable = buildDTable(PREDEFINED_LL_NORM, 35, 6)
    val PREDEFINED_ML_DTABLE: ZstdFseDTable = buildDTable(PREDEFINED_ML_NORM, 52, 6)
    val PREDEFINED_OF_DTABLE: ZstdFseDTable = buildDTable(PREDEFINED_OF_NORM, 28, 5)

    val PREDEFINED_LL_CTABLE: ZstdFseCTable = buildCTable(PREDEFINED_LL_DTABLE, 35)
    val PREDEFINED_ML_CTABLE: ZstdFseCTable = buildCTable(PREDEFINED_ML_DTABLE, 52)
    val PREDEFINED_OF_CTABLE: ZstdFseCTable = buildCTable(PREDEFINED_OF_DTABLE, 28)

    fun buildRleTable(symbol: Int): ZstdFseDTable =
        ZstdFseDTable(
            tableLog = 0,
            symbol = intArrayOf(symbol),
            nbBits = intArrayOf(0),
            baseline = intArrayOf(0)
        )

    fun readNCount(
        data: ByteArray,
        startOffset: Int,
        endOffset: Int,
        maxSymbolValue: Int,
        maxTableLog: Int
    ): Triple<ZstdFseDTable, Int, Int> {
        if (startOffset >= endOffset) {
            throw ZstdError.corruption("Truncated FSE table description")
        }
        val reader = ZstdForwardBitReader(data, startOffset, endOffset)
        val tableLog = reader.readBits(4) + 5
        if (tableLog > maxTableLog) {
            throw ZstdError.corruption("FSE tableLog $tableLog exceeds max $maxTableLog")
        }
        val tableSize = 1 shl tableLog
        var remaining = tableSize + 1
        var threshold = tableSize
        var nbBits = tableLog + 1
        val norm = IntArray(maxSymbolValue + 1)
        var sym = 0
        var maxSymUsed = 0

        while (remaining > 1 && sym <= maxSymbolValue) {
            val max = 2 * threshold - 1 - remaining
            val lowMask = threshold - 1
            val fullMask = 2 * threshold - 1
            val peeked = reader.peekBits(minOf(nbBits, maxOf(1, (endOffset - startOffset) * 8)))
            var count: Int
            if ((peeked and lowMask) < max) {
                count = peeked and lowMask
                reader.consume(nbBits - 1)
            } else {
                count = peeked and fullMask
                if (count >= threshold) count -= max
                reader.consume(nbBits)
            }
            count--
            val absCount = if (count < 0) 1 else count
            if (absCount > remaining - 1) {
                throw ZstdError.corruption("FSE normalized count overflow")
            }
            remaining -= absCount
            norm[sym] = count
            if (count != 0) maxSymUsed = sym
            sym++

            if (count == 0) {
                var repeatZeros = 0
                while (true) {
                    val b2 = reader.readBits(2)
                    repeatZeros += b2
                    if (b2 != 3) break
                }
                while (repeatZeros > 0) {
                    if (sym > maxSymbolValue) {
                        throw ZstdError.corruption("FSE zero-run exceeds maxSymbolValue $maxSymbolValue")
                    }
                    norm[sym++] = 0
                    repeatZeros--
                }
            }

            while (remaining < threshold) {
                nbBits--
                threshold = threshold ushr 1
            }
        }

        if (remaining != 1) {
            throw ZstdError.corruption("FSE normalized probabilities do not sum to tableSize (remaining=$remaining)")
        }
        val headerSize = reader.bytesConsumed()
        val dTable = buildDTable(norm, maxSymUsed, tableLog)
        return Triple(dTable, maxSymUsed, startOffset + headerSize)
    }

    fun buildDTable(norm: IntArray, maxSym: Int, tableLog: Int): ZstdFseDTable {
        val tableSize = 1 shl tableLog
        val tableSymbol = IntArray(tableSize)
        val tableNbBits = IntArray(tableSize)
        val tableBaseline = IntArray(tableSize)
        val symbolNext = IntArray(maxSym + 1)

        var highThreshold = tableSize - 1
        for (s in 0..maxSym) {
            val n = norm[s]
            if (n == -1) {
                tableSymbol[highThreshold--] = s
                symbolNext[s] = 1
            } else {
                symbolNext[s] = n
            }
        }

        val step = (tableSize ushr 1) + (tableSize ushr 3) + 3
        val mask = tableSize - 1
        var pos = 0
        for (s in 0..maxSym) {
            val n = norm[s]
            if (n > 0) {
                repeat(n) {
                    tableSymbol[pos] = s
                    do {
                        pos = (pos + step) and mask
                    } while (pos > highThreshold)
                }
            }
        }
        if (pos != 0) {
            throw ZstdError.corruption("FSE table distribution did not wrap cleanly (pos=$pos)")
        }

        for (u in 0 until tableSize) {
            val s = tableSymbol[u]
            val nextState = symbolNext[s]++
            val highBit = 31 - nextState.countLeadingZeroBits()
            val nb = tableLog - highBit
            tableNbBits[u] = nb
            tableBaseline[u] = (nextState shl nb) - tableSize
        }

        return ZstdFseDTable(tableLog, tableSymbol, tableNbBits, tableBaseline)
    }

    fun buildCTable(dTable: ZstdFseDTable, maxSym: Int): ZstdFseCTable {
        val tableSize = 1 shl dTable.tableLog
        val stateBySym = arrayOfNulls<IntArray>(maxSym + 1)
        for (u in 0 until tableSize) {
            val s = dTable.symbol[u]
            val arr = stateBySym[s] ?: IntArray(tableSize).also { stateBySym[s] = it }
            val start = dTable.baseline[u]
            val span = 1 shl dTable.nbBits[u]
            for (t in start until start + span) {
                arr[t] = u
            }
        }
        return ZstdFseCTable(dTable, stateBySym)
    }

    fun normalizeCount(counts: IntArray, maxSym: Int, total: Int, maxTableLog: Int): Pair<IntArray, Int> {
        var activeCount = 0
        var maxFreq = 0
        var maxFreqSym = 0
        for (s in 0..maxSym) {
            if (counts[s] > 0) {
                activeCount++
                if (counts[s] > maxFreq) {
                    maxFreq = counts[s]
                    maxFreqSym = s
                }
            }
        }
        var tableLog = 5
        val targetMinSize = maxOf(32, activeCount * 2)
        while ((1 shl tableLog) < targetMinSize && tableLog < maxTableLog) {
            tableLog++
        }
        val desiredLog = maxOf(5, minOf(maxTableLog, 31 - total.countLeadingZeroBits()))
        if (desiredLog > tableLog && (1 shl desiredLog) <= maxOf(64, total)) {
            tableLog = desiredLog
        }
        val tableSize = 1 shl tableLog
        val norm = IntArray(maxSym + 1)
        var allocated = 0
        for (s in 0..maxSym) {
            val c = counts[s]
            if (c == 0) continue
            val scaled = (c.toLong() * tableSize.toLong() / total.toLong()).toInt()
            if (scaled == 0) {
                norm[s] = -1
                allocated += 1
            } else {
                norm[s] = scaled
                allocated += scaled
            }
        }
        val diff = tableSize - allocated
        if (diff > 0) {
            if (norm[maxFreqSym] <= 0) {
                norm[maxFreqSym] = if (norm[maxFreqSym] == -1) 1 + diff else diff
            } else {
                norm[maxFreqSym] += diff
            }
        } else if (diff < 0) {
            var toRemove = -diff
            // Reduce largest entries first while keeping active symbols >= 1 (or -1)
            while (toRemove > 0) {
                var bestSym = -1
                var bestVal = 1
                for (s in 0..maxSym) {
                    if (norm[s] > bestVal) {
                        bestVal = norm[s]
                        bestSym = s
                    }
                }
                if (bestSym >= 0) {
                    val dec = minOf(toRemove, norm[bestSym] - 1)
                    norm[bestSym] -= dec
                    toRemove -= dec
                } else {
                    for (s in 0..maxSym) {
                        if (norm[s] == 1 && toRemove > 0) {
                            // Cannot remove without dropping symbol; only reduce if not needed
                            break
                        }
                    }
                    break
                }
            }
        }
        // Guard against single-symbol norm == tableSize
        if (norm[maxFreqSym] >= tableSize && activeCount > 1) {
            for (s in 0..maxSym) {
                if (s != maxFreqSym && counts[s] > 0 && norm[s] == 0) {
                    norm[s] = -1
                    norm[maxFreqSym]--
                }
            }
        }
        return norm to tableLog
    }

    fun writeNCount(norm: IntArray, maxSym: Int, tableLog: Int): ByteArray {
        val writer = ZstdForwardBitWriter(64)
        writer.writeBits(tableLog - 5, 4)
        val tableSize = 1 shl tableLog
        var remaining = tableSize + 1
        var threshold = tableSize
        var nbBits = tableLog + 1
        var sym = 0

        while (remaining > 1 && sym <= maxSym) {
            val count = norm[sym++]
            val v = count + 1
            val max = 2 * threshold - 1 - remaining
            if (v < max) {
                writer.writeBits(v, nbBits - 1)
            } else {
                val encoded = if (v >= threshold) v + max else v
                writer.writeBits(encoded, nbBits)
            }
            remaining -= if (count < 0) 1 else count
            if (count == 0) {
                var zeroRun = 0
                while (sym <= maxSym && norm[sym] == 0) {
                    zeroRun++
                    sym++
                }
                while (zeroRun >= 3) {
                    writer.writeBits(3, 2)
                    zeroRun -= 3
                }
                writer.writeBits(zeroRun, 2)
            }
            while (remaining < threshold) {
                nbBits--
                threshold = threshold ushr 1
            }
        }
        return writer.alignToByte()
    }

    fun decompressTwoState(
        data: ByteArray,
        startOffset: Int,
        endOffset: Int,
        dTable: ZstdFseDTable,
        maxOutputCount: Int
    ): IntArray {
        if (dTable.tableLog == 0) {
            throw ZstdError.corruption("Invalid 0-bit FSE table in 2-state stream")
        }
        val reader = ZstdBackwardBitReader(data, startOffset, endOffset)
        var s1 = reader.readBits(dTable.tableLog)
        var s2 = reader.readBits(dTable.tableLog)
        val out = IntArray(maxOutputCount)
        var outLen = 0

        while (true) {
            if (outLen >= maxOutputCount) {
                throw ZstdError.corruption("2-state FSE output exceeded $maxOutputCount symbols")
            }
            out[outLen++] = dTable.symbol[s1]
            val b1 = reader.readBitsOrNegative(dTable.nbBits[s1])
            if (b1 < 0) {
                if (outLen >= maxOutputCount) {
                    throw ZstdError.corruption("2-state FSE output exceeded $maxOutputCount symbols")
                }
                out[outLen++] = dTable.symbol[s2]
                break
            }
            s1 = dTable.baseline[s1] + b1

            if (outLen >= maxOutputCount) {
                throw ZstdError.corruption("2-state FSE output exceeded $maxOutputCount symbols")
            }
            out[outLen++] = dTable.symbol[s2]
            val b2 = reader.readBitsOrNegative(dTable.nbBits[s2])
            if (b2 < 0) {
                if (outLen >= maxOutputCount) {
                    throw ZstdError.corruption("2-state FSE output exceeded $maxOutputCount symbols")
                }
                out[outLen++] = dTable.symbol[s1]
                break
            }
            s2 = dTable.baseline[s2] + b2
        }

        if (!reader.isExhausted()) {
            throw ZstdError.corruption("Trailing unread bits in 2-state FSE stream")
        }
        return out.copyOf(outLen)
    }

    fun compressTwoState(
        symbols: IntArray,
        count: Int,
        dTable: ZstdFseDTable,
        cTable: ZstdFseCTable
    ): ByteArray {
        val writer = ZstdBackwardBitWriter(count + 8)
        var s1: Int
        var s2: Int
        var idx: Int
        if ((count and 1) != 0) {
            s1 = cTable.firstStateForSymbol(symbols[count - 1])
            s2 = cTable.firstStateForSymbol(symbols[count - 2])
            val prevS1 = cTable.encode(symbols[count - 3], s1)
            writer.writeBits(s1 - dTable.baseline[prevS1], dTable.nbBits[prevS1])
            s1 = prevS1
            idx = count - 4
        } else {
            s2 = cTable.firstStateForSymbol(symbols[count - 1])
            s1 = cTable.firstStateForSymbol(symbols[count - 2])
            idx = count - 3
        }
        while (idx >= 1) {
            val prevS2 = cTable.encode(symbols[idx], s2)
            writer.writeBits(s2 - dTable.baseline[prevS2], dTable.nbBits[prevS2])
            s2 = prevS2

            val prevS1 = cTable.encode(symbols[idx - 1], s1)
            writer.writeBits(s1 - dTable.baseline[prevS1], dTable.nbBits[prevS1])
            s1 = prevS1

            idx -= 2
        }
        writer.writeBits(s2, dTable.tableLog)
        writer.writeBits(s1, dTable.tableLog)
        return writer.finishWithSentinel()
    }
}
