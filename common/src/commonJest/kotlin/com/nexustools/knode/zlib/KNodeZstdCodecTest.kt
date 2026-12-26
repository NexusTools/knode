package com.nexustools.knode.zlib

import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestTestContext
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeZlibConstants
import kotlin.random.Random

private fun buildFormattedDictionary(dictId: UInt, content: ByteArray): ByteArray {
    // Formatted dictionary: magic (4) + dictId (4) + Huf (RLE? no, direct weights 2 symbols) + OF + ML + LL + rep(12) + content
    // Huffman direct weights: 2 symbols ('A'=65, 'B'=66) -> 66 symbols (0..65) + deduced 66:
    // headerByte = 127 + 66 = 193 (0xC1), 33 bytes of nibbles (all 0 except nibble 65 = 1 -> byte 32 low nibble = 1), deduced 66 = 1 -> maxBits = 1.
    val huf = ByteArray(34)
    huf[0] = 193.toByte()
    huf[33] = 0x01 // weight[65] = 1; deduced weight[66] = 1

    // FSE NCount for RLE-like valid FSE table: 2 symbols (0, 1) with equal prob in tableLog=5 (16, 16)
    val fseNorm2 = IntArray(2) { 16 }
    val fseOf = ZstdFse.writeNCount(fseNorm2, 1, 5)
    val fseMl = ZstdFse.writeNCount(fseNorm2, 1, 5)
    val fseLl = ZstdFse.writeNCount(fseNorm2, 1, 5)

    val total = 8 + huf.size + fseOf.size + fseMl.size + fseLl.size + 12 + content.size
    val out = ByteArray(total)
    var pos = 0
    fun putU32(v: UInt) {
        val x = v.toInt()
        out[pos++] = (x and 0xFF).toByte()
        out[pos++] = ((x ushr 8) and 0xFF).toByte()
        out[pos++] = ((x ushr 16) and 0xFF).toByte()
        out[pos++] = ((x ushr 24) and 0xFF).toByte()
    }
    putU32(0xEC30A437u)
    putU32(dictId)
    huf.copyInto(out, pos); pos += huf.size
    fseOf.copyInto(out, pos); pos += fseOf.size
    fseMl.copyInto(out, pos); pos += fseMl.size
    fseLl.copyInto(out, pos); pos += fseLl.size
    putU32(1u)
    putU32(4u)
    putU32(8u)
    content.copyInto(out, pos)
    return out
}

private inline fun JestTestContext.expectZstdError(expectedCode: String, expectedErrno: Int? = null, block: () -> Unit) {
    var caught: KNodeSystemException? = null
    try {
        block()
    } catch (err: KNodeSystemException) {
        caught = err
    }
    expect(caught).toBeNotNull()
    expect(caught!!.code).toBe(expectedCode)
    if (expectedErrno != null) {
        expect(caught.errno).toBe(expectedErrno)
    }
}

@JestSuite("KNodeZstdCodec")
val knodeZstdCodecSuite = jestSuite("KNodeZstdCodec") {
    describe("KNodeZstdCodec") {
        it("computesStandardXxHash64Vectors") {
            expect(KNodeZstdCodec.xxHash64(ByteArray(0))).toBe(0xEF46DB3751D8E999UL)
            expect(KNodeZstdCodec.xxHash64("123456789".encodeToByteArray())).toBe(0x8CB841DB40E6AE83UL)
            val longInput = ByteArray(100) { i -> (i * 7 + 3).toByte() }
            val sliced = KNodeZstdCodec.xxHash64(byteArrayOf(9, 9) + longInput + byteArrayOf(8), offset = 2, length = 100)
            expect(sliced).toBe(KNodeZstdCodec.xxHash64(longInput))
            expectZstdError("ZSTD_error_parameter_outOfBound") {
                KNodeZstdCodec.xxHash64(longInput, offset = -1, length = 10)
            }
        }

        it("compressesAndDecompressesEmptyRleTextRandomAndMultiBlockPayloads") {
            val emptyComp = KNodeZstdCodec.compress(ByteArray(0))
            expect(KNodeZstdCodec.decompress(emptyComp)).toEqual(ByteArray(0))

            val rlePayload = ByteArray(20_000) { 'Z'.code.toByte() }
            val rleComp = KNodeZstdCodec.compress(
                rlePayload,
                params = mapOf(KNodeZlibConstants.ZSTD_c_checksumFlag to 1)
            )
            expect(rleComp.size < 32).toBe(true)
            expect(KNodeZstdCodec.decompress(rleComp)).toEqual(rlePayload)

            val text = buildString {
                repeat(400) { i ->
                    append("line=").append(i).append(";token=knode-zstd-rfc8878-compression-test;payload=0123456789abcdef\n")
                }
            }.encodeToByteArray()
            for (lvl in listOf(1, 3, 5, 9)) {
                val c = KNodeZstdCodec.compress(
                    text,
                    level = lvl,
                    params = mapOf(
                        KNodeZlibConstants.ZSTD_c_checksumFlag to 1,
                        KNodeZlibConstants.ZSTD_c_contentSizeFlag to if (lvl == 3) 0 else 1
                    )
                )
                expect(c.size < text.size).toBe(true)
                expect(KNodeZstdCodec.decompress(c)).toEqual(text)
            }

            // Incompressible random bytes -> Raw_Block fallback
            val rng = Random(42)
            val randomBytes = rng.nextBytes(4096)
            val randomComp = KNodeZstdCodec.compress(randomBytes)
            expect(randomComp.size < randomBytes.size + 32).toBe(true)
            expect(KNodeZstdCodec.decompress(randomComp)).toEqual(randomBytes)

            // Multi-block (> 256 KiB = 2 * 131072 bytes) with mixed compressible and raw sections
            val bigSize = 280_000
            val bigPayload = ByteArray(bigSize) { idx ->
                when {
                    idx < 100_000 -> "ABCD-EFGH-0123-4567-".encodeToByteArray()[idx % 20]
                    idx < 150_000 -> 'Q'.code.toByte()
                    else -> ((idx * 31 + (idx ushr 5)) and 0xFF).toByte()
                }
            }
            val bigComp = KNodeZstdCodec.compress(
                bigPayload,
                params = mapOf(KNodeZlibConstants.ZSTD_c_checksumFlag to 1)
            )
            expect(KNodeZstdCodec.decompress(bigComp)).toEqual(bigPayload)
        }

        it("supportsConcatenatedFramesSkippableFramesAndDictionaries") {
            val part1 = KNodeZstdCodec.compress("first-frame-data ".repeat(50).encodeToByteArray())
            val part2 = KNodeZstdCodec.compress("second-frame-data ".repeat(50).encodeToByteArray())
            // Skippable frame with magic 0x184D2A57 and 5-byte payload
            val skippable = byteArrayOf(
                0x57, 0x2A, 0x4D, 0x18,
                0x05, 0x00, 0x00, 0x00,
                0x11, 0x22, 0x33, 0x44, 0x55
            )
            val combined = part1 + skippable + part2
            val restored = KNodeZstdCodec.decompress(combined)
            expect(restored.decodeToString()).toBe("first-frame-data ".repeat(50) + "second-frame-data ".repeat(50))

            // Raw dictionary
            val rawDict = "shared-dictionary-header-0123456789-prefix-value ".repeat(4).encodeToByteArray()
            val sample = ("shared-dictionary-header-0123456789-prefix-value " + "small-delta").encodeToByteArray()
            val rawDictComp = KNodeZstdCodec.compress(sample, dictionary = rawDict)
            expect(KNodeZstdCodec.decompress(rawDictComp, dictionary = rawDict)).toEqual(sample)

            // Formatted dictionary (0xEC30A437)
            val formattedDict = buildFormattedDictionary(0x12345678u, rawDict)
            val fmtComp = KNodeZstdCodec.compress(
                sample,
                dictionary = formattedDict,
                params = mapOf(KNodeZlibConstants.ZSTD_c_checksumFlag to 1)
            )
            expect(KNodeZstdCodec.decompress(fmtComp, dictionary = formattedDict)).toEqual(sample)

            // Missing or wrong dictionary ID throws ZSTD_error_dictionary_wrong (32)
            expectZstdError("ZSTD_error_dictionary_wrong", 32) {
                KNodeZstdCodec.decompress(fmtComp)
            }
            val wrongDict = buildFormattedDictionary(0x99999999u, rawDict)
            expectZstdError("ZSTD_error_dictionary_wrong", 32) {
                KNodeZstdCodec.decompress(fmtComp, dictionary = wrongDict)
            }
        }

        it("enforcesChecksumWindowLogMaxMaxOutputLengthAndRejectsCorruption") {
            val payload = "checksum-and-corruption-verification-payload-".repeat(40).encodeToByteArray()
            val withChecksum = KNodeZstdCodec.compress(
                payload,
                params = mapOf(
                    KNodeZlibConstants.ZSTD_c_checksumFlag to 1,
                    KNodeZlibConstants.ZSTD_c_windowLog to 14,
                    KNodeZlibConstants.ZSTD_c_contentSizeFlag to 0
                )
            )
            expect(KNodeZstdCodec.decompress(withChecksum)).toEqual(payload)

            // Corrupt trailing checksum byte
            val badChecksum = withChecksum.copyOf().apply {
                this[size - 1] = (this[size - 1].toInt() xor 0xFF).toByte()
            }
            expectZstdError("ZSTD_error_checksum_wrong", 22) {
                KNodeZstdCodec.decompress(badChecksum)
            }

            // ZSTD_d_windowLogMax limit violation
            expectZstdError("ZSTD_error_frameParameter_windowTooLarge", 16) {
                KNodeZstdCodec.decompress(
                    withChecksum,
                    params = mapOf(KNodeZlibConstants.ZSTD_d_windowLogMax to 12)
                )
            }

            // maxOutputLength enforcement
            expectZstdError("ERR_BUFFER_TOO_LARGE") {
                KNodeZstdCodec.decompress(withChecksum, maxOutputLength = 16)
            }

            // Unknown magic prefix
            expectZstdError("ZSTD_error_prefix_unknown", 10) {
                KNodeZstdCodec.decompress(byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05))
            }

            // Reserved frame header bit
            val badReservedFhd = byteArrayOf(
                0x28, 0xB5.toByte(), 0x2F, 0xFD.toByte(),
                0x08, // reserved bit 3 set
                0x00, 0x01, 0x00, 0x00
            )
            expectZstdError("ZSTD_error_frameParameter_unsupported", 14) {
                KNodeZstdCodec.decompress(badReservedFhd)
            }

            // Reserved block type 3
            val badBlockType = byteArrayOf(
                0x28, 0xB5.toByte(), 0x2F, 0xFD.toByte(),
                0x20, 0x00, // single segment, FCS=0
                0x07, 0x00, 0x00 // last=1, blockType=3 (reserved)
            )
            expectZstdError("ZSTD_error_corruption_detected", 20) {
                KNodeZstdCodec.decompress(badBlockType)
            }

            // Corrupt formatted dictionary
            val badDict = byteArrayOf(0x37, 0xA4.toByte(), 0x30, 0xEC.toByte(), 0, 0, 0, 0)
            expectZstdError("ZSTD_error_dictionary_corrupted", 30) {
                KNodeZstdCodec.decompress(withChecksum, dictionary = badDict)
            }
        }

        it("supportsTreelessLiteralsRepeatSequenceTablesAndOverlappingMatches") {
            // Craft a 2-block frame:
            // Block 1: Compressed literals (1-stream Huffman) + 1 sequence (offset=1 overlapping RLE match!)
            // Block 2: Treeless literals (type=3) + Repeat sequence tables (llMode=3, ofMode=3, mlMode=3)
            val block1Literals = byteArrayOf('A'.code.toByte(), 'B'.code.toByte(), 'A'.code.toByte(), 'B'.code.toByte())
            // Weights for 'A'(65)=1, 'B'(66)=1 (2 symbols, maxBits=1): direct 65 weights + deduced 66
            val weights = IntArray(67)
            weights[65] = 1
            weights[66] = 1
            val hufTable = ZstdHuffman.buildTableFromWeights(weights, 1, includeEncoderCodes = true)
            val hufWeightsDesc = ZstdHuffman.encodeWeightsDescription(weights)
            val b1LitStream = ZstdHuffman.encodeStream(block1Literals, 0, block1Literals.size, hufTable)
            val b1LitData = hufWeightsDesc + b1LitStream
            val b1LitHdrVal = 2 or (0 shl 2) or (block1Literals.size shl 4) or (b1LitData.size shl 14)
            val b1LitHdr = byteArrayOf(
                (b1LitHdrVal and 0xFF).toByte(),
                ((b1LitHdrVal ushr 8) and 0xFF).toByte(),
                ((b1LitHdrVal ushr 16) and 0xFF).toByte()
            )
            // Block 1 sequence: litLen=2 ("AB"), matchLen=4, offset=1 -> rawOffset=4 (ofCode=2, extra=0), wait:
            // Overlapping match of offset=1 after "AB" repeats 'B' 4 times -> "ABBBBB" + remaining 2 literals "AB" = "ABBBBBAB"!
            // Actually use RLE sequence tables: llCode=2 (litLen=2), ofCode=2 (rawOffset=4->offset=1), mlCode=1 (ml=4)
            val bw1 = ZstdBackwardBitWriter(16)
            bw1.writeBitsLong(0L, 2) // ofCode=2 extra=0
            // mlCode=1 (0 extra), llCode=2 (0 extra)
            val b1SeqStream = bw1.finishWithSentinel()
            val b1Seq = byteArrayOf(
                0x01, // nbSeq=1
                ((1 shl 6) or (1 shl 4) or (1 shl 2)).toByte(), // LL=RLE, OF=RLE, ML=RLE
                2, 2, 1
            ) + b1SeqStream
            val b1Payload = b1LitHdr + b1LitData + b1Seq

            // Block 2: Treeless literals (litType=3, sizeFormat=0) reusing hufTable, and Repeat sequences (mode=3) reusing RLE tables!
            val block2Literals = byteArrayOf('B'.code.toByte(), 'A'.code.toByte(), 'A'.code.toByte(), 'B'.code.toByte())
            val b2LitStream = ZstdHuffman.encodeStream(block2Literals, 0, block2Literals.size, hufTable)
            val b2LitHdrVal = 3 or (0 shl 2) or (block2Literals.size shl 4) or (b2LitStream.size shl 14)
            val b2LitHdr = byteArrayOf(
                (b2LitHdrVal and 0xFF).toByte(),
                ((b2LitHdrVal ushr 8) and 0xFF).toByte(),
                ((b2LitHdrVal ushr 16) and 0xFF).toByte()
            )
            val bw2 = ZstdBackwardBitWriter(16)
            bw2.writeBitsLong(0L, 2) // ofCode=2 extra=0 -> rawOffset=4 -> offset=1
            val b2SeqStream = bw2.finishWithSentinel()
            val b2Seq = byteArrayOf(
                0x01,
                ((3 shl 6) or (3 shl 4) or (3 shl 2)).toByte() // LL=Repeat, OF=Repeat, ML=Repeat
            ) + b2SeqStream
            val b2Payload = b2LitHdr + b2LitStream + b2Seq

            fun bh(last: Boolean, size: Int): ByteArray {
                val v = (if (last) 1 else 0) or (2 shl 1) or (size shl 3)
                return byteArrayOf((v and 0xFF).toByte(), ((v ushr 8) and 0xFF).toByte(), ((v ushr 16) and 0xFF).toByte())
            }
            val frame = byteArrayOf(0x28, 0xB5.toByte(), 0x2F, 0xFD.toByte(), 0x20, 16) +
                bh(false, b1Payload.size) + b1Payload +
                bh(true, b2Payload.size) + b2Payload

            val decoded = KNodeZstdCodec.decompress(frame).decodeToString()
            expect(decoded).toBe("ABBBBBABBAAAAAAB")
        }
    }
}
