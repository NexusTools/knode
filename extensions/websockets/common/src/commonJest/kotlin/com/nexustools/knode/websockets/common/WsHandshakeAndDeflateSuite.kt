package com.nexustools.knode.websockets.common

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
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

            // Error cases on validateClientRequest
            expect {
                WsHandshakeValidator.validateClientRequest("POST", emptyMap())
            }.toThrow("GET")
            expect {
                WsHandshakeValidator.validateClientRequest("GET", mapOf("Upgrade" to "h2c"))
            }.toThrow("Upgrade")
            expect {
                WsHandshakeValidator.validateClientRequest("GET", mapOf("Upgrade" to "websocket", "Connection" to "keep-alive"))
            }.toThrow("Connection")
            expect {
                WsHandshakeValidator.validateClientRequest(
                    "GET",
                    mapOf("Upgrade" to "websocket", "Connection" to "Upgrade", "Sec-WebSocket-Version" to "12")
                )
            }.toThrow("Unsupported Sec-WebSocket-Version")
            expect {
                WsHandshakeValidator.validateClientRequest(
                    "GET",
                    mapOf("Upgrade" to "websocket", "Connection" to "Upgrade", "Sec-WebSocket-Version" to "13", "Sec-WebSocket-Key" to "bad")
                )
            }.toThrow("Sec-WebSocket-Key")

            // Error cases on validateServerResponse
            expect {
                WsHandshakeValidator.validateServerResponse(403, emptyMap(), clientInfo)
            }.toThrow("101")
            expect {
                WsHandshakeValidator.validateServerResponse(101, mapOf("Upgrade" to "websocket", "Connection" to "Upgrade", "Sec-WebSocket-Accept" to "wrong"), clientInfo)
            }.toThrow("Sec-WebSocket-Accept")
        }

        it("parses and formats WsExtensionHeader including quoted parameters and rejects duplicates") {
            val parsed = WsExtensionHeader.parseAll(
                "permessage-deflate; client_max_window_bits=12; server_no_context_takeover, custom-ext; label=\"a,b;c\""
            )
            expect(parsed).toHaveLength(2)
            expect(parsed[0].name).toBe("permessage-deflate")
            expect(parsed[0].params["client_max_window_bits"]).toBe("12")
            expect(parsed[0].params["server_no_context_takeover"]).toBeNull()
            expect(parsed[0].format()).toContain("permessage-deflate; client_max_window_bits=12")
            expect(parsed[1].params["label"]).toBe("a,b;c")

            expect(WsExtensionHeader.parseAll("   ")).toHaveLength(0)
            expect { WsExtensionHeader.parseAll("permessage-deflate; server_no_context_takeover; server_no_context_takeover") }
                .toThrow("Duplicate")
            expect { WsExtensionHeader.parseAll("permessage-deflate; client_max_window_bits=12; client_max_window_bits=10") }
                .toThrow("Duplicate")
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

        it("covers custom window bits, selector errors, server/client deflate parameter edge cases, and invalid server headers") {
            // Custom window bits + both no_context_takeover flags
            val customClient = WsDeflateConfig(
                enabled = true,
                serverNoContextTakeover = true,
                clientNoContextTakeover = true,
                serverMaxWindowBits = 12,
                clientMaxWindowBits = 11
            )
            val customInfo = WsHandshakeValidator.createClientHandshake(deflate = customClient, protocols = listOf("p1", "p2"))
            val customReqHeaders = WsHandshakeValidator.buildClientRequestHeaders("example.org", customInfo, mapOf("X-Custom" to "yes"))
            expect(customReqHeaders["X-Custom"]).toBe("yes")
            expect(customReqHeaders["Sec-WebSocket-Extensions"]).toContain("client_max_window_bits=11")
            expect(customReqHeaders["Sec-WebSocket-Extensions"]).toContain("server_max_window_bits=12")

            // selectProtocol callback picking valid vs invalid unoffered protocol
            expect {
                WsHandshakeValidator.validateClientRequest(
                    method = "GET",
                    headers = customReqHeaders,
                    selectProtocol = { "not-offered" }
                )
            }.toThrow("was not offered")

            val pickedResult = WsHandshakeValidator.validateClientRequest(
                method = "GET",
                headers = customReqHeaders,
                selectProtocol = { "p2" },
                deflateConfig = WsDeflateConfig(enabled = true, clientMaxWindowBits = 13, serverMaxWindowBits = 14)
            )
            expect(pickedResult.protocol).toBe("p2")
            expect(pickedResult.deflateConfig!!.clientMaxWindowBits).toBe(11)
            expect(pickedResult.deflateConfig!!.serverMaxWindowBits).toBe(12)

            val clientAccepted = WsHandshakeValidator.validateServerResponse(101, pickedResult.responseHeaders, customInfo)
            expect(clientAccepted.deflateConfig!!.serverNoContextTakeover).toBe(true)
            expect(clientAccepted.deflateConfig!!.clientNoContextTakeover).toBe(true)

            // Server ignore invalid deflate offers and handle client without client_max_window_bits
            val fallbackHeaders = mapOf(
                "Upgrade" to "websocket",
                "Connection" to "Upgrade",
                "Sec-WebSocket-Version" to "13",
                "Sec-WebSocket-Key" to "dGhlIHNhbXBsZSBub25jZQ==",
                "Sec-WebSocket-Extensions" to "permessage-deflate; server_max_window_bits=99, permessage-deflate; unknown_param=1, permessage-deflate; server_no_context_takeover=bad, permessage-deflate"
            )
            val fallbackRes = WsHandshakeValidator.validateClientRequest(
                method = "GET",
                headers = fallbackHeaders,
                deflateConfig = WsDeflateConfig(enabled = true, clientMaxWindowBits = 12)
            )
            expect(fallbackRes.deflateConfig!!.clientMaxWindowBits).toBe(15)

            // validateServerResponse header & extension failure paths
            val noDeflateInfo = WsHandshakeValidator.createClientHandshake(protocols = listOf("a"))
            expect {
                WsHandshakeValidator.validateServerResponse(101, mapOf("Upgrade" to "http", "Connection" to "Upgrade", "Sec-WebSocket-Accept" to noDeflateInfo.expectedAccept), noDeflateInfo)
            }.toThrow("Upgrade")
            expect {
                WsHandshakeValidator.validateServerResponse(101, mapOf("Upgrade" to "websocket", "Connection" to "close", "Sec-WebSocket-Accept" to noDeflateInfo.expectedAccept), noDeflateInfo)
            }.toThrow("Connection")
            expect {
                WsHandshakeValidator.validateServerResponse(101, mapOf("Upgrade" to "websocket", "Connection" to "Upgrade", "Sec-WebSocket-Accept" to noDeflateInfo.expectedAccept, "Sec-WebSocket-Protocol" to ""), noDeflateInfo)
            }.toThrow("Empty Sec-WebSocket-Protocol")
            expect {
                WsHandshakeValidator.validateServerResponse(101, mapOf("Upgrade" to "websocket", "Connection" to "Upgrade", "Sec-WebSocket-Accept" to noDeflateInfo.expectedAccept, "Sec-WebSocket-Extensions" to "permessage-deflate"), noDeflateInfo)
            }.toThrow("none were requested")

            expect {
                WsHandshakeValidator.validateServerResponse(101, mapOf("Upgrade" to "websocket", "Connection" to "Upgrade", "Sec-WebSocket-Accept" to customInfo.expectedAccept, "Sec-WebSocket-Extensions" to "custom-ext"), customInfo)
            }.toThrow("unsupported WebSocket extensions")
            expect {
                WsHandshakeValidator.validateServerResponse(101, mapOf("Upgrade" to "websocket", "Connection" to "Upgrade", "Sec-WebSocket-Accept" to customInfo.expectedAccept, "Sec-WebSocket-Extensions" to "permessage-deflate; server_no_context_takeover=1"), customInfo)
            }.toThrow("must not carry a value")
            expect {
                WsHandshakeValidator.validateServerResponse(101, mapOf("Upgrade" to "websocket", "Connection" to "Upgrade", "Sec-WebSocket-Accept" to customInfo.expectedAccept, "Sec-WebSocket-Extensions" to "permessage-deflate; server_max_window_bits=15"), customInfo)
            }.toThrow("requested")
            expect {
                WsHandshakeValidator.validateServerResponse(101, mapOf("Upgrade" to "websocket", "Connection" to "Upgrade", "Sec-WebSocket-Accept" to customInfo.expectedAccept, "Sec-WebSocket-Extensions" to "permessage-deflate; client_max_window_bits=15"), customInfo)
            }.toThrow("requested")
            expect {
                WsHandshakeValidator.validateServerResponse(101, mapOf("Upgrade" to "websocket", "Connection" to "Upgrade", "Sec-WebSocket-Accept" to customInfo.expectedAccept, "Sec-WebSocket-Extensions" to "permessage-deflate; foo=bar"), customInfo)
            }.toThrow("Unknown permessage-deflate parameter")

            // Invalid window bits string & isValidClientKey length
            expect {
                WsHandshakeValidator.validateServerResponse(101, mapOf("Upgrade" to "websocket", "Connection" to "Upgrade", "Sec-WebSocket-Accept" to customInfo.expectedAccept, "Sec-WebSocket-Extensions" to "permessage-deflate; server_max_window_bits=7"), customInfo)
            }.toThrow("window_bits")
            expect(WsHandshakeValidator.isValidClientKey("AAAA")).toBe(false)
        }

        it("generates CSPRNG randomBytes of requested lengths and rejects negative sizes") {
            val a = WsCryptoHelper.randomBytes(16)
            val b = WsCryptoHelper.randomBytes(16)
            expect(a.length).toBe(16)
            expect(b.length).toBe(16)
            expect(a.toByteArray().contentEquals(b.toByteArray())).toBe(false)
            expect(WsCryptoHelper.randomBytes(0).length).toBe(0)
            expect { WsCryptoHelper.randomBytes(-1) }.toThrow()
        }
    }
}
