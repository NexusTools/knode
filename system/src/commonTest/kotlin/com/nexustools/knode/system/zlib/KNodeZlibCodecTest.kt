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
}
