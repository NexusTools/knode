@file:OptIn(KNodeInternalNativeSpi::class)

package com.nexustools.knode.buffer

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeInternalNativeSpi

@JestSuite("KNodeBuffer")
val knodeBufferSuite = jestSuite("KNodeBuffer") {
    describe("KNodeBuffer") {
        it("encodingsRoundTripAccurately") {
            val text = "Hello, knode! \uD83D\uDE80"
            val utf8Buf = KNodeBuffer.from(text, KNodeBufferEncoding.UTF8)
            expect(utf8Buf.toString(KNodeBufferEncoding.UTF8)).toBe(text)
            expect(utf8Buf.length).toBe(KNodeBuffer.byteLength(text, KNodeBufferEncoding.UTF8))

            val hexStr = utf8Buf.toString(KNodeBufferEncoding.HEX)
            expect(KNodeBuffer.from(hexStr, KNodeBufferEncoding.HEX)).toEqual(utf8Buf)

            val b64 = utf8Buf.toString(KNodeBufferEncoding.BASE64)
            expect(KNodeBuffer.from(b64, KNodeBufferEncoding.BASE64)).toEqual(utf8Buf)

            val rawB64Url = KNodeBuffer.from(byteArrayOf(0xFB.toByte(), 0xFF.toByte(), 0xBF.toByte(), 0x10))
            val b64Url = rawB64Url.toString(KNodeBufferEncoding.BASE64URL)
            expect(b64Url.contains('=')).toBe(false)
            expect(b64Url.contains('+')).toBe(false)
            expect(b64Url.contains('/')).toBe(false)
            expect(KNodeBuffer.from(b64Url, KNodeBufferEncoding.BASE64URL)).toEqual(rawB64Url)

            val utf16 = KNodeBuffer.from("ABC", KNodeBufferEncoding.UTF16LE)
            expect(utf16.length).toBe(6)
            expect(utf16.toString(KNodeBufferEncoding.HEX)).toBe("410042004300")
            expect(utf16.toString(KNodeBufferEncoding.UTF16LE)).toBe("ABC")

            val latin1 = KNodeBuffer.from("\u00FF\u00E9", KNodeBufferEncoding.LATIN1)
            expect(latin1.toString(KNodeBufferEncoding.LATIN1)).toBe("\u00FF\u00E9")
            expect(KNodeBuffer.from(byteArrayOf(0xF9.toByte(), 0xE9.toByte())).toString(KNodeBufferEncoding.ASCII)).toBe("yi")

            expect(KNodeBuffer.isEncoding("utf-8")).toBe(true)
            expect(KNodeBuffer.isEncoding("base64url")).toBe(true)
            expect(KNodeBuffer.isEncoding("ebcdic")).toBe(false)
            expect(KNodeBuffer.isBuffer(utf8Buf)).toBe(true)
            expect(KNodeBuffer.isBuffer("not-a-buffer")).toBe(false)
        }

        it("numericReadAndWriteMethodsSupportAllLeBeWidths") {
            val buf = KNodeBuffer.alloc(64)

            buf.writeInt8(-42, 0)
            expect(buf.readInt8(0)).toBe(-42)
            buf.writeUInt8(250, 1)
            expect(buf.readUInt8(1)).toBe(250)

            buf.writeInt16LE(-12345, 2)
            expect(buf.readInt16LE(2)).toBe(-12345)
            buf.writeInt16BE(-12345, 4)
            expect(buf.readInt16BE(4)).toBe(-12345)
            buf.writeUInt16LE(60000, 6)
            expect(buf.readUInt16LE(6)).toBe(60000)
            buf.writeUInt16BE(60000, 8)
            expect(buf.readUInt16BE(8)).toBe(60000)

            buf.writeInt32LE(-0x12345678, 10)
            expect(buf.readInt32LE(10)).toBe(-0x12345678)
            buf.writeInt32BE(-0x12345678, 14)
            expect(buf.readInt32BE(14)).toBe(-0x12345678)
            buf.writeUInt32LE(0xDEAD_BEEFL, 18)
            expect(buf.readUInt32LE(18)).toBe(0xDEAD_BEEFL)
            buf.writeUInt32BE(0xDEAD_BEEFL, 22)
            expect(buf.readUInt32BE(22)).toBe(0xDEAD_BEEFL)

            buf.writeFloatLE(3.5f, 26)
            expect(buf.readFloatLE(26)).toBe(3.5f)
            buf.writeFloatBE(-7.25f, 30)
            expect(buf.readFloatBE(30)).toBe(-7.25f)

            buf.writeDoubleLE(123456.789, 34)
            expect(buf.readDoubleLE(34)).toBe(123456.789)
            buf.writeDoubleBE(-98765.4321, 42)
            expect(buf.readDoubleBE(42)).toBe(-98765.4321)

            buf.writeBigInt64LE(-0x0102_0304_0506_0708L, 50)
            expect(buf.readBigInt64LE(50)).toBe(-0x0102_0304_0506_0708L)
            buf.writeBigUInt64BE(0xFEDC_BA98_7654_3210UL, 50)
            expect(buf.readBigUInt64BE(50)).toBe(0xFEDC_BA98_7654_3210UL)

            val sixByte = KNodeBuffer.alloc(12)
            sixByte.writeIntLE(-0x12_3456_789AL, 0, 6)
            expect(sixByte.readIntLE(0, 6)).toBe(-0x12_3456_789AL)
            sixByte.writeUIntBE(0xAB_CDEF_0123L, 6, 6)
            expect(sixByte.readUIntBE(6, 6)).toBe(0xAB_CDEF_0123L)

            expect {
                buf.readInt32LE(62)
            }.toThrow(KNodeException::class)
        }

        it("subarrayCopySearchFillConcatAndSwapWork") {
            val base = KNodeBuffer.from("abcdef")
            val view = base.subarray(1, 5)
            expect(view.toString()).toBe("bcde")
            view[0] = 'X'.code.toByte()
            expect(base.toString()).toBe("aXcdef")

            val sliced = base.slice(-2)
            expect(sliced.toString()).toBe("ef")

            val target = KNodeBuffer.alloc(4)
            val copied = base.copy(target, targetStart = 0, sourceStart = 1, sourceEnd = 5)
            expect(copied).toBe(4)
            expect(target.toString()).toBe("Xcde")

            val combined = KNodeBuffer.concat(listOf(KNodeBuffer.from("hi "), KNodeBuffer.from("there")))
            expect(combined.toString()).toBe("hi there")
            expect(combined.includes("there")).toBe(true)
            expect(combined.indexOf("there")).toBe(3)
            expect(KNodeBuffer.from("ababa").indexOf("ba")).toBe(1)
            expect(KNodeBuffer.from("ababa").lastIndexOf("ba")).toBe(3)

            val filled = KNodeBuffer.alloc(5, "ab")
            expect(filled.toString()).toBe("ababa")

            val swap = KNodeBuffer.from(byteArrayOf(0x01, 0x02, 0x03, 0x04))
            swap.swap16()
            expect(swap.toString(KNodeBufferEncoding.HEX)).toBe("02010403")
            swap.swap32()
            expect(swap.toString(KNodeBufferEncoding.HEX)).toBe("03040102")

            val swap8 = KNodeBuffer.from(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
            swap8.swap64()
            expect(swap8.toString(KNodeBufferEncoding.HEX)).toBe("0807060504030201")

            expect {
                KNodeBuffer.from(byteArrayOf(1, 2, 3)).swap16()
            }.toThrow(KNodeException::class)
            expect {
                KNodeBuffer.from(byteArrayOf(1, 2, 3, 4, 5)).swap32()
            }.toThrow(KNodeException::class)
            expect {
                KNodeBuffer.from(byteArrayOf(1, 2, 3, 4, 5, 6, 7)).swap64()
            }.toThrow(KNodeException::class)
            expect(KNodeBuffer.compare(KNodeBuffer.from("abc"), KNodeBuffer.from("abd"))).toBeLessThan(0)
        }

        it("allocationsWrappersBoundsAndEncodingBranchesAreCovered") {
            expect(KNodeBuffer.EMPTY.length).toBe(0)
            expect(KNodeBuffer.alloc(0).length).toBe(0)
            expect(KNodeBuffer.alloc(3, 0x07.toByte()).toString(KNodeBufferEncoding.HEX)).toBe("070707")
            expect(KNodeBuffer.alloc(2, KNodeBuffer.from(listOf(0xFF, 0xFE))).toString(KNodeBufferEncoding.HEX)).toBe("fffe")
            expect(KNodeBuffer.alloc(2, "").toString(KNodeBufferEncoding.HEX)).toBe("0000")

            val unsafe = KNodeBuffer.allocUnsafe(4)
            expect(unsafe.length).toBe(4)
            val unsafeSlow = KNodeBuffer.allocUnsafeSlow(4)
            expect(unsafeSlow.length).toBe(4)

            expect { KNodeBuffer.alloc(-1) }.toThrow(KNodeException::class)
            expect { KNodeBuffer.allocUnsafe(-2) }.toThrow(KNodeException::class)
            expect { KNodeBuffer.concat(emptyList(), totalLength = -1) }.toThrow(KNodeException::class)

            val copiedBuf = KNodeBuffer.from(KNodeBuffer.from("xyz"))
            expect(copiedBuf.toString()).toBe("xyz")
            expect(KNodeBuffer.from(ByteArray(0))).toEqual(KNodeBuffer.EMPTY)
            expect(KNodeBuffer.from(emptyList<Int>())).toEqual(KNodeBuffer.EMPTY)
            expect(KNodeBuffer.from(KNodeBuffer.EMPTY)).toEqual(KNodeBuffer.EMPTY)
            expect(KNodeBuffer.concat(emptyList())).toEqual(KNodeBuffer.EMPTY)
            expect(KNodeBuffer.concat(emptyList(), totalLength = 3).length).toBe(3)
            expect(
                KNodeBuffer.concat(listOf(KNodeBuffer.from("abc"), KNodeBuffer.from("def")), totalLength = 2).toString()
            ).toBe("ab")

            val backing = byteArrayOf(10, 20, 30, 40, 50)
            val wrapped = KNodeBuffer.wrap(backing, 1, 3)
            expect(wrapped.byteOffset).toBe(1)
            expect(wrapped.length).toBe(3)
            expect(wrapped[0]).toBe(20.toByte())
            wrapped[1] = 99
            expect(backing[2]).toBe(99.toByte())
            expect(KNodeBuffer.wrap(backing, 1, 3)).toEqual(wrapped)
            expect(KNodeBuffer.wrap(backing, 1, 3).hashCode()).toBe(wrapped.hashCode())
            expect(wrapped.equals("not-a-buffer")).toBe(false)
            expect(wrapped.equals(wrapped)).toBe(true)
            expect(wrapped.toByteArray().toList()).toEqual(listOf<Byte>(20, 99, 40))
            expect(KNodeBuffer.EMPTY.toByteArray().size).toBe(0)

            expect { KNodeBuffer.wrap(backing, -1, 2) }.toThrow(KNodeException::class)
            expect { KNodeBuffer.wrap(backing, 0, -1) }.toThrow(KNodeException::class)
            expect { KNodeBuffer.wrap(backing, 3, 5) }.toThrow(KNodeException::class)
            expect { wrapped[3] }.toThrow(KNodeException::class)
            expect { wrapped[-1] = 0 }.toThrow(KNodeException::class)

            expect(KNodeBufferEncoding.parse("UTF-8")).toBe(KNodeBufferEncoding.UTF8)
            expect(KNodeBufferEncoding.parse("binary")).toBe(KNodeBufferEncoding.LATIN1)
            expect(KNodeBufferEncoding.parse("ucs-2")).toBe(KNodeBufferEncoding.UTF16LE)
            expect(KNodeBufferEncoding.parse("ascii")).toBe(KNodeBufferEncoding.ASCII)
            expect(KNodeBufferEncoding.parse("hex")).toBe(KNodeBufferEncoding.HEX)
            expect(KNodeBufferEncoding.parse("base64")).toBe(KNodeBufferEncoding.BASE64)
            expect(KNodeBufferEncoding.parse("base64url")).toBe(KNodeBufferEncoding.BASE64URL)
            expect { KNodeBufferEncoding.parse("unknown-enc") }.toThrow(KNodeException::class)

            expect(KNodeBuffer.byteLength("abc", KNodeBufferEncoding.ASCII)).toBe(3)
            expect(KNodeBuffer.byteLength("abc", KNodeBufferEncoding.LATIN1)).toBe(3)
            expect(KNodeBuffer.byteLength("abc", KNodeBufferEncoding.UTF16LE)).toBe(6)
            expect(KNodeBuffer.byteLength("dead", KNodeBufferEncoding.HEX)).toBe(2)
            expect(KNodeBuffer.byteLength("QUI=", KNodeBufferEncoding.BASE64)).toBe(2)
            expect(KNodeBuffer.byteLength("QQ", KNodeBufferEncoding.BASE64URL)).toBe(1)
            expect(KNodeBuffer.byteLength(copiedBuf)).toBe(3)
            expect(KNodeBuffer.from("A", KNodeBufferEncoding.BASE64).toString(KNodeBufferEncoding.HEX)).toBe("")
            expect(KNodeBuffer.from("QUI", KNodeBufferEncoding.BASE64).toByteArray().toList())
                .toEqual(byteArrayOf(0x41, 0x42).toList())
        }

        it("writeSearchCompareAndAllIntegerBoundsAreValidated") {
            val w = KNodeBuffer.alloc(16)
            expect(w.write("", 0)).toBe(0)
            expect(w.write("abc", 16)).toBe(0)
            // Multi-byte UTF-8 truncation at surrogate pair boundary (4-byte rocket cannot fit in 3 bytes)
            expect(w.write("a\uD83D\uDE80", 0, 3, KNodeBufferEncoding.UTF8)).toBe(1)
            expect(w[0]).toBe('a'.code.toByte())
            expect(w.write("ab\u00E9", 0, 4, KNodeBufferEncoding.UTF8)).toBe(4) // 1 + 1 + 2 = 4 bytes
            expect(w.write("ab\u00E9", 0, 3, KNodeBufferEncoding.UTF8)).toBe(2) // 2-byte 'é' does not fit in 1 remaining byte
            expect(w.write("\u00FF\u0100", 0, 2, KNodeBufferEncoding.LATIN1)).toBe(2)
            expect(w.write("xy", 0, 2, KNodeBufferEncoding.ASCII)).toBe(2)
            expect(w.write("AB", 0, 5, KNodeBufferEncoding.UTF16LE)).toBe(4)
            expect(w.write("cafe", 0, 2, KNodeBufferEncoding.HEX)).toBe(2)
            expect(w.write("QUI=", 0, 2, KNodeBufferEncoding.BASE64)).toBe(2)
            expect(w.write("QUI", 0, 2, KNodeBufferEncoding.BASE64URL)).toBe(2)
            expect { w.write("x", -1) }.toThrow(KNodeException::class)
            expect { w.write("x", 0, -1) }.toThrow(KNodeException::class)

            val hay = KNodeBuffer.from("abcabc")
            expect(hay.indexOf('a'.code.toByte())).toBe(0)
            expect(hay.indexOf('a'.code, 1)).toBe(3)
            expect(hay.indexOf('z'.code)).toBe(-1)
            expect(hay.indexOf(KNodeBuffer.EMPTY)).toBe(0)
            expect(hay.indexOf("", 2)).toBe(2)
            expect(hay.indexOf("abcdefg")).toBe(-1)
            expect(hay.includes('b'.code.toByte())).toBe(true)
            expect(hay.includes('b'.code)).toBe(true)
            expect(hay.includes(KNodeBuffer.from("ca"))).toBe(true)
            expect(hay.lastIndexOf('a'.code.toByte())).toBe(3)
            expect(hay.lastIndexOf('a'.code, 2)).toBe(0)
            expect(hay.lastIndexOf('z'.code)).toBe(-1)
            expect(KNodeBuffer.EMPTY.lastIndexOf('a'.code.toByte())).toBe(-1)
            expect(hay.lastIndexOf(KNodeBuffer.EMPTY, 2)).toBe(2)
            expect(hay.lastIndexOf("z", -100)).toBe(-1)
            expect(hay.lastIndexOf(KNodeBuffer.from("abc"))).toBe(3)

            expect { hay.copy(KNodeBuffer.alloc(2), targetStart = -1) }.toThrow(KNodeException::class)
            expect(hay.copy(KNodeBuffer.alloc(2), sourceStart = 10)).toBe(0)
            expect { hay.fill(1, offset = -1) }.toThrow(KNodeException::class)
            expect { hay.compare(hay, sourceStart = -1) }.toThrow(KNodeException::class)
            expect(hay.compare(KNodeBuffer.from("abc"), sourceStart = 0, sourceEnd = 3)).toBe(0)
            expect(KNodeBuffer.from("ab").compare(KNodeBuffer.from("abc"))).toBeLessThan(0)
            expect(KNodeBuffer.from("abc").compare(KNodeBuffer.from("ab"))).toBeGreaterThan(0)

            val num = KNodeBuffer.alloc(16)
            num.writeIntLE(-500L, 0, 2)
            expect(num.readInt(0, 2, KNodeByteOrder.LITTLE_ENDIAN)).toBe(-500L)
            num.writeIntBE(500L, 2, 2)
            expect(num.readUInt(2, 2, KNodeByteOrder.BIG_ENDIAN)).toBe(500L)
            num.writeUIntLE(123456L, 4, 3)
            expect(num.readUIntLE(4, 3)).toBe(123456L)
            num.writeBigInt64BE(-999999999999L, 8)
            expect(num.readBigInt64BE(8)).toBe(-999999999999L)
            expect(num.readInt(8, 8, KNodeByteOrder.BIG_ENDIAN)).toBe(-999999999999L)
            num.writeBigUInt64LE(0x0102_0304_0506_0708UL, 8)
            expect(num.readBigUInt64LE(8)).toBe(0x0102_0304_0506_0708UL)

            expect { num.writeInt8(128, 0) }.toThrow(KNodeException::class)
            expect { num.writeUInt8(-1, 0) }.toThrow(KNodeException::class)
            expect { num.writeInt16LE(40000, 0) }.toThrow(KNodeException::class)
            expect { num.writeUInt16BE(70000, 0) }.toThrow(KNodeException::class)
            expect { num.writeUInt32LE(-1L, 0) }.toThrow(KNodeException::class)
            expect { num.readIntLE(0, 7) }.toThrow(KNodeException::class)
            expect { num.writeUIntBE(256L, 0, 1) }.toThrow(KNodeException::class)
            expect(num.toString(KNodeBufferEncoding.UTF8, start = 5, end = 5)).toBe("")
        }

        it("variableWidthIntegersSurrogatesAndEdgeCasesAreCovered") {
            val buf = KNodeBuffer.alloc(16)
            for (byteLen in 1..6) {
                buf.fill(0)
                val negVal = -(1L shl (byteLen * 8 - 2))
                buf.writeIntLE(negVal, 0, byteLen)
                expect(buf.readIntLE(0, byteLen)).toBe(negVal)
                buf.writeIntBE(negVal, 8, byteLen)
                expect(buf.readIntBE(8, byteLen)).toBe(negVal)

                val posVal = (1L shl (byteLen * 8 - 1)) - 1L
                buf.writeUIntLE(posVal, 0, byteLen)
                expect(buf.readUIntLE(0, byteLen)).toBe(posVal)
                buf.writeUIntBE(posVal, 8, byteLen)
                expect(buf.readUIntBE(8, byteLen)).toBe(posVal)
            }
            expect { buf.writeInt8(-129, 0) }.toThrow(KNodeException::class)
            expect { buf.writeInt16LE(-32769, 0) }.toThrow(KNodeException::class)
            expect { buf.writeInt16BE(32768, 0) }.toThrow(KNodeException::class)
            expect { buf.writeUInt16LE(-1, 0) }.toThrow(KNodeException::class)
            expect { buf.writeUInt32BE(0x1_0000_0000L, 0) }.toThrow(KNodeException::class)
            expect { buf.writeIntLE(128L, 0, 1) }.toThrow(KNodeException::class)
            expect { buf.writeIntBE(-129L, 0, 1) }.toThrow(KNodeException::class)
            expect { buf.writeUIntLE(-1L, 0, 1) }.toThrow(KNodeException::class)
            expect { buf.readInt(0, 0, KNodeByteOrder.LITTLE_ENDIAN) }.toThrow(KNodeException::class)
            expect { buf.readUInt(0, 7, KNodeByteOrder.BIG_ENDIAN) }.toThrow(KNodeException::class)

            // Special float/double bit patterns
            buf.writeFloatLE(Float.NaN, 0)
            expect(buf.readFloatLE(0).isNaN()).toBe(true)
            buf.writeFloatBE(Float.NEGATIVE_INFINITY, 4)
            expect(buf.readFloatBE(4)).toBe(Float.NEGATIVE_INFINITY)
            buf.writeDoubleLE(-0.0, 8)
            expect(buf.readDoubleLE(8).toRawBits()).toBe((-0.0).toRawBits())

            // Lone surrogate -> U+FFFD (EF BF BD), 3-byte char, and full 4-byte surrogate pair
            val utfBuf = KNodeBuffer.alloc(16)
            expect(utfBuf.write(charArrayOf(0xD800.toChar()).concatToString(), 0, 3, KNodeBufferEncoding.UTF8)).toBe(3)
            expect(utfBuf.toString(KNodeBufferEncoding.HEX, 0, 3)).toBe("efbfbd")
            expect(utfBuf.write("\u20AC", 0, 3, KNodeBufferEncoding.UTF8)).toBe(3)
            expect(utfBuf.toString(KNodeBufferEncoding.UTF8, 0, 3)).toBe("\u20AC")
            expect(utfBuf.write("\uD83D\uDE80", 0, 4, KNodeBufferEncoding.UTF8)).toBe(4)
            expect(utfBuf.toString(KNodeBufferEncoding.UTF8, 0, 4)).toBe("\uD83D\uDE80")

            // Odd byte count UTF16LE, invalid hex char, base64 rem==3, fill end <= offset, empty pattern
            expect(KNodeBuffer.from(byteArrayOf(0x41, 0x00, 0x42)).toString(KNodeBufferEncoding.UTF16LE)).toBe("A")
            expect(KNodeBuffer.from("6162zz", KNodeBufferEncoding.HEX).toString()).toBe("ab")
            expect(KNodeBuffer.from("QUI=", KNodeBufferEncoding.BASE64).toString()).toBe("AB")
            expect(
                KNodeBuffer.concat(listOf(KNodeBuffer.from("AB")), totalLength = 4).toString(KNodeBufferEncoding.HEX)
            ).toBe("41420000")
            expect(KNodeBuffer.concat(listOf(KNodeBuffer.from("AB")), totalLength = 0)).toEqual(KNodeBuffer.EMPTY)

            val f = KNodeBuffer.from("abcd")
            f.fill("xy", offset = 3, end = 1) // end <= offset -> no-op
            expect(f.toString()).toBe("abcd")
            f.fill(KNodeBuffer.EMPTY, offset = 1, end = 3) // empty pattern -> zeroes range
            expect(f.toString(KNodeBufferEncoding.HEX)).toBe("61000064")

            expect(KNodeBuffer.from("abc").indexOf("b", byteOffset = -5)).toBe(1)
            expect(KNodeBuffer.from("abc").indexOf("b", byteOffset = 10)).toBe(-1)
            expect(KNodeBuffer.EMPTY.indexOf("")).toBe(0)
            expect(KNodeBuffer.from("ab").lastIndexOf("abcd")).toBe(-1)
            expect(KNodeBuffer.from("ab").lastIndexOf("", byteOffset = -5)).toBe(-1)

            // Zero-alloc UTF-8 byteLength across 1, 2, 3, 4-byte & lone surrogate codepoints
            val utfSample = "a\u00E9\u20AC\uD83D\uDE80" + charArrayOf(0xD800.toChar()).concatToString()
            expect(KNodeBuffer.byteLength(utfSample, KNodeBufferEncoding.UTF8))
                .toBe(1 + 2 + 3 + 4 + 3)
            expect(KNodeBuffer.from("", KNodeBufferEncoding.HEX).length).toBe(0)
            expect(KNodeBuffer.from("a", KNodeBufferEncoding.HEX).length).toBe(0)

            // readInt(offset, 8, LITTLE_ENDIAN) as well as BIG_ENDIAN
            val num = KNodeBuffer.alloc(8)
            num.writeBigInt64LE(-1234567890123L, 0)
            expect(num.readInt(0, 8, KNodeByteOrder.LITTLE_ENDIAN)).toBe(-1234567890123L)
        }

        @OptIn(KNodeInternalNativeSpi::class)
        it("wrapJsHandleMaterializesLazilyAndClearsHandleOnMutation") {
            expect {
                KNodeBuffer.wrapJsHandle("bad", -1) { ByteArray(0) }
            }.toThrow(KNodeException::class)

            val fakeHandle = Any()
            var materializations = 0
            val jsBuf = KNodeBuffer.wrapJsHandle(fakeHandle, 4) { handle ->
                expect(handle).toBe(fakeHandle)
                materializations++
                byteArrayOf(0x11, 0x22, 0x33, 0x44)
            }

            // No materialization on wrap or rawJsHandleOrNull inspection
            expect(materializations).toBe(0)
            expect(jsBuf.rawJsHandleOrNull()).toBe(fakeHandle)

            // Empty slice does not materialize
            expect(jsBuf.subarray(2, 2).length).toBe(0)
            expect(materializations).toBe(0)

            // Read materializes once and preserves rawJsHandleOrNull
            expect(jsBuf.readUInt16BE(0)).toBe(0x1122)
            expect(materializations).toBe(1)
            expect(jsBuf.readUInt16LE(2)).toBe(0x4433)
            expect(materializations).toBe(1)
            expect(jsBuf.rawJsHandleOrNull()).toBe(fakeHandle)

            // Mutating write/set/fill/copy/swap clears rawJsHandleOrNull
            jsBuf[0] = 0x55
            expect(jsBuf.rawJsHandleOrNull()).toBeNull()
            expect(jsBuf[0]).toBe(0x55.toByte())

            val jsBuf2 = KNodeBuffer.wrapJsHandle(fakeHandle, 4) { byteArrayOf(1, 2, 3, 4) }
            expect(jsBuf2.rawJsHandleOrNull()).toBe(fakeHandle)
            KNodeBuffer.from(byteArrayOf(9, 8)).copy(jsBuf2)
            expect(jsBuf2.rawJsHandleOrNull()).toBeNull()
            expect(jsBuf2.toString(KNodeBufferEncoding.HEX)).toBe("09080304")

            val jsBuf3 = KNodeBuffer.wrapJsHandle(fakeHandle, 4) { byteArrayOf(1, 2, 3, 4) }
            val sub = jsBuf3.subarray(1, 3)
            expect(sub.rawJsHandleOrNull()).toBeNull()
            expect(jsBuf3.rawJsHandleOrNull()).toBeNull()
            sub.fill(0xAA)
            expect(jsBuf3.toString(KNodeBufferEncoding.HEX)).toBe("01aaaa04")
        }

        it("coversDefaultOffsetOverloadsEqualsNotFoundConcatOverflowAndBase64Padding") {
            val buf = KNodeBuffer.alloc(8)
            expect(buf.writeInt8(-42)).toBe(1)
            expect(buf.readInt8()).toBe(-42)
            expect(buf.writeUInt8(210)).toBe(1)
            expect(buf.readUInt8()).toBe(210)

            expect(buf.writeInt16LE(-1234)).toBe(2)
            expect(buf.readInt16LE()).toBe(-1234)
            expect(buf.writeInt16BE(-2345)).toBe(2)
            expect(buf.readInt16BE()).toBe(-2345)
            expect(buf.writeUInt16LE(54321)).toBe(2)
            expect(buf.readUInt16LE()).toBe(54321)
            expect(buf.writeUInt16BE(43210)).toBe(2)
            expect(buf.readUInt16BE()).toBe(43210)

            expect(buf.writeInt32LE(-0x1234567)).toBe(4)
            expect(buf.readInt32LE()).toBe(-0x1234567)
            expect(buf.writeInt32BE(0x12345678)).toBe(4)
            expect(buf.readInt32BE()).toBe(0x12345678)
            expect(buf.writeUInt32LE(0x89AB_CDEFL)).toBe(4)
            expect(buf.readUInt32LE()).toBe(0x89AB_CDEFL)
            expect(buf.writeUInt32BE(0xFEDC_BA98L)).toBe(4)
            expect(buf.readUInt32BE()).toBe(0xFEDC_BA98L)

            // Default-arg fill(String), write(String), wrap(ByteArray), byteLength(String), alloc(size, Int)
            val txt = KNodeBuffer.alloc(6).fill("ab")
            expect(txt.toString()).toBe("ababab")
            expect(txt.write("XY")).toBe(2)
            expect(txt.toString()).toBe("XYabab")

            val wrapped = KNodeBuffer.wrap(byteArrayOf(1, 2, 3))
            expect(wrapped.length).toBe(3)
            expect(KNodeBuffer.byteLength("knode")).toBe(5)
            expect(KNodeBuffer.alloc(3, 0x5A).toString(KNodeBufferEncoding.HEX)).toBe("5a5a5a")

            // equals variants
            val same = KNodeBuffer.wrap(byteArrayOf(1, 2, 3))
            expect(wrapped.equals(wrapped)).toBe(true)
            expect(wrapped == same).toBe(true)
            expect(wrapped.equals("not-a-buffer")).toBe(false)

            // indexOf / lastIndexOf not-found branches
            expect(wrapped.indexOf(99)).toBe(-1)
            expect(wrapped.indexOf("zz")).toBe(-1)
            expect(wrapped.lastIndexOf(99)).toBe(-1)
            expect(wrapped.lastIndexOf("zz")).toBe(-1)
            expect(wrapped.lastIndexOf("zzzz")).toBe(-1)
            expect(wrapped.lastIndexOf(KNodeBuffer.EMPTY, byteOffset = -10)).toBe(-1)

            // ASCII encode + Base64 padding rem=1 / rem=2 + invalid chars ignored during decode
            val ascii = KNodeBuffer.from("Hi!", KNodeBufferEncoding.ASCII)
            expect(ascii.toString(KNodeBufferEncoding.ASCII)).toBe("Hi!")
            expect(KNodeBuffer.from("a", KNodeBufferEncoding.UTF8).toString(KNodeBufferEncoding.BASE64)).toBe("YQ==")
            expect(KNodeBuffer.from("ab", KNodeBufferEncoding.UTF8).toString(KNodeBufferEncoding.BASE64)).toBe("YWI=")
            expect(KNodeBuffer.from("Y!W!I=", KNodeBufferEncoding.BASE64).toString()).toBe("ab")

            // Zero-alloc concat length overflow guard via wrapJsHandle
            val hugeStub = KNodeBuffer.wrapJsHandle(Any(), Int.MAX_VALUE) { ByteArray(0) }
            var overflowCode: String? = null
            try {
                KNodeBuffer.concat(listOf(hugeStub, KNodeBuffer.alloc(1)))
            } catch (e: KNodeException) {
                overflowCode = e.code
            }
            expect(overflowCode).toBe("ERR_OUT_OF_RANGE")
        }
    }
}
