package com.nexustools.knode.websockets.common

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val wsFrameCodecSuite: JestSuiteNode = jestSuite("WsFrameCodecSuite") {
    describe("RFC 6455 masking and wire framing") {
        it("encodes and decodes 7-bit text frame with client mask and unmasked server frame") {
            val maskedBytes = WsFrameEncoder.encodeText(
                text = "Hello, KNode WS!",
                masked = true,
                maskingKey = WsMaskingKey(byteArrayOf(0x11, 0x22, 0x33, 0x44))
            )
            val parser = WsFrameParser(expectMasked = true)
            val frames = parser.feed(maskedBytes)
            expect(frames).toHaveLength(1)
            expect(frames[0].opcode).toBe(WsOpcode.TEXT)
            expect(frames[0].fin).toBe(true)
            expect(frames[0].masked).toBe(true)
            expect(frames[0].payload.decodeToString()).toBe("Hello, KNode WS!")

            val unmaskedBytes = WsFrameEncoder.encodeText(text = "Server reply", masked = false)
            val clientParser = WsFrameParser(expectMasked = false)
            val clientFrames = clientParser.feed(unmaskedBytes)
            expect(clientFrames).toHaveLength(1)
            expect(clientFrames[0].masked).toBe(false)
            expect(clientFrames[0].payload.decodeToString()).toBe("Server reply")
        }

        it("supports 16-bit (126) and 64-bit (127) extended payload lengths") {
            val payload16 = ByteArray(1000) { (it % 251).toByte() }
            val wire16 = WsFrameEncoder.encodeBinary(payload16, masked = true)
            expect((wire16[1].toInt() and 0x7F)).toBe(126)

            val payload64 = ByteArray(70_000) { ((it * 7) % 256).toByte() }
            val wire64 = WsFrameEncoder.encodeBinary(payload64, masked = false)
            expect((wire64[1].toInt() and 0x7F)).toBe(127)

            val serverParser = WsFrameParser(expectMasked = true)
            val f16 = serverParser.feed(wire16)
            expect(f16).toHaveLength(1)
            expect(f16[0].payload.contentEquals(payload16)).toBe(true)

            val clientParser = WsFrameParser(expectMasked = false)
            val f64 = clientParser.feed(wire64)
            expect(f64).toHaveLength(1)
            expect(f64[0].payload.contentEquals(payload64)).toBe(true)
        }

        it("parses incremental byte-by-byte TCP splits cleanly") {
            val wire1 = WsFrameEncoder.encodeText("chunk-one", masked = false)
            val wire2 = WsFrameEncoder.encodeBinary(byteArrayOf(1, 2, 3, 4, 5), masked = false)
            val combined = wire1 + wire2

            val parser = WsFrameParser(expectMasked = false)
            val collected = ArrayList<WsFrame>()
            for (b in combined) {
                collected.addAll(parser.feed(byteArrayOf(b)))
            }
            expect(collected).toHaveLength(2)
            expect(collected[0].payload.decodeToString()).toBe("chunk-one")
            expect(collected[1].payload.contentEquals(byteArrayOf(1, 2, 3, 4, 5))).toBe(true)
        }

        it("rejects unmasked client frames when expectMasked=true") {
            val unmasked = WsFrameEncoder.encodeText("bad-client", masked = false)
            val parser = WsFrameParser(expectMasked = true)
            expect { parser.feed(unmasked) }.toThrow("must be masked")
        }

        it("rejects oversized, fragmented, RSV-set control frames and non-minimal/oversized lengths") {
            expect {
                WsFrameEncoder.encodePing(ByteArray(126), masked = true)
            }.toThrow("exceeds 125 bytes")

            expect {
                WsFrameEncoder.encode(WsFrame(fin = false, opcode = WsOpcode.PING, masked = true, payload = ByteArray(0)))
            }.toThrow("fragmented")

            expect {
                WsFrameEncoder.encode(WsFrame(fin = true, rsv1 = true, opcode = WsOpcode.PONG, masked = true, payload = ByteArray(0)))
            }.toThrow("RSV")

            expect {
                WsFrameEncoder.encodeFragmented(WsOpcode.PING, ByteArray(4), maxFragmentSize = 2, masked = true)
            }.toThrow("TEXT or BINARY")

            expect {
                WsFrameEncoder.encodeClose(code = null, reason = "nope", masked = true)
            }.toThrow("without a close status code")

            expect {
                WsFrameEncoder.encodeClose(code = 1005, reason = "", masked = true)
            }.toThrow("Invalid WebSocket wire close status code")

            expect {
                WsFrameEncoder.encodeClose(code = 1000, reason = "x".repeat(124), masked = true)
            }.toThrow("123 UTF-8 bytes")

            val badFragmentedPing = byteArrayOf(0x09.toByte(), 0x80.toByte(), 0x01, 0x02, 0x03, 0x04)
            val parser = WsFrameParser(expectMasked = true)
            expect { parser.feed(badFragmentedPing) }.toThrow("fragmented")

            parser.reset()
            // RSV2 set
            expect { parser.feed(byteArrayOf(0xA1.toByte(), 0x80.toByte(), 0, 0, 0, 0)) }.toThrow("reserved bits")
            parser.reset()
            // Unknown opcode 0x3
            expect { parser.feed(byteArrayOf(0x83.toByte(), 0x80.toByte(), 0, 0, 0, 0)) }.toThrow("Unknown WebSocket opcode")
            parser.reset()
            // Control frame payload > 125
            expect { parser.feed(byteArrayOf(0x89.toByte(), 0xFE.toByte(), 0x00, 0x7E)) }.toThrow("<= 125")
            parser.reset()
            // Non-minimal 16-bit length (100 < 126)
            expect { parser.feed(byteArrayOf(0x82.toByte(), 0xFE.toByte(), 0x00, 0x64)) }.toThrow("Non-minimal 16-bit")
            parser.reset()
            // Non-minimal 64-bit length (1000 <= 65535) with MASK bit set for server-side parser
            expect {
                parser.feed(byteArrayOf(0x82.toByte(), 0xFF.toByte(), 0, 0, 0, 0, 0, 0, 0x03, 0xE8.toByte(), 0, 0, 0, 0))
            }.toThrow("Non-minimal 64-bit")
            parser.reset()
            // 64-bit MSB set with MASK bit set for server-side parser
            expect {
                parser.feed(byteArrayOf(0x82.toByte(), 0xFF.toByte(), 0x80.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0))
            }.toThrow("MSB must be 0")
            parser.reset()
            // maxPayloadBytes exceeded
            val smallParser = WsFrameParser(expectMasked = false, maxPayloadBytes = 10L)
            expect { smallParser.feed(WsFrameEncoder.encodeText("01234567890", masked = false)) }.toThrow("maxPayloadBytes")
        }
    }

    describe("fragment reassembly, interleaved control frames, UTF-8, and close codes") {
        it("reassembles fragmented TEXT messages with interleaved PING/PONG control frames") {
            val frag1 = WsFrameEncoder.encodeText("Hello ", masked = false, fin = false)
            val ping = WsFrameEncoder.encodePing("hb".encodeToByteArray(), masked = false)
            val pong = WsFrameEncoder.encodePong("ok".encodeToByteArray(), masked = false)
            val frag2 = WsFrameEncoder.encode(
                WsFrame(
                    fin = true,
                    opcode = WsOpcode.CONTINUATION,
                    masked = false,
                    payload = "World 🌍".encodeToByteArray()
                )
            )

            val parser = WsFrameParser(expectMasked = false)
            val assembler = WsMessageAssembler(validateUtf8 = true)
            val events = assembler.feed(parser.feed(frag1 + ping + pong + frag2))

            expect(events).toHaveLength(3)
            expect(events[0]).toEqual(WsDecodedEvent.Ping("hb".encodeToByteArray()))
            expect(events[1]).toEqual(WsDecodedEvent.Pong("ok".encodeToByteArray()))
            expect(events[2]).toEqual(WsDecodedEvent.Text("Hello World 🌍"))
        }

        it("rejects protocol violations in WsMessageAssembler (unexpected continuation, interleaved data, RSV1, maxMessageBytes, bad close)") {
            val assembler = WsMessageAssembler(maxMessageBytes = 16L, deflate = null, validateUtf8 = true)
            expect {
                assembler.processFrame(WsFrame(fin = true, opcode = WsOpcode.CONTINUATION, masked = false, payload = ByteArray(1)))
            }.toThrow("Unexpected WebSocket CONTINUATION")

            assembler.reset()
            assembler.processFrame(WsFrame(fin = false, opcode = WsOpcode.TEXT, masked = false, payload = "ab".encodeToByteArray()))
            expect {
                assembler.processFrame(WsFrame(fin = true, opcode = WsOpcode.TEXT, masked = false, payload = "cd".encodeToByteArray()))
            }.toThrow("before previous fragmented")

            assembler.reset()
            expect {
                assembler.processFrame(WsFrame(fin = true, rsv1 = true, opcode = WsOpcode.TEXT, masked = false, payload = ByteArray(1)))
            }.toThrow("without negotiated permessage-deflate")

            expect {
                assembler.processFrame(WsFrame(fin = true, opcode = WsOpcode.BINARY, masked = false, payload = ByteArray(17)))
            }.toThrow("maxMessageBytes")

            expect {
                assembler.processFrame(WsFrame(fin = true, opcode = WsOpcode.CLOSE, masked = false, payload = byteArrayOf(0x03)))
            }.toThrow("1-byte")

            expect {
                assembler.processFrame(WsFrame(fin = true, opcode = WsOpcode.CLOSE, masked = false, payload = byteArrayOf(0x03, 0xEE.toByte())))
            }.toThrow("Invalid WebSocket close code")

            // Empty CLOSE frame yields NO_STATUS_RECEIVED (1005)
            val emptyCloseWire = WsFrameEncoder.encodeClose(code = null, masked = false)
            val emptyCloseEvents = assembler.feed(WsFrameParser(expectMasked = false).feed(emptyCloseWire))
            expect(emptyCloseEvents).toEqual(listOf(WsDecodedEvent.Close(WsCloseCode.NO_STATUS_RECEIVED.code, "")))
        }

        it("rejects invalid UTF-8 sequences in TEXT frames with code 1007") {
            val badUtf8 = byteArrayOf(0x80.toByte(), 0xC3.toByte(), 0x28.toByte())
            val frame = WsFrame(fin = true, opcode = WsOpcode.TEXT, masked = false, payload = badUtf8)
            val assembler = WsMessageAssembler(validateUtf8 = true)

            var caught: WsException? = null
            try {
                assembler.processFrame(frame)
            } catch (ex: WsException) {
                caught = ex
            }
            expect(caught).toBeNotNull()
            expect(caught!!.closeCode).toBe(WsCloseCode.INVALID_FRAME_PAYLOAD_DATA.code)
        }

        it("validates CLOSE status codes and parses code/reason payloads") {
            expect(WsCloseCode.isValidWireCode(1000)).toBe(true)
            expect(WsCloseCode.isValidWireCode(1005)).toBe(false)
            expect(WsCloseCode.isValidWireCode(1006)).toBe(false)
            expect(WsCloseCode.isValidWireCode(1015)).toBe(false)
            expect(WsCloseCode.isValidWireCode(4001)).toBe(true)

            val closeWire = WsFrameEncoder.encodeClose(1001, "shutting down", masked = true)
            val frames = WsFrameParser(expectMasked = true).feed(closeWire)
            val events = WsMessageAssembler().feed(frames)
            expect(events).toEqual(listOf(WsDecodedEvent.Close(1001, "shutting down")))
        }
    }
}
