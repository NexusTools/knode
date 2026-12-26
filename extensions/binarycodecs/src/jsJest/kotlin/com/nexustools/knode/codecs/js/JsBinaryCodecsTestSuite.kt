package com.nexustools.knode.codecs.js

import com.nexustools.knode.codecs.BinaryCodec
import com.nexustools.knode.codecs.BinaryCodecRegistry
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.stream.PassThrough
import org.khronos.webgl.Uint8Array
import org.khronos.webgl.get
import org.khronos.webgl.set
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlin.js.Promise

@JestSuite("JsBinaryCodecs")
val jsBinaryCodecsSuite = jestSuite("JsBinaryCodecs") {

    describe("JsByteBuffer, JsReadableByteBuffer, and JsWritableByteBuffer") {
        it("reads and writes endian primitives and Uint8Array slices accurately") {
            val writer = JsWritableByteBuffer(16, JsByteOrder.BIG_ENDIAN)
            writer.writeByte(-5)
                .writeUByte(250)
                .writeBoolean(true)
                .writeShort(12345)
                .writeUShort(65000, JsByteOrder.LITTLE_ENDIAN)
                .writeInt(0x12345678)
                .writeUInt(3735928559.0) // 0xDEADBEEF
                .writeUnsignedInt(0xABCDEF.toDouble(), 3)
                .writeLong(js("BigInt('9007199254740999')"))
                .writeULong(js("BigInt('18446744073709551615')"))
                .writeFloat(1.5)
                .writeDouble(9.25)
                .writeString("knode", "utf8")

            val bytes = writer.toUint8Array()
            expect(bytes.byteLength).toBeGreaterThan(0)
            expect(writer.decodeString("utf8").endsWith("knode")).toBe(true)

            val reader = JsReadableByteBuffer(bytes, JsByteOrder.BIG_ENDIAN)
            expect(reader.nextByte()).toBe((-5).toByte())
            expect(reader.nextUByte()).toBe(250)
            expect(reader.nextBoolean()).toBe(true)
            expect(reader.nextShort()).toBe(12345.toShort())
            expect(reader.nextUShort(JsByteOrder.LITTLE_ENDIAN)).toBe(65000)
            expect(reader.nextInt()).toBe(0x12345678)
            expect(reader.nextUInt()).toBe(3735928559.0)
            expect(reader.nextUnsignedInt(3)).toBe(0xABCDEF.toDouble())
            expect(reader.nextLong().toString()).toBe("9007199254740999")
            expect(reader.nextULong().toString()).toBe("18446744073709551615")
            expect(reader.nextFloat()).toBe(1.5f)
            expect(reader.nextDouble()).toBe(9.25)
            expect(reader.nextString(5, "utf8")).toBe("knode")
            expect(reader.hasRemaining).toBe(false)

            val buf = JsByteBuffer.wrap(bytes, 0, bytes.byteLength, JsByteOrder.BIG_ENDIAN)
            expect(buf.readByteAt(0)).toBe((-5).toByte())
            expect(buf.readUByteAt(1)).toBe(250)
            expect(buf.readIntAt(7)).toBe(0x12345678)

            val hexBuf = JsByteBuffer.fromHex("0102a0ff")
            expect(hexBuf.toHexString()).toBe("0102a0ff")
            val b64 = hexBuf.toBase64()
            expect(JsByteBuffer.fromBase64(b64).contentEquals(hexBuf)).toBe(true)
        }

        it("supports ByteBuffer allocate, slice, duplicate, copy, fill, and indexOf") {
            val buf = JsByteBuffer.allocate(8, JsByteOrder.LITTLE_ENDIAN)
            buf.writeInt(0x11223344)
            buf.writeInt(0x55667788)
            buf.flip()
            expect(buf.readInt()).toBe(0x11223344)

            val sliced = buf.slice()
            expect(sliced.size).toBe(4)
            expect(sliced.readInt()).toBe(0x55667788)

            val copy = buf.copy()
            copy.writeByteAt(0, 0x7E)
            expect(buf.readByteAt(0)).not.toBe(0x7E.toByte())

            buf.fill(0x2A, 0, 4)
            expect(buf.indexOf(0x2A, 0)).toBe(0)
        }
    }

    describe("JsBinaryValue and JsBinaryValueCodec shared contract") {
        it("round-trips primitives, BigInt, Date, Uint8Array, arrays, objects, Map, and Set") {
            val date = js("new Date(1700000000123)")
            val rawPayload = Uint8Array(3)
            rawPayload[0] = 7.toByte()
            rawPayload[1] = 8.toByte()
            rawPayload[2] = 9.toByte()

            val jsObj: dynamic = js("({})")
            jsObj.nullVal = null
            jsObj.boolVal = true
            jsObj.intVal = 42
            jsObj.floatVal = 3.25
            jsObj.bigIntVal = js("BigInt('9007199254741055')")
            jsObj.strVal = "hello-js"
            jsObj.dateVal = date
            jsObj.bytesVal = rawPayload
            jsObj.arrVal = js("[1, 'two', false]")

            val wrapped = JsBinaryValueCodec.fromJs(jsObj)
            expect(wrapped.kind).toBe(JsBinaryValueKind.OBJECT)
            expect(wrapped.get("intVal")?.asInt()).toBe(42)
            expect(wrapped.get("bigIntVal")?.kind).toBe(JsBinaryValueKind.INT64)
            expect(wrapped.get("dateVal")?.kind).toBe(JsBinaryValueKind.DATE)
            expect(wrapped.get("bytesVal")?.kind).toBe(JsBinaryValueKind.BYTES)

            val back: dynamic = JsBinaryValueCodec.toJs(wrapped)
            expect(back.nullVal).toBeNull()
            expect(back.boolVal).toBe(true)
            expect(back.intVal).toBe(42)
            expect(back.floatVal).toBe(3.25)
            expect(back.bigIntVal.toString()).toBe("9007199254741055")
            expect(back.strVal).toBe("hello-js")
            expect((back.dateVal.getTime() as Double)).toBe(1700000000123.0)
            expect(js("back.bytesVal instanceof Uint8Array") as Boolean).toBe(true)
            expect((back.bytesVal as Uint8Array)[1]).toBe(8.toByte())
            expect(back.arrVal[1]).toBe("two")

            // Direct Kotlin shared contract helpers (schema/opc/aitooling entrypoints)
            val bvRaw = JsBinaryValueCodec.toBinaryValue(jsObj)
            expect(bvRaw["strVal"]?.asString()).toBe("hello-js")
            val fromRaw: dynamic = JsBinaryValueCodec.fromBinaryValue(bvRaw)
            expect(fromRaw.intVal).toBe(42)
        }

        it("supports __proto__ key safely without prototype mutation") {
            val bv = JsBinaryValue.ofObject(mapOf("__proto__" to BinaryValue.ofInt32(99)))
            val plain: dynamic = JsBinaryValueCodec.toJs(bv)
            val descriptor: dynamic = js("Object.getOwnPropertyDescriptor(plain, '__proto__')")
            expect(descriptor != null && descriptor !== undefined).toBe(true)
            expect(descriptor.value).toBe(99)
        }
    }

    describe("Global Symbol.for registry, BinarySerializable, and BinaryObjectCodec") {
        beforeEach {
            JsBinaryCodecRegistry.clear()
            JsBinaryObjectCodec.clearRegistrations()
        }

        afterEach {
            JsBinaryCodecRegistry.clear()
            JsBinaryObjectCodec.clearRegistrations()
            BinaryCodecRegistry.unregister(KotlinSampleType::class)
        }

        it("anchors both Kotlin and JS registries on Symbol.for('nexustools.binarycodecs.registry')") {
            val sym: dynamic = js("Symbol.for('nexustools.binarycodecs.registry')")
            BinaryCodecRegistry.register(KotlinSampleType::class, KotlinSampleCodec)
            expect(BinaryCodecRegistry.hasCodec(KotlinSampleType::class)).toBe(true)

            val globalReg: dynamic = js("globalThis[sym]")
            expect(globalReg != null && globalReg !== undefined).toBe(true)
            expect(globalReg.kotlinCodecs.has(KotlinSampleType::class) as Boolean).toBe(true)

            val jsCodec = object : JsBinaryCodec {
                override fun encode(value: dynamic): JsBinaryValue =
                    JsBinaryValue.ofString("tagged:${value.name}")

                override fun decode(value: JsBinaryValue): dynamic {
                    val out: dynamic = js("({})")
                    out.name = value.asString("")?.removePrefix("tagged:") ?: ""
                    return out
                }
            }
            val ctor: dynamic = js("(function SampleModel(name) { this.name = name; })")
            JsBinarySerializable.mark(ctor, jsCodec)
            expect(JsBinarySerializable.isMarked(ctor)).toBe(true)
            expect(JsBinaryCodecRegistry.hasCodec(ctor)).toBe(true)
            expect(globalReg.jsCodecs.has(ctor) as Boolean).toBe(true)

            val instance: dynamic = js("new ctor('nexus')")
            expect(JsBinarySerializable.isMarked(instance)).toBe(true)
            val encoded = JsBinaryObjectCodec.toValue(instance)
            expect(encoded.asString()).toBe("tagged:nexus")
            val decoded: dynamic = JsBinaryObjectCodec.fromValue(encoded, ctor)
            expect(decoded.name).toBe("nexus")
        }

        it("supports type adapters, object factories, BinarySerializableObject, and JSON helpers") {
            val key = "CustomTag"
            JsBinaryObjectCodec.registerTypeAdapter(
                key,
                object : JsBinaryTypeAdapter {
                    override fun toValue(value: dynamic): JsBinaryValue =
                        JsBinaryValue.ofString(value.toString())

                    override fun fromValue(value: JsBinaryValue): dynamic =
                        "ADAPTED:${value.asString("")}"
                }
            )
            expect(JsBinaryObjectCodec.fromValue(JsBinaryValue.ofString("x"), key)).toBe("ADAPTED:x")

            val factoryKey = "FactoryModel"
            JsBinaryObjectCodec.registerObjectFactory(factoryKey) { fields ->
                val obj: dynamic = js("({})")
                obj.sum = (fields.a.asInt() as Int) + (fields.b.asInt() as Int)
                obj
            }
            val json = JsBinaryObjectCodec.encodeToJson(js("({ a: 10, b: 25 })"))
            val built: dynamic = JsBinaryObjectCodec.decodeFromJson(json, factoryKey)
            expect(built.sum).toBe(35)

            val serializable = object : JsBinarySerializableObject {
                override fun toBinaryMap(): dynamic {
                    val m: dynamic = js("({})")
                    m.kind = "serializable"
                    m.version = 2
                    return m
                }

                override fun fromBinaryFields(fields: dynamic): dynamic = fields
            }
            val sv = JsBinaryObjectCodec.toValue(serializable)
            expect(sv.kind).toBe(JsBinaryValueKind.OBJECT)
            expect(sv.get("kind")?.asString()).toBe("serializable")
            expect(sv.get("version")?.asInt()).toBe(2)

            val plainDuck = js("({ toBinaryMap: function() { return { duck: true, count: 5 }; } })")
            val duckVal = JsBinaryObjectCodec.toValue(plainDuck)
            expect(duckVal.kind).toBe(JsBinaryValueKind.OBJECT)
            expect(duckVal.get("duck")?.asBoolean()).toBe(true)
            expect(duckVal.get("count")?.asInt()).toBe(5)
            val duckDirect = JsBinaryValueCodec.fromJs(plainDuck)
            expect(duckDirect.get("duck")?.asBoolean()).toBe(true)
        }
    }

    describe("JsBinaryJson and JsBinaryPlist wire format round-trips") {
        it("round-trips BinaryJson, BTF1 envelopes, binary plist, and XML plist") {
            val payload: dynamic = js("({})")
            payload.name = "binarycodecs"
            payload.count = 7
            payload.ratio = 2.5
            payload.active = true
            val raw = Uint8Array(2)
            raw[0] = 0x41.toByte()
            raw[1] = 0x42.toByte()
            payload.data = raw

            val bjson = JsBinaryJson.encode(payload)
            expect(JsBinaryJson.isBinaryJson(bjson)).toBe(true)
            val bjsonBack: dynamic = JsBinaryJson.decode(bjson)
            expect(bjsonBack.name).toBe("binarycodecs")
            expect(bjsonBack.count).toBe(7)
            expect((bjsonBack.data as Uint8Array)[0]).toBe(0x41.toByte())

            // BTF1 preserves Date, UInt64, and Uid
            val btfDoc = JsBinaryValue.ofObject(
                mapOf(
                    "when" to BinaryValue.ofDate(1_700_000_000_000L),
                    "u64" to BinaryValue.ofUInt64(18_000_000_000_000_000_000UL),
                    "uid" to BinaryValue.ofUid(12345UL)
                )
            )
            val btfBytes = JsBinaryJson.encodeBtf1Value(btfDoc)
            expect(JsBinaryJson.isBtf1(btfBytes)).toBe(true)
            val btfBack = JsBinaryJson.decodeAnyOrNull(btfBytes)
            expect(btfBack).toBeNotNull()
            expect(btfBack!!.get("when")?.kind).toBe(JsBinaryValueKind.DATE)
            expect(btfBack.get("u64")?.kind).toBe(JsBinaryValueKind.UINT64)
            expect(btfBack.get("uid")?.kind).toBe(JsBinaryValueKind.UID)

            val plistBytes = JsBinaryPlist.encode(payload)
            expect(JsBinaryPlist.isBinaryPlist(plistBytes)).toBe(true)
            val plistBack: dynamic = JsBinaryPlist.decode(plistBytes)
            expect(plistBack.name).toBe("binarycodecs")
            expect(plistBack.count).toBe(7)

            val xml = JsBinaryPlist.encodeXml(payload, 2)
            expect(JsBinaryPlist.isXmlPlist(xml)).toBe(true)
            val xmlBack = JsBinaryPlist.decodeXml(xml, true)
            expect(xmlBack.get("name")?.asString()).toBe("binarycodecs")
        }
    }

    describe("JsBinaryBufferStreamAdapter async bridging") {
        it("streams ByteBuffer, BinaryJson, and BinaryPlist across KNode and Node streams") {
            val pipe = PassThrough(KNodeStreamOptions())
            val sample: dynamic = js("({ ok: true, id: 123 })")
            JsBinaryJson.encodeToStream(sample, pipe, endStream = true).awaitResult()
            val decoded: dynamic = JsBinaryJson.decodeFromStream(pipe).awaitResult()
            expect(decoded.ok).toBe(true)
            expect(decoded.id).toBe(123)

            val hasNodeStream = js(
                "Boolean(globalThis.process && typeof globalThis.process.getBuiltinModule === 'function' && globalThis.process.getBuiltinModule('stream'))"
            ) as Boolean
            if (hasNodeStream) {
                val streamMod = js("globalThis.process.getBuiltinModule('stream')")
                val ptCtor = streamMod.PassThrough
                val nodePt: dynamic = js("new ptCtor()")

                val writer = JsWritableByteBuffer(16, JsByteOrder.BIG_ENDIAN)
                writer.writeInt(0x01020304)
                JsBinaryBufferStreamAdapter.writeFrom(nodePt, writer, endStream = true).awaitResult()
                val readBuf = JsBinaryBufferStreamAdapter.readAllByteBuffer(nodePt, JsByteOrder.BIG_ENDIAN).awaitResult()
                expect(readBuf.readInt()).toBe(0x01020304)

                val srcBuf = JsByteBuffer.fromString("stream-payload", "utf8")
                val nodeReadable = JsBinaryBufferStreamAdapter.toReadable(srcBuf, chunkSize = 4)
                val collected = JsBinaryBufferStreamAdapter.readAllReader(nodeReadable).awaitResult()
                expect(collected.nextString(14, "utf8")).toBe("stream-payload")

                val sinkWriter = JsWritableByteBuffer()
                val nodeWritable = JsBinaryBufferStreamAdapter.toWritable(sinkWriter)
                JsBinaryPlist.encodeToStream(sample, nodeWritable, endStream = true).awaitResult()
                val plistOut: dynamic = JsBinaryPlist.decode(sinkWriter.toUint8Array())
                expect(plistOut.ok).toBe(true)
                expect(plistOut.id).toBe(123)
            }
        }
    }
}

private suspend fun <T> Promise<T>.awaitResult(): T = suspendCoroutine { cont ->
    then(
        onFulfilled = { value -> cont.resume(value) },
        onRejected = { err ->
            val t = err as? Throwable ?: IllegalStateException(err?.toString() ?: "Promise rejected")
            cont.resumeWithException(t)
        }
    )
}

private data class KotlinSampleType(val tag: String)

private object KotlinSampleCodec : BinaryCodec<KotlinSampleType> {
    override fun encode(value: KotlinSampleType): BinaryValue = BinaryValue.ofString(value.tag)
    override fun decode(value: BinaryValue): KotlinSampleType = KotlinSampleType(value.asString() ?: "")
}
