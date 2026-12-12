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
        }
    }
}
