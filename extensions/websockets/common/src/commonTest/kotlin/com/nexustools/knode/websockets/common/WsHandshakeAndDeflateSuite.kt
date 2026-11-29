package com.nexustools.knode.websockets.common

import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

val wsHandshakeAndDeflateSuite: JestSuiteNode = jestSuite("WsHandshakeAndDeflateSuite") {
    describe("RFC 6455 Sec-WebSocket-Accept and opening handshake validation") {
        it("computes canonical RFC 6455 Sec-WebSocket-Accept digest") {
            val accept = WsHandshakeValidator.computeAcceptKey("dGhlIHNhbXBsZSBub25jZQ==")
            expect(accept).toBe("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=")
            expect(WsHandshakeValidator.isValidClientKey("dGhlIHNhbXBsZSBub25jZQ==")).toBe(true)
            expect(WsHandshakeValidator.isValidClientKey("not-a-valid-key")).toBe(false)
        }

        it("negotiates subprotocols and rejects unsolicited server subprotocol") {
            val clientInfo = WsHandshakeValidator.createClientHandshake(protocols = listOf("chat", "superchat"))
            val serverResult = WsHandshakeValidator.validateClientRequest(
                method = "GET",
                headers = WsHandshakeValidator.buildClientRequestHeaders("example.com", clientInfo),
                supportedProtocols = listOf("superchat")
            )
            expect(serverResult.protocol).toBe("superchat")

            val clientVerified = WsHandshakeValidator.validateServerResponse(
                statusCode = 101,
                headers = serverResult.responseHeaders,
                clientInfo = clientInfo
            )
            expect(clientVerified.protocol).toBe("superchat")

            expect {
                WsHandshakeValidator.validateServerResponse(
                    statusCode = 101,
                    headers = mapOf(
                        "Upgrade" to "websocket",
                        "Connection" to "Upgrade",
                        "Sec-WebSocket-Accept" to clientInfo.expectedAccept,
                        "Sec-WebSocket-Protocol" to "unexpected-proto"
                    ),
                    clientInfo = clientInfo
                )
            }.toThrow("unrequested")
        }
    }

    describe("RFC 7692 permessage-deflate negotiation and context takeover") {
        it("negotiates permessage-deflate extensions and roundtrips compressed frames with context takeover") {
            val clientConfig = WsDeflateConfig(
                enabled = true,
                thresholdBytes = 8,
                serverNoContextTakeover = false,
                clientNoContextTakeover = false
            )
            val clientInfo = WsHandshakeValidator.createClientHandshake(deflate = clientConfig)
            val reqHeaders = WsHandshakeValidator.buildClientRequestHeaders("localhost:8080", clientInfo)

            val serverConfig = WsDeflateConfig(enabled = true, thresholdBytes = 8)
            val serverResult = WsHandshakeValidator.validateClientRequest(
                method = "GET",
                headers = reqHeaders,
                deflateConfig = serverConfig
            )
            expect(serverResult.deflateConfig).toBeNotNull()

            val clientResult = WsHandshakeValidator.validateServerResponse(
                statusCode = 101,
                headers = serverResult.responseHeaders,
                clientInfo = clientInfo
            )
            val clientDeflate = WsPerMessageDeflate(clientResult.deflateConfig!!, isServer = false)
            val serverDeflate = WsPerMessageDeflate(serverResult.deflateConfig!!, isServer = true)

            val msg1 = "Repeated telemetry payload key=alpha value=0001 status=healthy Repeated telemetry payload key=alpha"
            val msg2 = "Repeated telemetry payload key=alpha value=0002 status=healthy Repeated telemetry payload key=alpha"

            val compressed1 = clientDeflate.compress(msg1.encodeToByteArray())
            val compressed2 = clientDeflate.compress(msg2.encodeToByteArray())
            expect(compressed2.size).toBeLessThan(msg2.length)

            expect(serverDeflate.decompress(compressed1).decodeToString()).toBe(msg1)
            expect(serverDeflate.decompress(compressed2).decodeToString()).toBe(msg2)

            // Also roundtrip server -> client through WsFrameEncoder/Parser/Assembler with RSV1 set
            val reply = "Compressed server ack payload repeating repeating repeating".encodeToByteArray()
            val wire = WsFrameEncoder.encodeText(
                text = "",
                masked = false,
                rsv1 = true
            ).let {
                WsFrameEncoder.encode(
                    WsFrame(
                        fin = true,
                        rsv1 = true,
                        opcode = WsOpcode.TEXT,
                        masked = false,
                        payload = serverDeflate.compress(reply)
                    )
                )
            }
            val parsed = WsFrameParser(expectMasked = false, allowRsv1 = true).feed(wire)
            val events = WsMessageAssembler(deflate = clientDeflate).feed(parsed)
            expect(events).toEqual(listOf(WsDecodedEvent.Text(reply.decodeToString())))

            clientDeflate.close()
            serverDeflate.close()
        }

        it("enforces maxDecompressedBytes compression bomb protection") {
            val sender = WsPerMessageDeflate(WsDeflateConfig(enabled = true, thresholdBytes = 0), isServer = false)
            val receiver = WsPerMessageDeflate(
                WsDeflateConfig(enabled = true, maxDecompressedBytes = 64L),
                isServer = true
            )
            val bigPayload = ("A".repeat(512)).encodeToByteArray()
            val compressed = sender.compress(bigPayload)

            var caught: WsException? = null
            try {
                receiver.decompress(compressed)
            } catch (ex: WsException) {
                caught = ex
            }
            expect(caught).toBeNotNull()
            expect(caught!!.closeCode).toBe(WsCloseCode.MESSAGE_TOO_BIG.code)

            sender.close()
            receiver.close()
        }
    }
}
