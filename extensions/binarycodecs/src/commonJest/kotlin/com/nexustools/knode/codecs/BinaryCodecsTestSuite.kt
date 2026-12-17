package com.nexustools.knode.codecs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.stream.PassThrough

@JestSuite
val binaryCodecsSuite = jestSuite("BinaryCodecs") {
    describe("ByteBuffer and KNodeBuffer zero-copy interop") {
        it("reads and writes all primitives in little and big endian") {
            val buf = ByteBuffer.allocate(64, ByteOrder.BIG_ENDIAN)
            buf.writeByte(-5)
            buf.writeShort(12345)
            buf.writeInt(0x12345678)
            buf.writeUnsignedInt(0xABCDEF, 3)
            buf.writeLong(0x0102030405060708L)
            buf.writeFloat(3.5f)
            buf.writeDouble(9.25)
            buf.writeBoolean(true)
            buf.flip()

            expect(buf.readByte()).toBe((-5).toByte())
            expect(buf.readShort()).toBe(12345.toShort())
            expect(buf.readInt()).toBe(0x12345678)
            expect(buf.readUnsignedInt(3)).toBe(0xABCDEFu)
            expect(buf.readLong()).toBe(0x0102030405060708L)
            expect(buf.readFloat()).toBe(3.5f)
            expect(buf.readDouble()).toBe(9.25)
            expect(buf.readBoolean()).toBe(true)
            expect(buf.hasRemaining).toBe(false)
        }

        it("shares memory zero-copy between ByteBuffer slice and KNodeBuffer") {
            val knodeRaw = KNodeBuffer.from(byteArrayOf(10, 20, 30, 40, 50, 60))
            val slice = knodeRaw.subarray(2, 5) // [30, 40, 50]
            val view = ByteBuffer.wrap(slice, ByteOrder.LITTLE_ENDIAN)

            expect(view.size).toBe(3)
            expect(view.readByte(0)).toBe(30.toByte())
            expect(view.readByte(2)).toBe(50.toByte())

            view.writeByte(1, 99.toByte())
            expect(knodeRaw[3]).toBe(99.toByte())
            expect(slice[1]).toBe(99.toByte())

            val backToKNode = view.toKNodeBuffer()
            expect(backToKNode.length).toBe(3)
            expect(backToKNode[1]).toBe(99.toByte())
            backToKNode[0] = 77.toByte()
            expect(knodeRaw[2]).toBe(77.toByte())
        }

        it("supports encoding round-trips for hex, base64, and utf16be") {
            val original = ByteArray(4) { (it + 1).toByte() }
            val buf = ByteBuffer.wrap(original)
            val hex = buf.toHexString()
            val b64 = buf.toBase64()
            expect(hex).toBe("01020304")
            expect(ByteBuffer.fromHex(hex).toByteArray()).toEqual(original)
            expect(ByteBuffer.fromBase64(b64).toByteArray()).toEqual(original)

            val utf16Buf = ByteBuffer.fromString("A\u00E9", "utf16be")
            expect(utf16Buf.toString("utf16be")).toBe("A\u00E9")
        }
    }

    describe("BinaryJson 13-tag format and BTF1 envelope") {
        beforeEach {
            BinaryObjectCodec.clearRegistrations()
            BinaryCodecRegistry.unregister(SampleSerializableRecord::class)
        }

        afterEach {
            BinaryObjectCodec.clearRegistrations()
            BinaryCodecRegistry.unregister(SampleSerializableRecord::class)
        }

        it("round-trips all 13 BinaryJson tags faithfully") {
            val payload = BinaryValue.ofObject(
                linkedMapOf(
                    "nullVal" to BinaryValue.Null,
                    "boolTrue" to BinaryValue.ofBoolean(true),
                    "boolFalse" to BinaryValue.ofBoolean(false),
                    "int8Val" to BinaryValue.ofInt8((-42).toByte()),
                    "int16Val" to BinaryValue.ofInt16((-1234).toShort()),
                    "int32Val" to BinaryValue.ofInt32(987654),
                    "int64Val" to BinaryValue.ofInt64(9_000_000_000_000L),
                    "float32Val" to BinaryValue.ofFloat32(1.25f),
                    "float64Val" to BinaryValue.ofFloat64(3.141592653589793),
                    "strVal" to BinaryValue.ofString("hello knode 🚀"),
                    "bytesVal" to BinaryValue.ofBytes(byteArrayOf(0x01, 0x02, 0x7F, -1)),
                    "arrayVal" to BinaryValue.ofArray(
                        listOf(BinaryValue.ofInt32(1), BinaryValue.ofString("two"))
                    ),
                    "mapVal" to BinaryValue.ofMap(linkedMapOf("nested" to BinaryValue.ofBoolean(true)))
                )
            )

            val encoded = BinaryJson.encodeValue(payload)
            expect(encoded[0]).toBe(BinaryJson.TYPE_OBJECT)
            expect(BinaryJson.isBinaryJson(encoded)).toBe(true)

            val decoded = BinaryJson.decodeValueOrNull(encoded)
            expect(decoded).toBeNotNull()
            expect(decoded).toEqual(payload)
            expect(decoded!!["bytesVal"]?.bytesOrNull()).toEqual(byteArrayOf(0x01, 0x02, 0x7F, -1))
            expect(decoded["mapVal"]?.kind).toBe(BinaryValueKind.MAP)
            expect(decoded["int8Val"]?.kind).toBe(BinaryValueKind.INT8)
            expect(decoded["int16Val"]?.kind).toBe(BinaryValueKind.INT16)
        }

        it("rejects corrupt, truncated, trailing-byte, and over-deep BinaryJson payloads strictly") {
            expect(BinaryJson.decodeValueOrNull(ByteArray(0))).toBeNull()
            expect(BinaryJson.decodeValueOrNull(byteArrayOf(0x7F))).toBeNull()

            val valid = BinaryJson.encodeValue(BinaryValue.ofString("abc"))
            expect(BinaryJson.decodeValueOrNull(valid.copyOf(valid.size - 1))).toBeNull()
            expect(BinaryJson.decodeValueOrNull(valid + byteArrayOf(0x00))).toBeNull()

            val deepWriter = WritableByteBuffer(byteOrder = ByteOrder.BIG_ENDIAN)
            repeat(520) {
                deepWriter.writeByte(BinaryJson.TYPE_ARRAY)
                deepWriter.writeInt(1, ByteOrder.BIG_ENDIAN)
            }
            deepWriter.writeByte(BinaryJson.TYPE_NULL)
            expect(BinaryJson.decodeValueOrNull(deepWriter.toByteArray())).toBeNull()
        }

        it("preserves UInt64, Date, and Uid inside BTF1 framed payloads") {
            val timestamp = 1_764_260_000_123L
            val root = BinaryValue.ofObject(
                linkedMapOf(
                    "createdAt" to BinaryValue.ofDate(timestamp),
                    "uid" to BinaryValue.ofUid(0xDEADBEEFCAFEUL),
                    "u64" to BinaryValue.ofUInt64(ULong.MAX_VALUE)
                )
            )

            val framed = BinaryJson.encodeBtf1Value(root)
            expect(BinaryJson.isBtf1(framed)).toBe(true)
            val decoded = BinaryJson.decodeBtf1OrNull(framed)
            expect(decoded).toEqual(root)
            expect(decoded!!["createdAt"]?.kind).toBe(BinaryValueKind.DATE)
            expect(decoded["uid"]?.kind).toBe(BinaryValueKind.UID)
            expect(decoded["u64"]?.kind).toBe(BinaryValueKind.UINT64)
            expect(decoded["u64"]?.unsignedLongValue).toBe(ULong.MAX_VALUE)
        }

        it("supports BinaryCodecRegistry reflection-free serialization and JSON interop") {
            BinaryCodecRegistry.ensureInitialized()
            expect(BinaryCodecRegistry.hasCodec<SampleSerializableRecord>()).toBe(false)
            expect(BinaryCodecRegistry.codecFor(SampleSerializableRecord::class)).toBeNull()
            expect(BinaryCodecRegistry.encode("unregistered")).toBeNull()
            expect(BinaryCodecRegistry.encode("unregistered", String::class)).toBeNull()
            expect(BinaryCodecRegistry.decode(SampleSerializableRecord::class, BinaryValue.Null)).toBeNull()
            expect(BinaryCodecRegistry.decode(SampleSerializableRecord::class, BinaryValue.ofInt32(1))).toBeNull()
            BinaryCodecRegistry.unregister<SampleSerializableRecord>()

            BinaryCodecRegistry.register(SampleSerializableCodec)
            expect(BinaryCodecRegistry.hasCodec<SampleSerializableRecord>()).toBe(true)
            expect(BinaryCodecRegistry.codecFor(SampleSerializableRecord::class)).toBeNotNull()

            val input = SampleSerializableRecord(id = 42, label = "ipc-node")
            val encoded = BinaryJson.encodeDataClass(input)
            val decoded = BinaryJson.decodeDataClass(encoded, SampleSerializableRecord::class)
            expect(decoded).toEqual(input)

            val encodedExplicit = BinaryCodecRegistry.encode(input, SampleSerializableRecord::class)!!
            expect(BinaryCodecRegistry.decode(SampleSerializableRecord::class, encodedExplicit)).toEqual(input)
            val encodedFallback = BinaryCodecRegistry.encode<Any>(input, Any::class)!!
            expect(BinaryCodecRegistry.decode(SampleSerializableRecord::class, encodedFallback)).toEqual(input)

            val json = BinaryObjectCodec.valueToJson(BinaryCodecRegistry.encode(input)!!)
            val parsed = BinaryObjectCodec.jsonToValue(json)
            expect(parsed["id"]?.asInt()).toBe(42)
            expect(parsed["label"]?.asString()).toBe("ipc-node")

            BinaryCodecRegistry.unregister<SampleSerializableRecord>()
            expect(BinaryCodecRegistry.hasCodec<SampleSerializableRecord>()).toBe(false)
        }
    }

    describe("BinaryPlist bplist00 and XML compatibility") {
        it("round-trips bplist00 primitives, CoreData Date, UID, UTF-16BE, UInt64, and NSData") {
            val dateMs = 1_700_000_000_000L
            val root = BinaryValue.ofObject(
                linkedMapOf(
                    "ascii" to BinaryValue.ofString("knode-plist"),
                    "unicode" to BinaryValue.ofString("hello \u3053\u3093\u306B\u3061\u306F"),
                    "flag" to BinaryValue.ofBoolean(true),
                    "byteVal" to BinaryValue.ofInt8(7),
                    "longVal" to BinaryValue.ofInt64(1234567890123L),
                    "u64Max" to BinaryValue.ofUInt64(ULong.MAX_VALUE),
                    "dblVal" to BinaryValue.ofFloat64(42.5),
                    "when" to BinaryValue.ofDate(dateMs),
                    "archiveRef" to BinaryValue.ofUid(1029384756UL),
                    "blob" to BinaryValue.ofBytes(byteArrayOf(0x10, 0x20, 0x30)),
                    "items" to BinaryValue.ofArray(listOf(BinaryValue.ofInt32(1), BinaryValue.ofInt32(2)))
                )
            )

            val bytes = BinaryPlist.encodeValue(root)
            expect(BinaryPlist.isBinaryPlist(bytes)).toBe(true)

            val decoded = BinaryPlist.decodeValueOrNull(bytes)
            expect(decoded).toBeNotNull()
            expect(decoded!!["ascii"]?.asString()).toBe("knode-plist")
            expect(decoded["unicode"]?.asString()).toBe("hello \u3053\u3093\u306B\u3061\u306F")
            expect(decoded["u64Max"]?.asULong()).toBe(ULong.MAX_VALUE)
            expect(decoded["when"]?.kind).toBe(BinaryValueKind.DATE)
            expect(decoded["when"]?.dateEpochMillis).toBe(dateMs)
            expect(decoded["archiveRef"]?.kind).toBe(BinaryValueKind.UID)
            expect(decoded["archiveRef"]?.uidValue).toBe(1029384756UL)
            expect(decoded["blob"]?.bytesOrNull()).toEqual(byteArrayOf(0x10, 0x20, 0x30))
        }

        it("rejects cyclic references and corrupt bplist00 headers") {
            expect(BinaryPlist.decodeValueOrNull("not-a-plist".encodeToByteArray())).toBeNull()

            // Craft a minimal bplist00 with object 0 = Array pointing back to object 0 (cycle).
            val corrupt = WritableByteBuffer(byteOrder = ByteOrder.BIG_ENDIAN)
            corrupt.writeText("bplist00", "ascii")
            corrupt.writeByte(0xA1.toByte()) // array of 1 element
            corrupt.writeByte(0x00) // ref -> 0 (cycle)
            corrupt.writeByte(8) // offset table[0] = 8
            repeat(6) { corrupt.writeByte(0) }
            corrupt.writeByte(1) // offsetIntSize
            corrupt.writeByte(1) // objectRefSize
            corrupt.writeLong(1L, ByteOrder.BIG_ENDIAN) // numObjects
            corrupt.writeLong(0L, ByteOrder.BIG_ENDIAN) // topObject
            corrupt.writeLong(10L, ByteOrder.BIG_ENDIAN) // offsetTableStart
            expect(BinaryPlist.decodeValueOrNull(corrupt.toByteArray())).toBeNull()
        }

        it("handles large object tables exceeding 256 objects") {
            val largeArray = (0 until 320).map { BinaryValue.ofString("item-$it") }
            val bytes = BinaryPlist.encodeValue(BinaryValue.ofArray(largeArray))
            val decoded = BinaryPlist.decodeValueOrNull(bytes)
            expect(decoded).toBeNotNull()
            expect(decoded!!.arrayElements).toHaveLength(320)
            expect(decoded.arrayElements[319].asString()).toBe("item-319")
        }

        it("encodes and parses Apple XML plist documents with Date, Data, UID, and entities") {
            val doc = BinaryValue.ofObject(
                linkedMapOf(
                    "title" to BinaryValue.ofString("<KNode & \"Codecs\">"),
                    "enabled" to BinaryValue.ofBoolean(true),
                    "count" to BinaryValue.ofInt32(7),
                    "ratio" to BinaryValue.ofFloat64(0.75),
                    "stamp" to BinaryValue.ofDate(1_700_000_000_000L),
                    "uid" to BinaryValue.ofUid(99UL),
                    "raw" to BinaryValue.ofBytes(byteArrayOf(1, 2, 3))
                )
            )
            val xml = BinaryPlist.encodeXmlValue(doc)
            expect(BinaryPlist.isXmlPlist(xml)).toBe(true)

            val parsed = BinaryPlist.decodeAutoOrNull(xml.encodeToByteArray())
            expect(parsed).toEqual(doc)
        }
    }

    describe("BinaryBufferStreamAdapter async streams") {
        it("streams BinaryJson and BinaryPlist through knode Readable and Writable") {
            val value = BinaryValue.ofObject(
                linkedMapOf(
                    "service" to BinaryValue.ofString("knode-ipc"),
                    "seq" to BinaryValue.ofInt64(99999L),
                    "payload" to BinaryValue.ofBytes(byteArrayOf(5, 6, 7, 8))
                )
            )

            val pipe = PassThrough(KNodeStreamOptions())
            BinaryJson.encodeValueAsync(value, pipe, endStream = true)
            val decodedJson = BinaryJson.decodeValue(pipe)
            expect(decodedJson).toEqual(value)

            val plistWriter = WritableByteBuffer(byteOrder = ByteOrder.BIG_ENDIAN)
            val plistSink = BinaryBufferStreamAdapter.toWritable(plistWriter)
            BinaryPlist.encodeValueAsync(value, plistSink, endStream = true)

            val plistSource = BinaryBufferStreamAdapter.toReadable(
                buffer = plistWriter.toByteBufferView(),
                chunkSize = 5
            )
            val decodedPlist = BinaryPlist.decodeValue(plistSource)
            expect(decodedPlist).toEqual(value)
        }
    }
}

private data class SampleSerializableRecord(
    val id: Int,
    val label: String
)

private object SampleSerializableCodec : BinaryCodec<SampleSerializableRecord> {
    override fun encode(value: SampleSerializableRecord): BinaryValue =
        BinaryValue.ofObject(
            linkedMapOf(
                "id" to BinaryValue.ofInt32(value.id),
                "label" to BinaryValue.ofString(value.label)
            )
        )

    override fun decode(value: BinaryValue): SampleSerializableRecord =
        SampleSerializableRecord(
            id = value["id"]?.asInt() ?: 0,
            label = value["label"]?.asString() ?: ""
        )
}
