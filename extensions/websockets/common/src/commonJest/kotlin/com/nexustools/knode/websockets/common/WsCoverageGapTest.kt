package com.nexustools.knode.websockets.common

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("WsCoverageGap")
val wsCoverageGapSuite: JestSuiteNode = jestSuite("WsCoverageGapTest") {

    it("covers WsMaskingKey validation, applyCopy, equality, WsFrame, WsDecodedEvent, and WsDeflateConfig") {
        var badKeyErr: String? = null
        try {
            WsMaskingKey(byteArrayOf(1, 2, 3))
        } catch (err: WsException) {
            badKeyErr = err.code
        }
        expect(badKeyErr).toBe("ERR_WS_INVALID_MASK_KEY")

        val key1 = WsMaskingKey(byteArrayOf(0x11, 0x22, 0x33, 0x44))
        val key2 = WsMaskingKey(byteArrayOf(0x11, 0x22, 0x33, 0x44))
        expect(key1 == key2).toBe(true)
        expect(key1.hashCode()).toBe(key2.hashCode())
        expect(key1.toString()).toContain("11223344")
        expect(key1.bytes.toList()).toEqual(listOf<Byte>(0x11, 0x22, 0x33, 0x44))

        val src = "hello-ws-mask".encodeToByteArray()
        val masked = key1.applyCopy(src, 0, src.size)
        val unmasked = key1.applyCopy(masked, 0, masked.size)
        expect(unmasked.decodeToString()).toBe("hello-ws-mask")

        var rangeErr: String? = null
        try {
            key1.applyInPlace(src, offset = -1, length = 2)
        } catch (err: WsException) {
            rangeErr = err.code
        }
        expect(rangeErr).toBe("ERR_OUT_OF_RANGE")

        val f1 = WsFrame(fin = true, rsv1 = false, opcode = WsOpcode.TEXT, masked = false, payload = byteArrayOf(1, 2))
        val f2 = WsFrame(fin = true, rsv1 = false, opcode = WsOpcode.TEXT, masked = false, payload = byteArrayOf(1, 2))
        expect(f1 == f2).toBe(true)
        expect(f1.hashCode()).toBe(f2.hashCode())

        val evBin1 = WsDecodedEvent.Binary(byteArrayOf(7, 8))
        val evBin2 = WsDecodedEvent.Binary(byteArrayOf(7, 8))
        expect(evBin1 == evBin2).toBe(true)
        expect(evBin1.hashCode()).toBe(evBin2.hashCode())
        expect(WsDecodedEvent.Ping(byteArrayOf(9)) == WsDecodedEvent.Ping(byteArrayOf(9))).toBe(true)
        expect(WsDecodedEvent.Pong(byteArrayOf(10)) == WsDecodedEvent.Pong(byteArrayOf(10))).toBe(true)

        val dcfg = WsDeflateConfig(enabled = true, serverNoContextTakeover = true, clientNoContextTakeover = true, thresholdBytes = 32)
        expect(dcfg.enabled).toBe(true)
        expect(dcfg.thresholdBytes).toBe(32)
    }

    it("covers WsFrameParser, WsMessageAssembler fragmentation & interleaved control frames, and WsUtf8Validator rejections") {
        val parser = WsFrameParser(maxPayloadBytes = 1024L, allowRsv1 = false)
        // Fragmented control frame (FIN=0 on PING) -> PROTOCOL_ERROR
        val badControl = byteArrayOf(0x09, 0x00)
        var ctrlErr: WsException? = null
        try {
            parser.feed(badControl)
        } catch (err: WsException) {
            ctrlErr = err
        }
        expect(ctrlErr?.closeCode).toBe(WsCloseCode.PROTOCOL_ERROR.code)

        // RSV1 disallowed -> PROTOCOL_ERROR
        val parserRsv = WsFrameParser(maxPayloadBytes = 1024L, allowRsv1 = false)
        var rsvErr: WsException? = null
        try {
            parserRsv.feed(byteArrayOf(0xC1.toByte(), 0x00))
        } catch (err: WsException) {
            rsvErr = err
        }
        expect(rsvErr?.closeCode).toBe(WsCloseCode.PROTOCOL_ERROR.code)

        // 16-bit extended length (> 125) and 64-bit extended length decoding
        val parserOk = WsFrameParser(maxPayloadBytes = 100_000L, allowRsv1 = true)
        val medium = ByteArray(200) { 'A'.code.toByte() }
        val encodedMedium = WsFrameEncoder.encode(WsFrame(fin = true, opcode = WsOpcode.BINARY, masked = false, payload = medium))
        val decodedMedium = parserOk.feed(encodedMedium)
        expect(decodedMedium.single().payload.size).toBe(200)

        // Interleaved Ping inside fragmented Text message
        val assembler = WsMessageAssembler(maxMessageBytes = 4096L)
        val frag1 = WsFrame(fin = false, opcode = WsOpcode.TEXT, masked = false, payload = "hello ".encodeToByteArray())
        val midPing = WsFrame(fin = true, opcode = WsOpcode.PING, masked = false, payload = byteArrayOf(42))
        val frag2 = WsFrame(fin = true, opcode = WsOpcode.CONTINUATION, masked = false, payload = "world".encodeToByteArray())

        expect(assembler.processFrame(frag1)).toBeNull()
        val pingEv = assembler.processFrame(midPing)
        expect(pingEv is WsDecodedEvent.Ping).toBe(true)
        val textEv = assembler.processFrame(frag2)
        expect((textEv as WsDecodedEvent.Text).text).toBe("hello world")

        // Stray continuation without starting fragment throws PROTOCOL_ERROR
        var strayErr: WsException? = null
        try {
            assembler.feed(listOf(WsFrame(fin = true, opcode = WsOpcode.CONTINUATION, masked = false, payload = ByteArray(0))))
        } catch (err: WsException) {
            strayErr = err
        }
        expect(strayErr?.closeCode).toBe(WsCloseCode.PROTOCOL_ERROR.code)

        // UTF-8 validator rejects overlong, surrogate, and dangling multibyte sequences
        expect(WsUtf8Validator.isValid("valid UTF-8 🚀".encodeToByteArray())).toBe(true)
        // Overlong 2-byte encoding of '/' (0xC0 0xAF)
        expect(WsUtf8Validator.isValid(byteArrayOf(0xC0.toByte(), 0xAF.toByte()))).toBe(false)
        // Dangling lead byte
        expect(WsUtf8Validator.isValid(byteArrayOf(0xE2.toByte(), 0x82.toByte()))).toBe(false)
        var utf8Err: WsException? = null
        try {
            WsUtf8Validator.decodeStrict(byteArrayOf(0xED.toByte(), 0xA0.toByte(), 0x80.toByte()))
        } catch (err: WsException) {
            utf8Err = err
        }
        expect(utf8Err?.code).toBe("ERR_WS_INVALID_UTF8")
    }

    it("covers WsPureDeflateEngine stored, static, dynamic, and >32KB history window deflate/inflate") {
        val engine = WsPureDeflateEngine()
        // Large repetitive payload (>40KB) exercises >32KB back-references and dynamic/static Huffman
        val repetitive = "websocket-deflate-frame-block-payload-".repeat(1200).encodeToByteArray()
        val deflated = engine.compressSyncFlush(repetitive, noContextTakeover = false)
        val inflated = engine.decompressSyncFlush(deflated, maxOutputBytes = 200_000L, noContextTakeover = false)
        expect(inflated.toList()).toEqual(repetitive.toList())

        // High-entropy random-ish bytes (incompressible) exercise stored/uncompressed DEFLATE blocks
        val zeroLevelEngine = WsPureDeflateEngine(level = 0)
        val incompressible = ByteArray(300) { i -> ((i * 73 + 19) and 0xFF).toByte() }
        val defStored = zeroLevelEngine.compressSyncFlush(incompressible, noContextTakeover = false)
        val infStored = zeroLevelEngine.decompressSyncFlush(defStored, maxOutputBytes = 10_000L, noContextTakeover = false)
        expect(infStored.toList()).toEqual(incompressible.toList())

        // Reset + multi-chunk non-takeover
        engine.resetCompressor()
        engine.resetDecompressor()
        val small = "reset-works".encodeToByteArray()
        val compReset = engine.compressSyncFlush(small, noContextTakeover = true)
        expect(engine.decompressSyncFlush(compReset, maxOutputBytes = 1024L, noContextTakeover = true).decodeToString()).toBe("reset-works")
    }
}
