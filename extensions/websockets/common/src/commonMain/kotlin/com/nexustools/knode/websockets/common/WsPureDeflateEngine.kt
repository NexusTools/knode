package com.nexustools.knode.websockets.common

import kotlin.math.min

/**
 * Pure-Kotlin RFC 1951 DEFLATE compressor and decompressor supporting RFC 7692
 * `Z_SYNC_FLUSH` and persistent LZ77 context takeover across frames.
 */
internal class WsPureDeflateEngine(
    private val maxWindowBits: Int = 15,
    private val level: Int = 6
) {
    private val maxWindowSize: Int = 1 shl maxWindowBits.coerceIn(8, 15)

    // Compressor state (32K-64K sliding history + hash chain)
    private val compWindow = ByteArray(MAX_WINDOW_BUFFER)
    private var compWindowLen = 0
    private val head = IntArray(HASH_SIZE) { -1 }
    private val prev = IntArray(MAX_WINDOW_BUFFER) { -1 }

    // Decompressor sliding history buffer
    private val decompHistory = ByteArray(maxWindowSize)
    private var decompHistoryPos = 0
    private var decompHistoryFilled = 0

    fun resetCompressor() {
        compWindowLen = 0
        head.fill(-1)
        prev.fill(-1)
    }

    fun resetDecompressor() {
        decompHistoryPos = 0
        decompHistoryFilled = 0
    }

    fun compressSyncFlush(input: ByteArray, noContextTakeover: Boolean): ByteArray {
        if (noContextTakeover) {
            resetCompressor()
        }
        val writer = BitWriter(input.size + 32)
        if (input.isEmpty()) {
            writer.writeSyncFlushMarker()
            return writer.toByteArray()
        }

        if (level == 0) {
            compressStoredBlocks(input, writer)
            writer.writeSyncFlushMarker()
            return writer.toByteArray()
        }

        // Slide history if adding input would exceed buffer capacity.
        var offset = 0
        while (offset < input.size) {
            val maxChunk = (MAX_WINDOW_BUFFER - maxWindowSize).coerceAtLeast(1024)
            val chunkLen = min(input.size - offset, maxChunk)
            if (compWindowLen + chunkLen > MAX_WINDOW_BUFFER) {
                compactCompressorWindow()
            }
            val startPos = compWindowLen
            input.copyInto(compWindow, destinationOffset = startPos, startIndex = offset, endIndex = offset + chunkLen)
            compWindowLen += chunkLen
            emitFixedHuffmanBlock(startPos, compWindowLen, writer)
            offset += chunkLen
        }

        writer.writeSyncFlushMarker()
        return writer.toByteArray()
    }

    fun decompressSyncFlush(
        input: ByteArray,
        maxOutputBytes: Long,
        noContextTakeover: Boolean
    ): ByteArray {
        if (noContextTakeover) {
            resetDecompressor()
        }
        val reader = BitReader(input)
        val out = ByteArrayBuilder(min(maxOf(input.size * 2, 64), 65536))

        while (true) {
            if (!reader.hasMoreBits()) break
            val bfinal = reader.readBits(1)
            val btype = reader.readBits(2)
            when (btype) {
                0 -> {
                    reader.alignToByte()
                    val len = reader.readUInt16LE()
                    val nlen = reader.readUInt16LE()
                    if ((len xor nlen) != 0xFFFF) {
                        throw WsException(
                            message = "Invalid stored deflate block length complement",
                            closeCode = WsCloseCode.INVALID_FRAME_PAYLOAD_DATA.code,
                            code = "ERR_WS_DEFLATE_CORRUPT"
                        )
                    }
                    if (len == 0) {
                        if (bfinal == 1 || !reader.hasMoreBytes()) {
                            break
                        }
                        continue
                    }
                    checkOutputLimit(out.size.toLong() + len, maxOutputBytes)
                    val blockBytes = reader.readBytes(len)
                    out.appendBytes(blockBytes)
                    appendDecompHistory(blockBytes)
                }
                1 -> {
                    decodeHuffmanBlock(
                        reader = reader,
                        litTree = FIXED_LIT_TREE,
                        distTree = FIXED_DIST_TREE,
                        out = out,
                        maxOutputBytes = maxOutputBytes
                    )
                }
                2 -> {
                    val (litTree, distTree) = readDynamicTrees(reader)
                    decodeHuffmanBlock(
                        reader = reader,
                        litTree = litTree,
                        distTree = distTree,
                        out = out,
                        maxOutputBytes = maxOutputBytes
                    )
                }
                else -> {
                    throw WsException(
                        message = "Invalid deflate block type: $btype",
                        closeCode = WsCloseCode.INVALID_FRAME_PAYLOAD_DATA.code,
                        code = "ERR_WS_DEFLATE_CORRUPT"
                    )
                }
            }
            if (bfinal == 1) {
                break
            }
        }

        if (noContextTakeover) {
            resetDecompressor()
        }
        return out.toByteArray()
    }

    private fun compressStoredBlocks(input: ByteArray, writer: BitWriter) {
        var pos = 0
        while (pos < input.size) {
            val chunk = min(input.size - pos, 65535)
            writer.writeBits(0, 1) // BFINAL=0
            writer.writeBits(0, 2) // BTYPE=00
            writer.alignToByte()
            writer.writeUInt16LE(chunk)
            writer.writeUInt16LE(chunk xor 0xFFFF)
            writer.writeBytes(input, pos, chunk)
            pos += chunk
        }
    }

    private fun compactCompressorWindow() {
        val keep = min(compWindowLen, maxWindowSize)
        val drop = compWindowLen - keep
        if (drop <= 0) return
        compWindow.copyInto(compWindow, destinationOffset = 0, startIndex = drop, endIndex = compWindowLen)
        compWindowLen = keep
        for (i in head.indices) {
            val h = head[i] - drop
            head[i] = if (h >= 0) h else -1
        }
        for (i in 0 until keep) {
            val p = prev[i + drop] - drop
            prev[i] = if (p >= 0) p else -1
        }
        for (i in keep until MAX_WINDOW_BUFFER) {
            prev[i] = -1
        }
    }

    private fun hashAt(pos: Int): Int {
        val b0 = compWindow[pos].toInt() and 0xFF
        val b1 = compWindow[pos + 1].toInt() and 0xFF
        val b2 = compWindow[pos + 2].toInt() and 0xFF
        return ((b0 shl 10) xor (b1 shl 5) xor b2) and (HASH_SIZE - 1)
    }

    private fun insertHash(pos: Int, end: Int) {
        if (pos + 2 >= end) return
        val h = hashAt(pos)
        prev[pos] = head[h]
        head[h] = pos
    }

    private fun emitFixedHuffmanBlock(startPos: Int, endPos: Int, writer: BitWriter) {
        writer.writeBits(0, 1) // BFINAL = 0
        writer.writeBits(1, 2) // BTYPE = 01 (Fixed Huffman)

        val maxChain = when {
            level <= 1 -> 4
            level <= 4 -> 16
            else -> 64
        }
        var pos = startPos
        while (pos < endPos) {
            var bestLen = 0
            var bestDist = 0

            if (pos + 2 < endPos && level > 0) {
                val h = hashAt(pos)
                var candidate = head[h]
                val minPos = maxOf(0, pos - maxWindowSize)
                var chain = 0
                val maxMatch = min(258, endPos - pos)
                while (candidate >= minPos && chain < maxChain) {
                    if (compWindow[candidate + bestLen] == compWindow[pos + bestLen]) {
                        var matchLen = 0
                        while (matchLen < maxMatch && compWindow[candidate + matchLen] == compWindow[pos + matchLen]) {
                            matchLen++
                        }
                        if (matchLen >= 3 && matchLen > bestLen) {
                            bestLen = matchLen
                            bestDist = pos - candidate
                            if (bestLen == maxMatch) break
                        }
                    }
                    candidate = prev[candidate]
                    chain++
                }
            }

            if (bestLen >= 3) {
                emitLengthAndDistance(bestLen, bestDist, writer)
                val matchEnd = min(pos + bestLen, endPos)
                var p = pos
                while (p < matchEnd) {
                    insertHash(p, endPos)
                    p++
                }
                pos += bestLen
            } else {
                val lit = compWindow[pos].toInt() and 0xFF
                writeFixedLiteral(lit, writer)
                insertHash(pos, endPos)
                pos++
            }
        }

        // End-of-block symbol (256)
        writeFixedLiteral(256, writer)
    }

    private fun writeFixedLiteral(sym: Int, writer: BitWriter) {
        when {
            sym <= 143 -> writer.writeBitsMsbFirst(0b00110000 + sym, 8)
            sym <= 255 -> writer.writeBitsMsbFirst(0b110010000 + (sym - 144), 9)
            sym <= 279 -> writer.writeBitsMsbFirst(sym - 256, 7)
            else -> writer.writeBitsMsbFirst(0b11000000 + (sym - 280), 8)
        }
    }

    private fun emitLengthAndDistance(length: Int, distance: Int, writer: BitWriter) {
        var lenIdx = 0
        while (lenIdx < LEN_BASE.size - 1 && length >= LEN_BASE[lenIdx + 1]) {
            lenIdx++
        }
        writeFixedLiteral(257 + lenIdx, writer)
        val lenExtra = LEN_EXTRA[lenIdx]
        if (lenExtra > 0) {
            writer.writeBits(length - LEN_BASE[lenIdx], lenExtra)
        }

        var distIdx = 0
        while (distIdx < DIST_BASE.size - 1 && distance >= DIST_BASE[distIdx + 1]) {
            distIdx++
        }
        writer.writeBitsMsbFirst(distIdx, 5)
        val distExtra = DIST_EXTRA[distIdx]
        if (distExtra > 0) {
            writer.writeBits(distance - DIST_BASE[distIdx], distExtra)
        }
    }

    private fun decodeHuffmanBlock(
        reader: BitReader,
        litTree: HuffmanTree,
        distTree: HuffmanTree,
        out: ByteArrayBuilder,
        maxOutputBytes: Long
    ) {
        while (true) {
            val sym = litTree.decode(reader)
            when {
                sym < 256 -> {
                    checkOutputLimit(out.size.toLong() + 1L, maxOutputBytes)
                    val b = sym.toByte()
                    out.appendByte(b)
                    appendDecompHistoryByte(b)
                }
                sym == 256 -> return
                sym <= 285 -> {
                    val lenIdx = sym - 257
                    val length = LEN_BASE[lenIdx] + reader.readBits(LEN_EXTRA[lenIdx])
                    val distSym = distTree.decode(reader)
                    if (distSym >= DIST_BASE.size) {
                        throw WsException(
                            message = "Invalid deflate distance symbol: $distSym",
                            closeCode = WsCloseCode.INVALID_FRAME_PAYLOAD_DATA.code,
                            code = "ERR_WS_DEFLATE_CORRUPT"
                        )
                    }
                    val distance = DIST_BASE[distSym] + reader.readBits(DIST_EXTRA[distSym])
                    if (distance <= 0 || distance > decompHistoryFilled) {
                        throw WsException(
                            message = "Invalid deflate back-reference distance $distance (history=$decompHistoryFilled)",
                            closeCode = WsCloseCode.INVALID_FRAME_PAYLOAD_DATA.code,
                            code = "ERR_WS_DEFLATE_CORRUPT"
                        )
                    }
                    checkOutputLimit(out.size.toLong() + length, maxOutputBytes)
                    for (i in 0 until length) {
                        val readIdx = (decompHistoryPos - distance + maxWindowSize) % maxWindowSize
                        val b = decompHistory[readIdx]
                        out.appendByte(b)
                        appendDecompHistoryByte(b)
                    }
                }
                else -> {
                    throw WsException(
                        message = "Invalid deflate literal/length symbol: $sym",
                        closeCode = WsCloseCode.INVALID_FRAME_PAYLOAD_DATA.code,
                        code = "ERR_WS_DEFLATE_CORRUPT"
                    )
                }
            }
        }
    }

    private fun readDynamicTrees(reader: BitReader): Pair<HuffmanTree, HuffmanTree> {
        val hlit = reader.readBits(5) + 257
        val hdist = reader.readBits(5) + 1
        val hclen = reader.readBits(4) + 4

        val clCodeLengths = IntArray(19)
        for (i in 0 until hclen) {
            clCodeLengths[CL_ORDER[i]] = reader.readBits(3)
        }
        val clTree = HuffmanTree.fromCodeLengths(clCodeLengths)

        val total = hlit + hdist
        val lengths = IntArray(total)
        var i = 0
        while (i < total) {
            val sym = clTree.decode(reader)
            when {
                sym < 16 -> {
                    lengths[i++] = sym
                }
                sym == 16 -> {
                    if (i == 0) {
                        throw WsException(
                            message = "Deflate repeat code 16 with no previous length",
                            closeCode = WsCloseCode.INVALID_FRAME_PAYLOAD_DATA.code,
                            code = "ERR_WS_DEFLATE_CORRUPT"
                        )
                    }
                    val repeat = reader.readBits(2) + 3
                    val prevLen = lengths[i - 1]
                    if (i + repeat > total) {
                        throw WsException(
                            message = "Deflate code lengths overflow",
                            closeCode = WsCloseCode.INVALID_FRAME_PAYLOAD_DATA.code,
                            code = "ERR_WS_DEFLATE_CORRUPT"
                        )
                    }
                    repeat(repeat) { lengths[i++] = prevLen }
                }
                sym == 17 -> {
                    val repeat = reader.readBits(3) + 3
                    if (i + repeat > total) {
                        throw WsException(
                            message = "Deflate code lengths overflow",
                            closeCode = WsCloseCode.INVALID_FRAME_PAYLOAD_DATA.code,
                            code = "ERR_WS_DEFLATE_CORRUPT"
                        )
                    }
                    repeat(repeat) { lengths[i++] = 0 }
                }
                sym == 18 -> {
                    val repeat = reader.readBits(7) + 11
                    if (i + repeat > total) {
                        throw WsException(
                            message = "Deflate code lengths overflow",
                            closeCode = WsCloseCode.INVALID_FRAME_PAYLOAD_DATA.code,
                            code = "ERR_WS_DEFLATE_CORRUPT"
                        )
                    }
                    repeat(repeat) { lengths[i++] = 0 }
                }
                else -> {
                    throw WsException(
                        message = "Invalid deflate code-length symbol: $sym",
                        closeCode = WsCloseCode.INVALID_FRAME_PAYLOAD_DATA.code,
                        code = "ERR_WS_DEFLATE_CORRUPT"
                    )
                }
            }
        }

        val litLengths = lengths.copyOfRange(0, hlit)
        val distLengths = lengths.copyOfRange(hlit, total)
        return HuffmanTree.fromCodeLengths(litLengths) to HuffmanTree.fromCodeLengths(distLengths)
    }

    private fun appendDecompHistoryByte(b: Byte) {
        decompHistory[decompHistoryPos] = b
        decompHistoryPos = (decompHistoryPos + 1) % maxWindowSize
        if (decompHistoryFilled < maxWindowSize) {
            decompHistoryFilled++
        }
    }

    private fun appendDecompHistory(bytes: ByteArray) {
        for (b in bytes) {
            appendDecompHistoryByte(b)
        }
    }

    private fun checkOutputLimit(newSize: Long, maxOutputBytes: Long) {
        if (newSize > maxOutputBytes) {
            throw WsException(
                message = "Decompressed WebSocket message exceeds max allowed size of $maxOutputBytes bytes",
                closeCode = WsCloseCode.MESSAGE_TOO_BIG.code,
                code = "ERR_WS_MESSAGE_TOO_BIG"
            )
        }
    }

    private class BitWriter(initialCapacity: Int) {
        private var buf = ByteArray(initialCapacity.coerceAtLeast(16))
        private var size = 0
        private var bitBuf = 0
        private var bitCount = 0

        fun writeBits(value: Int, count: Int) {
            var v = value
            var n = count
            while (n > 0) {
                val take = min(n, 32 - bitCount)
                val mask = if (take == 32) -1 else (1 shl take) - 1
                bitBuf = bitBuf or ((v and mask) shl bitCount)
                bitCount += take
                v = v ushr take
                n -= take
                flushCompleteBytes()
            }
        }

        fun writeBitsMsbFirst(value: Int, count: Int) {
            for (i in count - 1 downTo 0) {
                writeBits((value ushr i) and 1, 1)
            }
        }

        fun alignToByte() {
            val rem = bitCount and 7
            if (rem != 0) {
                writeBits(0, 8 - rem)
            }
            flushCompleteBytes()
        }

        fun writeUInt16LE(value: Int) {
            alignToByte()
            ensureCapacity(size + 2)
            buf[size++] = (value and 0xFF).toByte()
            buf[size++] = ((value ushr 8) and 0xFF).toByte()
        }

        fun writeBytes(data: ByteArray, offset: Int, len: Int) {
            alignToByte()
            ensureCapacity(size + len)
            data.copyInto(buf, destinationOffset = size, startIndex = offset, endIndex = offset + len)
            size += len
        }

        fun writeSyncFlushMarker() {
            writeBits(0, 1) // BFINAL=0
            writeBits(0, 2) // BTYPE=00
            alignToByte()
            writeUInt16LE(0)
            writeUInt16LE(0xFFFF)
        }

        fun toByteArray(): ByteArray {
            alignToByte()
            return buf.copyOf(size)
        }

        private fun flushCompleteBytes() {
            while (bitCount >= 8) {
                ensureCapacity(size + 1)
                buf[size++] = (bitBuf and 0xFF).toByte()
                bitBuf = bitBuf ushr 8
                bitCount -= 8
            }
        }

        private fun ensureCapacity(needed: Int) {
            if (needed <= buf.size) return
            var next = buf.size * 2
            while (next < needed) next *= 2
            buf = buf.copyOf(next)
        }
    }

    private class BitReader(private val data: ByteArray) {
        private var bytePos = 0
        private var bitBuf = 0
        private var bitCount = 0

        fun hasMoreBits(): Boolean = bitCount > 0 || bytePos < data.size

        fun hasMoreBytes(): Boolean = bytePos < data.size || bitCount >= 8

        fun readBits(count: Int): Int {
            if (count == 0) return 0
            while (bitCount < count) {
                if (bytePos >= data.size) {
                    throw WsException(
                        message = "Unexpected end of deflate compressed stream",
                        closeCode = WsCloseCode.INVALID_FRAME_PAYLOAD_DATA.code,
                        code = "ERR_WS_DEFLATE_TRUNCATED"
                    )
                }
                bitBuf = bitBuf or ((data[bytePos++].toInt() and 0xFF) shl bitCount)
                bitCount += 8
            }
            val mask = (1 shl count) - 1
            val res = bitBuf and mask
            bitBuf = bitBuf ushr count
            bitCount -= count
            return res
        }

        fun alignToByte() {
            val drop = bitCount and 7
            if (drop != 0) {
                bitBuf = bitBuf ushr drop
                bitCount -= drop
            }
            while (bitCount >= 8) {
                bytePos--
                bitCount -= 8
            }
            bitBuf = 0
            bitCount = 0
        }

        fun readUInt16LE(): Int {
            if (bytePos + 2 > data.size) {
                throw WsException(
                    message = "Unexpected end of deflate stored block header",
                    closeCode = WsCloseCode.INVALID_FRAME_PAYLOAD_DATA.code,
                    code = "ERR_WS_DEFLATE_TRUNCATED"
                )
            }
            val lo = data[bytePos++].toInt() and 0xFF
            val hi = data[bytePos++].toInt() and 0xFF
            return lo or (hi shl 8)
        }

        fun readBytes(len: Int): ByteArray {
            if (bytePos + len > data.size) {
                throw WsException(
                    message = "Unexpected end of deflate stored block payload",
                    closeCode = WsCloseCode.INVALID_FRAME_PAYLOAD_DATA.code,
                    code = "ERR_WS_DEFLATE_TRUNCATED"
                )
            }
            val out = data.copyOfRange(bytePos, bytePos + len)
            bytePos += len
            return out
        }
    }

    private class ByteArrayBuilder(initialCapacity: Int) {
        private var buf = ByteArray(initialCapacity.coerceAtLeast(16))
        var size: Int = 0
            private set

        fun appendByte(b: Byte) {
            if (size == buf.size) {
                buf = buf.copyOf(buf.size * 2)
            }
            buf[size++] = b
        }

        fun appendBytes(bytes: ByteArray) {
            if (bytes.isEmpty()) return
            if (size + bytes.size > buf.size) {
                var next = buf.size * 2
                while (next < size + bytes.size) next *= 2
                buf = buf.copyOf(next)
            }
            bytes.copyInto(buf, destinationOffset = size)
            size += bytes.size
        }

        fun toByteArray(): ByteArray = buf.copyOf(size)
    }

    private class HuffmanTree(
        private val maxBits: Int,
        private val counts: IntArray,
        private val symbols: IntArray
    ) {
        fun decode(reader: BitReader): Int {
            var code = 0
            var first = 0
            var index = 0
            for (len in 1..maxBits) {
                code = (code shl 1) or reader.readBits(1)
                val count = counts[len]
                if (code - count < first) {
                    return symbols[index + (code - first)]
                }
                index += count
                first = (first + count) shl 1
            }
            throw WsException(
                message = "Invalid Huffman code in deflate stream",
                closeCode = WsCloseCode.INVALID_FRAME_PAYLOAD_DATA.code,
                code = "ERR_WS_DEFLATE_CORRUPT"
            )
        }

        companion object {
            private const val MAX_CODE_BITS = 15

            fun fromCodeLengths(codeLengths: IntArray): HuffmanTree {
                val counts = IntArray(MAX_CODE_BITS + 1)
                var maxLen = 0
                for (len in codeLengths) {
                    if (len > 0) {
                        counts[len]++
                        if (len > maxLen) maxLen = len
                    }
                }
                if (maxLen == 0) {
                    return HuffmanTree(1, IntArray(2), IntArray(1))
                }
                val offsets = IntArray(MAX_CODE_BITS + 1)
                var total = 0
                for (bits in 1..MAX_CODE_BITS) {
                    offsets[bits] = total
                    total += counts[bits]
                }
                val symbols = IntArray(total)
                for (sym in codeLengths.indices) {
                    val len = codeLengths[sym]
                    if (len != 0) {
                        symbols[offsets[len]++] = sym
                    }
                }
                return HuffmanTree(maxLen, counts, symbols)
            }
        }
    }

    companion object {
        private const val MAX_WINDOW_BUFFER = 65536
        private const val HASH_SIZE = 32768

        private val LEN_BASE = intArrayOf(
            3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31,
            35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258
        )
        private val LEN_EXTRA = intArrayOf(
            0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2,
            3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0
        )
        private val DIST_BASE = intArrayOf(
            1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193,
            257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577
        )
        private val DIST_EXTRA = intArrayOf(
            0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6,
            7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13
        )
        private val CL_ORDER = intArrayOf(
            16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15
        )

        private val FIXED_LIT_TREE: HuffmanTree = run {
            val lengths = IntArray(288) { idx ->
                when {
                    idx <= 143 -> 8
                    idx <= 255 -> 9
                    idx <= 279 -> 7
                    else -> 8
                }
            }
            HuffmanTree.fromCodeLengths(lengths)
        }

        private val FIXED_DIST_TREE: HuffmanTree = run {
            val lengths = IntArray(32) { 5 }
            HuffmanTree.fromCodeLengths(lengths)
        }
    }
}
