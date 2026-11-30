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
        assertFailsWith<KNodeException> {
            KNodeBuffer.from(byteArrayOf(1, 2, 3, 4, 5)).swap32()
        }
        assertFailsWith<KNodeException> {
            KNodeBuffer.from(byteArrayOf(1, 2, 3, 4, 5, 6, 7)).swap64()
        }
        assertTrue(KNodeBuffer.compare(KNodeBuffer.from("abc"), KNodeBuffer.from("abd")) < 0)
    }

    @Test
    fun allocationsWrappersBoundsAndEncodingBranchesAreCovered() {
        assertEquals(0, KNodeBuffer.EMPTY.length)
        assertEquals(0, KNodeBuffer.alloc(0).length)
        assertEquals("070707", KNodeBuffer.alloc(3, 0x07.toByte()).toString(KNodeBufferEncoding.HEX))
        assertEquals("fffe", KNodeBuffer.alloc(2, KNodeBuffer.from(listOf(0xFF, 0xFE))).toString(KNodeBufferEncoding.HEX))
        assertEquals("0000", KNodeBuffer.alloc(2, "").toString(KNodeBufferEncoding.HEX))

        val unsafe = KNodeBuffer.allocUnsafe(4)
        assertEquals(4, unsafe.length)
        val unsafeSlow = KNodeBuffer.allocUnsafeSlow(4)
        assertEquals(4, unsafeSlow.length)

        assertFailsWith<KNodeException> { KNodeBuffer.alloc(-1) }
        assertFailsWith<KNodeException> { KNodeBuffer.allocUnsafe(-2) }
        assertFailsWith<KNodeException> { KNodeBuffer.concat(emptyList(), totalLength = -1) }

        val copiedBuf = KNodeBuffer.from(KNodeBuffer.from("xyz"))
        assertEquals("xyz", copiedBuf.toString())
        assertEquals(KNodeBuffer.EMPTY, KNodeBuffer.from(ByteArray(0)))
        assertEquals(KNodeBuffer.EMPTY, KNodeBuffer.from(emptyList<Int>()))
        assertEquals(KNodeBuffer.EMPTY, KNodeBuffer.from(KNodeBuffer.EMPTY))
        assertEquals(KNodeBuffer.EMPTY, KNodeBuffer.concat(emptyList()))
        assertEquals(3, KNodeBuffer.concat(emptyList(), totalLength = 3).length)
        assertEquals(
            "ab",
            KNodeBuffer.concat(listOf(KNodeBuffer.from("abc"), KNodeBuffer.from("def")), totalLength = 2).toString()
        )

        val backing = byteArrayOf(10, 20, 30, 40, 50)
        val wrapped = KNodeBuffer.wrap(backing, 1, 3)
        assertEquals(1, wrapped.byteOffset)
        assertEquals(3, wrapped.length)
        assertEquals(20.toByte(), wrapped[0])
        wrapped[1] = 99
        assertEquals(99.toByte(), backing[2])
        assertEquals(wrapped, KNodeBuffer.wrap(backing, 1, 3))
        assertEquals(wrapped.hashCode(), KNodeBuffer.wrap(backing, 1, 3).hashCode())
        assertFalse(wrapped.equals("not-a-buffer"))
        assertTrue(wrapped.equals(wrapped))
        assertEquals(listOf<Byte>(20, 99, 40), wrapped.toByteArray().toList())
        assertEquals(0, KNodeBuffer.EMPTY.toByteArray().size)

        assertFailsWith<KNodeException> { KNodeBuffer.wrap(backing, -1, 2) }
        assertFailsWith<KNodeException> { KNodeBuffer.wrap(backing, 0, -1) }
        assertFailsWith<KNodeException> { KNodeBuffer.wrap(backing, 3, 5) }
        assertFailsWith<KNodeException> { wrapped[3] }
        assertFailsWith<KNodeException> { wrapped[-1] = 0 }

        assertEquals(KNodeBufferEncoding.UTF8, KNodeBufferEncoding.parse("UTF-8"))
        assertEquals(KNodeBufferEncoding.LATIN1, KNodeBufferEncoding.parse("binary"))
        assertEquals(KNodeBufferEncoding.UTF16LE, KNodeBufferEncoding.parse("ucs-2"))
        assertEquals(KNodeBufferEncoding.ASCII, KNodeBufferEncoding.parse("ascii"))
        assertEquals(KNodeBufferEncoding.HEX, KNodeBufferEncoding.parse("hex"))
        assertEquals(KNodeBufferEncoding.BASE64, KNodeBufferEncoding.parse("base64"))
        assertEquals(KNodeBufferEncoding.BASE64URL, KNodeBufferEncoding.parse("base64url"))
        assertFailsWith<KNodeException> { KNodeBufferEncoding.parse("unknown-enc") }

        assertEquals(3, KNodeBuffer.byteLength("abc", KNodeBufferEncoding.ASCII))
        assertEquals(3, KNodeBuffer.byteLength("abc", KNodeBufferEncoding.LATIN1))
        assertEquals(6, KNodeBuffer.byteLength("abc", KNodeBufferEncoding.UTF16LE))
        assertEquals(2, KNodeBuffer.byteLength("dead", KNodeBufferEncoding.HEX))
        assertEquals(2, KNodeBuffer.byteLength("QUI=", KNodeBufferEncoding.BASE64))
        assertEquals(1, KNodeBuffer.byteLength("QQ", KNodeBufferEncoding.BASE64URL))
        assertEquals(3, KNodeBuffer.byteLength(copiedBuf))
        assertEquals("", KNodeBuffer.from("A", KNodeBufferEncoding.BASE64).toString(KNodeBufferEncoding.HEX))
        assertEquals(byteArrayOf(0x41, 0x42).toList(), KNodeBuffer.from("QUI", KNodeBufferEncoding.BASE64).toByteArray().toList())
    }

    @Test
    fun writeSearchCompareAndAllIntegerBoundsAreValidated() {
        val w = KNodeBuffer.alloc(16)
        assertEquals(0, w.write("", 0))
        assertEquals(0, w.write("abc", 16))
        // Multi-byte UTF-8 truncation at surrogate pair boundary (4-byte rocket cannot fit in 3 bytes)
        assertEquals(1, w.write("a\uD83D\uDE80", 0, 3, KNodeBufferEncoding.UTF8))
        assertEquals('a'.code.toByte(), w[0])
        assertEquals(4, w.write("ab\u00E9", 0, 4, KNodeBufferEncoding.UTF8)) // 1 + 1 + 2 = 4 bytes
        assertEquals(2, w.write("ab\u00E9", 0, 3, KNodeBufferEncoding.UTF8)) // 2-byte 'é' does not fit in 1 remaining byte
        assertEquals(2, w.write("\u00FF\u0100", 0, 2, KNodeBufferEncoding.LATIN1))
        assertEquals(2, w.write("xy", 0, 2, KNodeBufferEncoding.ASCII))
        assertEquals(4, w.write("AB", 0, 5, KNodeBufferEncoding.UTF16LE))
        assertEquals(2, w.write("cafe", 0, 2, KNodeBufferEncoding.HEX))
        assertEquals(2, w.write("QUI=", 0, 2, KNodeBufferEncoding.BASE64))
        assertEquals(2, w.write("QUI", 0, 2, KNodeBufferEncoding.BASE64URL))
        assertFailsWith<KNodeException> { w.write("x", -1) }
        assertFailsWith<KNodeException> { w.write("x", 0, -1) }

        val hay = KNodeBuffer.from("abcabc")
        assertEquals(0, hay.indexOf('a'.code.toByte()))
        assertEquals(3, hay.indexOf('a'.code, 1))
        assertEquals(-1, hay.indexOf('z'.code))
        assertEquals(0, hay.indexOf(KNodeBuffer.EMPTY))
        assertEquals(2, hay.indexOf("", 2))
        assertEquals(-1, hay.indexOf("abcdefg"))
        assertTrue(hay.includes('b'.code.toByte()))
        assertTrue(hay.includes('b'.code))
        assertTrue(hay.includes(KNodeBuffer.from("ca")))
        assertEquals(3, hay.lastIndexOf('a'.code.toByte()))
        assertEquals(0, hay.lastIndexOf('a'.code, 2))
        assertEquals(-1, hay.lastIndexOf('z'.code))
        assertEquals(-1, KNodeBuffer.EMPTY.lastIndexOf('a'.code.toByte()))
        assertEquals(2, hay.lastIndexOf(KNodeBuffer.EMPTY, 2))
        assertEquals(-1, hay.lastIndexOf("z", -100))
        assertEquals(3, hay.lastIndexOf(KNodeBuffer.from("abc")))

        assertFailsWith<KNodeException> { hay.copy(KNodeBuffer.alloc(2), targetStart = -1) }
        assertEquals(0, hay.copy(KNodeBuffer.alloc(2), sourceStart = 10))
        assertFailsWith<KNodeException> { hay.fill(1, offset = -1) }
        assertFailsWith<KNodeException> { hay.compare(hay, sourceStart = -1) }
        assertTrue(hay.compare(KNodeBuffer.from("abc"), sourceStart = 0, sourceEnd = 3) == 0)
        assertTrue(KNodeBuffer.from("ab").compare(KNodeBuffer.from("abc")) < 0)
        assertTrue(KNodeBuffer.from("abc").compare(KNodeBuffer.from("ab")) > 0)

        val num = KNodeBuffer.alloc(16)
        num.writeIntLE(-500L, 0, 2)
        assertEquals(-500L, num.readInt(0, 2, KNodeByteOrder.LITTLE_ENDIAN))
        num.writeIntBE(500L, 2, 2)
        assertEquals(500L, num.readUInt(2, 2, KNodeByteOrder.BIG_ENDIAN))
        num.writeUIntLE(123456L, 4, 3)
        assertEquals(123456L, num.readUIntLE(4, 3))
        num.writeBigInt64BE(-999999999999L, 8)
        assertEquals(-999999999999L, num.readBigInt64BE(8))
        assertEquals(-999999999999L, num.readInt(8, 8, KNodeByteOrder.BIG_ENDIAN))
        num.writeBigUInt64LE(0x0102_0304_0506_0708UL, 8)
        assertEquals(0x0102_0304_0506_0708UL, num.readBigUInt64LE(8))

        assertFailsWith<KNodeException> { num.writeInt8(128, 0) }
        assertFailsWith<KNodeException> { num.writeUInt8(-1, 0) }
        assertFailsWith<KNodeException> { num.writeInt16LE(40000, 0) }
        assertFailsWith<KNodeException> { num.writeUInt16BE(70000, 0) }
        assertFailsWith<KNodeException> { num.writeUInt32LE(-1L, 0) }
        assertFailsWith<KNodeException> { num.readIntLE(0, 7) }
        assertFailsWith<KNodeException> { num.writeUIntBE(256L, 0, 1) }
        assertEquals("", num.toString(KNodeBufferEncoding.UTF8, start = 5, end = 5))
    }

    @Test
    fun variableWidthIntegersSurrogatesAndEdgeCasesAreCovered() {
        val buf = KNodeBuffer.alloc(16)
        for (byteLen in 1..6) {
            buf.fill(0)
            val negVal = -(1L shl (byteLen * 8 - 2))
            buf.writeIntLE(negVal, 0, byteLen)
            assertEquals(negVal, buf.readIntLE(0, byteLen))
            buf.writeIntBE(negVal, 8, byteLen)
            assertEquals(negVal, buf.readIntBE(8, byteLen))

            val posVal = (1L shl (byteLen * 8 - 1)) - 1L
            buf.writeUIntLE(posVal, 0, byteLen)
            assertEquals(posVal, buf.readUIntLE(0, byteLen))
            buf.writeUIntBE(posVal, 8, byteLen)
            assertEquals(posVal, buf.readUIntBE(8, byteLen))
        }
        assertFailsWith<KNodeException> { buf.writeInt8(-129, 0) }
        assertFailsWith<KNodeException> { buf.writeInt16LE(-32769, 0) }
        assertFailsWith<KNodeException> { buf.writeInt16BE(32768, 0) }
        assertFailsWith<KNodeException> { buf.writeUInt16LE(-1, 0) }
        assertFailsWith<KNodeException> { buf.writeUInt32BE(0x1_0000_0000L, 0) }
        assertFailsWith<KNodeException> { buf.writeIntLE(128L, 0, 1) }
        assertFailsWith<KNodeException> { buf.writeIntBE(-129L, 0, 1) }
        assertFailsWith<KNodeException> { buf.writeUIntLE(-1L, 0, 1) }
        assertFailsWith<KNodeException> { buf.readInt(0, 0, KNodeByteOrder.LITTLE_ENDIAN) }
        assertFailsWith<KNodeException> { buf.readUInt(0, 7, KNodeByteOrder.BIG_ENDIAN) }

        // Special float/double bit patterns
        buf.writeFloatLE(Float.NaN, 0)
        assertTrue(buf.readFloatLE(0).isNaN())
        buf.writeFloatBE(Float.NEGATIVE_INFINITY, 4)
        assertEquals(Float.NEGATIVE_INFINITY, buf.readFloatBE(4))
        buf.writeDoubleLE(-0.0, 8)
        assertEquals((-0.0).toRawBits(), buf.readDoubleLE(8).toRawBits())

        // Lone surrogate -> U+FFFD (EF BF BD), 3-byte char, and full 4-byte surrogate pair
        val utfBuf = KNodeBuffer.alloc(16)
        assertEquals(3, utfBuf.write("\uD800", 0, 3, KNodeBufferEncoding.UTF8))
        assertEquals("efbfbd", utfBuf.toString(KNodeBufferEncoding.HEX, 0, 3))
        assertEquals(3, utfBuf.write("\u20AC", 0, 3, KNodeBufferEncoding.UTF8))
        assertEquals("\u20AC", utfBuf.toString(KNodeBufferEncoding.UTF8, 0, 3))
        assertEquals(4, utfBuf.write("\uD83D\uDE80", 0, 4, KNodeBufferEncoding.UTF8))
        assertEquals("\uD83D\uDE80", utfBuf.toString(KNodeBufferEncoding.UTF8, 0, 4))

        // Odd byte count UTF16LE, invalid hex char, base64 rem==3, fill end <= offset, empty pattern
        assertEquals("A", KNodeBuffer.from(byteArrayOf(0x41, 0x00, 0x42)).toString(KNodeBufferEncoding.UTF16LE))
        assertEquals("ab", KNodeBuffer.from("6162zz", KNodeBufferEncoding.HEX).toString())
        assertEquals("AB", KNodeBuffer.from("QUI=", KNodeBufferEncoding.BASE64).toString())
        assertEquals(
            "41420000",
            KNodeBuffer.concat(listOf(KNodeBuffer.from("AB")), totalLength = 4).toString(KNodeBufferEncoding.HEX)
        )
        assertEquals(KNodeBuffer.EMPTY, KNodeBuffer.concat(listOf(KNodeBuffer.from("AB")), totalLength = 0))

        val f = KNodeBuffer.from("abcd")
        f.fill("xy", offset = 3, end = 1) // end <= offset -> no-op
        assertEquals("abcd", f.toString())
        f.fill(KNodeBuffer.EMPTY, offset = 1, end = 3) // empty pattern -> zeroes range
        assertEquals("61000064", f.toString(KNodeBufferEncoding.HEX))

        assertEquals(1, KNodeBuffer.from("abc").indexOf("b", byteOffset = -5))
        assertEquals(-1, KNodeBuffer.from("abc").indexOf("b", byteOffset = 10))
        assertEquals(0, KNodeBuffer.EMPTY.indexOf(""))
        assertEquals(-1, KNodeBuffer.from("ab").lastIndexOf("abcd"))
        assertEquals(-1, KNodeBuffer.from("ab").lastIndexOf("", byteOffset = -5))
    }
}
