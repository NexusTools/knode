package com.nexustools.knode.modules.stringdecoder

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("KNodeStringDecoder")
val knodeStringDecoderSuite = jestSuite("KNodeStringDecoder") {
    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("KNodeStringDecoder") {
        it("decodesSplitUtf8TwoThreeFourByteAndInvalidSequencesAcrossChunks") {
            val decoder = StringDecoder("utf8")
            expect(decoder.encoding).toBe(KNodeBufferEncoding.UTF8)
            expect(decoder.write(KNodeBuffer.EMPTY)).toBe("")

            // 2-byte UTF-8: U+00E9 ('é') = C3 A9
            expect(decoder.write(KNodeBuffer.from(listOf(0xC3)))).toBe("")
            expect(decoder.write(KNodeBuffer.from(listOf(0xA9)))).toBe("é")

            // 3-byte UTF-8: Euro sign U+20AC = E2 82 AC
            expect(decoder.write(KNodeBuffer.from(listOf(0xE2)))).toBe("")
            expect(decoder.write(KNodeBuffer.from(listOf(0x82)))).toBe("")
            expect(decoder.write(KNodeBuffer.from(listOf(0xAC)))).toBe("€")

            // 4-byte UTF-8: rocket U+1F680 = F0 9F 9A 80 split at 1 and 2/3 bytes
            expect(decoder.write(KNodeBuffer.from(listOf(0xF0, 0x9F)))).toBe("")
            expect(decoder.write(KNodeBuffer.from(listOf(0x9A, 0x80, 0x21)))).toBe("🚀!")

            // Invalid continuation after pending lead emits U+FFFD and preserves valid following ASCII
            expect(decoder.write(KNodeBuffer.from(listOf(0xE2)))).toBe("")
            expect(decoder.write(KNodeBuffer.from(listOf(0x41)))).toBe("\uFFFDA")

            // Invalid standalone lead bytes and invalid 2nd/3rd continuation bytes (WHATWG maximal subpart = 1 for bad 2nd byte)
            expect(decoder.write(KNodeBuffer.from(listOf(0xFF)))).toBe("\uFFFD")
            expect(decoder.write(KNodeBuffer.from(listOf(0xC3, 0x41)))).toBe("\uFFFDA")
            expect(decoder.write(KNodeBuffer.from(listOf(0xE0, 0x80, 0x42)))).toBe("\uFFFD\uFFFDB")
            expect(decoder.write(KNodeBuffer.from(listOf(0xF0, 0x80, 0x43)))).toBe("\uFFFD\uFFFDC")
            expect(decoder.write(KNodeBuffer.from(listOf(0xF0, 0x9F, 0x44)))).toBe("\uFFFDD")

            // Truncated lead bytes passed directly to end(buffer)
            expect(decoder.end(KNodeBuffer.from(listOf(0xE2, 0x82)))).toBe("\uFFFD")
        }

        it("decodesSplitUtf16LeSurrogatePairsBase64AndSingleByteEncodings") {
            val utf16 = StringDecoder(KNodeBufferEncoding.UTF16LE)
            // "A🚀" in UTF-16LE: 41 00 | 3D D8 80 DE
            expect(utf16.write(KNodeBuffer.from(listOf(0x41)))).toBe("")
            expect(utf16.write(KNodeBuffer.from(listOf(0x00, 0x3D)))).toBe("A")
            expect(utf16.write(KNodeBuffer.from(listOf(0xD8, 0x80)))).toBe("")
            expect(utf16.write(KNodeBuffer.from(listOf(0xDE)))).toBe("🚀")
            expect(utf16.end()).toBe("")

            // Lone high surrogate flushed at end()
            expect(utf16.write(KNodeBuffer.from(listOf(0x3D, 0xD8)))).toBe("")
            expect(utf16.end()).toBe(charArrayOf(0xD83D.toChar()).concatToString())

            // High surrogate followed by non-low-surrogate emits both
            expect(utf16.write(KNodeBuffer.from(listOf(0x3D, 0xD8)))).toBe("")
            expect(utf16.write(KNodeBuffer.from(listOf(0x42, 0x00)))).toBe(charArrayOf(0xD83D.toChar(), 'B').concatToString())

            val b64 = StringDecoder(KNodeBufferEncoding.BASE64)
            expect(b64.write(KNodeBuffer.from(listOf(0x4D)))).toBe("") // 'M'
            expect(b64.write(KNodeBuffer.from(listOf(0x61)))).toBe("") // 'a'
            expect(b64.write(KNodeBuffer.from(listOf(0x6E, 0x5A)))).toBe("TWFu") // 'n','Z'
            expect(b64.end()).toBe("Wg==")

            val b64url = StringDecoder(KNodeBufferEncoding.BASE64URL)
            expect(b64url.write(KNodeBuffer.from(byteArrayOf(0xFB.toByte())))).toBe("")
            expect(b64url.end(KNodeBuffer.from(byteArrayOf(0xFF.toByte(), 0xFF.toByte())))).toBe("-___")
            val b64urlPartial = StringDecoder(KNodeBufferEncoding.BASE64URL)
            expect(b64urlPartial.write(KNodeBuffer.from(byteArrayOf(0xFB.toByte())))).toBe("")
            expect(b64urlPartial.end(KNodeBuffer.from(byteArrayOf(0xFF.toByte())))).toBe("-_8")

            val hexDec = StringDecoder(KNodeBufferEncoding.HEX)
            expect(hexDec.write(KNodeBuffer.from("AB"))).toBe("4142")
            expect(hexDec.end()).toBe("")

            val asciiDec = KNodeStringDecoderApi.createDecoder(KNodeBufferEncoding.ASCII)
            expect(asciiDec.end(KNodeBuffer.from("hi"))).toBe("hi")

            val latin1Dec = KNodeStringDecoderApi.createDecoder(KNodeBufferEncoding.LATIN1)
            expect(latin1Dec.write(KNodeBuffer.from("ab"))).toBe("ab")

            KNodeModuleRegistry.registerProvider(KNodeStringDecoderModuleProvider)
            expect(KNode.stringDecoder).toBe(KNodeStringDecoderApi)
            expect(KNode.require(KNodeModuleId.STRING_DECODER.specifier)).toBe(KNodeStringDecoderApi)
        }
    }
}
