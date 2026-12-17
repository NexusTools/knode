package com.nexustools.knode.codecs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.stream.PassThrough

private enum class Pass2CodecColor { RED, GREEN, BLUE }

private data class Pass2Serializable(val label: String, val qty: Int) : BinarySerializableObject {
    override fun toBinaryMap(): Map<String, Any?> = linkedMapOf("label" to label, "qty" to qty)

    override fun fromBinaryFields(fields: Map<String, BinaryValue>): Any =
        Pass2Serializable(
            label = fields["label"]?.asString("") ?: "",
            qty = fields["qty"]?.asInt(0) ?: 0
        )
}

private class UnreflectableStub(private val text: String) {
    override fun toString(): String = "stub:$text"
}

@JestSuite
val binaryCodecsPass2Suite = jestSuite("BinaryCodecsPass2") {

    beforeEach {
        BinaryObjectCodec.clearRegistrations()
    }

    afterEach {
        BinaryObjectCodec.clearRegistrations()
    }

    it("covers BinaryValue accessors, coercions, and equals across every BinaryValueKind") {
        val kinds = listOf(
            BinaryValue.Null,
            BinaryValue.ofBoolean(true),
            BinaryValue.ofBoolean(false),
            BinaryValue.ofInt8(1),
            BinaryValue.ofInt16(2),
            BinaryValue.ofInt32(3),
            BinaryValue.ofInt64(4L),
            BinaryValue.ofUInt64(5UL),
            BinaryValue.ofFloat32(1.5f),
            BinaryValue.ofFloat64(-0.0),
            BinaryValue.ofFloat64(Double.NaN),
            BinaryValue.ofString("true"),
            BinaryValue.ofString("0"),
            BinaryValue.ofString("bad"),
            BinaryValue.ofBytes(byteArrayOf(7, 8)),
            BinaryValue.ofDate(-5000L),
            BinaryValue.ofUid(99UL),
            BinaryValue.ofArray(listOf(BinaryValue.ofInt32(1))),
            BinaryValue.ofMap(linkedMapOf("a" to BinaryValue.ofInt32(1))),
            BinaryValue.ofObject(linkedMapOf("b" to BinaryValue.ofInt32(2)))
        )

        expect(BinaryValue.Null.isNull).toBe(true)
        expect(BinaryValue.ofBoolean(true).isBoolean).toBe(true)
        expect(BinaryValue.ofInt8(1).isInteger).toBe(true)
        expect(BinaryValue.ofFloat32(1f).isFloatingPoint).toBe(true)
        expect(BinaryValue.ofBytes(byteArrayOf()).isBytes).toBe(true)
        expect(BinaryValue.ofDate(0L).isDate).toBe(true)
        expect(BinaryValue.ofUid(1L).isUid).toBe(true)
        expect(BinaryValue.ofMap(emptyMap()).isMap).toBe(true)
        expect(BinaryValue.ofObject(emptyMap()).isObject).toBe(true)

        // asBoolean branches
        expect(BinaryValue.ofUInt64(0UL).asBoolean()).toBe(false)
        expect(BinaryValue.ofUInt64(9UL).asBoolean()).toBe(true)
        expect(BinaryValue.ofInt32(0).asBoolean()).toBe(false)
        expect(BinaryValue.ofInt32(5).asBoolean()).toBe(true)
        expect(BinaryValue.ofString("yes").asBoolean()).toBe(true)
        expect(BinaryValue.ofString("no").asBoolean()).toBe(false)
        expect(BinaryValue.ofString("unknown").asBoolean(true)).toBe(true)
        expect(BinaryValue.Null.asBoolean(true)).toBe(true)

        // numeric coercions across UINT64, UID, DATE, STRING, BOOLEAN, NULL
        expect(BinaryValue.ofUInt64(42UL).asByte()).toBe(42.toByte())
        expect(BinaryValue.ofString("12").asByte()).toBe(12.toByte())
        expect(BinaryValue.ofBoolean(true).asByte()).toBe(1.toByte())
        expect(BinaryValue.Null.asByte(9)).toBe(9.toByte())

        expect(BinaryValue.ofUInt64(42UL).asShort()).toBe(42.toShort())
        expect(BinaryValue.ofString("123").asShort()).toBe(123.toShort())
        expect(BinaryValue.ofBoolean(true).asShort()).toBe(1.toShort())
        expect(BinaryValue.Null.asShort(7)).toBe(7.toShort())

        expect(BinaryValue.ofUid(77UL).asInt()).toBe(77)
        expect(BinaryValue.ofString("12.9").asInt()).toBe(12)
        expect(BinaryValue.ofBoolean(false).asInt()).toBe(0)
        expect(BinaryValue.ofBoolean(true).asInt()).toBe(1)

        expect(BinaryValue.ofDate(888L).asLong()).toBe(888L)
        expect(BinaryValue.ofUid(999UL).asLong()).toBe(999L)
        expect(BinaryValue.ofString("15.0").asLong()).toBe(15L)
        expect(BinaryValue.ofBoolean(true).asLong()).toBe(1L)

        expect(BinaryValue.ofInt32(7).asULong()).toBe(7UL)
        expect(BinaryValue.ofString("19").asULong()).toBe(19UL)
        expect(BinaryValue.ofBoolean(true).asULong()).toBe(1UL)
        expect(BinaryValue.Null.asULong(3UL)).toBe(3UL)

        expect(BinaryValue.ofUInt64(6UL).asFloat()).toBe(6f)
        expect(BinaryValue.ofString("2.5").asFloat()).toBe(2.5f)
        expect(BinaryValue.ofBoolean(true).asFloat()).toBe(1f)
        expect(BinaryValue.Null.asFloat(4f)).toBe(4f)

        expect(BinaryValue.ofUInt64(6UL).asDouble()).toBe(6.0)
        expect(BinaryValue.ofDate(10L).asDouble()).toBe(10.0)
        expect(BinaryValue.ofString("3.25").asDouble()).toBe(3.25)
        expect(BinaryValue.ofBoolean(true).asDouble()).toBe(1.0)
        expect(BinaryValue.Null.asDouble(5.5)).toBe(5.5)

        // asString branches
        expect(BinaryValue.ofFloat64(-0.0).asString()).toBe("-0.0")
        expect(BinaryValue.ofFloat64(Double.NaN).asString()).toBe("NaN")
        expect(BinaryValue.ofUInt64(10UL).asString()).toBe("10")
        expect(BinaryValue.ofUid(20UL).asString()).toBe("20")
        expect(BinaryValue.ofDate(30L).asString()).toBe("30")
        expect(BinaryValue.ofBoolean(false).asString()).toBe("false")
        expect(BinaryValue.Null.asString("def")).toBe("def")
        expect(BinaryValue.ofArray(emptyList()).asString("fallback")).toBe("fallback")
        expect(BinaryValue.ofInt32(1).toAny()).toBe(1)

        // equals matrix across distinct values & bytes null checks
        for (i in kinds.indices) {
            expect(kinds[i] == kinds[i]).toBe(true)
            expect(kinds[i].equals("not-bv")).toBe(false)
            if (i + 1 < kinds.size) {
                expect(kinds[i] == kinds[i + 1]).toBe(false)
            }
        }
        val bytesNullA = BinaryValue(BinaryValueKind.BYTES, bytes = null)
        val bytesNullB = BinaryValue(BinaryValueKind.BYTES, bytes = null)
        expect(bytesNullA == bytesNullB).toBe(true)
        expect(bytesNullA == BinaryValue.ofBytes(byteArrayOf(1))).toBe(false)
        expect(BinaryValue.ofBytes(byteArrayOf(1)) == BinaryValue.ofBytes(byteArrayOf(2))).toBe(false)
    }

    it("covers BinaryJson lenient decoder across all 16 tags, truncated payloads, and decodeAs/Promise wrappers") {
        val fullPayload = BinaryValue.ofObject(
            linkedMapOf(
                "n" to BinaryValue.Null,
                "bt" to BinaryValue.ofBoolean(true),
                "bf" to BinaryValue.ofBoolean(false),
                "i8" to BinaryValue.ofInt8((-3).toByte()),
                "i16" to BinaryValue.ofInt16((-300).toShort()),
                "i32" to BinaryValue.ofInt32(70_000),
                "i64" to BinaryValue.ofInt64(9_000_000_000L),
                "u64" to BinaryValue.ofUInt64(123456789012345UL),
                "dt" to BinaryValue.ofDate(1_700_000_000_000L),
                "uid" to BinaryValue.ofUid(42UL),
                "f32" to BinaryValue.ofFloat32(1.5f),
                "f64" to BinaryValue.ofFloat64(2.75),
                "str" to BinaryValue.ofString("hello"),
                "bytes" to BinaryValue.ofBytes(byteArrayOf(1, 2, 3)),
                "arr" to BinaryValue.ofArray(listOf(BinaryValue.ofInt32(9), BinaryValue.ofString("x"))),
                "map" to BinaryValue.ofMap(linkedMapOf("m" to BinaryValue.ofBoolean(true)))
            )
        )

        // Plain encodeValue converts UINT64/DATE/UID to INT64 tag; BTF1 preserves extended tags
        val plainBytes = BinaryJson.encodeValue(fullPayload)
        val plainLenient = BinaryJson.decodeValue(plainBytes)
        expect(plainLenient["i32"]?.asInt()).toBe(70_000)
        expect(plainLenient["map"]?.kind).toBe(BinaryValueKind.MAP)

        val btfBytes = BinaryJson.encodeBtf1Value(fullPayload)
        val rawExtendedPayload = btfBytes.copyOfRange(4, btfBytes.size)
        val extLenient = BinaryJson.decodeValue(rawExtendedPayload)
        expect(extLenient["u64"]?.asULong()).toBe(123456789012345UL)
        expect(extLenient["dt"]?.asDateEpochMillisOrNull()).toBe(1_700_000_000_000L)
        expect(extLenient["uid"]?.asUidOrNull()).toBe(42UL)
        expect(extLenient["arr"]?.arrayElements?.size).toBe(2)

        // Lenient truncated tags fallback cleanly without throwing
        expect(BinaryJson.decodeValue(ByteArray(0))).toBe(BinaryValue.Null)
        expect(BinaryJson.decodeValue(KNodeBuffer.EMPTY)).toBe(BinaryValue.Null)
        expect(BinaryJson.decodeValue(ByteBuffer.EMPTY)).toBe(BinaryValue.Null)
        expect(BinaryJson.decodeValue(byteArrayOf(BinaryJson.TYPE_SHORT))).toEqual(BinaryValue.ofInt16(0))
        expect(BinaryJson.decodeValue(byteArrayOf(BinaryJson.TYPE_INT))).toEqual(BinaryValue.ofInt32(0))
        expect(BinaryJson.decodeValue(byteArrayOf(BinaryJson.TYPE_LONG))).toEqual(BinaryValue.ofInt64(0L))
        expect(BinaryJson.decodeValue(byteArrayOf(BinaryJson.TYPE_UINT64))).toEqual(BinaryValue.ofUInt64(0UL))
        expect(BinaryJson.decodeValue(byteArrayOf(BinaryJson.TYPE_DATE))).toEqual(BinaryValue.ofDate(0L))
        expect(BinaryJson.decodeValue(byteArrayOf(BinaryJson.TYPE_UID))).toEqual(BinaryValue.ofUid(0UL))
        expect(BinaryJson.decodeValue(byteArrayOf(BinaryJson.TYPE_FLOAT))).toEqual(BinaryValue.ofFloat32(0f))
        expect(BinaryJson.decodeValue(byteArrayOf(BinaryJson.TYPE_DOUBLE))).toEqual(BinaryValue.ofFloat64(0.0))
        expect(BinaryJson.decodeValue(byteArrayOf(BinaryJson.TYPE_ARRAY))).toEqual(BinaryValue.ofArray(emptyList()))
        expect(BinaryJson.decodeValue(byteArrayOf(BinaryJson.TYPE_MAP))).toEqual(BinaryValue.ofMap(emptyMap()))
        expect(BinaryJson.decodeValue(byteArrayOf(BinaryJson.TYPE_STRING, 0, 0, 0, 10, 65)).asString()).toBe("")

        // decodeBtf1 / decodeAnyOrNull / decodeAs(readable)
        expect(BinaryJson.decodeBtf1(ByteArray(2))).toBe(BinaryValue.Null)
        expect(BinaryJson.decodeAnyOrNull(btfBytes)?.get("uid")?.asUidOrNull()).toBe(42UL)
        expect(BinaryJson.decodeAnyOrNull(plainBytes)?.get("str")?.asString()).toBe("hello")
        val stream = PassThrough(KNodeStreamOptions())
        BinaryJson.encodeAsync(linkedMapOf("k" to "v"), stream, endStream = true)
        val decodedMap = BinaryJson.decode(stream) as Map<*, *>
        expect(decodedMap["k"]).toBe("v")

        val stream2 = PassThrough(KNodeStreamOptions())
        stream2.end(KNodeBuffer.from(byteArrayOf(BinaryJson.TYPE_NULL)))
        expect(BinaryJson.decodeAs<Pass2Serializable>(stream2)).toBeNull()
    }

    it("covers BinaryObjectCodec primitive arrays, BinarySerializableObject, enum, and invalid type conversions") {
        val sampleObj = Pass2Serializable("widgets", 4)
        val encoded = BinaryObjectCodec.toValue(sampleObj)
        expect(encoded["label"]?.asString()).toBe("widgets")
        val decoded = BinaryObjectCodec.fromValue(encoded, Pass2Serializable::class, Pass2Serializable("", 0))
        expect(decoded).toEqual(sampleObj)

        expect(BinaryObjectCodec.toValue('K').asString()).toBe("K")
        expect(BinaryObjectCodec.fromValue<Char>(BinaryValue.ofString("B"))).toBe('B')
        expect(BinaryObjectCodec.fromValue<Char>(BinaryValue.ofInt32(66))).toBe('6')
        expect(BinaryObjectCodec.fromValue<Char>(BinaryValue.ofArray(emptyList()), 'Z')).toBe('Z')
        expect(BinaryObjectCodec.fromValue<Char>(BinaryValue.Null, 'Z')).toBe('Z')

        val shorts = BinaryObjectCodec.toValue(shortArrayOf(1, 2))
        expect(BinaryObjectCodec.fromValue<ShortArray>(shorts)?.toList()).toEqual(listOf(1.toShort(), 2.toShort()))
        val longs = BinaryObjectCodec.toValue(longArrayOf(10L, 20L))
        expect(BinaryObjectCodec.fromValue<LongArray>(longs)?.toList()).toEqual(listOf(10L, 20L))
        val floats = BinaryObjectCodec.toValue(floatArrayOf(1.5f))
        expect(BinaryObjectCodec.fromValue<FloatArray>(floats)?.toList()).toEqual(listOf(1.5f))
        val doubles = BinaryObjectCodec.toValue(doubleArrayOf(2.5))
        expect(BinaryObjectCodec.fromValue<DoubleArray>(doubles)?.toList()).toEqual(listOf(2.5))
        val bools = BinaryObjectCodec.toValue(booleanArrayOf(true, false))
        expect(BinaryObjectCodec.fromValue<BooleanArray>(bools)?.toList()).toEqual(listOf(true, false))
        val charsFromStr = BinaryObjectCodec.toValue(charArrayOf('a', 'b'))
        expect(BinaryObjectCodec.fromValue<CharArray>(charsFromStr)?.concatToString()).toBe("ab")
        val charsFromArr = BinaryValue.ofArray(listOf(BinaryValue.ofString("X"), BinaryValue.ofInt32(89)))
        expect(BinaryObjectCodec.fromValue<CharArray>(charsFromArr)?.concatToString()).toBe("X8")

        // Fallback defaultValue on mismatched kinds
        expect(BinaryObjectCodec.fromValue(BinaryValue.ofInt32(1), ShortArray::class)).toBeNull()
        expect(BinaryObjectCodec.fromValue(BinaryValue.ofInt32(1), LongArray::class)).toBeNull()
        expect(BinaryObjectCodec.fromValue(BinaryValue.ofInt32(1), FloatArray::class)).toBeNull()
        expect(BinaryObjectCodec.fromValue(BinaryValue.ofInt32(1), DoubleArray::class)).toBeNull()
        expect(BinaryObjectCodec.fromValue(BinaryValue.ofInt32(1), BooleanArray::class)).toBeNull()
        expect(BinaryObjectCodec.fromValue(BinaryValue.ofInt32(1), CharArray::class)).toBeNull()
        BinaryObjectCodec.registerTypeAdapter(
            Pass2CodecColor::class,
            object : BinaryTypeAdapter<Pass2CodecColor> {
                override fun toValue(value: Pass2CodecColor): BinaryValue = BinaryValue.ofString(value.name)
                override fun fromValue(value: BinaryValue): Pass2CodecColor =
                    Pass2CodecColor.entries.first { it.name == value.asString() }
            }
        )
        expect(BinaryObjectCodec.fromValue<Pass2CodecColor>(BinaryValue.ofString("BLUE"))).toBe(Pass2CodecColor.BLUE)
        expect(BinaryObjectCodec.fromValue<Pass2Serializable>(BinaryValue.ofInt32(1))).toBeNull()

        val unreflJson = BinaryObjectCodec.encodeToJson(UnreflectableStub("x"))
        expect(reflCheckString(BinaryObjectCodec.toValue(UnreflectableStub("x")), unreflJson)).toBe(true)
    }

    it("covers BinaryPlist malformed trailers, self-referential cycles, XML tags, pre-1970 dates, and CF\$UID") {
        fun craftTrailer(
            body: ByteArray,
            offsetIntSize: Int,
            objectRefSize: Int,
            numObjects: Long,
            topObjIdx: Long,
            offsets: LongArray? = null
        ): ByteArray {
            val w = WritableByteBuffer(byteOrder = ByteOrder.BIG_ENDIAN)
            w.writeText("bplist00", "ascii")
            w.writeBytes(body)
            val tableStart = w.size
            if (offsets != null) {
                for (off in offsets) {
                    if (offsetIntSize == 1) w.writeByte(off.toByte()) else w.writeInt(off.toInt(), ByteOrder.BIG_ENDIAN)
                }
            } else {
                w.writeByte(8)
            }
            repeat(6) { w.writeByte(0) }
            w.writeByte(offsetIntSize.toByte())
            w.writeByte(objectRefSize.toByte())
            w.writeLong(numObjects, ByteOrder.BIG_ENDIAN)
            w.writeLong(topObjIdx, ByteOrder.BIG_ENDIAN)
            w.writeLong(tableStart.toLong(), ByteOrder.BIG_ENDIAN)
            return w.toByteArray()
        }

        // Invalid trailer configs
        expect(BinaryPlist.decodeValueOrNull(craftTrailer(byteArrayOf(0x00), 3, 1, 1, 0))).toBeNull()
        expect(BinaryPlist.decodeValueOrNull(craftTrailer(byteArrayOf(0x00), 1, 3, 1, 0))).toBeNull()
        expect(BinaryPlist.decodeValueOrNull(craftTrailer(byteArrayOf(0x00), 1, 1, 0, 0))).toBeNull()
        expect(BinaryPlist.decodeValueOrNull(craftTrailer(byteArrayOf(0x00), 1, 1, 1, 5))).toBeNull()
        expect(BinaryPlist.decodeValueOrNull(craftTrailer(byteArrayOf(0x00), 1, 1, 1, 0, longArrayOf(0L)))).toBeNull()

        // Cycle in array: 0xA1 0x00 references index 0
        expect(BinaryPlist.decodeValueOrNull(craftTrailer(byteArrayOf(0xA1.toByte(), 0x00), 1, 1, 1, 0))).toBeNull()
        // Out-of-bounds ref in array & non-string dict key
        expect(BinaryPlist.decodeValueOrNull(craftTrailer(byteArrayOf(0xA1.toByte(), 0x05), 1, 1, 1, 0))).toBeNull()
        expect(BinaryPlist.decodeValueOrNull(craftTrailer(byteArrayOf(0xD1.toByte(), 0x01, 0x01, 0x09), 1, 1, 2, 0, longArrayOf(8L, 11L)))).toBeNull()
        // Bad length marker: 0x4F 0x20 (non-int length marker) & 0x4F 0x14 (intLow > 3)
        expect(BinaryPlist.decodeValueOrNull(craftTrailer(byteArrayOf(0x4F, 0x20), 1, 1, 1, 0))).toBeNull()
        expect(BinaryPlist.decodeValueOrNull(craftTrailer(byteArrayOf(0x4F, 0x14), 1, 1, 1, 0))).toBeNull()

        // XML prolog, DOCTYPE, comments, self-closing tags, CF$UID, XML escapes, and pre-1970 leap-year date
        val complexXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
            <!-- header comment -->
            <plist version="1.0">
              <dict>
                <key>emptyDict</key><dict/>
                <key>emptyArr</key><array/>
                <key>emptyStr</key><string/>
                <key>t</key><true/>
                <key>f</key><false/>
                <key>esc</key><string>&lt;a&gt;&amp;&apos;&quot;</string>
                <key>u64</key><integer>18446744073709551615</integer>
                <key>real</key><real>2.5</real>
                <key>data</key><data>AQID</data>
                <key>preEpoch</key><date>1964-02-29T12:00:00Z</date>
                <key>ref</key><dict><key>CF${'$'}UID</key><integer>42</integer></dict>
              </dict>
            </plist>
        """.trimIndent()
        val parsedXml = BinaryPlist.decodeXmlOrNull(complexXml)!!
        expect(parsedXml["esc"]?.asString()).toBe("<a>&'\"")
        expect(parsedXml["u64"]?.asULong()).toBe(ULong.MAX_VALUE)
        expect(parsedXml["real"]?.asDouble()).toBe(2.5)
        expect(parsedXml["data"]?.bytesOrNull()).toEqual(byteArrayOf(1, 2, 3))
        expect(parsedXml["preEpoch"]?.isDate).toBe(true)
        expect(parsedXml["ref"]?.asUidOrNull()).toBe(42UL)
        expect(BinaryPlist.decodeXmlOrNull("<plist></plist>")).toBe(BinaryValue.Null)
        expect(BinaryPlist.decodeXmlOrNull("<plist><unknown/></plist>")).toBeNull()
        expect(BinaryPlist.decodeXmlOrNull("<notplist/>")).toBeNull()
        expect(BinaryPlist.decodeXmlOrNull("<plist><date>bad-date</date></plist>")).toBeNull()

        val xmlStream = PassThrough(KNodeStreamOptions())
        xmlStream.end(KNodeBuffer.from(BinaryPlist.encodeXmlBytes(BinaryValue.ofObject(linkedMapOf("x" to BinaryValue.ofInt32(1))))))
        val decodedStreamMap = BinaryPlist.decodePromise(xmlStream).await() as Map<*, *>
        expect(decodedStreamMap["x"]).toBe(1)
    }
}

private fun reflCheckString(value: BinaryValue, json: String): Boolean =
    (value.isObject || value.isString) && json.isNotEmpty()
