package com.nexustools.knode.socketio.common

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

val eioAndSioCodecSuite: JestSuiteNode = jestSuite("EioAndSioCodecSuite") {
    describe("Engine.IO v4 OpenPayload and packet batch codec") {
        it("roundtrips OpenPayload JSON fields cleanly") {
            val open = OpenPayload(
                sid = "session-123",
                upgrades = listOf("websocket"),
                pingInterval = 25_000L,
                pingTimeout = 20_000L,
                maxPayload = 1_000_000L
            )
            val parsed = OpenPayload.fromJson(open.toJson())
            expect(parsed).toEqual(open)
        }

        it("encodes and decodes Engine.IO text, ping/pong probe, binary b<base64>, and \\x1e batch payloads") {
            val batch = listOf(
                EioPacket.text(EioPacketType.OPEN, """{"sid":"abc","upgrades":["websocket"],"pingInterval":25000,"pingTimeout":20000,"maxPayload":100000}"""),
                EioPacket.ping("probe"),
                EioPacket.pong("probe"),
                EioPacket.message("42[\"hi\"]"),
                EioPacket.binaryMessage(byteArrayOf(0x01, 0x7F, 0xFF.toByte())),
                EioPacket.simple(EioPacketType.UPGRADE),
                EioPacket.simple(EioPacketType.NOOP)
            )
            val encodedPayload = EioCodec.encodePayload(batch)
            expect(encodedPayload).toContain("\u001E")
            expect(encodedPayload).toContain("bAX//")

            val decoded = EioCodec.decodePayload(encodedPayload)
            expect(decoded).toHaveLength(batch.size)
            expect(decoded[0].type).toBe(EioPacketType.OPEN)
            expect(decoded[1]).toEqual(EioPacket.ping("probe"))
            expect(decoded[2]).toEqual(EioPacket.pong("probe"))
            expect(decoded[3].textData).toBe("42[\"hi\"]")
            expect(decoded[4].binaryData!!.contentEquals(byteArrayOf(0x01, 0x7F, 0xFF.toByte()))).toBe(true)
            expect(decoded[5].type).toBe(EioPacketType.UPGRADE)
            expect(decoded[6].type).toBe(EioPacketType.NOOP)
        }
    }

    describe("Socket.IO v4 SioJson and SioParser/SioDecoder") {
        it("parses and stringifies strict RFC 8259 JSON values and rejects malformed syntax") {
            val obj = mapOf(
                "name" to "knode",
                "count" to 42L,
                "ratio" to 0.75,
                "active" to true,
                "tags" to listOf("ws", "sio")
            )
            val json = SioJson.stringify(obj)
            val parsed = SioJson.parseObject(json)
            expect(parsed["name"]).toBe("knode")
            expect(parsed["count"]).toBe(42L)
            expect(parsed["ratio"]).toBe(0.75)
            expect(parsed["active"]).toBe(true)
            expect(parsed["tags"]).toEqual(listOf("ws", "sio"))

            expect { SioJson.parse("{unquoted:1}") }.toThrow(SioException::class)
            expect { SioJson.parse("[1, 2,]") }.toThrow(SioException::class)
        }

        it("roundtrips CONNECT, DISCONNECT, EVENT, ACK, and CONNECT_ERROR across default and custom namespaces") {
            val conn = SioParser.encodeConnect("/admin", mapOf("token" to "jwt-xyz"))
            expect(conn.textFrame).toBe("0/admin,{\"token\":\"jwt-xyz\"}")
            val decConn = SioParser.decode(conn.textFrame)
            expect(decConn.type).toBe(SioPacketType.CONNECT)
            expect(decConn.namespace).toBe("/admin")
            expect(decConn.dataAsMap()["token"]).toBe("jwt-xyz")

            val evt = SioParser.encodeEvent("notify", listOf("hello", 99L), namespace = "/admin", ackId = 17)
            expect(evt.textFrame).toBe("2/admin,17[\"notify\",\"hello\",99]")
            val decEvt = SioParser.decode(evt.textFrame)
            expect(decEvt.type).toBe(SioPacketType.EVENT)
            expect(decEvt.namespace).toBe("/admin")
            expect(decEvt.id).toBe(17)
            expect(decEvt.eventName()).toBe("notify")
            expect(decEvt.eventArgs()).toEqual(listOf("hello", 99L))

            val ack = SioParser.encodeAck(17, listOf("ok", true), namespace = "/admin")
            expect(ack.textFrame).toBe("3/admin,17[\"ok\",true]")
            val decAck = SioParser.decode(ack.textFrame)
            expect(decAck.type).toBe(SioPacketType.ACK)
            expect(decAck.namespace).toBe("/admin")
            expect(decAck.id).toBe(17)
            expect(decAck.dataAsList()).toEqual(listOf("ok", true))

            val err = SioParser.encodeConnectError("Forbidden", "/admin", mapOf("reason" to "expired"))
            val decErr = SioParser.decode(err.textFrame)
            expect(decErr.type).toBe(SioPacketType.CONNECT_ERROR)
            expect(decErr.dataAsMap()["message"]).toBe("Forbidden")
        }

        it("extracts and reconstructs nested KNodeBuffer and ByteArray placeholders in BINARY_EVENT and BINARY_ACK") {
            val payloadBytes = byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte())
            val bufBytes = KNodeBuffer.from("second-attachment")

            val encodedEvent = SioParser.encodeEvent(
                event = "upload",
                args = listOf(
                    mapOf("file" to payloadBytes, "meta" to mapOf("thumb" to bufBytes))
                ),
                namespace = "/files",
                ackId = 5
            )
            expect(encodedEvent.isBinary).toBe(true)
            expect(encodedEvent.binaryAttachments).toHaveLength(2)
            expect(encodedEvent.textFrame.startsWith("52-/files,5")).toBe(true)
            expect(encodedEvent.textFrame).toContain("\"_placeholder\":true")

            val decoder = SioDecoder()
            expect(decoder.addText(encodedEvent.textFrame)).toBeNull()
            expect(decoder.isAwaitingBinary).toBe(true)
            expect(decoder.addBinary(encodedEvent.binaryAttachments[0])).toBeNull()
            val fullEvent = decoder.addBinary(encodedEvent.binaryAttachments[1])
            expect(decoder.isAwaitingBinary).toBe(false)
            expect(fullEvent).toBeNotNull()
            expect(fullEvent!!.type).toBe(SioPacketType.BINARY_EVENT)
            expect(fullEvent.namespace).toBe("/files")
            expect(fullEvent.id).toBe(5)

            @Suppress("UNCHECKED_CAST")
            val arg0 = fullEvent.eventArgs()[0] as Map<String, Any?>
            val restoredFirst = arg0["file"] as KNodeBuffer
            expect(restoredFirst.toByteArray().contentEquals(payloadBytes)).toBe(true)
            @Suppress("UNCHECKED_CAST")
            val meta = arg0["meta"] as Map<String, Any?>
            expect((meta["thumb"] as KNodeBuffer)).toEqual(bufBytes)

            val binAck = SioParser.encodeAck(ackId = 8, args = listOf(KNodeBuffer.from("ack-blob")))
            expect(binAck.textFrame.startsWith("61-8")).toBe(true)
            expect(decoder.addText(binAck.textFrame)).toBeNull()
            val fullAck = decoder.addBinary(binAck.binaryAttachments[0])
            expect(fullAck!!.type).toBe(SioPacketType.BINARY_ACK)
            expect((fullAck.dataAsList()[0] as KNodeBuffer)).toEqual(KNodeBuffer.from("ack-blob"))
        }
    }
}
