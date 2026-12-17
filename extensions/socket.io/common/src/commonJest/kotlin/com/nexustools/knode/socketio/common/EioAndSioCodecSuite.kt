package com.nexustools.knode.socketio.common

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise

@JestSuite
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
                EioPacket.simple(EioPacketType.NOOP),
                EioPacket.simple(EioPacketType.CLOSE)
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
            expect(decoded[7].type).toBe(EioPacketType.CLOSE)

            expect(EioCodec.encodePayload(emptyList())).toBe("")
            expect(EioCodec.decodePayload("")).toHaveLength(0)
            expect(EioCodec.decodeBinaryPacket(KNodeBuffer.from("bin")).binaryData!!.decodeToString()).toBe("bin")
            expect(EioCodec.encodePacketToWireBytes(EioPacket.message("hi")).decodeToString()).toBe("4hi")
            expect(EioCodec.encodePacketToWireBytes(EioPacket.binaryMessage(byteArrayOf(9, 8))).contentEquals(byteArrayOf(9, 8))).toBe(true)

            expect { EioCodec.decodePacket("") }.toThrow(SioException::class)
            expect { EioCodec.decodePacket("9unknown") }.toThrow(SioException::class)
            expect { EioCodec.decodePayload("4a\u001E") }.toThrow("empty Engine.IO packet segment")
            expect { EioCodec.encodePacketToString(EioPacket(EioPacketType.PING, binaryData = byteArrayOf(1))) }.toThrow("MESSAGE")
            expect { EioCodec.encodePacketToWireBytes(EioPacket(EioPacketType.PONG, binaryData = byteArrayOf(1))) }.toThrow("MESSAGE")
        }
    }

    describe("Socket.IO v4 SioJson and SioParser/SioDecoder") {
        it("parses and stringifies strict RFC 8259 JSON values including unicode, escapes, floats, and errors") {
            val obj = linkedMapOf<String, Any?>(
                "name" to "knode",
                "unicode" to "한글\u00E9🚀",
                "escapes" to "a\"b\\c\bd\u000Ce\nf\rg\th\u0001",
                "count" to -42L,
                "ratio" to 0.75,
                "sci" to 1.5e2,
                "floatSci" to 1.5e-2,
                "nan" to Double.NaN,
                "inf" to Float.POSITIVE_INFINITY,
                "active" to true,
                "inactive" to false,
                "none" to null,
                "tags" to listOf("ws", "sio"),
                "arr" to arrayOf(1, 2)
            )
            val json = SioJson.stringify(obj)
            val parsed = SioJson.parseObject(json)
            expect(parsed["name"]).toBe("knode")
            expect(parsed["unicode"]).toBe("한글\u00E9🚀")
            expect(parsed["escapes"]).toBe("a\"b\\c\bd\u000Ce\nf\rg\th\u0001")
            expect(parsed["count"]).toBe(-42L)
            expect(parsed["ratio"]).toBe(0.75)
            expect(parsed["sci"]).toBe(150L)
            expect(parsed["floatSci"]).toBe(0.015)
            expect(parsed["nan"]).toBeNull()
            expect(parsed["inf"]).toBeNull()
            expect(parsed["active"]).toBe(true)
            expect(parsed["inactive"]).toBe(false)
            expect(parsed["none"]).toBeNull()
            expect(parsed["tags"]).toEqual(listOf("ws", "sio"))
            expect(parsed["arr"]).toEqual(listOf(1L, 2L))

            expect(SioJson.parseArray("[1, 2.5e-1, \"x\\/y\", \"\\u0041\"]")).toEqual(listOf(1L, 0.25, "x/y", "A"))
            expect(SioJson.stringifyObject(mapOf("a" to 1))).toBe("{\"a\":1}")
            expect(SioJson.stringifyArray(listOf(1, 2))).toBe("[1,2]")

            expect { SioJson.parse("") }.toThrow(SioException::class)
            expect { SioJson.parse("123 trailing") }.toThrow(SioException::class)
            expect { SioJson.parse("{unquoted:1}") }.toThrow(SioException::class)
            expect { SioJson.parse("{\"a\":1") }.toThrow(SioException::class)
            expect { SioJson.parse("[1, 2,]") }.toThrow(SioException::class)
            expect { SioJson.parse("[1, 2") }.toThrow(SioException::class)
            expect { SioJson.parse("\"unterminated") }.toThrow(SioException::class)
            expect { SioJson.parse("\"\\q\"") }.toThrow(SioException::class)
            expect { SioJson.parse("\"\\u12Z4\"") }.toThrow(SioException::class)
            expect { SioJson.parse("\"raw\nnewline\"") }.toThrow(SioException::class)
            expect { SioJson.parse("1.") }.toThrow(SioException::class)
            expect { SioJson.parse("1e+") }.toThrow(SioException::class)
            expect { SioJson.parse("tru") }.toThrow(SioException::class)
            expect { SioJson.parseObject("[1]") }.toThrow(SioException::class)
            expect { SioJson.parseArray("{}") }.toThrow(SioException::class)
        }

        it("roundtrips CONNECT, DISCONNECT, EVENT, ACK, CONNECT_ERROR and rejects malformed packets") {
            val defaultConn = SioParser.encodeConnect()
            expect(defaultConn.textFrame).toBe("0")
            expect(SioParser.decode(defaultConn.textFrame).type).toBe(SioPacketType.CONNECT)

            val disc = SioParser.encodeDisconnect("/admin")
            expect(disc.textFrame).toBe("1/admin,")
            val decDisc = SioParser.decode(disc.textFrame)
            expect(decDisc.type).toBe(SioPacketType.DISCONNECT)
            expect(decDisc.namespace).toBe("/admin")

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

            expect { SioParser.decode("") }.toThrow(SioException::class)
            expect { SioParser.decode("9") }.toThrow(SioException::class)
            expect { SioParser.decode("5[\"e\"]") }.toThrow(SioException::class)
            expect { SioParser.decodeHeader("50-[\"e\"]") }.toThrow(SioException::class)
            expect { SioParser.decode("2/admin") }.toThrow(SioException::class)
            expect { SioParser.decode("2[]") }.toThrow(SioException::class)
            expect { SioParser.decode("3{}") }.toThrow(SioException::class)
            expect { SioParser.decode("0[]") }.toThrow(SioException::class)
            expect { SioParser.decode("1{}") }.toThrow(SioException::class)
            expect { SioParser.encode(SioPacket(SioPacketType.CONNECT, data = mapOf("b" to byteArrayOf(1)))) }.toThrow("binary")
        }

        it("extracts and reconstructs nested attachments and rejects decoder/reconstructor mismatches") {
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
            expect { SioParser.decode(encodedEvent.textFrame) }.toThrow("SioDecoder")

            val decoder = SioDecoder()
            expect(decoder.addText(encodedEvent.textFrame)).toBeNull()
            expect(decoder.isAwaitingBinary).toBe(true)
            expect { decoder.addText("2[\"interleaved\"]") }.toThrow("expecting binary")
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

            // Unexpected binary when not awaiting
            expect { decoder.addBinary(byteArrayOf(1)) }.toThrow("unexpected")
            // Non-MESSAGE engine packet ignored
            expect(decoder.addEnginePacket(EioPacket.ping("p"))).toBeNull()
            // Empty MESSAGE engine packet throws
            expect { decoder.addEnginePacket(EioPacket(EioPacketType.MESSAGE)) }.toThrow(SioException::class)

            // Reconstructor overflow and out-of-bounds placeholder
            val hdr = SioParser.decodeHeader("51-[\"x\",{\"_placeholder\":true,\"num\":5}]")
            val recon = SioBinaryReconstructor(hdr)
            expect(recon.expectedCount).toBe(1)
            expect(recon.receivedCount).toBe(0)
            expect { recon.takeBinary(byteArrayOf(1)) }.toThrow("out of bounds")
            expect { recon.takeBinary(byteArrayOf(2)) }.toThrow("extra")
        }

        it("awaits resolved and rejected KNodePromises via SioPromiseSupport without polling") {
            val resolved = KNodePromise.resolve("ok-value")
            expect(SioPromiseSupport.await(resolved)).toBe("ok-value")

            val resolvers = KNodePromise.withResolvers<Int>()
            KNodeEventLoop.current().setTimeout(10L) {
                resolvers.resolve(42)
            }
            expect(SioPromiseSupport.await(resolvers.promise)).toBe(42)

            val failing = KNodePromise.reject<String>(SioException("boom-err", code = "ERR_TEST"))
            var caught: SioException? = null
            try {
                SioPromiseSupport.await(failing)
            } catch (err: SioException) {
                caught = err
            }
            expect(caught?.code).toBe("ERR_TEST")
        }
    }
}
