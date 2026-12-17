package com.nexustools.knode.modules.stringdecoder

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleId

@JestSuite("StringDecoderEdge")
val stringDecoderEdgeSuite = jestSuite("StringDecoderEdge") {
    describe("StringDecoder UTF-8, UTF-16LE, Base64/Base64URL, ASCII/Latin1/Hex edge cases") {
        it("handles invalid UTF-8 continuations, pending surrogates, base64url, and empty buffers") {
            expect(KNodeStringDecoderModuleProvider.moduleId).toBe(KNodeModuleId.STRING_DECODER)
            expect(KNodeStringDecoderModuleProvider.create()).toBe(KNodeStringDecoderApi)

            val u8 = StringDecoder("utf8")
            expect(u8.encoding).toBe(KNodeBufferEncoding.UTF8)
            expect(u8.write(KNodeBuffer.EMPTY)).toBe("")
            expect(u8.write(KNodeBuffer.from(listOf(0xE0, 0x80, 0x41)))).toBe("\uFFFD\uFFFDA")
            expect(u8.write(KNodeBuffer.from(listOf(0xED, 0xA0, 0x41)))).toBe("\uFFFD\uFFFDA")
            expect(u8.write(KNodeBuffer.from(listOf(0xF0, 0x80, 0x41)))).toBe("\uFFFD\uFFFDA")
            expect(u8.write(KNodeBuffer.from(listOf(0xF4, 0x90, 0x41)))).toBe("\uFFFD\uFFFDA")
            expect(u8.write(KNodeBuffer.from(listOf(0xC2, 0x41)))).toBe("\uFFFDA")
            expect(u8.write(KNodeBuffer.from(listOf(0xE2, 0x82, 0x41)))).toBe("\uFFFDA")
            expect(u8.write(KNodeBuffer.from(listOf(0xF0, 0x9F, 0x41)))).toBe("\uFFFDA")
            expect(u8.write(KNodeBuffer.from(listOf(0xF0, 0x9F, 0x9A, 0x41)))).toBe("\uFFFDA")
            expect(u8.write(KNodeBuffer.from(listOf(0xFF)))).toBe("\uFFFD")

            // Pending 2-byte/3-byte/4-byte interrupted by invalid continuation on next write
            expect(u8.write(KNodeBuffer.from(listOf(0xC3)))).toBe("")
            expect(u8.write(KNodeBuffer.from(listOf(0x41)))).toBe("\uFFFDA")
            expect(u8.write(KNodeBuffer.from(listOf(0xE2, 0x82)))).toBe("")
            expect(u8.write(KNodeBuffer.from(listOf(0xAC)))).toBe("€")
            expect(u8.write(KNodeBuffer.from(listOf(0xF0, 0x9F, 0x9A)))).toBe("")
            expect(u8.write(KNodeBuffer.from(listOf(0x80)))).toBe("🚀")
            expect(u8.end(KNodeBuffer.from(listOf(0xC3)))).toBe("\uFFFD")

            // UTF-16LE lone high surrogate flushed by next char or by end()
            val u16 = StringDecoder("utf16le")
            expect(u16.write(KNodeBuffer.from(listOf(0x3D, 0xD8, 0x41, 0x00)))).toBe(charArrayOf(0xD83D.toChar(), 'A').concatToString())
            expect(u16.write(KNodeBuffer.from(listOf(0x3D, 0xD8)))).toBe("")
            expect(u16.end()).toBe(charArrayOf(0xD83D.toChar()).concatToString())

            // Base64URL + ASCII + Latin1 + Hex
            val b64u = StringDecoder(KNodeBufferEncoding.BASE64URL)
            expect(b64u.write(KNodeBuffer.from(listOf(0xFB)))).toBe("")
            expect(b64u.end(KNodeBuffer.from(listOf(0xEF)))).toBe("--8")

            val hex = StringDecoder("hex")
            expect(hex.write(KNodeBuffer.from(listOf(0xAB, 0xCD)))).toBe("abcd")
            expect(hex.end()).toBe("")

            val ascii = StringDecoder("ascii")
            expect(ascii.write(KNodeBuffer.from("hi"))).toBe("hi")
            expect(ascii.end()).toBe("")
        }
    }
}
