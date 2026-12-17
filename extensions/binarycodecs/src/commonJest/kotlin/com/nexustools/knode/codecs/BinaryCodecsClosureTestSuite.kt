package com.nexustools.knode.codecs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.stream.PassThrough
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

private data class ClosureBox(val id: Int, val tag: String)

private object ClosureBoxCodec : BinaryCodec<ClosureBox> {
    override fun encode(value: ClosureBox): BinaryValue =
        BinaryValue.ofObject(linkedMapOf("id" to BinaryValue.ofInt32(value.id), "tag" to BinaryValue.ofString(value.tag)))

    override fun decode(value: BinaryValue): ClosureBox =
        ClosureBox(value["id"]?.asInt() ?: 0, value["tag"]?.asString() ?: "")
}

@JestSuite
val binaryCodecsClosureSuite = jestSuite("BinaryCodecsClosure") {

    beforeEach {
        BinaryObjectCodec.clearRegistrations()
        BinaryCodecRegistry.unregister<ClosureBox>()
    }

    afterEach {
        BinaryObjectCodec.clearRegistrations()
        BinaryCodecRegistry.unregister<ClosureBox>()
    }

    it("covers BinaryCodecRegistry lock-free COW reads under concurrent registration/unregistration") {
        BinaryCodecRegistry.register(ClosureBoxCodec)
        val expected = ClosureBox(11, "fast")
        val decoded = coroutineScope {
            val readers = (1..8).map {
                async {
                    val v = BinaryCodecRegistry.encode(expected)!!
                    BinaryCodecRegistry.decode(ClosureBox::class, v)
                }
            }
            readers.awaitAll()
        }
        expect(decoded.all { it == expected }).toBe(true)
        BinaryCodecRegistry.unregister(ClosureBox::class)
        expect(BinaryCodecRegistry.hasCodec(ClosureBox::class)).toBe(false)
    }

    it("covers ByteBuffer, ReadableByteBuffer, and BinaryBufferStreamAdapter edge branches") {
        val backing = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val bb = ByteBuffer.wrap(backing, offset = 1, length = 6, byteOrder = ByteOrder.LITTLE_ENDIAN)
        expect(bb.isEmpty).toBe(false)
        expect(bb.isNotEmpty()).toBe(true)
        expect(bb[0]).toBe(2.toByte())
        bb[0] = 9
        expect(bb.get()).toBe(9.toByte())
        val dst = ByteArray(2)
        bb.get(dst, 0, 2)
        expect(dst).toEqual(byteArrayOf(3, 4))
        bb.put(10)
        bb.put(byteArrayOf(11, 12))
        bb.rewind()
        expect(bb.readUByte()).toBe(9.toUByte())
        expect(bb.readBoolean()).toBe(true)
        expect(bb.indexOf(12)).toBe(5)
        expect(bb.indexOf(99)).toBe(-1)

        val dup = bb.duplicate()
        val copy = bb.copy()
        expect(dup == copy).toBe(true)
        copy.fill(0x5A, 0, 2)
        expect(copy == dup).toBe(false)
        expect(copy.remainingByteArray().isNotEmpty()).toBe(true)
        expect(ByteBuffer.EMPTY.isEmpty).toBe(true)
        expect(ByteBuffer.EMPTY.toKNodeBuffer().length).toBe(0)
        expect(ByteBuffer.fromString("A\u00E9", "latin1").toString("latin1")).toBe("A\u00E9")
        expect(ByteBuffer.fromString("ABC", "ascii").toString("ascii")).toBe("ABC")
        expect(ByteBuffer.fromString("XY", "utf16le").toString("utf16le")).toBe("XY")
        expect { ByteBuffer.EMPTY.get() }.toThrow(IndexOutOfBoundsException::class)
        expect { ByteBuffer.EMPTY.put(1) }.toThrow(IndexOutOfBoundsException::class)

        bb.compact()
        bb.clear()
        val small = ByteBuffer.allocate(2)
        small.put(ByteBuffer.wrap(byteArrayOf(7, 8)))
        small.flip()
        expect(small.readShort()).toBe(((8 shl 8) or 7).toShort())
        expect { small.readShort() }.toThrow(IndexOutOfBoundsException::class)

        // ReadableByteBuffer
        val rbb = ReadableByteBuffer(
            ByteBuffer.allocate(64, ByteOrder.BIG_ENDIAN).apply {
                writeByte(1)
                writeBoolean(true)
                writeShort(1234)
                writeInt(0x01020304)
                writeUnsignedInt(0x112233, 3)
                writeLong(0x0102030405060708L)
                writeFloat(2.5f)
                writeDouble(6.5)
                writeString("hi", "ascii")
                flip()
            }
        )
        expect(rbb.nextByteOrNull()).toBe(1.toByte())
        expect(rbb.nextBoolean()).toBe(true)
        expect(rbb.nextUShort()).toBe(1234.toUShort())
        expect(rbb.nextUInt()).toBe(0x01020304u)
        expect(rbb.nextUnsignedInt(3)).toBe(0x112233u)
        expect(rbb.nextULong()).toBe(0x0102030405060708UL)
        expect(rbb.nextFloat()).toBe(2.5f)
        expect(rbb.nextDouble()).toBe(6.5)
        expect(rbb.nextString(2, "ascii")).toBe("hi")
        expect(rbb.nextByteOrNull()).toBeNull()
        expect(rbb.tryReadFully(1)).toBeNull()
        expect { rbb.readFully(1) }.toThrow(IndexOutOfBoundsException::class)
        expect(rbb.toKNodeBuffer().length).toBe(0)
        rbb.rewind()
        rbb.skip(2)
        expect(rbb.bytesRead > 0L).toBe(true)
        expect(rbb.nextKNodeBuffer(0).length).toBe(0)
        expect(rbb.readAllBuffer().size > 0).toBe(true)

        // Stream adapter DirectByteBufferWritableStream & suspend helpers
        val targetBb = ByteBuffer.allocate(2)
        val directWritable = BinaryBufferStreamAdapter.toWritable(targetBb)
        directWritable.end(KNodeBuffer.from(byteArrayOf(1, 2, 3, 4, 5))).await()
        expect(targetBb.size).toBe(5)

        val wbb = WritableByteBuffer()
        val wStream = BinaryBufferStreamAdapter.toWritable(wbb)
        wStream.end(KNodeBuffer.from("stream-ok")).await()
        expect(wbb.toString("utf8")).toBe("stream-ok")

        val pass = PassThrough(KNodeStreamOptions())
        BinaryBufferStreamAdapter.writeFrom(pass, wbb, endStream = true)
        expect(BinaryBufferStreamAdapter.readAllByteBuffer(pass).toString("utf8")).toBe("stream-ok")
    }

    it("covers BinaryObjectCodec JSON serializer/parser, BinaryValue kinds, BinaryJson, and BinaryPlist edges") {
        val rich = BinaryValue.ofObject(
            linkedMapOf(
                "n" to BinaryValue.Null,
                "b" to BinaryValue.ofBoolean(true),
                "u64" to BinaryValue.ofUInt64(ULong.MAX_VALUE),
                "d" to BinaryValue.ofDate(123456L),
                "uid" to BinaryValue.ofUid(99L),
                "nan" to BinaryValue.ofFloat32(Float.NaN),
                "inf" to BinaryValue.ofFloat64(Double.POSITIVE_INFINITY),
                "bytes" to BinaryValue.ofBytes(byteArrayOf(1, 2, 3)),
                "arr" to BinaryValue.ofArray(listOf(BinaryValue.ofInt8(10), BinaryValue.ofInt8(20))),
                "map" to BinaryValue.ofMap(linkedMapOf("k" to BinaryValue.ofString("esc\"\n\r\t\b\u000C\\\u0007"))),
                "sci" to BinaryValue.ofFloat64(1.25e2)
            )
        )
        val json = BinaryObjectCodec.valueToJson(rich)
        val parsed = BinaryObjectCodec.jsonToValue(json)
        expect(parsed["b"]?.asBoolean()).toBe(true)
        expect(parsed["nan"]).toBe(BinaryValue.Null)
        expect(parsed["inf"]).toBe(BinaryValue.Null)
        expect(BinaryObjectCodec.jsonToValue("")).toBe(BinaryValue.Null)
        expect(BinaryObjectCodec.jsonToValue("[\"\\u0041\\/\"]")[0]?.asString()).toBe("A/")
        expect(BinaryObjectCodec.decodeFromJson<ClosureBox>("{broken}", ClosureBox(9, "def")))
            .toEqual(ClosureBox(9, "def"))
        expect { BinaryObjectCodec.jsonToValue("{bad}") }.toThrow(IllegalArgumentException::class)
        expect { BinaryObjectCodec.jsonToValue("{\"a\":") }.toThrow(IllegalArgumentException::class)
        expect { BinaryObjectCodec.jsonToValue("[1,") }.toThrow(IllegalArgumentException::class)
        expect { BinaryObjectCodec.jsonToValue("\"unclosed") }.toThrow(IllegalArgumentException::class)
        expect { BinaryObjectCodec.jsonToValue("tru") }.toThrow(IllegalArgumentException::class)

        // BinaryValue coercions
        val byteArrVal = BinaryValue.ofArray(listOf(BinaryValue.ofInt32(65), BinaryValue.ofInt32(66)))
        expect(byteArrVal.asBytes()).toEqual(byteArrayOf(65, 66))
        expect(BinaryValue.ofArray(listOf(BinaryValue.ofString("x"))).asBytes(byteArrayOf(7))).toEqual(byteArrayOf(7))
        expect(BinaryValue.ofDate(555L).asDateEpochMillisOrNull()).toBe(555L)
        expect(BinaryValue.ofUid(777L).asUidOrNull()).toBe(777UL)
        expect(BinaryValue.Null[0]).toBeNull()
        expect(BinaryValue.Null["k"]).toBeNull()
        expect(BinaryValue.ofBoolean(false).toPlainValue()).toBe(false)
        expect(BinaryValue.fromAny(mapOf("a" to 1))["a"]?.asInt()).toBe(1)

        // BinaryPlist format probes, unicode strings, UID sizes, XML entities, and invalid headers
        expect(BinaryPlist.isBinaryPlist(ByteArray(4))).toBe(false)
        expect(BinaryPlist.isXmlPlist("<plist version=\"1.0\"/>")).toBe(true)
        expect(BinaryPlist.isXmlPlist("not-xml".encodeToByteArray())).toBe(false)
        val unicodeAndUids = BinaryValue.ofObject(
            linkedMapOf(
                "uni" to BinaryValue.ofString("Hello 🌍 Ω"),
                "uid1" to BinaryValue.ofUid(0xFFUL),
                "uid2" to BinaryValue.ofUid(0xFFFFUL),
                "uid4" to BinaryValue.ofUid(0xFFFFFFFFUL),
                "uid8" to BinaryValue.ofUid(0x1_0000_0000UL),
                "date" to BinaryValue.ofCoreDataSeconds(10.0),
                "big" to BinaryValue.ofUInt64(ULong.MAX_VALUE)
            )
        )
        val bplist = BinaryPlist.encodeValueToKNodeBuffer(unicodeAndUids)
        expect(BinaryPlist.isBinaryPlist(bplist)).toBe(true)
        val round = BinaryPlist.decodeValue(bplist)
        expect(round["uni"]?.asString()).toBe("Hello 🌍 Ω")
        expect(round["uid8"]?.asUidOrNull()).toBe(0x1_0000_0000UL)
        expect(round["big"]?.asULong()).toBe(ULong.MAX_VALUE)

        val xml = BinaryPlist.encodeXml(unicodeAndUids.toPlainValue())
        expect(BinaryPlist.isXmlPlist(xml)).toBe(true)
        expect(BinaryPlist.decodeXmlOrNull(xml) != null).toBe(true)
        expect(BinaryPlist.decodeValueOrNull(ByteBuffer.EMPTY)).toBeNull()

        // BinaryJson helpers
        expect(BinaryJson.isBinaryJson(ByteArray(0))).toBe(false)
        expect(BinaryJson.isBtf1(ByteArray(2))).toBe(false)
        val bjKnode = BinaryJson.encodeValueToKNodeBuffer(unicodeAndUids)
        expect(BinaryJson.decodeValue(bjKnode)["uni"]?.asString()).toBe("Hello 🌍 Ω")
    }
}
