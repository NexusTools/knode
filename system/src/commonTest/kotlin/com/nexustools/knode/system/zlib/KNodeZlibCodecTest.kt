package com.nexustools.knode.system.zlib

import com.nexustools.knode.exception.KNodeSystemException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class KNodeZlibCodecTest {
    @Test
    fun crc32AndAdler32MatchStandardVectors() {
        val crcBytes = "123456789".encodeToByteArray()
        assertEquals(0xCBF43926.toInt(), KNodeZlibCodec.crc32(crcBytes))

        val adlerBytes = "Wikipedia".encodeToByteArray()
        assertEquals(0x11E60398, KNodeZlibCodec.adler32(adlerBytes))
    }

    @Test
    fun deflateRawZlibAndGzipRoundTrip() {
        val text = buildString {
            repeat(64) { idx ->
                append("knode zlib line ").append(idx).append(" repeated payload abcdef0123456789\n")
            }
        }
        val payload = text.encodeToByteArray()

        val rawDeflated = KNodeZlibCodec.deflateRaw(payload, level = 6)
        assertTrue(rawDeflated.size < payload.size)
        assertContentEquals(payload, KNodeZlibCodec.inflateRaw(rawDeflated))

        val storedDeflated = KNodeZlibCodec.deflateRaw(payload, level = 0)
        assertContentEquals(payload, KNodeZlibCodec.inflateRaw(storedDeflated))

        val zlibCompressed = KNodeZlibCodec.deflate(payload, level = -1)
        assertContentEquals(payload, KNodeZlibCodec.inflate(zlibCompressed))

        val gzipCompressed = KNodeZlibCodec.gzip(payload, level = 9)
        assertEquals(0x1F.toByte(), gzipCompressed[0])
        assertEquals(0x8B.toByte(), gzipCompressed[1])
        assertContentEquals(payload, KNodeZlibCodec.gunzip(gzipCompressed))
    }

    @Test
    fun inflateRejectsCorruptAdlerAndTruncatedStreams() {
        val compressed = KNodeZlibCodec.deflate("hello knode zlib".encodeToByteArray())
        val corrupted = compressed.copyOf()
        corrupted[corrupted.size - 1] = (corrupted[corrupted.size - 1].toInt() xor 0xFF).toByte()
        assertFailsWith<KNodeSystemException> {
            KNodeZlibCodec.inflate(corrupted)
        }
        assertFailsWith<KNodeSystemException> {
            KNodeZlibCodec.gunzip(byteArrayOf(0x1F, 0x8B.toByte(), 0x08))
        }
    }

    @Test
    fun compressDecompressFormatsSlicesAndErrorPathsWork() {
        val sample = "abc123abc123abc123".encodeToByteArray()
        for (fmt in KNodeZlibFormat.entries) {
            val comp = KNodeZlibCodec.compress(sample, fmt, level = 4)
            assertContentEquals(sample, KNodeZlibCodec.decompress(comp, fmt))
            val emptyComp = KNodeZlibCodec.compress(ByteArray(0), fmt, level = 1)
            assertContentEquals(ByteArray(0), KNodeZlibCodec.decompress(emptyComp, fmt))
        }

        // Multi-block stored (> 65535 bytes)
        val large = ByteArray(70000) { i -> (i and 0xFF).toByte() }
        assertContentEquals(large, KNodeZlibCodec.inflate(KNodeZlibCodec.deflate(large, level = 0)))

        // Partial slice crc32 & adler32 + out-of-range errors
        val slicedCrc = KNodeZlibCodec.crc32("xx123456789yy".encodeToByteArray(), offset = 2, length = 9)
        assertEquals(0xCBF43926.toInt(), slicedCrc)
        assertFailsWith<KNodeSystemException> { KNodeZlibCodec.crc32(sample, offset = -1, length = 1) }
        assertFailsWith<KNodeSystemException> { KNodeZlibCodec.adler32(sample, offset = 0, length = sample.size + 1) }

        // Zlib header error branches
        assertFailsWith<KNodeSystemException> { KNodeZlibCodec.inflate(byteArrayOf(1, 2, 3)) }
        assertFailsWith<KNodeSystemException> { KNodeZlibCodec.inflate(byteArrayOf(0x78, 0x00, 0, 0, 0, 0)) } // bad FCHECK
        assertFailsWith<KNodeSystemException> { KNodeZlibCodec.inflate(byteArrayOf(0x79, 0x09, 0, 0, 0, 0)) } // CM=9 (7909 % 31 == 0)
        assertFailsWith<KNodeSystemException> { KNodeZlibCodec.inflate(byteArrayOf(0x88.toByte(), 0x16, 0, 0, 0, 0)) } // CINFO=8 (8816 % 31 == 0)
        assertFailsWith<KNodeSystemException> { KNodeZlibCodec.inflate(byteArrayOf(0x78, 0xBB.toByte(), 0, 0, 0, 0)) } // FDICT set (78BB % 31 == 0)

        // Gzip with FEXTRA + FNAME + FCOMMENT + FHCRC
        val raw = KNodeZlibCodec.deflateRaw(sample)
        val headerWithFlags = buildGzipWithOptionalHeaders(sample, raw, corruptHcrc = false)
        assertContentEquals(sample, KNodeZlibCodec.gunzip(headerWithFlags))
        val badHcrc = buildGzipWithOptionalHeaders(sample, raw, corruptHcrc = true)
        assertFailsWith<KNodeSystemException> { KNodeZlibCodec.gunzip(badHcrc) }

        val validGz = KNodeZlibCodec.gzip(sample)
        val badMagic = validGz.copyOf().also { it[0] = 0x00 }
        assertFailsWith<KNodeSystemException> { KNodeZlibCodec.gunzip(badMagic) }
        val reservedFlag = validGz.copyOf().also { it[3] = 0x20 }
        assertFailsWith<KNodeSystemException> { KNodeZlibCodec.gunzip(reservedFlag) }
        val badIsize = validGz.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertFailsWith<KNodeSystemException> { KNodeZlibCodec.gunzip(badIsize) }

        // Raw DEFLATE error branches: BTYPE=3 (bits: final=1, btype=11 -> 0x07), stored LEN/NLEN mismatch
        assertFailsWith<KNodeSystemException> { KNodeZlibCodec.inflateRaw(byteArrayOf(0x07)) }
        assertFailsWith<KNodeSystemException> { KNodeZlibCodec.inflateRaw(byteArrayOf(0x01, 0x05, 0x00, 0x00, 0x00)) }
        assertFailsWith<KNodeSystemException> { KNodeZlibCodec.inflateRaw(byteArrayOf(0x03)) } // truncated fixed block
    }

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
}
