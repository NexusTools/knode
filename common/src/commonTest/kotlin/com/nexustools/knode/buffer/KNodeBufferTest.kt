package com.nexustools.knode.buffer

import com.nexustools.knode.exception.KNodeException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KNodeBufferTest {
    @Test
    fun encodingsRoundTripAccurately() {
        val text = "Hello, knode! \uD83D\uDE80"
        val utf8Buf = KNodeBuffer.from(text, KNodeBufferEncoding.UTF8)
        assertEquals(text, utf8Buf.toString(KNodeBufferEncoding.UTF8))
        assertEquals(KNodeBuffer.byteLength(text, KNodeBufferEncoding.UTF8), utf8Buf.length)

        val hexStr = utf8Buf.toString(KNodeBufferEncoding.HEX)
        assertEquals(utf8Buf, KNodeBuffer.from(hexStr, KNodeBufferEncoding.HEX))

        val b64 = utf8Buf.toString(KNodeBufferEncoding.BASE64)
        assertEquals(utf8Buf, KNodeBuffer.from(b64, KNodeBufferEncoding.BASE64))

        val rawB64Url = KNodeBuffer.from(byteArrayOf(0xFB.toByte(), 0xFF.toByte(), 0xBF.toByte(), 0x10))
        val b64Url = rawB64Url.toString(KNodeBufferEncoding.BASE64URL)
        assertFalse(b64Url.contains('='))
        assertFalse(b64Url.contains('+'))
        assertFalse(b64Url.contains('/'))
        assertEquals(rawB64Url, KNodeBuffer.from(b64Url, KNodeBufferEncoding.BASE64URL))

        val utf16 = KNodeBuffer.from("ABC", KNodeBufferEncoding.UTF16LE)
        assertEquals(6, utf16.length)
        assertEquals("410042004300", utf16.toString(KNodeBufferEncoding.HEX))
        assertEquals("ABC", utf16.toString(KNodeBufferEncoding.UTF16LE))

        val latin1 = KNodeBuffer.from("\u00FF\u00E9", KNodeBufferEncoding.LATIN1)
        assertEquals("\u00FF\u00E9", latin1.toString(KNodeBufferEncoding.LATIN1))
        assertEquals("yi", KNodeBuffer.from(byteArrayOf(0xF9.toByte(), 0xE9.toByte())).toString(KNodeBufferEncoding.ASCII))

        assertTrue(KNodeBuffer.isEncoding("utf-8"))
        assertTrue(KNodeBuffer.isEncoding("base64url"))
        assertFalse(KNodeBuffer.isEncoding("ebcdic"))
        assertTrue(KNodeBuffer.isBuffer(utf8Buf))
        assertFalse(KNodeBuffer.isBuffer("not-a-buffer"))
    }

    @Test
    fun numericReadAndWriteMethodsSupportAllLeBeWidths() {
        val buf = KNodeBuffer.alloc(64)

        buf.writeInt8(-42, 0)
        assertEquals(-42, buf.readInt8(0))
        buf.writeUInt8(250, 1)
        assertEquals(250, buf.readUInt8(1))

        buf.writeInt16LE(-12345, 2)
        assertEquals(-12345, buf.readInt16LE(2))
        buf.writeInt16BE(-12345, 4)
        assertEquals(-12345, buf.readInt16BE(4))
        buf.writeUInt16LE(60000, 6)
        assertEquals(60000, buf.readUInt16LE(6))
        buf.writeUInt16BE(60000, 8)
        assertEquals(60000, buf.readUInt16BE(8))

        buf.writeInt32LE(-0x12345678, 10)
        assertEquals(-0x12345678, buf.readInt32LE(10))
        buf.writeInt32BE(-0x12345678, 14)
        assertEquals(-0x12345678, buf.readInt32BE(14))
        buf.writeUInt32LE(0xDEAD_BEEFL, 18)
        assertEquals(0xDEAD_BEEFL, buf.readUInt32LE(18))
        buf.writeUInt32BE(0xDEAD_BEEFL, 22)
        assertEquals(0xDEAD_BEEFL, buf.readUInt32BE(22))

        buf.writeFloatLE(3.5f, 26)
        assertEquals(3.5f, buf.readFloatLE(26))
        buf.writeFloatBE(-7.25f, 30)
        assertEquals(-7.25f, buf.readFloatBE(30))

        buf.writeDoubleLE(123456.789, 34)
        assertEquals(123456.789, buf.readDoubleLE(34))
        buf.writeDoubleBE(-98765.4321, 42)
        assertEquals(-98765.4321, buf.readDoubleBE(42))

        buf.writeBigInt64LE(-0x0102_0304_0506_0708L, 50)
        assertEquals(-0x0102_0304_0506_0708L, buf.readBigInt64LE(50))
        buf.writeBigUInt64BE(0xFEDC_BA98_7654_3210UL, 50)
        assertEquals(0xFEDC_BA98_7654_3210UL, buf.readBigUInt64BE(50))

        val sixByte = KNodeBuffer.alloc(12)
        sixByte.writeIntLE(-0x12_3456_789AL, 0, 6)
        assertEquals(-0x12_3456_789AL, sixByte.readIntLE(0, 6))
        sixByte.writeUIntBE(0xAB_CDEF_0123L, 6, 6)
        assertEquals(0xAB_CDEF_0123L, sixByte.readUIntBE(6, 6))

        assertFailsWith<KNodeException> {
            buf.readInt32LE(62)
        }
    }

    @Test
    fun subarrayCopySearchFillConcatAndSwapWork() {
        val base = KNodeBuffer.from("abcdef")
        val view = base.subarray(1, 5)
        assertEquals("bcde", view.toString())
        view[0] = 'X'.code.toByte()
        assertEquals("aXcdef", base.toString())

        val sliced = base.slice(-2)
        assertEquals("ef", sliced.toString())

        val target = KNodeBuffer.alloc(4)
        val copied = base.copy(target, targetStart = 0, sourceStart = 1, sourceEnd = 5)
        assertEquals(4, copied)
        assertEquals("Xcde", target.toString())

        val combined = KNodeBuffer.concat(listOf(KNodeBuffer.from("hi "), KNodeBuffer.from("there")))
        assertEquals("hi there", combined.toString())
        assertTrue(combined.includes("there"))
        assertEquals(3, combined.indexOf("there"))
        assertEquals(1, KNodeBuffer.from("ababa").indexOf("ba"))
        assertEquals(3, KNodeBuffer.from("ababa").lastIndexOf("ba"))

        val filled = KNodeBuffer.alloc(5, "ab")
        assertEquals("ababa", filled.toString())

        val swap = KNodeBuffer.from(byteArrayOf(0x01, 0x02, 0x03, 0x04))
        swap.swap16()
        assertEquals("02010403", swap.toString(KNodeBufferEncoding.HEX))
        swap.swap32()
        assertEquals("03040102", swap.toString(KNodeBufferEncoding.HEX))

        val swap8 = KNodeBuffer.from(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
        swap8.swap64()
        assertEquals("0807060504030201", swap8.toString(KNodeBufferEncoding.HEX))

        assertFailsWith<KNodeException> {
            KNodeBuffer.from(byteArrayOf(1, 2, 3)).swap16()
        }
        assertTrue(KNodeBuffer.compare(KNodeBuffer.from("abc"), KNodeBuffer.from("abd")) < 0)
    }
}
