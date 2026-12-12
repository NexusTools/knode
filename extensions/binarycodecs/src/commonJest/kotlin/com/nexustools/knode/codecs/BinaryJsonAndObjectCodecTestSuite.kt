package com.nexustools.knode.codecs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.stream.PassThrough

private enum class SampleDirection {
    NORTH,
    SOUTH
}

private class CustomSerializableNote(
    val title: String,
    val priority: Int
) : BinarySerializableObject {
    override fun toBinaryMap(): Map<String, Any?> = linkedMapOf(
        "title" to title,
        "priority" to priority
    )

    override fun fromBinaryFields(fields: Map<String, BinaryValue>): Any = CustomSerializableNote(
        title = fields["title"]?.asString() ?: "",
        priority = fields["priority"]?.asInt() ?: 0
    )

    override fun equals(other: Any?): Boolean =
        other is CustomSerializableNote && title == other.title && priority == other.priority

    override fun hashCode(): Int = 31 * title.hashCode() + priority
}

private data class SampleAdaptedToken(val raw: String)

private object SampleTokenAdapter : BinaryTypeAdapter<SampleAdaptedToken> {
    override fun toValue(value: SampleAdaptedToken): BinaryValue =
        BinaryValue.ofString("tok:${value.raw}")

    override fun fromValue(value: BinaryValue): SampleAdaptedToken {
        val str = value.asString() ?: throw IllegalArgumentException("missing token")
        return SampleAdaptedToken(str.removePrefix("tok:"))
    }
}

@JestSuite
val binaryJsonAndObjectCodecSuite = jestSuite("BinaryJsonAndObjectCodec") {
    beforeEach {
        BinaryObjectCodec.clearRegistrations()
        BinaryCodecRegistry.unregister<CustomSerializableNote>()
    }

    afterEach {
        BinaryObjectCodec.clearRegistrations()
        BinaryCodecRegistry.unregister<CustomSerializableNote>()
    }

    describe("BinaryJson encoding/decoding variants and error handling") {
        it("round-trips plain Any values, buffers, KNodeBuffers, and decodeAs") {
            val mapInput = linkedMapOf<String, Any?>(
                "b" to true,
                "i8" to 5.toByte(),
                "i16" to 300.toShort(),
                "i32" to 70000,
                "i64" to 9000000000L,
                "f32" to 1.5f,
                "f64" to 2.75,
                "str" to "knode",
                "bytes" to byteArrayOf(1, 2, 3),
                "arr" to listOf(1, "two", null)
            )

            val bytes = BinaryJson.encode(mapInput)
            val buf = BinaryJson.encodeToBuffer(mapInput)
            val kbuf = BinaryJson.encodeToKNodeBuffer(mapInput)

            expect(BinaryJson.isBinaryJson(bytes)).toBe(true)
            expect(BinaryJson.isBinaryJson(buf)).toBe(true)
            expect(BinaryJson.isBinaryJson(kbuf)).toBe(true)

            val decodedPlain = BinaryJson.decode(bytes) as Map<*, *>
            expect(decodedPlain["i32"]).toBe(70000)
            expect(decodedPlain["str"]).toBe("knode")
            expect(BinaryJson.decodeValueOrNull(kbuf)).toBeNotNull()
            expect(BinaryJson.decode(buf)).toEqual(decodedPlain)
            expect(BinaryJson.decode(kbuf)).toEqual(decodedPlain)

            val decodedMap = BinaryJson.decodeAs<Map<String, Any?>>(bytes)
            expect(decodedMap?.get("f64")).toBe(2.75)
            buf.rewind()
            val decodedFromBuf = BinaryJson.decodeAs<Map<String, Any?>>(buf)
            expect(decodedFromBuf?.get("b")).toBe(true)
        }

        it("rejects extended tags outside BTF1 in strict mode and handles BTF1 + lenient fallback") {
            val btfVal = BinaryValue.ofObject(
                linkedMapOf(
                    "u" to BinaryValue.ofUInt64(ULong.MAX_VALUE),
                    "d" to BinaryValue.ofDate(1_700_000_123_456L),
                    "uid" to BinaryValue.ofUid(0x123456789ABCDEF0UL)
                )
            )
            val btfBytes = BinaryJson.encodeBtf1Value(btfVal)
            expect(BinaryJson.isBtf1(btfBytes)).toBe(true)
            expect(BinaryJson.decodeAnyOrNull(btfBytes)).toEqual(btfVal)
            expect(BinaryJson.decodeBtf1(btfBytes)).toEqual(btfVal)

            // Raw extended tag without BTF1 header must fail strict decodeValueOrNull
            val withoutHeader = btfBytes.copyOfRange(4, btfBytes.size)
            expect(BinaryJson.decodeValueOrNull(withoutHeader)).toBeNull()
            expect(BinaryJson.isBtf1(byteArrayOf(0x42, 0x54, 0x46, 0x31))).toBe(false)
            expect(BinaryJson.decodeBtf1(byteArrayOf(1, 2, 3))).toBe(BinaryValue.Null)

            // Lenient decodeValue on truncated/empty payloads falls back safely
            expect(BinaryJson.decodeValue(ByteArray(0))).toBe(BinaryValue.Null)
            expect(BinaryJson.decodeValue(KNodeBuffer.EMPTY)).toBe(BinaryValue.Null)
            expect(BinaryJson.decodeValue(ByteBuffer.EMPTY)).toBe(BinaryValue.Null)
            val truncatedInt = byteArrayOf(BinaryJson.TYPE_INT, 0x01, 0x02)
            expect(BinaryJson.decodeValue(truncatedInt)).toEqual(BinaryValue.ofInt32(0))
            val truncatedStr = byteArrayOf(BinaryJson.TYPE_STRING, 0, 0, 0, 10, 65)
            expect(BinaryJson.decodeValue(truncatedStr)).toEqual(BinaryValue.ofString(""))
        }

        it("streams BTF1 and standard BinaryJson via encodeAsync/decodeAs") {
            val pipe = PassThrough(KNodeStreamOptions())
            val input = linkedMapOf("alpha" to 1, "beta" to "two")
            BinaryJson.encodeAsync(input, pipe, endStream = true)
            val decoded = BinaryJson.decodeAs<Map<String, Any?>>(pipe)
            expect(decoded?.get("alpha")).toBe(1)
            expect(decoded?.get("beta")).toBe("two")
        }
    }

    describe("BinaryObjectCodec conversions, factories, adapters, and JSON parser") {
        it("converts primitive arrays, collections, enums, BinarySerializableObject, and adapters") {
            BinaryObjectCodec.registerTypeAdapter(SampleTokenAdapter)
            BinaryObjectCodec.registerObjectFactory<CustomSerializableNote> { fields ->
                CustomSerializableNote(
                    title = fields["title"]?.asString() ?: "",
                    priority = fields["priority"]?.asInt() ?: 0
                )
            }

            val tokVal = BinaryObjectCodec.toValue(SampleAdaptedToken("xyz"))
            expect(tokVal.asString()).toBe("tok:xyz")
            expect(BinaryObjectCodec.fromValue<SampleAdaptedToken>(tokVal)?.raw).toBe("xyz")

            val note = CustomSerializableNote("audit", 9)
            val noteVal = BinaryObjectCodec.toValue(note)
            expect(BinaryObjectCodec.fromValue<CustomSerializableNote>(noteVal)).toEqual(note)

            // BinarySerializableObject fallback without registered factory
            BinaryObjectCodec.clearRegistrations()
            val constructed = BinaryObjectCodec.fromValue(
                noteVal,
                CustomSerializableNote::class,
                defaultValue = CustomSerializableNote("", 0)
            )
            expect(constructed).toEqual(note)

            expect(BinaryObjectCodec.fromValue<IntArray>(BinaryObjectCodec.toValue(intArrayOf(1, 2, 3))))
                .toEqual(intArrayOf(1, 2, 3))
            expect(BinaryObjectCodec.fromValue<LongArray>(BinaryObjectCodec.toValue(longArrayOf(4L, 5L))))
                .toEqual(longArrayOf(4L, 5L))
            expect(BinaryObjectCodec.fromValue<FloatArray>(BinaryObjectCodec.toValue(floatArrayOf(1.5f))))
                .toEqual(floatArrayOf(1.5f))
            expect(BinaryObjectCodec.fromValue<DoubleArray>(BinaryObjectCodec.toValue(doubleArrayOf(2.5))))
                .toEqual(doubleArrayOf(2.5))
            expect(BinaryObjectCodec.fromValue<BooleanArray>(BinaryObjectCodec.toValue(booleanArrayOf(true, false))))
                .toEqual(booleanArrayOf(true, false))
            expect(BinaryObjectCodec.fromValue<ShortArray>(BinaryObjectCodec.toValue(shortArrayOf(7, 8))))
                .toEqual(shortArrayOf(7, 8))
            expect(BinaryObjectCodec.fromValue<CharArray>(BinaryObjectCodec.toValue(charArrayOf('a', 'b'))))
                .toEqual(charArrayOf('a', 'b'))
            expect(BinaryObjectCodec.fromValue<ByteArray>(BinaryObjectCodec.toValue(byteArrayOf(9, 10))))
                .toEqual(byteArrayOf(9, 10))
            expect(BinaryObjectCodec.fromValue<KNodeBuffer>(BinaryObjectCodec.toValue(KNodeBuffer.from("buf")))?.toString(KNodeBufferEncoding.UTF8))
                .toBe("buf")
            expect(BinaryObjectCodec.fromValue<Set<*>>(BinaryObjectCodec.toValue(listOf("x", "y"))))
                .toEqual(linkedSetOf("x", "y"))
            expect(BinaryObjectCodec.toValue(SampleDirection.SOUTH).asString()).toBe("SOUTH")
        }

        it("parses and serializes JSON strings including escapes, scientific notation, and invalid JSON errors") {
            val complexJson = """
                {
                  "esc": "a\"b\\c\/d\b\f\n\r\t\u0041",
                  "neg": -42,
                  "big": 9000000000,
                  "sci": -1.25e2,
                  "arr": [true, false, null, []]
                }
            """.trimIndent()
            val parsed = BinaryObjectCodec.jsonToValue(complexJson)
            expect(parsed["esc"]?.asString()).toBe("a\"b\\c/d\b\u000C\n\r\tA")
            expect(parsed["neg"]?.asInt()).toBe(-42)
            expect(parsed["big"]?.asLong()).toBe(9000000000L)
            expect(parsed["sci"]?.asDouble()).toBe(-125.0)
            expect(parsed["arr"]?.get(2)?.isNull).toBe(true)

            val roundTrip = BinaryObjectCodec.encodeToJson(
                linkedMapOf("text" to "line1\nline2\u0007", "nan" to Double.NaN)
            )
            expect(roundTrip).toContain("\\n")
            expect(roundTrip).toContain("\\u0007")
            expect(roundTrip).toContain("\"nan\":null")

            expect(BinaryObjectCodec.jsonToValue("   ")).toBe(BinaryValue.Null)
            expect { BinaryObjectCodec.jsonToValue("{bad}") }.toThrow(IllegalArgumentException::class)
            expect { BinaryObjectCodec.jsonToValue("[1, 2") }.toThrow(IllegalArgumentException::class)
            expect { BinaryObjectCodec.jsonToValue("\"unterminated") }.toThrow(IllegalArgumentException::class)
            expect(BinaryObjectCodec.decodeFromJson<Int>("{invalid", defaultValue = -1)).toBe(-1)
        }
    }
}
