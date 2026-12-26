package com.nexustools.knode.zlib

import com.nexustools.knode.model.KNodeZlibConstants

internal object ZstdEncoder {
    private const val ZSTD_MAGIC: UInt = 0xFD2FB528u
    private const val MAX_BLOCK_SIZE: Int = 131072
    private const val MIN_MATCH: Int = 3
    private const val MAX_MATCH: Int = 131074

    private class Seq(
        val litLength: Int,
        val matchLength: Int,
        val rawOffset: Long,
        val llCode: Int,
        val mlCode: Int,
        val ofCode: Int
    )

    private class ChannelEncoding(
        val mode: Int,
        val dTable: ZstdFseDTable,
        val cTable: ZstdFseCTable,
        val headerBytes: ByteArray
    )

    fun compress(
        input: ByteArray,
        level: Int = KNodeZlibConstants.ZSTD_CLEVEL_DEFAULT,
        dictionary: ByteArray? = null,
        params: Map<Int, Int> = emptyMap()
    ): ByteArray {
        val rawLevel = params[KNodeZlibConstants.ZSTD_c_compressionLevel]
            ?: if (level == KNodeZlibConstants.Z_DEFAULT_COMPRESSION) KNodeZlibConstants.ZSTD_CLEVEL_DEFAULT else level
        val effectiveLevel = rawLevel.coerceIn(1, 22)
        val contentSizeFlag = (params[KNodeZlibConstants.ZSTD_c_contentSizeFlag] ?: 1) != 0
        val checksumFlag = (params[KNodeZlibConstants.ZSTD_c_checksumFlag] ?: 0) != 0
        val dictIdFlag = (params[KNodeZlibConstants.ZSTD_c_dictIDFlag] ?: 1) != 0

        val parsedDict = dictionary?.let { ZstdDictionary.parse(it) }
        val dictContent = parsedDict?.content ?: ByteArray(0)
        val dictLen = dictContent.size

        val defaultWindowLog = when {
            input.size + dictLen <= 1024 -> 10
            effectiveLevel <= 3 -> 18
            effectiveLevel <= 7 -> 20
            else -> 22
        }
        val windowLog = (params[KNodeZlibConstants.ZSTD_c_windowLog] ?: defaultWindowLog).coerceIn(10, 30)
        val windowSize = 1L shl windowLog
        val blockMax = minOf(MAX_BLOCK_SIZE.toLong(), windowSize).toInt()

        val out = ByteWriter(maxOf(64, input.size / 2 + 64))

        // 1. Frame Header
        out.writeU32LE(ZSTD_MAGIC)
        val singleSegment = contentSizeFlag && input.size.toLong() <= windowSize
        val fcsFlag = when {
            !contentSizeFlag -> 0
            singleSegment && input.size <= 255 -> 0
            input.size in 256..65791 -> 1
            else -> 2
        }
        val dictId = parsedDict?.dictId ?: 0u
        val includeDictId = dictId != 0u && dictIdFlag
        val dictIdFieldFlag = when {
            !includeDictId -> 0
            dictId <= 0xFFu -> 1
            dictId <= 0xFFFFu -> 2
            else -> 3
        }
        val fhd = (fcsFlag shl 6) or
            (if (singleSegment) 0x20 else 0) or
            (if (checksumFlag) 0x04 else 0) or
            dictIdFieldFlag
        out.writeByte(fhd)

        if (!singleSegment) {
            out.writeByte((windowLog - 10) shl 3)
        }
        when (dictIdFieldFlag) {
            1 -> out.writeByte(dictId.toInt() and 0xFF)
            2 -> out.writeU16LE(dictId.toInt() and 0xFFFF)
            3 -> out.writeU32LE(dictId)
        }
        if (contentSizeFlag) {
            when (fcsFlag) {
                0 -> if (singleSegment) out.writeByte(input.size and 0xFF)
                1 -> out.writeU16LE((input.size - 256) and 0xFFFF)
                else -> out.writeU32LE(input.size.toUInt())
            }
        }

        // 2. Empty input frame: single empty raw block
        if (input.isEmpty()) {
            out.writeBlockHeader(lastBlock = true, blockType = 0, blockSize = 0)
            if (checksumFlag) {
                out.writeU32LE(ZstdXxHash64.checksum32(input).toUInt())
            }
            return out.toByteArray()
        }

        // 3. LZ77 hash-chain setup over (dictContent + input)
        val totalVirtual = dictLen + input.size
        val hashBits = minOf(16, maxOf(12, windowLog - 2))
        val hashSize = 1 shl hashBits
        val hashMask = hashSize - 1
        val head = IntArray(hashSize) { -1 }

        var ringSize = 1024
        val desiredRing = minOf(totalVirtual, windowSize.coerceAtMost(1 shl 22).toInt())
        while (ringSize < desiredRing) ringSize = ringSize shl 1
        val ringMask = ringSize - 1
        val prev = IntArray(ringSize) { -1 }

        fun vByte(v: Int): Int =
            if (v < dictLen) (dictContent[v].toInt() and 0xFF) else (input[v - dictLen].toInt() and 0xFF)

        fun hash4(v: Int): Int {
            val b0 = vByte(v)
            val b1 = vByte(v + 1)
            val b2 = vByte(v + 2)
            val b3 = vByte(v + 3)
            val key = b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
            return ((key * 0x9E3779B1.toInt()) ushr (32 - hashBits)) and hashMask
        }

        fun insertPos(v: Int) {
            if (v + 4 <= totalVirtual) {
                val h = hash4(v)
                prev[v and ringMask] = head[h]
                head[h] = v
            }
        }

        for (dv in 0 until maxOf(0, dictLen - 3)) {
            insertPos(dv)
        }

        val maxChain = when {
            effectiveLevel <= 1 -> 2
            effectiveLevel <= 3 -> 8
            effectiveLevel <= 5 -> 24
            effectiveLevel <= 7 -> 48
            else -> 96
        }
        val useLazy = effectiveLevel >= 4

        var rep1 = (parsedDict?.rep1 ?: 1).toLong()
        var rep2 = (parsedDict?.rep2 ?: 4).toLong()
        var rep3 = (parsedDict?.rep3 ?: 8).toLong()

        // 4. Blocks
        var pos = 0
        while (pos < input.size) {
            val blockEnd = minOf(input.size, pos + blockMax)
            val blockLen = blockEnd - pos
            val isLast = blockEnd == input.size

            // Fast RLE block check
            val firstByte = input[pos]
            var allSame = blockLen >= 4
            if (allSame) {
                for (k in pos + 1 until blockEnd) {
                    if (input[k] != firstByte) {
                        allSame = false
                        break
                    }
                }
            }
            if (allSame) {
                for (k in pos until blockEnd) {
                    insertPos(dictLen + k)
                }
                out.writeBlockHeader(lastBlock = isLast, blockType = 1, blockSize = blockLen)
                out.writeByte(firstByte.toInt() and 0xFF)
                pos = blockEnd
                continue
            }

            // LZ77 match finding
            val literalsList = ByteArray(blockLen)
            var litCount = 0
            val sequences = mutableListOf<Seq>()

            var cur = pos
            var litStart = pos
            while (cur < blockEnd) {
                val v = dictLen + cur
                val remainingInBlock = blockEnd - cur
                val currentLitLen = cur - litStart
                val minAllowedV = if (singleSegment) {
                    0
                } else {
                    maxOf(0, v - minOf(windowSize.toInt(), ringSize - 1))
                }

                var bestLen = 0
                var bestOffset = 0L

                fun matchLengthAt(candV: Int): Int {
                    val limit = minOf(MAX_MATCH, remainingInBlock)
                    var m = 0
                    while (m < limit && vByte(candV + m) == vByte(v + m)) {
                        m++
                    }
                    return m
                }

                // Check repeat offsets first
                if (remainingInBlock >= MIN_MATCH) {
                    val repCandidates = if (currentLitLen > 0) {
                        longArrayOf(rep1, rep2, rep3)
                    } else {
                        if (rep1 > 1L) longArrayOf(rep2, rep3, rep1 - 1L) else longArrayOf(rep2, rep3)
                    }
                    for (candOff in repCandidates) {
                        val candV = v - candOff.toInt()
                        if (candOff > 0L && candOff <= v.toLong() && candV >= minAllowedV) {
                            val m = matchLengthAt(candV)
                            if (m >= MIN_MATCH && m > bestLen) {
                                bestLen = m
                                bestOffset = candOff
                            }
                        }
                    }
                }

                // Hash-chain search (4-byte minimum)
                if (remainingInBlock >= 4) {
                    val h = hash4(v)
                    var cand = head[h]
                    prev[v and ringMask] = cand
                    head[h] = v

                    var chain = 0
                    val effectiveMinAllowed = maxOf(minAllowedV, v - (ringSize - 1))
                    while (cand >= effectiveMinAllowed && chain < maxChain) {
                        val offset = (v - cand).toLong()
                        if (offset > 0L) {
                            val limit = minOf(MAX_MATCH, remainingInBlock)
                            if (bestLen < limit && vByte(cand + bestLen) == vByte(v + bestLen)) {
                                var m = 0
                                while (m < limit && vByte(cand + m) == vByte(v + m)) {
                                    m++
                                }
                                if (m >= 4 && m > bestLen) {
                                    bestLen = m
                                    bestOffset = offset
                                    if (bestLen == limit) break
                                }
                            }
                        }
                        val nextCand = prev[cand and ringMask]
                        if (nextCand >= cand) break
                        cand = nextCand
                        chain++
                    }
                }

                // Lazy match check at cur + 1
                if (useLazy && bestLen in 3..127 && cur + 5 <= blockEnd) {
                    val v1 = v + 1
                    val h1 = hash4(v1)
                    var cand1 = head[h1]
                    var chain1 = 0
                    val minAllowed1 = maxOf(if (singleSegment) 0 else maxOf(0, v1 - windowSize.toInt()), v1 - (ringSize - 1))
                    var lazyBetter = false
                    while (cand1 >= minAllowed1 && chain1 < maxChain / 2) {
                        val offset1 = (v1 - cand1).toLong()
                        val limit1 = minOf(MAX_MATCH, blockEnd - (cur + 1))
                        if (offset1 > 0L && bestLen + 1 < limit1 && vByte(cand1 + bestLen + 1) == vByte(v1 + bestLen + 1)) {
                            var m1 = 0
                            while (m1 < limit1 && vByte(cand1 + m1) == vByte(v1 + m1)) {
                                m1++
                            }
                            if (m1 > bestLen + 1) {
                                lazyBetter = true
                                break
                            }
                        }
                        val nextCand1 = prev[cand1 and ringMask]
                        if (nextCand1 >= cand1) break
                        cand1 = nextCand1
                        chain1++
                    }
                    if (lazyBetter) {
                        bestLen = 0
                    }
                }

                if (bestLen >= MIN_MATCH) {
                    val litLength = cur - litStart
                    for (li in litStart until cur) {
                        literalsList[litCount++] = input[li]
                    }

                    val rawOffset: Long
                    if (litLength > 0) {
                        rawOffset = when (bestOffset) {
                            rep1 -> 1L
                            rep2 -> 2L
                            rep3 -> 3L
                            else -> bestOffset + 3L
                        }
                    } else {
                        rawOffset = when {
                            bestOffset == rep2 -> 1L
                            bestOffset == rep3 -> 2L
                            rep1 > 1L && bestOffset == rep1 - 1L -> 3L
                            else -> bestOffset + 3L
                        }
                    }

                    // Update repeat history matching RFC 8878 §3.1.1.5
                    if (rawOffset > 3L) {
                        rep3 = rep2
                        rep2 = rep1
                        rep1 = bestOffset
                    } else {
                        val adjIdx = if (litLength == 0) rawOffset.toInt() else rawOffset.toInt() - 1
                        when (adjIdx) {
                            1 -> {
                                rep2 = rep1
                                rep1 = bestOffset
                            }
                            2, 3 -> {
                                rep3 = rep2
                                rep2 = rep1
                                rep1 = bestOffset
                            }
                        }
                    }

                    sequences.add(
                        Seq(
                            litLength = litLength,
                            matchLength = bestLen,
                            rawOffset = rawOffset,
                            llCode = findLlCode(litLength),
                            mlCode = findMlCode(bestLen),
                            ofCode = 63 - rawOffset.countLeadingZeroBits()
                        )
                    )

                    val matchEnd = cur + bestLen
                    for (k in cur + 1 until matchEnd) {
                        insertPos(dictLen + k)
                    }
                    cur = matchEnd
                    litStart = cur
                } else {
                    cur++
                }
            }

            // Remaining trailing literals
            for (li in litStart until blockEnd) {
                literalsList[litCount++] = input[li]
            }

            val literals = literalsList.copyOf(litCount)
            val compressedPayload = if (sequences.isEmpty() && literals.size == blockLen) {
                // Might still benefit from Huffman literals if block is large
                if (literals.size >= 32) {
                    val litEncoded = encodeLiteralsSection(literals)
                    val total = ByteArray(litEncoded.size + 1)
                    litEncoded.copyInto(total, 0)
                    total[litEncoded.size] = 0
                    total
                } else {
                    null
                }
            } else {
                val litEncoded = encodeLiteralsSection(literals)
                val seqEncoded = encodeSequencesSection(sequences)
                val total = ByteArray(litEncoded.size + seqEncoded.size)
                litEncoded.copyInto(total, 0)
                seqEncoded.copyInto(total, litEncoded.size)
                total
            }

            if (compressedPayload != null && compressedPayload.size < blockLen) {
                out.writeBlockHeader(lastBlock = isLast, blockType = 2, blockSize = compressedPayload.size)
                out.writeBytes(compressedPayload)
            } else {
                out.writeBlockHeader(lastBlock = isLast, blockType = 0, blockSize = blockLen)
                out.writeBytes(input, pos, blockLen)
            }
            pos = blockEnd
        }

        if (checksumFlag) {
            out.writeU32LE(ZstdXxHash64.checksum32(input).toUInt())
        }
        return out.toByteArray()
    }

    private fun encodeLiteralsSection(literals: ByteArray): ByteArray {
        val len = literals.size
        if (len == 0) {
            return byteArrayOf(0x00)
        }
        val first = literals[0]
        var allSame = true
        for (i in 1 until len) {
            if (literals[i] != first) {
                allSame = false
                break
            }
        }
        if (allSame) {
            return encodeRawOrRleLiterals(litType = 1, regenSize = len, payload = byteArrayOf(first))
        }

        val rawBlock = encodeRawOrRleLiterals(litType = 0, regenSize = len, payload = literals)
        if (len < 32) {
            return rawBlock
        }

        val hufCandidate = encodeHuffmanLiterals(literals) ?: return rawBlock
        return if (hufCandidate.size < rawBlock.size) hufCandidate else rawBlock
    }

    private fun encodeRawOrRleLiterals(litType: Int, regenSize: Int, payload: ByteArray): ByteArray {
        val hdr = when {
            regenSize <= 31 -> byteArrayOf((litType or (regenSize shl 3)).toByte())
            regenSize <= 4095 -> {
                val v = litType or (1 shl 2) or (regenSize shl 4)
                byteArrayOf((v and 0xFF).toByte(), ((v ushr 8) and 0xFF).toByte())
            }
            else -> {
                val v = litType or (3 shl 2) or (regenSize shl 4)
                byteArrayOf(
                    (v and 0xFF).toByte(),
                    ((v ushr 8) and 0xFF).toByte(),
                    ((v ushr 16) and 0xFF).toByte()
                )
            }
        }
        val out = ByteArray(hdr.size + payload.size)
        hdr.copyInto(out, 0)
        payload.copyInto(out, hdr.size)
        return out
    }

    private fun encodeHuffmanLiterals(literals: ByteArray): ByteArray? {
        val len = literals.size
        val (weights, maxBits) = ZstdHuffman.buildWeightsForLiterals(literals) ?: return null
        val table = ZstdHuffman.buildTableFromWeights(weights, maxBits, includeEncoderCodes = true)
        val weightsDesc = ZstdHuffman.encodeWeightsDescriptionOrNull(weights) ?: return null

        val use4Streams = len >= 256
        val bodyBytes: ByteArray
        if (!use4Streams) {
            val stream = ZstdHuffman.encodeStream(literals, 0, len, table)
            bodyBytes = ByteArray(weightsDesc.size + stream.size)
            weightsDesc.copyInto(bodyBytes, 0)
            stream.copyInto(bodyBytes, weightsDesc.size)
        } else {
            val seg = (len + 3) ushr 2
            val s1 = ZstdHuffman.encodeStream(literals, 0, seg, table)
            val s2 = ZstdHuffman.encodeStream(literals, seg, seg * 2, table)
            val s3 = ZstdHuffman.encodeStream(literals, seg * 2, seg * 3, table)
            val s4 = ZstdHuffman.encodeStream(literals, seg * 3, len, table)
            if (s1.size > 65535 || s2.size > 65535 || s3.size > 65535) return null
            val bodySize = weightsDesc.size + 6 + s1.size + s2.size + s3.size + s4.size
            bodyBytes = ByteArray(bodySize)
            var off = 0
            weightsDesc.copyInto(bodyBytes, off)
            off += weightsDesc.size
            writeU16LE(bodyBytes, off, s1.size)
            writeU16LE(bodyBytes, off + 2, s2.size)
            writeU16LE(bodyBytes, off + 4, s3.size)
            off += 6
            s1.copyInto(bodyBytes, off); off += s1.size
            s2.copyInto(bodyBytes, off); off += s2.size
            s3.copyInto(bodyBytes, off); off += s3.size
            s4.copyInto(bodyBytes, off)
        }

        val compSize = bodyBytes.size
        val sizeFormat = when {
            !use4Streams && len <= 1023 && compSize <= 1023 -> 0
            use4Streams && len <= 1023 && compSize <= 1023 -> 1
            use4Streams && len <= 16383 && compSize <= 16383 -> 2
            use4Streams -> 3
            else -> return null
        }

        val hdr: ByteArray = when (sizeFormat) {
            0, 1 -> {
                val v = 2 or (sizeFormat shl 2) or (len shl 4) or (compSize shl 14)
                byteArrayOf(
                    (v and 0xFF).toByte(),
                    ((v ushr 8) and 0xFF).toByte(),
                    ((v ushr 16) and 0xFF).toByte()
                )
            }
            2 -> {
                val v = 2 or (2 shl 2) or (len shl 4) or (compSize shl 18)
                byteArrayOf(
                    (v and 0xFF).toByte(),
                    ((v ushr 8) and 0xFF).toByte(),
                    ((v ushr 16) and 0xFF).toByte(),
                    ((v ushr 24) and 0xFF).toByte()
                )
            }
            else -> {
                val v = 2L or (3L shl 2) or (len.toLong() shl 4) or (compSize.toLong() shl 22)
                byteArrayOf(
                    (v and 0xFFL).toByte(),
                    ((v ushr 8) and 0xFFL).toByte(),
                    ((v ushr 16) and 0xFFL).toByte(),
                    ((v ushr 24) and 0xFFL).toByte(),
                    ((v ushr 32) and 0xFFL).toByte()
                )
            }
        }

        val out = ByteArray(hdr.size + bodyBytes.size)
        hdr.copyInto(out, 0)
        bodyBytes.copyInto(out, hdr.size)
        return out
    }

    private fun encodeSequencesSection(sequences: List<Seq>): ByteArray {
        val n = sequences.size
        if (n == 0) return byteArrayOf(0x00)

        val out = ByteWriter(n * 4 + 32)
        when {
            n < 128 -> out.writeByte(n)
            n < 0x7F00 -> {
                out.writeByte(128 + (n ushr 8))
                out.writeByte(n and 0xFF)
            }
            else -> {
                val adj = n - 0x7F00
                out.writeByte(255)
                out.writeByte(adj and 0xFF)
                out.writeByte((adj ushr 8) and 0xFF)
            }
        }

        val llCodes = IntArray(n) { sequences[it].llCode }
        val ofCodes = IntArray(n) { sequences[it].ofCode }
        val mlCodes = IntArray(n) { sequences[it].mlCode }

        val llEnc = chooseChannelEncoding(
            codes = llCodes,
            maxSym = 35,
            maxLog = 9,
            predefinedMaxSym = 35,
            predefinedD = ZstdFse.PREDEFINED_LL_DTABLE,
            predefinedC = ZstdFse.PREDEFINED_LL_CTABLE
        )
        val ofEnc = chooseChannelEncoding(
            codes = ofCodes,
            maxSym = 31,
            maxLog = 8,
            predefinedMaxSym = 28,
            predefinedD = ZstdFse.PREDEFINED_OF_DTABLE,
            predefinedC = ZstdFse.PREDEFINED_OF_CTABLE
        )
        val mlEnc = chooseChannelEncoding(
            codes = mlCodes,
            maxSym = 52,
            maxLog = 9,
            predefinedMaxSym = 52,
            predefinedD = ZstdFse.PREDEFINED_ML_DTABLE,
            predefinedC = ZstdFse.PREDEFINED_ML_CTABLE
        )

        val modesByte = (llEnc.mode shl 6) or (ofEnc.mode shl 4) or (mlEnc.mode shl 2)
        out.writeByte(modesByte)
        out.writeBytes(llEnc.headerBytes)
        out.writeBytes(ofEnc.headerBytes)
        out.writeBytes(mlEnc.headerBytes)

        val bw = ZstdBackwardBitWriter(n * 4 + 16)
        val last = sequences[n - 1]
        var llState = llEnc.cTable.firstStateForSymbol(last.llCode)
        var ofState = ofEnc.cTable.firstStateForSymbol(last.ofCode)
        var mlState = mlEnc.cTable.firstStateForSymbol(last.mlCode)

        writeSeqExtras(bw, last)

        for (i in n - 2 downTo 0) {
            val s = sequences[i]
            val prevOf = ofEnc.cTable.encode(s.ofCode, ofState)
            val prevMl = mlEnc.cTable.encode(s.mlCode, mlState)
            val prevLl = llEnc.cTable.encode(s.llCode, llState)

            bw.writeBits(ofState - ofEnc.dTable.baseline[prevOf], ofEnc.dTable.nbBits[prevOf])
            bw.writeBits(mlState - mlEnc.dTable.baseline[prevMl], mlEnc.dTable.nbBits[prevMl])
            bw.writeBits(llState - llEnc.dTable.baseline[prevLl], llEnc.dTable.nbBits[prevLl])

            ofState = prevOf
            mlState = prevMl
            llState = prevLl

            writeSeqExtras(bw, s)
        }

        bw.writeBits(mlState, mlEnc.dTable.tableLog)
        bw.writeBits(ofState, ofEnc.dTable.tableLog)
        bw.writeBits(llState, llEnc.dTable.tableLog)

        out.writeBytes(bw.finishWithSentinel())
        return out.toByteArray()
    }

    private fun writeSeqExtras(bw: ZstdBackwardBitWriter, s: Seq) {
        val llExtraBits = ZstdDecoder.LL_EXTRA[s.llCode]
        if (llExtraBits > 0) {
            bw.writeBits(s.litLength - ZstdDecoder.LL_BASE[s.llCode], llExtraBits)
        }
        val mlExtraBits = ZstdDecoder.ML_EXTRA[s.mlCode]
        if (mlExtraBits > 0) {
            bw.writeBits(s.matchLength - ZstdDecoder.ML_BASE[s.mlCode], mlExtraBits)
        }
        if (s.ofCode > 0) {
            val ofExtra = s.rawOffset - (1L shl s.ofCode)
            bw.writeBitsLong(ofExtra, s.ofCode)
        }
    }

    private fun chooseChannelEncoding(
        codes: IntArray,
        maxSym: Int,
        maxLog: Int,
        predefinedMaxSym: Int,
        predefinedD: ZstdFseDTable,
        predefinedC: ZstdFseCTable
    ): ChannelEncoding {
        val first = codes[0]
        var allSame = true
        var maxUsed = first
        for (i in 1 until codes.size) {
            val c = codes[i]
            if (c != first) allSame = false
            if (c > maxUsed) maxUsed = c
        }
        if (allSame) {
            val d = ZstdFse.buildRleTable(first)
            val c = ZstdFse.buildCTable(d, first)
            return ChannelEncoding(mode = 1, dTable = d, cTable = c, headerBytes = byteArrayOf(first.toByte()))
        }
        if (maxUsed <= predefinedMaxSym && codes.size < 16) {
            return ChannelEncoding(mode = 0, dTable = predefinedD, cTable = predefinedC, headerBytes = ByteArray(0))
        }
        val counts = IntArray(maxUsed + 1)
        for (c in codes) counts[c]++
        val (norm, tableLog) = ZstdFse.normalizeCount(counts, maxUsed, codes.size, maxLog)
        val dTable = ZstdFse.buildDTable(norm, maxUsed, tableLog)
        val cTable = ZstdFse.buildCTable(dTable, maxUsed)
        val header = ZstdFse.writeNCount(norm, maxUsed, tableLog)
        return ChannelEncoding(mode = 2, dTable = dTable, cTable = cTable, headerBytes = header)
    }

    private fun findLlCode(litLength: Int): Int {
        if (litLength <= 15) return litLength
        var lo = 16
        var hi = 35
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (ZstdDecoder.LL_BASE[mid] <= litLength) lo = mid else hi = mid - 1
        }
        return lo
    }

    private fun findMlCode(matchLength: Int): Int {
        val adj = matchLength - 3
        if (adj <= 31) return adj
        var lo = 32
        var hi = 52
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (ZstdDecoder.ML_BASE[mid] <= matchLength) lo = mid else hi = mid - 1
        }
        return lo
    }

    private fun writeU16LE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private class ByteWriter(initialCapacity: Int) {
        private var buf = ByteArray(initialCapacity)
        private var size = 0

        fun writeByte(b: Int) {
            ensure(1)
            buf[size++] = b.toByte()
        }

        fun writeU16LE(v: Int) {
            ensure(2)
            buf[size++] = (v and 0xFF).toByte()
            buf[size++] = ((v ushr 8) and 0xFF).toByte()
        }

        fun writeU32LE(v: UInt) {
            ensure(4)
            val x = v.toInt()
            buf[size++] = (x and 0xFF).toByte()
            buf[size++] = ((x ushr 8) and 0xFF).toByte()
            buf[size++] = ((x ushr 16) and 0xFF).toByte()
            buf[size++] = ((x ushr 24) and 0xFF).toByte()
        }

        fun writeBlockHeader(lastBlock: Boolean, blockType: Int, blockSize: Int) {
            val bh = (if (lastBlock) 1 else 0) or (blockType shl 1) or (blockSize shl 3)
            ensure(3)
            buf[size++] = (bh and 0xFF).toByte()
            buf[size++] = ((bh ushr 8) and 0xFF).toByte()
            buf[size++] = ((bh ushr 16) and 0xFF).toByte()
        }

        fun writeBytes(src: ByteArray, offset: Int = 0, length: Int = src.size - offset) {
            if (length <= 0) return
            ensure(length)
            src.copyInto(buf, size, offset, offset + length)
            size += length
        }

        fun toByteArray(): ByteArray = buf.copyOf(size)

        private fun ensure(extra: Int) {
            val needed = size + extra
            if (needed > buf.size) {
                var cap = buf.size * 2
                while (cap < needed) cap *= 2
                buf = buf.copyOf(cap)
            }
        }
    }
}
