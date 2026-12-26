package com.nexustools.knode.system.zlib

import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

private fun buildGzipWithOptionalHeaders(payload: ByteArray, rawDeflate: ByteArray, corruptHcrc: Boolean): ByteArray {
    val header = mutableListOf<Byte>(
        0x1F, 0x8B.toByte(), 0x08, 0x1E, // FTEXT(0) + FHCRC(2) + FEXTRA(4) + FNAME(8) + FCOMMENT(16) = 0x1E
        0, 0, 0, 0, 0, 0xFF.toByte()
    )
    // FEXTRA: xlen=2, 2 bytes
    header.addAll(listOf(0x02, 0x00, 0x41, 0x42))
    // FNAME: "a\0"
    header.addAll(listOf('a'.code.toByte(), 0x00))
    // FCOMMENT: "c\0"
    header.addAll(listOf('c'.code.toByte(), 0x00))
    val hcrc = KNodeZlibCodec.crc32(header.toByteArray()) and 0xFFFF
    val actualHcrc = if (corruptHcrc) hcrc xor 0xFF else hcrc
    header.add((actualHcrc and 0xFF).toByte())
    header.add(((actualHcrc ushr 8) and 0xFF).toByte())

    val crc = KNodeZlibCodec.crc32(payload)
    val tail = ByteArray(8)
    for (i in 0..3) tail[i] = ((crc ushr (i * 8)) and 0xFF).toByte()
    for (i in 0..3) tail[4 + i] = ((payload.size ushr (i * 8)) and 0xFF).toByte()
    return header.toByteArray() + rawDeflate + tail
}

@JestSuite("KNodeZlibCodec")
val knodeZlibCodecSuite = jestSuite("KNodeZlibCodec") {
    describe("KNodeZlibCodec") {
        it("crc32AndAdler32MatchStandardVectors") {
            val crcBytes = "123456789".encodeToByteArray()
            expect(KNodeZlibCodec.crc32(crcBytes)).toBe(0xCBF43926.toInt())

            val adlerBytes = "Wikipedia".encodeToByteArray()
            expect(KNodeZlibCodec.adler32(adlerBytes)).toBe(0x11E60398)
        }

        it("deflateRawZlibAndGzipRoundTrip") {
            val text = buildString {
                repeat(64) { idx ->
                    append("knode zlib line ").append(idx).append(" repeated payload abcdef0123456789\n")
                }
            }
            val payload = text.encodeToByteArray()

            val rawDeflated = KNodeZlibCodec.deflateRaw(payload, level = 6)
            expect(rawDeflated.size).toBeLessThan(payload.size)
            expect(KNodeZlibCodec.inflateRaw(rawDeflated)).toEqual(payload)

            val storedDeflated = KNodeZlibCodec.deflateRaw(payload, level = 0)
            expect(KNodeZlibCodec.inflateRaw(storedDeflated)).toEqual(payload)

            val zlibCompressed = KNodeZlibCodec.deflate(payload, level = -1)
            expect(KNodeZlibCodec.inflate(zlibCompressed)).toEqual(payload)

            val gzipCompressed = KNodeZlibCodec.gzip(payload, level = 9)
            expect(gzipCompressed[0]).toBe(0x1F.toByte())
            expect(gzipCompressed[1]).toBe(0x8B.toByte())
            expect(KNodeZlibCodec.gunzip(gzipCompressed)).toEqual(payload)
        }

        it("inflateRejectsCorruptAdlerAndTruncatedStreams") {
            val compressed = KNodeZlibCodec.deflate("hello knode zlib".encodeToByteArray())
            val corrupted = compressed.copyOf()
            corrupted[corrupted.size - 1] = (corrupted[corrupted.size - 1].toInt() xor 0xFF).toByte()
            expect {
                KNodeZlibCodec.inflate(corrupted)
            }.toThrow(KNodeSystemException::class)
            expect {
                KNodeZlibCodec.gunzip(byteArrayOf(0x1F, 0x8B.toByte(), 0x08))
            }.toThrow(KNodeSystemException::class)
        }

        it("compressDecompressFormatsSlicesAndErrorPathsWork") {
            val sample = "abc123abc123abc123".encodeToByteArray()
            for (fmt in KNodeZlibFormat.entries) {
                val comp = KNodeZlibCodec.compress(sample, fmt, level = 4)
                expect(KNodeZlibCodec.decompress(comp, fmt)).toEqual(sample)
                val emptyComp = KNodeZlibCodec.compress(ByteArray(0), fmt, level = 1)
                expect(KNodeZlibCodec.decompress(emptyComp, fmt)).toEqual(ByteArray(0))
            }

            // Multi-block stored (> 65535 bytes)
            val large = ByteArray(70000) { i -> (i and 0xFF).toByte() }
            expect(KNodeZlibCodec.inflate(KNodeZlibCodec.deflate(large, level = 0))).toEqual(large)

            // Zstd format via KNodeZlibCodec
            val zstdComp = KNodeZlibCodec.zstdCompress(
                input = large,
                level = 3,
                params = mapOf(com.nexustools.knode.model.KNodeZlibConstants.ZSTD_c_checksumFlag to 1)
            )
            expect(KNodeZlibCodec.zstdDecompress(zstdComp)).toEqual(large)
            expect { KNodeZlibCodec.zstdDecompress(zstdComp, maxOutputLength = 32) }.toThrow(KNodeSystemException::class)

            // Partial slice crc32 & adler32 + out-of-range errors
            val slicedCrc = KNodeZlibCodec.crc32("xx123456789yy".encodeToByteArray(), offset = 2, length = 9)
            expect(slicedCrc).toBe(0xCBF43926.toInt())
            expect { KNodeZlibCodec.crc32(sample, offset = -1, length = 1) }.toThrow(KNodeSystemException::class)
            expect { KNodeZlibCodec.adler32(sample, offset = 0, length = sample.size + 1) }.toThrow(KNodeSystemException::class)

            // Zlib header error branches
            expect { KNodeZlibCodec.inflate(byteArrayOf(1, 2, 3)) }.toThrow(KNodeSystemException::class)
            expect { KNodeZlibCodec.inflate(byteArrayOf(0x78, 0x00, 0, 0, 0, 0)) }.toThrow(KNodeSystemException::class) // bad FCHECK
            expect { KNodeZlibCodec.inflate(byteArrayOf(0x79, 0x09, 0, 0, 0, 0)) }.toThrow(KNodeSystemException::class) // CM=9 (7909 % 31 == 0)
            expect { KNodeZlibCodec.inflate(byteArrayOf(0x88.toByte(), 0x16, 0, 0, 0, 0)) }.toThrow(KNodeSystemException::class) // CINFO=8 (8816 % 31 == 0)
            expect { KNodeZlibCodec.inflate(byteArrayOf(0x78, 0xBB.toByte(), 0, 0, 0, 0)) }.toThrow(KNodeSystemException::class) // FDICT set (78BB % 31 == 0)

            // Gzip with FEXTRA + FNAME + FCOMMENT + FHCRC
            val raw = KNodeZlibCodec.deflateRaw(sample)
            val headerWithFlags = buildGzipWithOptionalHeaders(sample, raw, corruptHcrc = false)
            expect(KNodeZlibCodec.gunzip(headerWithFlags)).toEqual(sample)
            val badHcrc = buildGzipWithOptionalHeaders(sample, raw, corruptHcrc = true)
            expect { KNodeZlibCodec.gunzip(badHcrc) }.toThrow(KNodeSystemException::class)

            val validGz = KNodeZlibCodec.gzip(sample)
            val badMagic = validGz.copyOf().also { it[0] = 0x00 }
            expect { KNodeZlibCodec.gunzip(badMagic) }.toThrow(KNodeSystemException::class)
            val reservedFlag = validGz.copyOf().also { it[3] = 0x20 }
            expect { KNodeZlibCodec.gunzip(reservedFlag) }.toThrow(KNodeSystemException::class)
            val badIsize = validGz.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
            expect { KNodeZlibCodec.gunzip(badIsize) }.toThrow(KNodeSystemException::class)

            // Raw DEFLATE error branches: BTYPE=3 (bits: final=1, btype=11 -> 0x07), stored LEN/NLEN mismatch
            expect { KNodeZlibCodec.inflateRaw(byteArrayOf(0x07)) }.toThrow(KNodeSystemException::class)
            expect { KNodeZlibCodec.inflateRaw(byteArrayOf(0x01, 0x05, 0x00, 0x00, 0x00)) }.toThrow(KNodeSystemException::class)
            expect { KNodeZlibCodec.inflateRaw(byteArrayOf(0x03)) }.toThrow(KNodeSystemException::class) // truncated fixed block

            // Preset dictionary deflate/inflate + Z_NEED_DICT / mismatch / truncation
            val dict = "shared-dictionary-payload-0123456789".encodeToByteArray()
            val dictMsg = "shared-dictionary-payload-0123456789 repeated".encodeToByteArray()
            val dictDeflated = KNodeZlibCodec.deflate(dictMsg, level = 6, dictionary = dict)
            var needDictErr: KNodeSystemException? = null
            try {
                KNodeZlibCodec.inflate(dictDeflated)
            } catch (err: KNodeSystemException) {
                needDictErr = err
            }
            expect(needDictErr?.code).toBe("Z_NEED_DICT")
            expect { KNodeZlibCodec.inflate(dictDeflated, dictionary = "wrong".encodeToByteArray()) }.toThrow(KNodeSystemException::class)
            expect { KNodeZlibCodec.inflate(byteArrayOf(0x78, 0xBB.toByte(), 0, 0, 0, 0), dictionary = dict) }.toThrow(KNodeSystemException::class)
            expect(KNodeZlibCodec.inflate(dictDeflated, dictionary = dict)).toEqual(dictMsg)

            // Multi-member gzip concatenation & CRC/trailer/FEXTRA/FNAME truncation
            val gzPart1 = KNodeZlibCodec.gzip("first-".encodeToByteArray())
            val gzPart2 = KNodeZlibCodec.gzip("second".encodeToByteArray())
            expect(KNodeZlibCodec.gunzip(gzPart1 + gzPart2).decodeToString()).toBe("first-second")
            val badCrc = gzPart1.copyOf().also { it[it.size - 8] = (it[it.size - 8].toInt() xor 1).toByte() }
            expect { KNodeZlibCodec.gunzip(badCrc) }.toThrow(KNodeSystemException::class)
            expect { KNodeZlibCodec.gunzip(gzPart1.copyOf(gzPart1.size - 2)) }.toThrow(KNodeSystemException::class)
            // FEXTRA truncated length / payload & unterminated FNAME
            val truncFextra = byteArrayOf(0x1F, 0x8B.toByte(), 0x08, 0x04, 0, 0, 0, 0, 0, 0, 0x05, 0x00, 1, 2, 3, 4, 5, 6)
            expect { KNodeZlibCodec.gunzip(truncFextra) }.toThrow(KNodeSystemException::class)
            val unterminatedFname = byteArrayOf(0x1F, 0x8B.toByte(), 0x08, 0x08, 0, 0, 0, 0, 0, 0, 'a'.code.toByte(), 'b'.code.toByte(), 0, 0, 0, 0, 0, 0)
            expect { KNodeZlibCodec.gunzip(unterminatedFname) }.toThrow(KNodeSystemException::class)

            // Dynamic Huffman (BTYPE=2) valid block (literal 'A', EOB) + error branches
            // Build minimal BTYPE=2 block using bit writer helper:
            fun packBits(bitsList: List<Pair<Int, Int>>): ByteArray {
                val out = mutableListOf<Byte>()
                var acc = 0
                var count = 0
                for ((v, len) in bitsList) {
                    acc = acc or (v shl count)
                    count += len
                    while (count >= 8) {
                        out.add((acc and 0xFF).toByte())
                        acc = acc ushr 8
                        count -= 8
                    }
                }
                if (count > 0) out.add((acc and 0xFF).toByte())
                return out.toByteArray()
            }
            // Valid dynamic block: HLIT=257 (0), HDIST=1 (0), HCLEN=4 (0 -> order [16,17,18,0]).
            // Code-length 0 has len 1 (code 0), code-length 1 has len 1 (code 1): wait, lengths for [16,17,18,0]: [0,2,2,1] -> len1: code 0->sym 0; len2: code 10->sym17, 11->sym18.
            // Wait: simpler: codeLen lengths for [16,17,18,0,8] -> HCLEN=5 (1), [0,2,2,2,2] -> 4 symbols of len 2: sym 17=00, sym 18=01, sym 0=10, sym 8=11 (all bit-reversed: 00->0, 01->2, 10->1, 11->3? Actually canonical codes len 2: sym 0=00, sym 8=01, sym 17=10, sym 18=11; reversed: sym0=00(0), sym8=10(2), sym17=01(1), sym18=11(3)).
            // Let's use sym 18 to fill 65 zeros (code 11 rev=3, extra 7 bits = 65-11=54) then literal 'A'(65) len 1 (code 10->1), sym 18 for 138 zeros (138-11=127), sym 18 for 53 zeros (53-11=42), EOB(256) len 1 (code 10->1), dist0 len 1 (code 10->1). Wait: lit has 2 symbols of len 1 ('A'=0, EOB=1), dist has 1 symbol of len 1 (0)!
            // Actually code-length lengths for [16,17,18,0,8]: HCLEN=5 (1), lengths [0, 3, 2, 2, 3]? Let's just use [16,17,18,0,8,7,9,6,10,5,11,4,12,3,13,2,14,1]: HCLEN=18 (14), only sym 1=len 2 (code 00->0), sym 17=len 2 (code 10->1), sym 18=len 2 (code 01->2), sym 0=len 2 (code 11->3)!
            // Canonical len-2 codes sorted by symbol: 0->00(0), 1->01(2), 17->10(1), 18->11(3).
            val dynValid = packBits(
                listOf(
                    1 to 1, // BFINAL=1
                    2 to 2, // BTYPE=2 (dynamic)
                    0 to 5, // HLIT=257
                    0 to 5, // HDIST=1
                    14 to 4, // HCLEN=18
                    // 18 code-length code lengths (3 bits each) for CODE_LENGTH_ORDER[0..17]:
                    // [16,17,18,0,8,7,9,6,10,5,11,4,12,3,13,2,14,1]
                    0 to 3, 2 to 3, 2 to 3, 2 to 3,
                    0 to 3, 0 to 3, 0 to 3, 0 to 3, 0 to 3, 0 to 3, 0 to 3, 0 to 3, 0 to 3, 0 to 3, 0 to 3, 0 to 3, 0 to 3,
                    2 to 3, // sym 1 -> len 2
                    // Now 257 lit lengths + 1 dist length = 258:
                    // 65 zeros (sym 18=3, 7-bit extra = 65-11 = 54)
                    3 to 2, 54 to 7,
                    // sym 65 ('A') -> len 1 (sym 1 = 2)
                    2 to 2,
                    // 138 zeros (sym 18=3, extra = 138-11 = 127)
                    3 to 2, 127 to 7,
                    // 10 zeros (sym 17=1, 3-bit extra = 10-3 = 7)
                    1 to 2, 7 to 3,
                    // 42 zeros (sym 18=3, extra = 42-11 = 31)
                    3 to 2, 31 to 7,
                    // sym 256 (EOB) -> len 1 (sym 1 = 2)
                    2 to 2,
                    // 1 dist length (0 -> sym 0 = 0)
                    0 to 2,
                    // Payload: 'A' (lit code 0, 1 bit), EOB (lit code 1, 1 bit)
                    0 to 1, 1 to 1
                )
            )
            expect(KNodeZlibCodec.inflateRaw(dynValid).decodeToString()).toBe("A")

            // Dynamic Huffman error: HLIT > 286 (raw 30 -> 30+257=287)
            expect {
                KNodeZlibCodec.inflateRaw(packBits(listOf(1 to 1, 2 to 2, 30 to 5, 0 to 5, 0 to 4)))
            }.toThrow(KNodeSystemException::class)

            // Dynamic Huffman error: empty code-length tree -> HuffmanTree maxBits==0
            expect {
                KNodeZlibCodec.inflateRaw(packBits(listOf(1 to 1, 2 to 2, 0 to 5, 0 to 5, 0 to 4, 0 to 12)))
            }.toThrow(KNodeSystemException::class)

            // Dynamic Huffman error: code 16 with idx == 0 (codeLen[16]=1 -> code 0)
            expect {
                KNodeZlibCodec.inflateRaw(packBits(listOf(1 to 1, 2 to 2, 0 to 5, 0 to 5, 0 to 4, 1 to 3, 0 to 9, 0 to 1)))
            }.toThrow(KNodeSystemException::class)

            // Dynamic Huffman error: missing EOB (litLengths[256] == 0) using code 18 overflow/exact
            val missingEob = packBits(
                listOf(
                    1 to 1, 2 to 2, 0 to 5, 0 to 5, 14 to 4,
                    0 to 3, 2 to 3, 2 to 3, 2 to 3,
                    0 to 3, 0 to 3, 0 to 3, 0 to 3, 0 to 3, 0 to 3, 0 to 3, 0 to 3, 0 to 3, 0 to 3, 0 to 3, 0 to 3, 0 to 3, 2 to 3,
                    3 to 2, 127 to 7, // 138 zeros
                    3 to 2, 109 to 7 // 120 zeros -> total 258 zeros (EOB len == 0)
                )
            )
            expect { KNodeZlibCodec.inflateRaw(missingEob) }.toThrow(KNodeSystemException::class)
        }
    }
}
