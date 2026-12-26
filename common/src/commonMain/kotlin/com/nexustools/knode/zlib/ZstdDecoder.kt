package com.nexustools.knode.zlib

import com.nexustools.knode.model.KNodeZlibConstants

internal object ZstdDecoder {
    private const val ZSTD_MAGIC: UInt = 0xFD2FB528u
    private const val SKIPPABLE_MAGIC_MIN: UInt = 0x184D2A50u
    private const val SKIPPABLE_MAGIC_MAX: UInt = 0x184D2A5Fu
    private const val MAX_BLOCK_SIZE: Int = 131072
    private const val DEFAULT_WINDOW_LOG_MAX: Int = 31

    internal val LL_BASE = intArrayOf(
        0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15,
        16, 18, 20, 22, 24, 28, 32, 40, 48, 64, 128, 256, 512, 1024, 2048, 4096,
        8192, 16384, 32768, 65536
    )
    internal val LL_EXTRA = intArrayOf(
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        1, 1, 1, 1, 2, 2, 3, 3, 4, 6, 7, 8, 9, 10, 11, 12,
        13, 14, 15, 16
    )
    internal val ML_BASE = intArrayOf(
        3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18,
        19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34,
        35, 37, 39, 41, 43, 47, 51, 59, 67, 83, 99, 131, 259, 515, 1027, 2051,
        4099, 8195, 16387, 32771, 65539
    )
    internal val ML_EXTRA = intArrayOf(
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        1, 1, 1, 1, 2, 2, 3, 3, 4, 4, 5, 7, 8, 9, 10, 11,
        12, 13, 14, 15, 16
    )

    fun decompress(
        input: ByteArray,
        dictionary: ByteArray? = null,
        params: Map<Int, Int> = emptyMap(),
        maxOutputLength: Int? = null
    ): ByteArray {
        if (input.isEmpty()) {
            throw ZstdError.corruption("Empty Zstandard input")
        }
        if (maxOutputLength != null && maxOutputLength < 0) {
            throw ZstdError.parameterOutOfBound("maxOutputLength must be >= 0")
        }
        val windowLogMax = params[KNodeZlibConstants.ZSTD_d_windowLogMax] ?: DEFAULT_WINDOW_LOG_MAX
        if (windowLogMax < 10 || windowLogMax > 31) {
            throw ZstdError.parameterOutOfBound("ZSTD_d_windowLogMax $windowLogMax out of bounds [10..31]")
        }
        val parsedDict = dictionary?.let { ZstdDictionary.parse(it) }

        val totalOut = ByteAccumulator(maxOf(64, input.size * 2))
        var pos = 0

        while (pos < input.size) {
            if (pos + 4 > input.size) {
                throw ZstdError.prefixUnknown("Truncated Zstandard frame magic number at offset $pos")
            }
            val magic = readU32LE(input, pos)
            if (magic in SKIPPABLE_MAGIC_MIN..SKIPPABLE_MAGIC_MAX) {
                if (pos + 8 > input.size) {
                    throw ZstdError.corruption("Truncated Zstandard skippable frame header")
                }
                val skipSize = readU32LE(input, pos + 4).toLong()
                pos += 8
                if (pos.toLong() + skipSize > input.size.toLong()) {
                    throw ZstdError.corruption("Truncated Zstandard skippable frame payload")
                }
                pos += skipSize.toInt()
                continue
            }
            if (magic != ZSTD_MAGIC) {
                throw ZstdError.prefixUnknown("Unknown Zstandard frame prefix: 0x${magic.toString(16)}")
            }
            pos = decodeFrame(
                input = input,
                frameBodyStart = pos + 4,
                parsedDict = parsedDict,
                windowLogMax = windowLogMax,
                maxOutputLength = maxOutputLength,
                totalOut = totalOut
            )
        }

        return totalOut.toByteArray()
    }

    private fun decodeFrame(
        input: ByteArray,
        frameBodyStart: Int,
        parsedDict: ZstdParsedDictionary?,
        windowLogMax: Int,
        maxOutputLength: Int?,
        totalOut: ByteAccumulator
    ): Int {
        var pos = frameBodyStart
        if (pos >= input.size) {
            throw ZstdError.corruption("Truncated Zstandard frame header")
        }
        val fhd = input[pos++].toInt() and 0xFF
        val fcsFlag = (fhd ushr 6) and 3
        val singleSegment = ((fhd ushr 5) and 1) != 0
        val unusedBit = (fhd ushr 4) and 1
        val reservedBit = (fhd ushr 3) and 1
        if (unusedBit != 0 || reservedBit != 0) {
            throw ZstdError.frameUnsupported("Reserved frame header bits set: 0x${fhd.toString(16)}")
        }
        val checksumFlag = ((fhd ushr 2) and 1) != 0
        val dictIdFlag = fhd and 3

        var windowSize = 0L
        if (!singleSegment) {
            if (pos >= input.size) {
                throw ZstdError.corruption("Truncated Window_Descriptor")
            }
            val wd = input[pos++].toInt() and 0xFF
            val exponent = wd ushr 3
            val mantissa = wd and 7
            val windowLog = 10 + exponent
            if (windowLog > windowLogMax) {
                throw ZstdError.windowTooLarge("Frame windowLog $windowLog exceeds max $windowLogMax")
            }
            val windowBase = 1L shl windowLog
            windowSize = windowBase + (windowBase ushr 3) * mantissa.toLong()
            if (windowSize > (1L shl windowLogMax)) {
                throw ZstdError.windowTooLarge("Frame windowSize $windowSize exceeds limit ${1L shl windowLogMax}")
            }
        }

        val dictIdSize = when (dictIdFlag) {
            0 -> 0
            1 -> 1
            2 -> 2
            else -> 4
        }
        var frameDictId = 0u
        if (dictIdSize > 0) {
            if (pos + dictIdSize > input.size) {
                throw ZstdError.corruption("Truncated Dictionary_ID")
            }
            frameDictId = when (dictIdSize) {
                1 -> (input[pos].toInt() and 0xFF).toUInt()
                2 -> readU16LE(input, pos).toUInt()
                else -> readU32LE(input, pos)
            }
            pos += dictIdSize
        }

        val fcsSize = when (fcsFlag) {
            0 -> if (singleSegment) 1 else 0
            1 -> 2
            2 -> 4
            else -> 8
        }
        var frameContentSize = -1L
        if (fcsSize > 0) {
            if (pos + fcsSize > input.size) {
                throw ZstdError.corruption("Truncated Frame_Content_Size")
            }
            frameContentSize = when (fcsSize) {
                1 -> (input[pos].toInt() and 0xFF).toLong()
                2 -> readU16LE(input, pos).toLong() + 256L
                4 -> readU32LE(input, pos).toLong()
                else -> readU64LE(input, pos)
            }
            pos += fcsSize
            if (frameContentSize < 0L) {
                throw ZstdError.frameUnsupported("Frame_Content_Size exceeds supported 63-bit range")
            }
        }

        if (singleSegment) {
            windowSize = frameContentSize
            if (windowSize > (1L shl windowLogMax)) {
                throw ZstdError.windowTooLarge("Single-segment windowSize $windowSize exceeds limit ${1L shl windowLogMax}")
            }
        }

        if (maxOutputLength != null && frameContentSize >= 0L && totalOut.size.toLong() + frameContentSize > maxOutputLength.toLong()) {
            throw ZstdError.maxOutputExceeded(maxOutputLength)
        }

        if (frameDictId != 0u) {
            if (parsedDict == null || parsedDict.dictId != frameDictId) {
                throw ZstdError.dictionaryWrong("Dictionary ID mismatch: frame requires $frameDictId")
            }
        }

        val dictContent = parsedDict?.content ?: ByteArray(0)
        var prevHufTable: ZstdHufTable? = parsedDict?.hufTable
        var prevOfTable: ZstdFseDTable? = parsedDict?.ofTable
        var prevMlTable: ZstdFseDTable? = parsedDict?.mlTable
        var prevLlTable: ZstdFseDTable? = parsedDict?.llTable
        var rep1 = (parsedDict?.rep1 ?: 1).toLong()
        var rep2 = (parsedDict?.rep2 ?: 4).toLong()
        var rep3 = (parsedDict?.rep3 ?: 8).toLong()

        val initialCap = if (frameContentSize in 0L..8_388_608L) frameContentSize.toInt() else 1024
        val frameOut = ByteAccumulator(maxOf(64, initialCap))
        val blockMax = minOf(MAX_BLOCK_SIZE.toLong(), maxOf(MAX_BLOCK_SIZE.toLong(), windowSize)).let {
            minOf(MAX_BLOCK_SIZE.toLong(), windowSize.takeIf { singleSegment || it > 0L } ?: MAX_BLOCK_SIZE.toLong())
        }.toInt().let { if (singleSegment) MAX_BLOCK_SIZE else minOf(MAX_BLOCK_SIZE, windowSize.coerceAtMost(MAX_BLOCK_SIZE.toLong()).toInt()) }

        var lastBlock = false
        while (!lastBlock) {
            if (pos + 3 > input.size) {
                throw ZstdError.corruption("Truncated Zstandard block header")
            }
            val bh = (input[pos].toInt() and 0xFF) or
                ((input[pos + 1].toInt() and 0xFF) shl 8) or
                ((input[pos + 2].toInt() and 0xFF) shl 16)
            pos += 3
            lastBlock = (bh and 1) != 0
            val blockType = (bh ushr 1) and 3
            val blockSize = bh ushr 3

            when (blockType) {
                0 -> { // Raw_Block
                    if (blockSize > blockMax) {
                        throw ZstdError.corruption("Raw block size $blockSize exceeds max $blockMax")
                    }
                    if (pos + blockSize > input.size) {
                        throw ZstdError.corruption("Truncated raw Zstd block")
                    }
                    checkMaxOutput(totalOut.size, frameOut.size + blockSize, maxOutputLength)
                    frameOut.appendSlice(input, pos, blockSize)
                    pos += blockSize
                }
                1 -> { // RLE_Block
                    if (blockSize > blockMax) {
                        throw ZstdError.corruption("RLE block size $blockSize exceeds max $blockMax")
                    }
                    if (pos >= input.size) {
                        throw ZstdError.corruption("Truncated RLE Zstd block")
                    }
                    checkMaxOutput(totalOut.size, frameOut.size + blockSize, maxOutputLength)
                    val value = input[pos++]
                    frameOut.appendRepeat(value, blockSize)
                }
                2 -> { // Compressed_Block
                    if (blockSize > MAX_BLOCK_SIZE || pos + blockSize > input.size) {
                        throw ZstdError.corruption("Invalid compressed block size $blockSize")
                    }
                    val blockEnd = pos + blockSize
                    val blockStartOut = frameOut.size

                    // 1. Literals section
                    val b0 = input[pos].toInt() and 0xFF
                    val litType = b0 and 3
                    val literals: ByteArray
                    var seqPos: Int

                    when (litType) {
                        0, 1 -> { // Raw or RLE literals
                            val sizeFormat = (b0 ushr 2) and 3
                            val regenSize: Int
                            val hdrLen: Int
                            when {
                                (sizeFormat and 1) == 0 -> {
                                    regenSize = b0 ushr 3
                                    hdrLen = 1
                                }
                                sizeFormat == 1 -> {
                                    if (pos + 2 > blockEnd) throw ZstdError.literalsHeaderWrong("Truncated 2-byte literals header")
                                    regenSize = (b0 ushr 4) or ((input[pos + 1].toInt() and 0xFF) shl 4)
                                    hdrLen = 2
                                }
                                else -> {
                                    if (pos + 3 > blockEnd) throw ZstdError.literalsHeaderWrong("Truncated 3-byte literals header")
                                    regenSize = (b0 ushr 4) or
                                        ((input[pos + 1].toInt() and 0xFF) shl 4) or
                                        ((input[pos + 2].toInt() and 0xFF) shl 12)
                                    hdrLen = 3
                                }
                            }
                            if (regenSize > blockMax) {
                                throw ZstdError.corruption("Literals size $regenSize exceeds block max $blockMax")
                            }
                            val litStart = pos + hdrLen
                            if (litType == 0) {
                                if (litStart + regenSize > blockEnd) {
                                    throw ZstdError.corruption("Truncated raw literals payload")
                                }
                                literals = input.copyOfRange(litStart, litStart + regenSize)
                                seqPos = litStart + regenSize
                            } else {
                                if (litStart + 1 > blockEnd) {
                                    throw ZstdError.corruption("Truncated RLE literals payload")
                                }
                                val byteVal = input[litStart]
                                literals = ByteArray(regenSize) { byteVal }
                                seqPos = litStart + 1
                            }
                        }
                        else -> { // 2 = Compressed, 3 = Treeless
                            val sizeFormat = (b0 ushr 2) and 3
                            val regenSize: Int
                            val compSize: Int
                            val hdrLen: Int
                            when (sizeFormat) {
                                0, 1 -> {
                                    if (pos + 3 > blockEnd) throw ZstdError.literalsHeaderWrong("Truncated 3-byte Huffman literals header")
                                    val h = b0 or
                                        ((input[pos + 1].toInt() and 0xFF) shl 8) or
                                        ((input[pos + 2].toInt() and 0xFF) shl 16)
                                    regenSize = (h ushr 4) and 0x3FF
                                    compSize = (h ushr 14) and 0x3FF
                                    hdrLen = 3
                                }
                                2 -> {
                                    if (pos + 4 > blockEnd) throw ZstdError.literalsHeaderWrong("Truncated 4-byte Huffman literals header")
                                    val h = b0 or
                                        ((input[pos + 1].toInt() and 0xFF) shl 8) or
                                        ((input[pos + 2].toInt() and 0xFF) shl 16) or
                                        ((input[pos + 3].toInt() and 0xFF) shl 24)
                                    regenSize = (h ushr 4) and 0x3FFF
                                    compSize = (h ushr 18) and 0x3FFF
                                    hdrLen = 4
                                }
                                else -> {
                                    if (pos + 5 > blockEnd) throw ZstdError.literalsHeaderWrong("Truncated 5-byte Huffman literals header")
                                    val h = b0.toLong() or
                                        ((input[pos + 1].toLong() and 0xFFL) shl 8) or
                                        ((input[pos + 2].toLong() and 0xFFL) shl 16) or
                                        ((input[pos + 3].toLong() and 0xFFL) shl 24) or
                                        ((input[pos + 4].toLong() and 0xFFL) shl 32)
                                    regenSize = ((h ushr 4) and 0x3FFFFL).toInt()
                                    compSize = ((h ushr 22) and 0x3FFFFL).toInt()
                                    hdrLen = 5
                                }
                            }
                            if (regenSize > blockMax) {
                                throw ZstdError.corruption("Compressed literals regenerated size $regenSize exceeds $blockMax")
                            }
                            val dataStart = pos + hdrLen
                            val dataEnd = dataStart + compSize
                            if (dataEnd > blockEnd) {
                                throw ZstdError.corruption("Compressed literals section overflows block")
                            }
                            val streamStart: Int
                            val activeHuf: ZstdHufTable
                            if (litType == 2) {
                                val (table, nextOff) = ZstdHuffman.readTable(input, dataStart, dataEnd)
                                prevHufTable = table
                                activeHuf = table
                                streamStart = nextOff
                            } else {
                                activeHuf = prevHufTable
                                    ?: throw ZstdError.corruption("Treeless literals block with no previous Huffman table")
                                streamStart = dataStart
                            }
                            literals = if (sizeFormat == 0) {
                                ZstdHuffman.decode1Stream(input, streamStart, dataEnd, activeHuf, regenSize)
                            } else {
                                ZstdHuffman.decode4Streams(input, streamStart, dataEnd, activeHuf, regenSize)
                            }
                            seqPos = dataEnd
                        }
                    }

                    // 2. Sequences section
                    if (seqPos >= blockEnd) {
                        throw ZstdError.corruption("Missing sequences section in compressed block")
                    }
                    val nbSeqByte = input[seqPos++].toInt() and 0xFF
                    val nbSeq = when {
                        nbSeqByte == 0 -> 0
                        nbSeqByte < 128 -> nbSeqByte
                        nbSeqByte < 255 -> {
                            if (seqPos >= blockEnd) throw ZstdError.corruption("Truncated 2-byte sequence count")
                            ((nbSeqByte - 128) shl 8) + (input[seqPos++].toInt() and 0xFF)
                        }
                        else -> {
                            if (seqPos + 2 > blockEnd) throw ZstdError.corruption("Truncated 3-byte sequence count")
                            val lo = input[seqPos++].toInt() and 0xFF
                            val hi = input[seqPos++].toInt() and 0xFF
                            lo + (hi shl 8) + 0x7F00
                        }
                    }

                    var litCursor = 0
                    if (nbSeq == 0) {
                        if (seqPos != blockEnd) {
                            throw ZstdError.corruption("Trailing bytes in 0-sequence compressed block")
                        }
                    } else {
                        if (seqPos >= blockEnd) {
                            throw ZstdError.corruption("Missing sequence compression modes byte")
                        }
                        val modes = input[seqPos++].toInt() and 0xFF
                        if ((modes and 3) != 0) {
                            throw ZstdError.corruption("Reserved bits set in sequence compression modes")
                        }
                        val llMode = (modes ushr 6) and 3
                        val ofMode = (modes ushr 4) and 3
                        val mlMode = (modes ushr 2) and 3

                        val (llTable, afterLl) = resolveSequenceTable(
                            mode = llMode,
                            input = input,
                            pos = seqPos,
                            end = blockEnd,
                            maxSym = 35,
                            maxLog = 9,
                            predefined = ZstdFse.PREDEFINED_LL_DTABLE,
                            previous = prevLlTable,
                            label = "LL"
                        )
                        prevLlTable = llTable
                        seqPos = afterLl

                        val (ofTable, afterOf) = resolveSequenceTable(
                            mode = ofMode,
                            input = input,
                            pos = seqPos,
                            end = blockEnd,
                            maxSym = 31,
                            maxLog = 8,
                            predefined = ZstdFse.PREDEFINED_OF_DTABLE,
                            previous = prevOfTable,
                            label = "OF"
                        )
                        prevOfTable = ofTable
                        seqPos = afterOf

                        val (mlTable, afterMl) = resolveSequenceTable(
                            mode = mlMode,
                            input = input,
                            pos = seqPos,
                            end = blockEnd,
                            maxSym = 52,
                            maxLog = 9,
                            predefined = ZstdFse.PREDEFINED_ML_DTABLE,
                            previous = prevMlTable,
                            label = "ML"
                        )
                        prevMlTable = mlTable
                        seqPos = afterMl

                        val bitReader = ZstdBackwardBitReader(input, seqPos, blockEnd)
                        var llState = bitReader.readBits(llTable.tableLog)
                        var ofState = bitReader.readBits(ofTable.tableLog)
                        var mlState = bitReader.readBits(mlTable.tableLog)

                        for (i in 0 until nbSeq) {
                            val llCode = llTable.symbol[llState]
                            val ofCode = ofTable.symbol[ofState]
                            val mlCode = mlTable.symbol[mlState]
                            if (llCode > 35 || mlCode > 52 || ofCode > 31) {
                                throw ZstdError.corruption("Sequence symbol out of range (ll=$llCode, of=$ofCode, ml=$mlCode)")
                            }

                            val ofExtra = bitReader.readBitsLong(ofCode)
                            val rawOffset = (1L shl ofCode) + ofExtra
                            val mlLength = ML_BASE[mlCode] + bitReader.readBits(ML_EXTRA[mlCode])
                            val litLength = LL_BASE[llCode] + bitReader.readBits(LL_EXTRA[llCode])

                            val offset: Long
                            if (rawOffset > 3L) {
                                offset = rawOffset - 3L
                                rep3 = rep2
                                rep2 = rep1
                                rep1 = offset
                            } else {
                                val baseIdx = rawOffset.toInt() - 1
                                val adjIdx = if (litLength == 0) baseIdx + 1 else baseIdx
                                offset = when (adjIdx) {
                                    0 -> rep1
                                    1 -> rep2
                                    2 -> rep3
                                    else -> rep1 - 1L
                                }
                                if (offset <= 0L) {
                                    throw ZstdError.corruption("Computed non-positive repeat offset: $offset")
                                }
                                when (adjIdx) {
                                    1 -> {
                                        rep2 = rep1
                                        rep1 = offset
                                    }
                                    2, 3 -> {
                                        rep3 = rep2
                                        rep2 = rep1
                                        rep1 = offset
                                    }
                                }
                            }

                            if (i < nbSeq - 1) {
                                llState = llTable.baseline[llState] + bitReader.readBits(llTable.nbBits[llState])
                                mlState = mlTable.baseline[mlState] + bitReader.readBits(mlTable.nbBits[mlState])
                                ofState = ofTable.baseline[ofState] + bitReader.readBits(ofTable.nbBits[ofState])
                            }

                            if (litCursor + litLength > literals.size) {
                                throw ZstdError.corruption("Sequence literalLength $litLength exceeds remaining literals")
                            }
                            checkMaxOutput(totalOut.size, frameOut.size + litLength + mlLength, maxOutputLength)
                            if (litLength > 0) {
                                frameOut.appendSlice(literals, litCursor, litLength)
                                litCursor += litLength
                            }

                            val availableHistory = frameOut.size.toLong() + dictContent.size.toLong()
                            val maxAllowedOffset = if (singleSegment || windowSize <= 0L) {
                                availableHistory
                            } else {
                                minOf(availableHistory, maxOf(windowSize, if (frameOut.size < windowSize) availableHistory else windowSize))
                            }
                            if (offset <= 0L || offset > maxAllowedOffset) {
                                throw ZstdError.corruption("Match offset $offset exceeds available history $maxAllowedOffset")
                            }
                            copyMatch(frameOut, dictContent, offset.toInt(), mlLength)
                        }

                        if (!bitReader.isExhausted()) {
                            throw ZstdError.corruption("Trailing unread bits in Zstd sequence bitstream")
                        }
                    }

                    val remLiterals = literals.size - litCursor
                    if (remLiterals > 0) {
                        checkMaxOutput(totalOut.size, frameOut.size + remLiterals, maxOutputLength)
                        frameOut.appendSlice(literals, litCursor, remLiterals)
                    }
                    if (frameOut.size - blockStartOut > blockMax) {
                        throw ZstdError.corruption("Decoded block size ${frameOut.size - blockStartOut} exceeds max $blockMax")
                    }
                    pos = blockEnd
                }
                else -> throw ZstdError.corruption("Reserved Zstandard block type 3")
            }
        }

        if (frameContentSize >= 0L && frameOut.size.toLong() != frameContentSize) {
            throw ZstdError.corruption(
                "Zstandard Frame_Content_Size mismatch: expected $frameContentSize, decoded ${frameOut.size}"
            )
        }

        val frameBytes = frameOut.toByteArray()
        if (checksumFlag) {
            if (pos + 4 > input.size) {
                throw ZstdError.corruption("Truncated Zstandard XXH64 content checksum")
            }
            val expectedChecksum = readIntLE(input, pos)
            pos += 4
            val actualChecksum = ZstdXxHash64.checksum32(frameBytes)
            if (expectedChecksum != actualChecksum) {
                throw ZstdError.checksumWrong(
                    "Restored data doesn't match checksum (expected 0x${expectedChecksum.toUInt().toString(16)}, got 0x${actualChecksum.toUInt().toString(16)})"
                )
            }
        }

        totalOut.appendSlice(frameBytes, 0, frameBytes.size)
        return pos
    }

    private fun resolveSequenceTable(
        mode: Int,
        input: ByteArray,
        pos: Int,
        end: Int,
        maxSym: Int,
        maxLog: Int,
        predefined: ZstdFseDTable,
        previous: ZstdFseDTable?,
        label: String
    ): Pair<ZstdFseDTable, Int> = when (mode) {
        0 -> predefined to pos
        1 -> {
            if (pos >= end) throw ZstdError.corruption("Truncated RLE sequence symbol for $label")
            val sym = input[pos].toInt() and 0xFF
            if (sym > maxSym) throw ZstdError.corruption("RLE sequence symbol $sym > $maxSym for $label")
            ZstdFse.buildRleTable(sym) to (pos + 1)
        }
        2 -> {
            val (table, _, nextPos) = ZstdFse.readNCount(input, pos, end, maxSym, maxLog)
            table to nextPos
        }
        else -> {
            val prev = previous
                ?: throw ZstdError.corruption("Repeat sequence table mode for $label with no previous table")
            prev to pos
        }
    }

    private fun copyMatch(frameOut: ByteAccumulator, dictContent: ByteArray, offset: Int, matchLength: Int) {
        val currentFrameSize = frameOut.size
        if (offset <= currentFrameSize && offset >= matchLength) {
            frameOut.appendSliceFromSelf(currentFrameSize - offset, matchLength)
            return
        }
        val dictLen = dictContent.size
        var remaining = matchLength
        var srcVirtual = currentFrameSize - offset
        while (remaining > 0) {
            val b = if (srcVirtual < 0) {
                dictContent[dictLen + srcVirtual]
            } else {
                frameOut.byteAt(srcVirtual)
            }
            frameOut.appendByte(b)
            srcVirtual++
            remaining--
        }
    }

    private fun checkMaxOutput(soFar: Int, nextFrameSize: Int, maxOutputLength: Int?) {
        if (maxOutputLength != null && soFar.toLong() + nextFrameSize.toLong() > maxOutputLength.toLong()) {
            throw ZstdError.maxOutputExceeded(maxOutputLength)
        }
    }

    private fun readU16LE(data: ByteArray, offset: Int): Int =
        (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8)

    private fun readIntLE(data: ByteArray, offset: Int): Int =
        (data[offset].toInt() and 0xFF) or
            ((data[offset + 1].toInt() and 0xFF) shl 8) or
            ((data[offset + 2].toInt() and 0xFF) shl 16) or
            ((data[offset + 3].toInt() and 0xFF) shl 24)

    private fun readU32LE(data: ByteArray, offset: Int): UInt =
        readIntLE(data, offset).toUInt()

    private fun readU64LE(data: ByteArray, offset: Int): Long {
        val lo = readU32LE(data, offset).toLong()
        val hi = readU32LE(data, offset + 4).toLong()
        return lo or (hi shl 32)
    }

    private class ByteAccumulator(initialCapacity: Int) {
        private var buf = ByteArray(maxOf(16, initialCapacity))
        var size = 0
            private set

        fun byteAt(index: Int): Byte = buf[index]

        fun appendByte(b: Byte) {
            ensure(1)
            buf[size++] = b
        }

        fun appendRepeat(b: Byte, count: Int) {
            if (count <= 0) return
            ensure(count)
            buf.fill(b, size, size + count)
            size += count
        }

        fun appendSlice(src: ByteArray, offset: Int, length: Int) {
            if (length <= 0) return
            ensure(length)
            src.copyInto(buf, size, offset, offset + length)
            size += length
        }

        fun appendSliceFromSelf(offset: Int, length: Int) {
            if (length <= 0) return
            ensure(length)
            buf.copyInto(buf, size, offset, offset + length)
            size += length
        }

        fun toByteArray(): ByteArray = buf.copyOf(size)

        private fun ensure(extra: Int) {
            val needed = size + extra
            if (needed > buf.size) {
                var newCap = maxOf(16, buf.size * 2)
                while (newCap < needed) {
                    newCap *= 2
                }
                buf = buf.copyOf(newCap)
            }
        }
    }
}
