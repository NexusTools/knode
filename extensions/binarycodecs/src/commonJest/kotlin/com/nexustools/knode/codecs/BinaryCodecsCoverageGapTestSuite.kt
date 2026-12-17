package com.nexustools.knode.codecs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.stream.PassThrough

private data class GapRecord(val x: Int, val y: String)

private object GapRecordCodec : BinaryCodec<GapRecord> {
    override fun encode(value: GapRecord): BinaryValue =
        BinaryValue.ofObject(linkedMapOf("x" to BinaryValue.ofInt32(value.x), "y" to BinaryValue.ofString(value.y)))

    override fun decode(value: BinaryValue): GapRecord =
        GapRecord(value["x"]?.asInt() ?: 0, value["y"]?.asString() ?: "")
}

private object FailingAdapter : BinaryTypeAdapter<GapRecord> {
    override fun toValue(value: GapRecord): BinaryValue = BinaryValue.ofString("bad")
    override fun fromValue(value: BinaryValue): GapRecord = throw IllegalStateException("fail-adapter")
}

@JestSuite
val binaryCodecsCoverageGapSuite = jestSuite("BinaryCodecsCoverageGap") {
    beforeEach {
        BinaryObjectCodec.clearRegistrations()
        BinaryCodecRegistry.unregister<GapRecord>()
    }

    afterEach {
        BinaryObjectCodec.clearRegistrations()
        BinaryCodecRegistry.unregister<GapRecord>()
    }

    describe("BinaryPlist extended wrappers, bplist00 edge markers, and XML errors") {
        it("exercises convenience encode/decode wrappers, >255B lengths, Set (0xC0), 16B UInt64, and bad markers") {
            BinaryCodecRegistry.register(GapRecordCodec)
            val rec = GapRecord(7, "gap")
            val plistRecBytes = BinaryPlist.encodeDataClass(rec)
            expect(BinaryPlist.decodeDataClass<GapRecord>(plistRecBytes)).toEqual(rec)

            val plainMap = linkedMapOf<String, Any?>("k" to "v", "n" to 12)
            val outWriter = WritableByteBuffer(byteOrder = ByteOrder.BIG_ENDIAN)
            BinaryPlist.encode(plainMap, outWriter)
            expect(BinaryPlist.decode(outWriter.toByteBuffer()) as Map<*, *>).toEqual(mapOf("k" to "v", "n" to 12))
            expect(BinaryPlist.decode(BinaryPlist.encodeToKNodeBuffer(plainMap)) as Map<*, *>)
                .toEqual(mapOf("k" to "v", "n" to 12))
            expect(BinaryPlist.decodeValue(BinaryPlist.encodeToBuffer(plainMap))["k"]?.asString()).toBe("v")
            expect(BinaryPlist.decodeValue(BinaryPlist.encodeToKNodeBuffer(plainMap))["n"]?.asInt()).toBe(12)
            expect(BinaryPlist.decodeAs<Map<String, Any?>>(BinaryPlist.encodeToBuffer(plainMap))?.get("k")).toBe("v")

            // >255-byte data & string (hits 0x11 2-byte count in writeMarkerAndLength + 2-byte offsetIntSize)
            val bigVal = BinaryValue.ofObject(
                linkedMapOf(
                    "blob300" to BinaryValue.ofBytes(ByteArray(300) { it.toByte() }),
                    "str300" to BinaryValue.ofString("Z".repeat(300)),
                    "u16" to BinaryValue.ofInt16(123),
                    "u32" to BinaryValue.ofInt32(456),
                    "f32" to BinaryValue.ofFloat32(1.25f)
                )
            )
            val bigBytes = BinaryPlist.encodeValue(bigVal)
            val decodedBig = BinaryPlist.decodeValueOrNull(bigBytes)!!
            expect(decodedBig["blob300"]?.bytesOrNull()).toEqual(ByteArray(300) { it.toByte() })
            expect(decodedBig["str300"]?.asString()).toBe("Z".repeat(300))

            // Async stream wrappers
            val pipe = PassThrough(KNodeStreamOptions())
            BinaryPlist.encodeAsync(plainMap, pipe, endStream = true)
            val asyncDecoded = BinaryPlist.decode(pipe) as Map<*, *>
            expect(asyncDecoded["k"]).toBe("v")

            val pipe2 = PassThrough(KNodeStreamOptions())
            BinaryPlist.encodeValueAsync(BinaryValue.ofObject(linkedMapOf("x" to BinaryValue.ofInt32(7), "y" to BinaryValue.ofString("ok"))), pipe2, endStream = true)
            expect(BinaryPlist.decodeAs<GapRecord>(pipe2)).toEqual(GapRecord(7, "ok"))

            // Craft Set marker (0xC1 -> 0x09) and 16-byte int with non-zero hi (0x14)
            fun buildCustomPlist(objBytes: ByteArray, extraObjOffset: Int? = null): ByteArray {
                val w = WritableByteBuffer(byteOrder = ByteOrder.BIG_ENDIAN)
                w.writeText("bplist00", "ascii")
                w.writeBytes(objBytes)
                val tableStart = w.size
                w.writeByte(8)
                if (extraObjOffset != null) w.writeByte(extraObjOffset.toByte())
                repeat(6) { w.writeByte(0) }
                w.writeByte(1); w.writeByte(1)
                w.writeLong(if (extraObjOffset != null) 2L else 1L, ByteOrder.BIG_ENDIAN)
                w.writeLong(0L, ByteOrder.BIG_ENDIAN)
                w.writeLong(tableStart.toLong(), ByteOrder.BIG_ENDIAN)
                return w.toByteArray()
            }

            // 0xC1 (set of 1 element -> ref 1) + obj 1 = 0x09 (true)
            val setPlist = buildCustomPlist(byteArrayOf(0xC1.toByte(), 0x01, 0x09), extraObjOffset = 10)
            val setVal = BinaryPlist.decodeValueOrNull(setPlist)!!
            expect(setVal.arrayElements).toHaveLength(1)
            expect(setVal.arrayElements[0].asBoolean()).toBe(true)

            // 0x14 16-byte int with hi != 0
            val u128 = ByteArray(17) { 0 }; u128[0] = 0x14; u128[8] = 1; u128[16] = 42
            expect(BinaryPlist.decodeValueOrNull(buildCustomPlist(u128))?.asLong()).toBe(42L)

            // Invalid markers: 0x0F, 0x24 (invalid float size), 0x4F followed by 0x09 (non-int length marker)
            expect(BinaryPlist.decodeValueOrNull(buildCustomPlist(byteArrayOf(0x0F)))).toBeNull()
            expect(BinaryPlist.decodeValueOrNull(buildCustomPlist(byteArrayOf(0x24)))).toBeNull()
            expect(BinaryPlist.decodeValueOrNull(buildCustomPlist(byteArrayOf(0x4F, 0x09)))).toBeNull()

            // XML fractional date, numeric entities, encodeXml, and invalid XML errors
            val xmlStr = BinaryPlist.encodeXml(plainMap)
            expect(BinaryPlist.encodeXmlBytes(bigVal).isNotEmpty()).toBe(true)
            expect(BinaryPlist.decodeXmlOrNull(xmlStr)).toBeNotNull()
            val fracXml = """
                <plist version="1.0">
                  <dict>
                    <key>d</key><date>2025-01-02T03:04:05.123Z</date>
                    <key>s</key><string>&#65;&#x42;&unknown;</string>
                  </dict>
                </plist>
            """.trimIndent()
            val parsedFrac = BinaryPlist.decodeXmlOrNull(fracXml)!!
            expect(parsedFrac["s"]?.asString()).toBe("AB&unknown;")
            expect(parsedFrac["d"]?.isDate).toBe(true)
            expect(BinaryPlist.decodeXmlOrNull("<plist><dict><string>missing-key</string></dict></plist>")).toBeNull()
            expect(BinaryPlist.decodeXmlOrNull("<plist><string>unclosed")).toBeNull()
        }
    }

    describe("BinaryJson, BinaryObjectCodec, BinaryValue, ByteBuffer, and StreamAdapter edge paths") {
        it("exercises BinaryObjectCodec adapters/factories failures, primitive targets, and BinaryValue coercions") {
            BinaryObjectCodec.registerTypeAdapter(FailingAdapter)
            expect {
                BinaryObjectCodec.fromValue(BinaryValue.ofString("x"), GapRecord::class, GapRecord(1, "def"))
            }.toThrow(IllegalStateException::class)
            BinaryObjectCodec.unregisterTypeAdapter(GapRecord::class)

            BinaryObjectCodec.registerObjectFactory<GapRecord> { throw IllegalStateException("bad-factory") }
            expect {
                BinaryObjectCodec.fromValue(BinaryValue.ofObject(emptyMap()), GapRecord::class, GapRecord(2, "f"))
            }.toThrow(IllegalStateException::class)
            BinaryObjectCodec.clearRegistrations()

            val bv = BinaryValue.ofInt32(9)
            expect(BinaryObjectCodec.fromValue<BinaryValue>(bv)).toBe(bv)
            expect(BinaryObjectCodec.fromValue<Any>(bv)).toBe(9)
            expect(BinaryObjectCodec.fromValue<Number>(bv)).toBe(9)
            expect(BinaryObjectCodec.fromValue<Char>(BinaryValue.ofString("Z"))).toBe('Z')
            expect(BinaryObjectCodec.fromValue<KNodeBuffer>(BinaryValue.ofArray(listOf(BinaryValue.ofInt8(65))))?.toByteArray())
                .toEqual(byteArrayOf(65))
            expect(BinaryObjectCodec.fromValue<KNodeBuffer>(BinaryValue.ofString("hi"))?.toByteArray())
                .toEqual("hi".encodeToByteArray())
            expect(BinaryObjectCodec.fromValue<KNodeBuffer>(BinaryValue.ofInt32(1))).toBeNull()
            expect(BinaryObjectCodec.fromValue<List<*>>(BinaryValue.ofInt32(1))).toBeNull()
            expect(BinaryObjectCodec.fromValue<Set<*>>(BinaryValue.ofInt32(1))).toBeNull()
            expect(BinaryObjectCodec.fromValue<Map<*, *>>(BinaryValue.ofInt32(1))).toBeNull()
            expect(BinaryObjectCodec.fromValue<IntArray>(BinaryValue.ofInt32(1))).toBeNull()
            expect(BinaryObjectCodec.fromValue<ByteArray>(BinaryValue.ofInt32(1))).toBeNull()

            // BinaryValue.ofNumber + hashCode + coercions
            val nums = listOf(1.toByte(), 2.toShort(), 3, 4L, 1.5f, 2.5).map { BinaryValue.ofNumber(it) }
            for (n in nums) {
                expect(n.hashCode() != 0 || n.asInt() == 0).toBe(true)
            }
            expect(BinaryValue.ofInt64(1234L).asDateEpochMillisOrNull()).toBe(1234L)
            expect(BinaryValue.ofUInt64(55UL).asUidOrNull()).toBe(55UL)
            expect(BinaryValue.ofFloat64(1.0).asString()).toBe("1.0")
            expect(BinaryValue.Null.asBytes(byteArrayOf(9))).toEqual(byteArrayOf(9))
        }

        it("exercises BinaryJson extended lenient decoding, WritableByteBuffer LE, ByteBuffer wrap, and stream promises") {
            val btfBytes = BinaryJson.encodeBtf1(linkedMapOf("u" to BinaryValue.ofUInt64(88UL)))
            // Strip BTF1 header and decode leniently -> exercises TYPE_UINT64 in readLenientFromReader
            val stripped = btfBytes.copyOfRange(4, btfBytes.size)
            val lenient = BinaryJson.decodeValue(stripped)
            expect(lenient["u"]?.asULong()).toBe(88UL)
            expect(BinaryJson.decodeValue(byteArrayOf(0x7E))).toBe(BinaryValue.Null)

            val outW = WritableByteBuffer(byteOrder = ByteOrder.BIG_ENDIAN)
            BinaryJson.encode(linkedMapOf("a" to 1), outW)
            expect(BinaryJson.decode(outW.toByteArray()) as Map<*, *>).toEqual(mapOf("a" to 1))
            expect(BinaryJson.decodeAs<Map<String, Any?>>(outW.toByteBuffer())?.get("a")).toBe(1)

            val pipe = PassThrough(KNodeStreamOptions())
            BinaryJson.encodePromise(linkedMapOf("p" to true), pipe, endStream = true).await()
            expect((BinaryJson.decodePromise(pipe).await() as Map<*, *>)["p"]).toBe(true)

            // WritableByteBuffer LE & ByteBuffer utilities
            val w = WritableByteBuffer(initialCapacity = 16, byteOrder = ByteOrder.LITTLE_ENDIAN)
            w.writeShort(-10)
            w.writeInt(-100000)
            w.writeLong(-9000000000L)
            w.writeString("abc", "utf8")
            expect(w.toString("utf8").endsWith("abc")).toBe(true)
            val bb = w.toByteBuffer()
            bb.ensureCapacity(32)
            bb.limit = 32
            bb.writeFloat(14, 2.5f, ByteOrder.LITTLE_ENDIAN)
            bb.writeDouble(18, 3.5, ByteOrder.LITTLE_ENDIAN)
            expect(bb.readFloat(14, ByteOrder.LITTLE_ENDIAN)).toBe(2.5f)
            expect(bb.readDouble(18, ByteOrder.LITTLE_ENDIAN)).toBe(3.5)
            expect(bb.hashCode() != 0).toBe(true)
            expect(bb.toString("hex").isNotEmpty()).toBe(true)
            expect(bb.toString("base64").isNotEmpty()).toBe(true)
            bb.position = 2
            val s = bb.slice()
            expect(s.size).toBe(bb.size - 2)
            expect(ByteBuffer.fromHex("zz").toByteArray()).toEqual(byteArrayOf(0))

            // StreamAdapter promises & toReadable(ByteBuffer)
            val srcBb = ByteBuffer.wrap(byteArrayOf(10, 20, 30), byteOrder = ByteOrder.BIG_ENDIAN)
            val rStream = BinaryBufferStreamAdapter.toReadable(srcBb, chunkSize = 2)
            val readBb = BinaryBufferStreamAdapter.readAllByteBufferPromise(rStream).await()
            expect(readBb.toByteArray()).toEqual(byteArrayOf(10, 20, 30))

            val pass2 = PassThrough(KNodeStreamOptions())
            BinaryBufferStreamAdapter.writeByteBufferPromise(pass2, ByteBuffer.wrap(byteArrayOf(1, 2)), endStream = true).await()
            expect(BinaryBufferStreamAdapter.readAllReaderPromise(pass2).await().readAllBytes()).toEqual(byteArrayOf(1, 2))
        }
    }
}
