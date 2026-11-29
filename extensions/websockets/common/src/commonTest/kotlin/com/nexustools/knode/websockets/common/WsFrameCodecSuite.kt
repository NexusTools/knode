package com.nexustools.knode.websockets.common

import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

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

        it("rejects oversized or fragmented control frames") {
            expect {
                WsFrameEncoder.encodePing(ByteArray(126), masked = true)
            }.toThrow("exceeds 125 bytes")

            val badFragmentedPing = byteArrayOf(0x09.toByte(), 0x80.toByte(), 0x01, 0x02, 0x03, 0x04)
            val parser = WsFrameParser(expectMasked = true)
            expect { parser.feed(badFragmentedPing) }.toThrow("fragmented")
        }
    }

    describe("fragment reassembly, interleaved control frames, UTF-8, and close codes") {
        it("reassembles fragmented TEXT messages with interleaved PING control frames") {
            val frag1 = WsFrameEncoder.encodeText("Hello ", masked = false, fin = false)
            val ping = WsFrameEncoder.encodePing("hb".encodeToByteArray(), masked = false)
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
            val events = assembler.feed(parser.feed(frag1 + ping + frag2))

            expect(events).toHaveLength(2)
            expect(events[0]).toEqual(WsDecodedEvent.Ping("hb".encodeToByteArray()))
            expect(events[1]).toEqual(WsDecodedEvent.Text("Hello World 🌍"))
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
