package com.nexustools.knode.codecs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val binaryPlistSuite = jestSuite("BinaryPlistEdgeAndErrorCases") {
    describe("bplist00 encoding and decoding across all marker types") {
        it("round-trips null, booleans, 1/2/4/8-byte negative/positive ints, floats, UIDs, and >14-element containers") {
            val bigData = ByteArray(40) { (it * 5).toByte() }
            val longAscii = "a".repeat(30)
            val longUtf16 = "\u00E9\u3042".repeat(12)
            val nested = BinaryValue.ofObject(
                linkedMapOf(
                    "nullVal" to BinaryValue.Null,
                    "falseVal" to BinaryValue.ofBoolean(false),
                    "trueVal" to BinaryValue.ofBoolean(true),
                    "i8Neg" to BinaryValue.ofInt8((-7).toByte()),
                    "i16Neg" to BinaryValue.ofInt16((-30000).toShort()),
                    "i32Neg" to BinaryValue.ofInt32(-2_000_000),
                    "i64Neg" to BinaryValue.ofInt64(-9_000_000_000_000L),
                    "f32" to BinaryValue.ofFloat32(-1.25f),
                    "f64" to BinaryValue.ofFloat64(123.456),
                    "uid1" to BinaryValue.ofUid(0xAAUL),
                    "uid2" to BinaryValue.ofUid(0xAABBUL),
                    "uid4" to BinaryValue.ofUid(0xAABBCCDDUL),
                    "uid8" to BinaryValue.ofUid(0x0102030405060708UL),
                    "bigData" to BinaryValue.ofBytes(bigData),
                    "longAscii" to BinaryValue.ofString(longAscii),
                    "longUtf16" to BinaryValue.ofString(longUtf16),
                    "arr16" to BinaryValue.ofArray((0 until 16).map { BinaryValue.ofInt32(it) }),
                    "emptyArr" to BinaryValue.ofArray(emptyList()),
                    "emptyDict" to BinaryValue.ofObject(emptyMap())
                )
            )

            val encoded = BinaryPlist.encodeValue(nested)
            val buf = BinaryPlist.encodeValueToBuffer(nested)
            val kbuf = BinaryPlist.encodeValueToKNodeBuffer(nested)

            expect(BinaryPlist.isBinaryPlist(encoded)).toBe(true)
            expect(BinaryPlist.isBinaryPlist(buf)).toBe(true)
            expect(BinaryPlist.isBinaryPlist(kbuf)).toBe(true)

            val decoded = BinaryPlist.decodeValueOrNull(kbuf)
            expect(decoded).toBeNotNull()
            expect(decoded!!["nullVal"]?.isNull).toBe(true)
            expect(decoded["falseVal"]?.asBoolean()).toBe(false)
            expect(decoded["trueVal"]?.asBoolean()).toBe(true)
            expect(decoded["i8Neg"]?.asByte()).toBe((-7).toByte())
            expect(decoded["i16Neg"]?.asShort()).toBe((-30000).toShort())
            expect(decoded["i32Neg"]?.asInt()).toBe(-2_000_000)
            expect(decoded["i64Neg"]?.asLong()).toBe(-9_000_000_000_000L)
            expect(decoded["f32"]?.asFloat()).toBe(-1.25f)
            expect(decoded["f64"]?.asDouble()).toBe(123.456)
            expect(decoded["uid1"]?.uidValue).toBe(0xAAUL)
            expect(decoded["uid2"]?.uidValue).toBe(0xAABBUL)
            expect(decoded["uid4"]?.uidValue).toBe(0xAABBCCDDUL)
            expect(decoded["uid8"]?.uidValue).toBe(0x0102030405060708UL)
            expect(decoded["bigData"]?.bytesOrNull()).toEqual(bigData)
            expect(decoded["longAscii"]?.asString()).toBe(longAscii)
            expect(decoded["longUtf16"]?.asString()).toBe(longUtf16)
            expect(decoded["arr16"]?.arrayElements).toHaveLength(16)
            expect(decoded["emptyArr"]?.arrayElements).toHaveLength(0)
            expect(decoded["emptyDict"]?.mapEntries?.isEmpty()).toBe(true)

            val plain = BinaryPlist.decode(encoded) as Map<*, *>
            expect(plain["longAscii"]).toBe(longAscii)
            expect(BinaryPlist.decodeAs<Map<String, Any?>>(buf)?.get("i32Neg")).toBe(-2_000_000)
        }

        it("rejects malformed bplist00 headers, trailer sizes, out-of-range offsets, and truncated objects") {
            expect(BinaryPlist.isBinaryPlist(ByteArray(10))).toBe(false)
            expect(BinaryPlist.isBinaryPlist(KNodeBuffer.EMPTY)).toBe(false)
            expect(BinaryPlist.decodeValue(ByteArray(0))).toBe(BinaryValue.Null)

            fun makeSingleObjectPlist(
                objBytes: ByteArray,
                offsetIntSize: Int = 1,
                objectRefSize: Int = 1,
                numObjects: Long = 1L,
                topObject: Long = 0L,
                offsetTableStartOverride: Long? = null,
                firstOffsetOverride: Int = 8
            ): ByteArray {
                val w = WritableByteBuffer(byteOrder = ByteOrder.BIG_ENDIAN)
                w.writeText("bplist00", "ascii")
                w.writeBytes(objBytes)
                val tableStart = w.size
                w.writeUnsignedInt(firstOffsetOverride, offsetIntSize, ByteOrder.BIG_ENDIAN)
                repeat(6) { w.writeByte(0) }
                w.writeByte(offsetIntSize.toByte())
                w.writeByte(objectRefSize.toByte())
                w.writeLong(numObjects, ByteOrder.BIG_ENDIAN)
                w.writeLong(topObject, ByteOrder.BIG_ENDIAN)
                w.writeLong(offsetTableStartOverride ?: tableStart.toLong(), ByteOrder.BIG_ENDIAN)
                return w.toByteArray()
            }

            // Invalid offsetIntSize = 3
            expect(BinaryPlist.decodeValueOrNull(makeSingleObjectPlist(byteArrayOf(0x09), offsetIntSize = 3))).toBeNull()
            // Invalid objectRefSize = 3
            expect(BinaryPlist.decodeValueOrNull(makeSingleObjectPlist(byteArrayOf(0x09), objectRefSize = 3))).toBeNull()
            // Invalid topObject out of range
            expect(BinaryPlist.decodeValueOrNull(makeSingleObjectPlist(byteArrayOf(0x09), topObject = 5L))).toBeNull()
            // Invalid offsetTableStart < 8
            expect(BinaryPlist.decodeValueOrNull(makeSingleObjectPlist(byteArrayOf(0x09), offsetTableStartOverride = 4L))).toBeNull()
            // Object offset pointing inside header (<8)
            expect(BinaryPlist.decodeValueOrNull(makeSingleObjectPlist(byteArrayOf(0x09), firstOffsetOverride = 2))).toBeNull()
            // Unknown marker 0x70
            expect(BinaryPlist.decodeValueOrNull(makeSingleObjectPlist(byteArrayOf(0x70)))).toBeNull()
            // Truncated 4-byte integer marker (0x12 with only 2 payload bytes)
            expect(BinaryPlist.decodeValueOrNull(makeSingleObjectPlist(byteArrayOf(0x12, 0x00, 0x01)))).toBeNull()
            // Truncated string length
            expect(BinaryPlist.decodeValueOrNull(makeSingleObjectPlist(byteArrayOf(0x55, 0x41, 0x42)))).toBeNull()
        }
    }

    describe("XML property lists and auto-detection") {
        it("parses XML comments, empty plist, self-closing containers, CF\$UID opt-out, and rejects invalid XML") {
            val emptyXml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <plist version="1.0"><!-- empty --></plist>
            """.trimIndent()
            expect(BinaryPlist.isXmlPlist(emptyXml)).toBe(true)
            expect(BinaryPlist.decodeXmlOrNull(emptyXml)).toBe(BinaryValue.Null)

            val selfClosingXml = """
                <plist version="1.0">
                  <dict>
                    <key>emptyArr</key><array/>
                    <key>emptyDict</key><dict/>
                    <key>emptyStr</key><string/>
                    <key>uidDict</key><dict><key>CF${'$'}UID</key><integer>55</integer></dict>
                    <key>noFlag</key><false/>
                  </dict>
                </plist>
            """.trimIndent()
            val keepUidDict = BinaryPlist.decodeXmlOrNull(selfClosingXml, convertCfUidDict = false)
            expect(keepUidDict).toBeNotNull()
            expect(keepUidDict!!["uidDict"]?.isObject).toBe(true)
            expect(keepUidDict["uidDict"]?.get("CF\$UID")?.asInt()).toBe(55)
            expect(keepUidDict["emptyArr"]?.arrayElements).toHaveLength(0)
            expect(keepUidDict["emptyDict"]?.mapEntries?.isEmpty()).toBe(true)
            expect(keepUidDict["emptyStr"]?.asString()).toBe("")
            expect(keepUidDict["noFlag"]?.asBoolean()).toBe(false)

            expect(BinaryPlist.decodeAutoOrNull("not-plist-at-all".encodeToByteArray())).toBeNull()
            expect(BinaryPlist.decodeXmlOrNull("<plist version=\"1.0\"><unknown/></plist>")).toBeNull()
            expect(BinaryPlist.decodeXml("<notplist/>")).toBe(BinaryValue.Null)
        }
    }
}
