package com.nexustools.knode.ipc

import com.nexustools.knode.codecs.BinaryCodecRegistry
import com.nexustools.knode.codecs.BinaryJson
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.codecs.BinaryValueKind
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.dsl.expect

@JestSuite
val ipcPacketAndFramerSuite = jestSuite("IpcPacketAndFramer") {
    describe("IpcPacket encoding and BinaryCodecRegistry registration") {
        it("encodes packets as BinaryJson objects and round-trips raw BinaryValue bytes") {
            IpcExtension.registerProviders()
            expect(IpcExtension.isRegistered).toBe(true)
            expect(BinaryCodecRegistry.hasCodec<IpcPacket>()).toBe(true)

            val binaryPayload = ByteArray(4096) { ((it * 37) and 0xFF).toByte() }
            val packet = IpcPacket(
                id = 9001L,
                type = "render.frame",
                channel = "gpu-main",
                payload = BinaryValue.ofBytes(binaryPayload),
                replyToId = 123L,
                error = "warn:partial",
                headers = mapOf("origin" to "renderer", "trace" to "abc-123")
            )

            val bv = packet.toBinaryValue()
            expect(bv.kind).toBe(BinaryValueKind.OBJECT)

            val encodedBytes = packet.toBinaryJsonBytes()
            expect(encodedBytes[0]).toBe(BinaryJson.TYPE_OBJECT)
            expect(BinaryJson.isBinaryJson(encodedBytes)).toBe(true)

            val decoded = IpcPacket.fromBinaryJsonBytes(encodedBytes)
            expect(decoded).toBeNotNull()
            expect(decoded).toEqual(packet)
            expect(decoded!!.payload.kind).toBe(BinaryValueKind.BYTES)
            expect(decoded.payload.bytesOrNull()).toEqual(binaryPayload)
            expect(decoded.replyToId).toBe(123L)
            expect(decoded.error).toBe("warn:partial")
            expect(decoded.headers).toEqual(mapOf("origin" to "renderer", "trace" to "abc-123"))

            val codecEncoded = BinaryJson.encodeDataClass(packet)
            expect(codecEncoded[0]).toBe(BinaryJson.TYPE_OBJECT)
            val codecDecoded = BinaryJson.decodeDataClass<IpcPacket>(codecEncoded)
            expect(codecDecoded).toEqual(packet)
        }

        it("round-trips null optional fields and empty payloads inside frames") {
            val packet = IpcPacket(
                id = 0L,
                type = "ping",
                channel = "",
                payload = BinaryValue.ofBytes(ByteArray(0)),
                replyToId = null,
                error = null,
                headers = emptyMap()
            )
            val framed = IpcPacketFramer.framePacket(packet)
            val bodyLen = IpcPacketFramer.readIntBE(framed, 0)
            expect(bodyLen).toBe(framed.size - 4)

            val body = framed.copyOfRange(4, framed.size)
            val decoded = IpcPacketFramer.decodePacket(body)
            expect(decoded).toEqual(packet)
            expect(decoded?.payload?.bytesOrNull()?.isEmpty()).toBe(true)
        }

        it("rejects empty, oversized, truncated, and non-BinaryJson frames") {
            val packet = IpcPacket(
                id = 1L,
                type = "oversize-test",
                payload = BinaryValue.ofBytes(ByteArray(512) { 0x5A })
            )
            expect { IpcPacketFramer.framePacket(packet, maxBytes = 128) }.toThrow()
            expect { IpcPacketFramer.encodeFrame(ByteArray(0)) }.toThrow()
            expect { IpcPacketFramer.encodeFrame(ByteArray(64), maxBytes = 32) }.toThrow()

            val validBytes = packet.toBinaryJsonBytes()
            val truncated = validBytes.copyOf(validBytes.size - 5)
            expect(IpcPacketFramer.decodePacket(truncated)).toBeNull()
            expect(IpcPacketFramer.decodePacket(ByteArray(0))).toBeNull()
            expect(IpcPacket.fromBinaryJsonBytes("""{"type":"raw-json-text"}""".encodeToByteArray())).toBeNull()
            expect(IpcPacket.fromBinaryValue(BinaryValue.ofObject(mapOf("id" to BinaryValue.ofInt64(1L))))).toBeNull()

            val intBuf = ByteArray(4)
            IpcPacketFramer.writeIntBE(intBuf, 0, 0x12345678)
            expect(IpcPacketFramer.readIntBE(intBuf, 0)).toBe(0x12345678)
            expect { IpcPacketFramer.readIntBE(intBuf, 1) }.toThrow()
        }
    }
}
