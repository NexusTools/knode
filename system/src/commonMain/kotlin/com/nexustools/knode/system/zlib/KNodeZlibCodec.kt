package com.nexustools.knode.system.zlib

import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.zlib.KNodeZstdCodec

/**
 * Pure Kotlin RFC 1950 (zlib), RFC 1951 (DEFLATE), RFC 1952 (gzip), and RFC 8878 (zstd) codec
 * with CRC-32, Adler-32, and XXH64 checksums.
 *
 * Serves as the shared multiplatform baseline across all OS targets and fallback when native/platform streams are not used.
 */
object KNodeZlibCodec {
    private const val ADLER_MOD = 65521
    private const val WINDOW_SIZE = 32768
    private const val MIN_MATCH = 3
    private const val MAX_MATCH = 258
    private const val HASH_BITS = 15
    private const val HASH_SIZE = 1 shl HASH_BITS
    private const val HASH_MASK = HASH_SIZE - 1

    private val CRC32_TABLE = IntArray(256) { index ->
        var c = index
        repeat(8) {
            c = if ((c and 1) != 0) (0xEDB88320.toInt() xor (c ushr 1)) else (c ushr 1)
        }
        c
    }

    private val LENGTH_BASE = intArrayOf(
        3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31,
        35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258
    )
    private val LENGTH_EXTRA = intArrayOf(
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
    private val CODE_LENGTH_ORDER = intArrayOf(
        16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15
    )

    private val FIXED_LIT_LENGTHS = IntArray(288) { sym ->
        when {
            sym <= 143 -> 8
            sym <= 255 -> 9
            sym <= 279 -> 7
            else -> 8
        }
    }
    private val FIXED_DIST_LENGTHS = IntArray(32) { 5 }

    private val FIXED_LIT_TREE = buildHuffmanTree(FIXED_LIT_LENGTHS, 288)
    private val FIXED_DIST_TREE = buildHuffmanTree(FIXED_DIST_LENGTHS, 32)
    private val FIXED_LIT_CODES = buildCanonicalCodes(FIXED_LIT_LENGTHS)
    private val FIXED_DIST_CODES = buildCanonicalCodes(FIXED_DIST_LENGTHS)

    fun crc32(
        data: ByteArray,
        offset: Int = 0,
        length: Int = data.size - offset,
        initialCrc: Int = 0
    ): Int {
        validateRange(data, offset, length, "crc32")
        var crc = initialCrc.inv()
        val end = offset + length
        for (i in offset until end) {
            val idx = (crc xor (data[i].toInt() and 0xFF)) and 0xFF
            crc = (crc ushr 8) xor CRC32_TABLE[idx]
        }
        return crc.inv()
    }

    fun adler32(
        data: ByteArray,
        offset: Int = 0,
        length: Int = data.size - offset,
        initialAdler: Int = 1
    ): Int {
        validateRange(data, offset, length, "adler32")
        var s1 = initialAdler and 0xFFFF
        var s2 = (initialAdler ushr 16) and 0xFFFF
        var index = offset
        val end = offset + length
        while (index < end) {
            val blockEnd = minOf(end, index + 5552)
            while (index < blockEnd) {
                s1 += data[index++].toInt() and 0xFF
                s2 += s1
            }
            s1 %= ADLER_MOD
            s2 %= ADLER_MOD
        }
        return (s2 shl 16) or s1
    }

    fun compress(
        input: ByteArray,
        format: KNodeZlibFormat,
        level: Int = 6
    ): ByteArray = when (format) {
        KNodeZlibFormat.DEFLATE_RAW -> deflateRaw(input, level)
        KNodeZlibFormat.ZLIB -> deflate(input, level)
        KNodeZlibFormat.GZIP -> gzip(input, level)
        KNodeZlibFormat.ZSTD -> zstdCompress(input, level)
    }

    fun decompress(
        input: ByteArray,
        format: KNodeZlibFormat
    ): ByteArray = when (format) {
        KNodeZlibFormat.DEFLATE_RAW -> inflateRaw(input)
        KNodeZlibFormat.ZLIB -> inflate(input)
        KNodeZlibFormat.GZIP -> gunzip(input)
        KNodeZlibFormat.ZSTD -> zstdDecompress(input)
    }

    fun zstdCompress(
        input: ByteArray,
        level: Int = 3,
        dictionary: ByteArray? = null,
        params: Map<Int, Int> = emptyMap()
    ): ByteArray = KNodeZstdCodec.compress(
        input = input,
        level = level,
        dictionary = dictionary,
        params = params
    )

    fun zstdDecompress(
        input: ByteArray,
        dictionary: ByteArray? = null,
        params: Map<Int, Int> = emptyMap(),
        maxOutputLength: Int? = null
    ): ByteArray = KNodeZstdCodec.decompress(
        input = input,
        dictionary = dictionary,
        params = params,
        maxOutputLength = maxOutputLength
    )

    fun deflateRaw(input: ByteArray, level: Int = 6): ByteArray {
        val clampedLevel = normalizeLevel(level)
        if (clampedLevel == 0 || input.isEmpty()) {
            return deflateStored(input)
        }
        val writer = BitWriter(maxOf(64, input.size / 2 + 16))
        writeLz77FixedBlock(input, clampedLevel, writer, isFinal = true)
        return writer.toByteArray()
    }

    fun deflate(input: ByteArray, level: Int = 6, dictionary: ByteArray? = null): ByteArray {
        val clampedLevel = normalizeLevel(level)
        val raw = deflateRaw(input, clampedLevel)
        val adler = adler32(input)
        val useDict = dictionary != null && dictionary.isNotEmpty()
        val headerSize = if (useDict) 6 else 2
        val out = ByteArray(headerSize + raw.size + 4)
        val cmf = 0x78 // CM=8 (DEFLATE), CINFO=7 (32K window)
        val flevel = when {
            clampedLevel == 0 -> 0
            clampedLevel < 5 -> 1
            clampedLevel < 7 -> 2
            else -> 3
        }
        var flg = (flevel shl 6) or (if (useDict) 0x20 else 0)
        val rem = ((cmf shl 8) or flg) % 31
        if (rem != 0) {
            flg += 31 - rem
        }
        out[0] = cmf.toByte()
        out[1] = flg.toByte()
        if (useDict) {
            writeIntBE(out, 2, adler32(dictionary!!))
        }
        raw.copyInto(out, destinationOffset = headerSize)
        writeIntBE(out, headerSize + raw.size, adler)
        return out
    }

    fun gzip(input: ByteArray, level: Int = 6): ByteArray {
        val clampedLevel = normalizeLevel(level)
        val raw = deflateRaw(input, clampedLevel)
        val crc = crc32(input)
        val out = ByteArray(10 + raw.size + 8)
        out[0] = 0x1F.toByte()
        out[1] = 0x8B.toByte()
        out[2] = 0x08.toByte() // CM = deflate
        out[3] = 0x00.toByte() // FLG = 0
        // MTIME = 0 (4 bytes), XFL = 0, OS = 255 (unknown)
        out[8] = if (clampedLevel >= 9) 2 else if (clampedLevel in 1..2) 4 else 0
        out[9] = 0xFF.toByte()
        raw.copyInto(out, destinationOffset = 10)
        val tailOffset = 10 + raw.size
        writeIntLE(out, tailOffset, crc)
        writeIntLE(out, tailOffset + 4, input.size)
        return out
    }

    fun inflateRaw(input: ByteArray): ByteArray {
        return inflateRawAt(input, startOffset = 0, endOffset = input.size).bytes
    }

    fun inflate(input: ByteArray, dictionary: ByteArray? = null): ByteArray {
        if (input.size < 6) {
            throw zlibDataError("Truncated zlib stream (${input.size} bytes)", "inflate")
        }
        val cmf = input[0].toInt() and 0xFF
        val flg = input[1].toInt() and 0xFF
        if (((cmf shl 8) or flg) % 31 != 0) {
            throw zlibDataError("Invalid zlib header check bits", "inflate")
        }
        val cm = cmf and 0x0F
        if (cm != 8) {
            throw zlibDataError("Unsupported zlib compression method: $cm", "inflate")
        }
        val cinfo = (cmf ushr 4) and 0x0F
        if (cinfo > 7) {
            throw zlibDataError("Invalid zlib window size info: $cinfo", "inflate")
        }
        val hasDict = (flg and 0x20) != 0
        val payloadStart = if (hasDict) {
            if (input.size < 10) {
                throw zlibDataError("Truncated zlib dictionary header (${input.size} bytes)", "inflate")
            }
            if (dictionary == null) {
                throw KNodeSystemException(
                    code = "Z_NEED_DICT",
                    errno = 2,
                    syscall = "inflate",
                    message = "Z_NEED_DICT: preset dictionary required"
                )
            }
            val expectedDictId = readIntBE(input, 2)
            val actualDictId = adler32(dictionary)
            if (expectedDictId != actualDictId) {
                throw zlibDataError("Zlib preset dictionary Adler-32 mismatch", "inflate")
            }
            6
        } else {
            2
        }
        val result = inflateRawAt(input, payloadStart, input.size - 4, dictionary = dictionary)
        val trailerOffset = result.nextByteOffset
        if (trailerOffset + 4 > input.size) {
            throw zlibDataError("Missing zlib Adler-32 trailer", "inflate")
        }
        val expectedAdler = readIntBE(input, trailerOffset)
        val actualAdler = adler32(result.bytes)
        if (expectedAdler != actualAdler) {
            throw zlibDataError(
                "Zlib Adler-32 mismatch: expected 0x${expectedAdler.toUInt().toString(16)}, got 0x${actualAdler.toUInt().toString(16)}",
                "inflate"
            )
        }
        return result.bytes
    }

    fun gunzip(input: ByteArray): ByteArray {
        var memberStart = 0
        var multiOut: ByteAccumulator? = null
        while (memberStart < input.size) {
            if (input.size - memberStart < 18) {
                throw zlibDataError("Truncated gzip stream (${input.size - memberStart} bytes)", "gunzip")
            }
            val id1 = input[memberStart].toInt() and 0xFF
            val id2 = input[memberStart + 1].toInt() and 0xFF
            val cm = input[memberStart + 2].toInt() and 0xFF
            if (id1 != 0x1F || id2 != 0x8B || cm != 8) {
                throw zlibDataError("Invalid gzip header magic or method ($id1,$id2,$cm)", "gunzip")
            }
            val flg = input[memberStart + 3].toInt() and 0xFF
            if ((flg and 0xE0) != 0) {
                throw zlibDataError("Reserved gzip header flags set: 0x${flg.toString(16)}", "gunzip")
            }
            var pos = memberStart + 10
            if ((flg and 0x04) != 0) {
                if (pos + 2 > input.size) throw zlibDataError("Truncated gzip FEXTRA length", "gunzip")
                val xlen = (input[pos].toInt() and 0xFF) or ((input[pos + 1].toInt() and 0xFF) shl 8)
                pos += 2
                if (pos + xlen > input.size) throw zlibDataError("Truncated gzip FEXTRA field", "gunzip")
                pos += xlen
            }
            if ((flg and 0x08) != 0) {
                pos = skipZeroTerminated(input, pos, "FNAME")
            }
            if ((flg and 0x10) != 0) {
                pos = skipZeroTerminated(input, pos, "FCOMMENT")
            }
            if ((flg and 0x02) != 0) {
                if (pos + 2 > input.size) throw zlibDataError("Truncated gzip FHCRC", "gunzip")
                val expectedHcrc = (input[pos].toInt() and 0xFF) or ((input[pos + 1].toInt() and 0xFF) shl 8)
                val actualHcrc = crc32(input, memberStart, pos - memberStart) and 0xFFFF
                if (expectedHcrc != actualHcrc) {
                    throw zlibDataError("Gzip FHCRC mismatch", "gunzip")
                }
                pos += 2
            }

            val result = inflateRawAt(input, pos, input.size - 8)
            val trailerOffset = result.nextByteOffset
            if (trailerOffset + 8 > input.size) {
                throw zlibDataError("Missing gzip CRC32/ISIZE trailer", "gunzip")
            }
            val expectedCrc = readIntLE(input, trailerOffset)
            val expectedSize = readIntLE(input, trailerOffset + 4)
            val actualCrc = crc32(result.bytes)
            if (expectedCrc != actualCrc) {
                throw zlibDataError(
                    "Gzip CRC-32 mismatch: expected 0x${expectedCrc.toUInt().toString(16)}, got 0x${actualCrc.toUInt().toString(16)}",
                    "gunzip"
                )
            }
            if (expectedSize != result.bytes.size) {
                throw zlibDataError(
                    "Gzip ISIZE mismatch: expected ${expectedSize.toUInt()}, got ${result.bytes.size.toUInt()}",
                    "gunzip"
                )
            }
            val nextMember = trailerOffset + 8
            if (memberStart == 0 && nextMember == input.size) {
                return result.bytes
            }
            val acc = multiOut ?: ByteAccumulator(maxOf(64, result.bytes.size * 2)).also { multiOut = it }
            acc.appendSlice(result.bytes, 0, result.bytes.size)
            memberStart = nextMember
        }
        return multiOut?.toByteArray() ?: throw zlibDataError("Truncated gzip stream (0 bytes)", "gunzip")
    }

    private fun skipZeroTerminated(input: ByteArray, start: Int, fieldName: String): Int {
        var pos = start
        while (pos < input.size) {
            if (input[pos].toInt() == 0) {
                return pos + 1
            }
            pos++
        }
        throw zlibDataError("Unterminated gzip $fieldName field", "gunzip")
    }

    private fun deflateStored(input: ByteArray): ByteArray {
        if (input.isEmpty()) {
            return byteArrayOf(0x01, 0x00, 0x00, 0xFF.toByte(), 0xFF.toByte())
        }
        val blockCount = (input.size + 65534) / 65535
        val out = ByteArray(input.size + blockCount * 5)
        var inPos = 0
        var outPos = 0
        while (inPos < input.size) {
            val len = minOf(65535, input.size - inPos)
            val isFinal = inPos + len >= input.size
            val nlen = len.inv() and 0xFFFF
            out[outPos++] = (if (isFinal) 0x01 else 0x00).toByte()
            out[outPos++] = (len and 0xFF).toByte()
            out[outPos++] = ((len ushr 8) and 0xFF).toByte()
            out[outPos++] = (nlen and 0xFF).toByte()
            out[outPos++] = ((nlen ushr 8) and 0xFF).toByte()
            input.copyInto(out, destinationOffset = outPos, startIndex = inPos, endIndex = inPos + len)
            inPos += len
            outPos += len
        }
        return out
    }

    private fun writeLz77FixedBlock(
        input: ByteArray,
        level: Int,
        writer: BitWriter,
        isFinal: Boolean
    ) {
        writer.writeBits(if (isFinal) 1 else 0, 1)
        writer.writeBits(1, 2) // BTYPE = 01 (Fixed Huffman)

        val head = IntArray(HASH_SIZE) { -1 }
        val prev = IntArray(input.size) { -1 }
        val maxChain = when {
            level <= 2 -> 4
            level <= 5 -> 16
            level <= 7 -> 48
            else -> 128
        }

        var pos = 0
        while (pos < input.size) {
            var bestLen = 0
            var bestDist = 0
            if (pos + MIN_MATCH <= input.size) {
                val h = hash3(input, pos)
                var candidate = head[h]
                prev[pos] = candidate
                head[h] = pos
                var chain = 0
                val minAllowed = maxOf(0, pos - WINDOW_SIZE)
                while (candidate >= minAllowed && chain < maxChain) {
                    val maxLen = minOf(MAX_MATCH, input.size - pos)
                    if (bestLen < maxLen && input[candidate + bestLen] == input[pos + bestLen]) {
                        var m = 0
                        while (m < maxLen && input[candidate + m] == input[pos + m]) {
                            m++
                        }
                        if (m >= MIN_MATCH && m > bestLen) {
                            bestLen = m
                            bestDist = pos - candidate
                            if (bestLen == MAX_MATCH) break
                        }
                    }
                    candidate = prev[candidate]
                    chain++
                }
            }

            if (bestLen >= MIN_MATCH) {
                writeLengthSymbol(bestLen, writer)
                writeDistanceSymbol(bestDist, writer)
                val limit = minOf(pos + bestLen, input.size - 2)
                var k = pos + 1
                while (k < limit) {
                    val kh = hash3(input, k)
                    prev[k] = head[kh]
                    head[kh] = k
                    k++
                }
                pos += bestLen
            } else {
                val lit = input[pos].toInt() and 0xFF
                writeHuffmanCode(writer, FIXED_LIT_CODES, lit)
                pos++
            }
        }
        writeHuffmanCode(writer, FIXED_LIT_CODES, 256) // End of block
        writer.alignToByte()
    }

    private fun hash3(data: ByteArray, pos: Int): Int {
        val b0 = data[pos].toInt() and 0xFF
        val b1 = data[pos + 1].toInt() and 0xFF
        val b2 = data[pos + 2].toInt() and 0xFF
        return ((b0 shl 10) xor (b1 shl 5) xor b2) and HASH_MASK
    }

    private fun writeLengthSymbol(length: Int, writer: BitWriter) {
        var idx = LENGTH_BASE.size - 1
        while (idx > 0 && LENGTH_BASE[idx] > length) {
            idx--
        }
        val sym = 257 + idx
        writeHuffmanCode(writer, FIXED_LIT_CODES, sym)
        val extraBits = LENGTH_EXTRA[idx]
        if (extraBits > 0) {
            writer.writeBits(length - LENGTH_BASE[idx], extraBits)
        }
    }

    private fun writeDistanceSymbol(distance: Int, writer: BitWriter) {
        var idx = DIST_BASE.size - 1
        while (idx > 0 && DIST_BASE[idx] > distance) {
            idx--
        }
        writeHuffmanCode(writer, FIXED_DIST_CODES, idx)
        val extraBits = DIST_EXTRA[idx]
        if (extraBits > 0) {
            writer.writeBits(distance - DIST_BASE[idx], extraBits)
        }
    }

    private fun writeHuffmanCode(writer: BitWriter, table: IntArray, symbol: Int) {
        val packed = table[symbol]
        val bitLen = packed ushr 16
        val reversedCode = packed and 0xFFFF
        writer.writeBits(reversedCode, bitLen)
    }

    private fun inflateRawAt(
        input: ByteArray,
        startOffset: Int,
        endOffset: Int,
        dictionary: ByteArray? = null
    ): InflateResult {
        val reader = BitReader(input, startOffset, endOffset)
        val dictLen = if (dictionary != null && dictionary.isNotEmpty()) minOf(dictionary.size, WINDOW_SIZE) else 0
        val out = ByteAccumulator(maxOf(64, (endOffset - startOffset) * 2 + dictLen))
        if (dictLen > 0) {
            val dictStart = dictionary!!.size - dictLen
            out.appendSlice(dictionary, dictStart, dictLen)
        }
        var isFinal = false
        while (!isFinal) {
            isFinal = reader.readBits(1) == 1
            val btype = reader.readBits(2)
            when (btype) {
                0 -> decodeStoredBlock(reader, out)
                1 -> decodeHuffmanBlock(reader, FIXED_LIT_TREE, FIXED_DIST_TREE, out)
                2 -> {
                    val trees = readDynamicTrees(reader)
                    decodeHuffmanBlock(reader, trees.first, trees.second, out)
                }
                else -> throw zlibDataError("Invalid DEFLATE block type: $btype", "inflateRaw")
            }
        }
        reader.alignToByte()
        return InflateResult(out.toByteArray(dictLen), reader.bytePosition())
    }

    private fun decodeStoredBlock(reader: BitReader, out: ByteAccumulator) {
        reader.alignToByte()
        val len = reader.readAlignedUShortLE()
        val nlen = reader.readAlignedUShortLE()
        if ((len xor nlen) != 0xFFFF) {
            throw zlibDataError("Corrupt stored DEFLATE block LEN/NLEN mismatch", "inflateRaw")
        }
        reader.copyAlignedBytes(len, out)
    }

    private fun readDynamicTrees(reader: BitReader): Pair<HuffmanTree, HuffmanTree> {
        val hlit = reader.readBits(5) + 257
        val hdist = reader.readBits(5) + 1
        val hclen = reader.readBits(4) + 4
        if (hlit > 286 || hdist > 30) {
            throw zlibDataError("Invalid dynamic Huffman alphabet sizes: hlit=$hlit, hdist=$hdist", "inflateRaw")
        }
        val codeLenLengths = IntArray(19)
        for (i in 0 until hclen) {
            codeLenLengths[CODE_LENGTH_ORDER[i]] = reader.readBits(3)
        }
        val codeLenTree = buildHuffmanTree(codeLenLengths, 19)

        val totalLengths = hlit + hdist
        val combined = IntArray(totalLengths)
        var idx = 0
        while (idx < totalLengths) {
            val sym = codeLenTree.decode(reader)
            when {
                sym < 16 -> combined[idx++] = sym
                sym == 16 -> {
                    if (idx == 0) throw zlibDataError("DEFLATE RLE code 16 with no previous length", "inflateRaw")
                    val repeat = 3 + reader.readBits(2)
                    val prevLen = combined[idx - 1]
                    if (idx + repeat > totalLengths) {
                        throw zlibDataError("DEFLATE code length table overflow (code 16)", "inflateRaw")
                    }
                    repeat(repeat) { combined[idx++] = prevLen }
                }
                sym == 17 -> {
                    val repeat = 3 + reader.readBits(3)
                    if (idx + repeat > totalLengths) {
                        throw zlibDataError("DEFLATE code length table overflow (code 17)", "inflateRaw")
                    }
                    repeat(repeat) { combined[idx++] = 0 }
                }
                sym == 18 -> {
                    val repeat = 11 + reader.readBits(7)
                    if (idx + repeat > totalLengths) {
                        throw zlibDataError("DEFLATE code length table overflow (code 18)", "inflateRaw")
                    }
                    repeat(repeat) { combined[idx++] = 0 }
                }
                else -> throw zlibDataError("Invalid code-length symbol: $sym", "inflateRaw")
            }
        }
        val litLengths = combined.copyOfRange(0, hlit)
        if (litLengths[256] == 0) {
            throw zlibDataError("Dynamic DEFLATE block missing end-of-block symbol", "inflateRaw")
        }
        val distLengths = combined.copyOfRange(hlit, totalLengths)
        return buildHuffmanTree(litLengths, hlit) to buildHuffmanTree(distLengths, hdist)
    }

    private fun decodeHuffmanBlock(
        reader: BitReader,
        litTree: HuffmanTree,
        distTree: HuffmanTree,
        out: ByteAccumulator
    ) {
        while (true) {
            val sym = litTree.decode(reader)
            when {
                sym < 256 -> out.appendByte(sym.toByte())
                sym == 256 -> return
                sym <= 285 -> {
                    val lenIdx = sym - 257
                    val length = LENGTH_BASE[lenIdx] + reader.readBits(LENGTH_EXTRA[lenIdx])
                    val distSym = distTree.decode(reader)
                    if (distSym >= DIST_BASE.size) {
                        throw zlibDataError("Invalid DEFLATE distance symbol: $distSym", "inflateRaw")
                    }
                    val distance = DIST_BASE[distSym] + reader.readBits(DIST_EXTRA[distSym])
                    out.copyFromDistance(distance, length)
                }
                else -> throw zlibDataError("Invalid DEFLATE literal/length symbol: $sym", "inflateRaw")
            }
        }
    }

    private fun buildCanonicalCodes(lengths: IntArray): IntArray {
        val maxBits = lengths.maxOrNull() ?: 0
        val blCount = IntArray(maxBits + 1)
        for (len in lengths) {
            if (len > 0) blCount[len]++
        }
        val nextCode = IntArray(maxBits + 1)
        var code = 0
        for (bits in 1..maxBits) {
            code = (code + blCount[bits - 1]) shl 1
            nextCode[bits] = code
        }
        val packed = IntArray(lengths.size)
        for (sym in lengths.indices) {
            val len = lengths[sym]
            if (len > 0) {
                val c = nextCode[len]++
                val rev = reverseBits(c, len)
                packed[sym] = (len shl 16) or rev
            }
        }
        return packed
    }

    private fun buildHuffmanTree(lengths: IntArray, count: Int): HuffmanTree {
        val maxBits = (0 until count).maxOfOrNull { lengths[it] } ?: 0
        if (maxBits == 0) {
            return HuffmanTree(IntArray(1), IntArray(1), 0)
        }
        val blCount = IntArray(maxBits + 1)
        for (i in 0 until count) {
            val len = lengths[i]
            if (len > 0) blCount[len]++
        }
        val offsets = IntArray(maxBits + 1)
        var total = 0
        for (bits in 1..maxBits) {
            offsets[bits] = total
            total += blCount[bits]
        }
        val symbols = IntArray(total)
        for (sym in 0 until count) {
            val len = lengths[sym]
            if (len > 0) {
                symbols[offsets[len]++] = sym
            }
        }
        return HuffmanTree(blCount, symbols, maxBits)
    }

    private fun reverseBits(value: Int, bitCount: Int): Int {
        var v = value
        var rev = 0
        repeat(bitCount) {
            rev = (rev shl 1) or (v and 1)
            v = v ushr 1
        }
        return rev
    }

    private fun readIntBE(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 24) or
            ((data[offset + 1].toInt() and 0xFF) shl 16) or
            ((data[offset + 2].toInt() and 0xFF) shl 8) or
            (data[offset + 3].toInt() and 0xFF)

    private fun writeIntBE(data: ByteArray, offset: Int, value: Int) {
        data[offset] = ((value ushr 24) and 0xFF).toByte()
        data[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        data[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        data[offset + 3] = (value and 0xFF).toByte()
    }

    private fun readIntLE(data: ByteArray, offset: Int): Int =
        (data[offset].toInt() and 0xFF) or
            ((data[offset + 1].toInt() and 0xFF) shl 8) or
            ((data[offset + 2].toInt() and 0xFF) shl 16) or
            ((data[offset + 3].toInt() and 0xFF) shl 24)

    private fun writeIntLE(data: ByteArray, offset: Int, value: Int) {
        data[offset] = (value and 0xFF).toByte()
        data[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        data[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        data[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun normalizeLevel(level: Int): Int =
        if (level < 0) 6 else level.coerceIn(0, 9)

    private fun validateRange(data: ByteArray, offset: Int, length: Int, syscall: String) {
        if (offset < 0 || length < 0 || offset + length > data.size) {
            throw KNodeSystemException(
                code = "ERR_OUT_OF_RANGE",
                errno = -22,
                syscall = syscall,
                message = "$syscall invalid slice offset=$offset length=$length size=${data.size}"
            )
        }
    }

    private fun zlibDataError(message: String, syscall: String): KNodeSystemException =
        KNodeSystemException(
            code = "Z_DATA_ERROR",
            errno = -3,
            syscall = syscall,
            message = message
        )

    private class InflateResult(
        val bytes: ByteArray,
        val nextByteOffset: Int
    )

    private class HuffmanTree(
        private val counts: IntArray,
        private val symbols: IntArray,
        private val maxBits: Int
    ) {
        fun decode(reader: BitReader): Int {
            if (maxBits == 0) {
                throw zlibDataError("Attempted to decode from empty Huffman table", "inflateRaw")
            }
            var code = 0
            var first = 0
            var index = 0
            for (len in 1..maxBits) {
                code = code or reader.readBit()
                val count = counts[len]
                if (code - count < first) {
                    return symbols[index + (code - first)]
                }
                index += count
                first = (first + count) shl 1
                code = code shl 1
            }
            throw zlibDataError("Invalid Huffman code in DEFLATE stream", "inflateRaw")
        }
    }

    private class BitReader(
        private val data: ByteArray,
        private val startOffset: Int,
        private val endOffset: Int
    ) {
        private var bytePos = startOffset
        private var bitBuf = 0
        private var bitCount = 0

        fun readBit(): Int {
            if (bitCount == 0) {
                if (bytePos >= endOffset) {
                    throw zlibDataError("Unexpected end of DEFLATE bitstream", "inflateRaw")
                }
                bitBuf = data[bytePos++].toInt() and 0xFF
                bitCount = 8
            }
            val bit = bitBuf and 1
            bitBuf = bitBuf ushr 1
            bitCount--
            return bit
        }

        fun readBits(count: Int): Int {
            if (count == 0) return 0
            var value = 0
            var shift = 0
            while (shift < count) {
                value = value or (readBit() shl shift)
                shift++
            }
            return value
        }

        fun alignToByte() {
            bitBuf = 0
            bitCount = 0
        }

        fun readAlignedUShortLE(): Int {
            if (bytePos + 2 > endOffset) {
                throw zlibDataError("Truncated stored DEFLATE header", "inflateRaw")
            }
            val lo = data[bytePos++].toInt() and 0xFF
            val hi = data[bytePos++].toInt() and 0xFF
            return lo or (hi shl 8)
        }

        fun copyAlignedBytes(length: Int, out: ByteAccumulator) {
            if (bytePos + length > endOffset) {
                throw zlibDataError("Truncated stored DEFLATE payload", "inflateRaw")
            }
            out.appendSlice(data, bytePos, length)
            bytePos += length
        }

        fun bytePosition(): Int = bytePos
    }

    private class BitWriter(initialCapacity: Int) {
        private var buffer = ByteArray(initialCapacity)
        private var bytePos = 0
        private var bitBuf = 0
        private var bitCount = 0

        fun writeBits(value: Int, count: Int) {
            if (count == 0) return
            bitBuf = bitBuf or ((value and ((1 shl count) - 1)) shl bitCount)
            bitCount += count
            while (bitCount >= 8) {
                appendByte((bitBuf and 0xFF).toByte())
                bitBuf = bitBuf ushr 8
                bitCount -= 8
            }
        }

        fun alignToByte() {
            if (bitCount > 0) {
                appendByte((bitBuf and 0xFF).toByte())
                bitBuf = 0
                bitCount = 0
            }
        }

        private fun appendByte(b: Byte) {
            if (bytePos >= buffer.size) {
                buffer = buffer.copyOf(buffer.size * 2)
            }
            buffer[bytePos++] = b
        }

        fun toByteArray(): ByteArray {
            alignToByte()
            return buffer.copyOf(bytePos)
        }
    }

    private class ByteAccumulator(initialCapacity: Int) {
        private var buffer = ByteArray(initialCapacity)
        private var size = 0

        fun appendByte(b: Byte) {
            ensureExtra(1)
            buffer[size++] = b
        }

        fun appendSlice(src: ByteArray, offset: Int, length: Int) {
            if (length == 0) return
            ensureExtra(length)
            src.copyInto(buffer, destinationOffset = size, startIndex = offset, endIndex = offset + length)
            size += length
        }

        fun copyFromDistance(distance: Int, length: Int) {
            if (distance <= 0 || distance > size) {
                throw zlibDataError("Invalid DEFLATE back-reference distance=$distance size=$size", "inflateRaw")
            }
            ensureExtra(length)
            var srcIdx = size - distance
            repeat(length) {
                buffer[size++] = buffer[srcIdx++]
            }
        }

        private fun ensureExtra(extra: Int) {
            val required = size + extra
            if (required <= buffer.size) return
            var nextCap = maxOf(buffer.size, 64)
            while (nextCap < required) {
                nextCap *= 2
            }
            buffer = buffer.copyOf(nextCap)
        }

        fun toByteArray(): ByteArray = buffer.copyOf(size)

        fun toByteArray(startOffset: Int): ByteArray =
            if (startOffset <= 0) toByteArray() else buffer.copyOfRange(startOffset, size)
    }
}
