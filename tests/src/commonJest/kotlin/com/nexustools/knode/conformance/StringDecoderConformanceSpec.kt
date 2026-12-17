package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("StringDecoderConformance")
val stringDecoderConformanceSpec = jestSuite("StringDecoderConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:string_decoder edge cases mirrored from test-string-decoder-*.js") {
        it("decodes split UTF-8 multi-byte chars, surrogate emoji, and flushes incomplete bytes with U+FFFD") {
            val sd = KNode.stringDecoder
            expect(KNode.require(KNodeModuleId.STRING_DECODER.specifier)).toBe(sd)

            val utf8 = sd.createDecoder(KNodeBufferEncoding.UTF8)
            // Euro U+20AC = E2 82 AC, Rocket U+1F680 = F0 9F 9A 80
            expect(utf8.write(KNodeBuffer.from(listOf(0xE2)))).toBe("")
            expect(utf8.write(KNodeBuffer.from(listOf(0x82)))).toBe("")
            expect(utf8.write(KNodeBuffer.from(listOf(0xAC)))).toBe("€")

            expect(utf8.write(KNodeBuffer.from(listOf(0xF0, 0x9F)))).toBe("")
            expect(utf8.write(KNodeBuffer.from(listOf(0x9A, 0x80, 0x21)))).toBe("🚀!")

            expect(utf8.write(KNodeBuffer.from(listOf(0xE2, 0x82)))).toBe("")
            expect(utf8.end()).toBe("\uFFFD")
        }

        it("decodes split UTF-16LE surrogate pairs and Base64 3-byte quantum chunks") {
            val sd = KNode.stringDecoder
            val utf16 = sd.createDecoder(KNodeBufferEncoding.UTF16LE)
            expect(utf16.write(KNodeBuffer.from(listOf(0x41)))).toBe("")
            expect(utf16.write(KNodeBuffer.from(listOf(0x00, 0x3D)))).toBe("A")
            if (ConformancePlatformSupport.isNodeJs) {
                val p1 = utf16.write(KNodeBuffer.from(listOf(0xD8, 0x80)))
                val p2 = utf16.write(KNodeBuffer.from(listOf(0xDE)))
                expect(p1 + p2).toBe("🚀")
            } else {
                expect(utf16.write(KNodeBuffer.from(listOf(0xD8, 0x80)))).toBe("")
                expect(utf16.write(KNodeBuffer.from(listOf(0xDE)))).toBe("🚀")
            }
            expect(utf16.end()).toBe("")

            val b64 = sd.createDecoder(KNodeBufferEncoding.BASE64)
            expect(b64.write(KNodeBuffer.from(listOf(0x4D)))).toBe("")
            expect(b64.write(KNodeBuffer.from(listOf(0x61)))).toBe("")
            expect(b64.write(KNodeBuffer.from(listOf(0x6E, 0x5A)))).toBe("TWFu")
            expect(b64.end()).toBe("Wg==")
        }
    }
}
