package com.nexustools.knode.modules.stringdecoder

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class KNodeStringDecoderTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun decodesSplitUtf8TwoThreeFourByteAndInvalidSequencesAcrossChunks() {
        val decoder = StringDecoder("utf8")
        assertEquals(KNodeBufferEncoding.UTF8, decoder.encoding)
        assertEquals("", decoder.write(KNodeBuffer.EMPTY))

        // 2-byte UTF-8: U+00E9 ('é') = C3 A9
        assertEquals("", decoder.write(KNodeBuffer.from(listOf(0xC3))))
        assertEquals("é", decoder.write(KNodeBuffer.from(listOf(0xA9))))

        // 3-byte UTF-8: Euro sign U+20AC = E2 82 AC
        assertEquals("", decoder.write(KNodeBuffer.from(listOf(0xE2))))
        assertEquals("", decoder.write(KNodeBuffer.from(listOf(0x82))))
        assertEquals("€", decoder.write(KNodeBuffer.from(listOf(0xAC))))

        // 4-byte UTF-8: rocket U+1F680 = F0 9F 9A 80 split at 1 and 2/3 bytes
        assertEquals("", decoder.write(KNodeBuffer.from(listOf(0xF0, 0x9F))))
        assertEquals("🚀!", decoder.write(KNodeBuffer.from(listOf(0x9A, 0x80, 0x21))))

        // Invalid continuation after pending lead emits U+FFFD and preserves valid following ASCII
        assertEquals("", decoder.write(KNodeBuffer.from(listOf(0xE2))))
        assertEquals("\uFFFDA", decoder.write(KNodeBuffer.from(listOf(0x41))))

        // Invalid standalone lead bytes and invalid 2nd/3rd continuation bytes (WHATWG maximal subpart = 1 for bad 2nd byte)
        assertEquals("\uFFFD", decoder.write(KNodeBuffer.from(listOf(0xFF))))
        assertEquals("\uFFFDA", decoder.write(KNodeBuffer.from(listOf(0xC3, 0x41))))
        assertEquals("\uFFFD\uFFFDB", decoder.write(KNodeBuffer.from(listOf(0xE0, 0x80, 0x42))))
        assertEquals("\uFFFD\uFFFDC", decoder.write(KNodeBuffer.from(listOf(0xF0, 0x80, 0x43))))
        assertEquals("\uFFFDD", decoder.write(KNodeBuffer.from(listOf(0xF0, 0x9F, 0x44))))

        // Truncated lead bytes passed directly to end(buffer)
        assertEquals("\uFFFD", decoder.end(KNodeBuffer.from(listOf(0xE2, 0x82))))
    }

    @Test
    fun decodesSplitUtf16LeSurrogatePairsBase64AndSingleByteEncodings() {
        val utf16 = StringDecoder(KNodeBufferEncoding.UTF16LE)
        // "A🚀" in UTF-16LE: 41 00 | 3D D8 80 DE
        assertEquals("", utf16.write(KNodeBuffer.from(listOf(0x41))))
        assertEquals("A", utf16.write(KNodeBuffer.from(listOf(0x00, 0x3D))))
        assertEquals("", utf16.write(KNodeBuffer.from(listOf(0xD8, 0x80))))
        assertEquals("🚀", utf16.write(KNodeBuffer.from(listOf(0xDE))))
        assertEquals("", utf16.end())

        // Lone high surrogate flushed at end()
        assertEquals("", utf16.write(KNodeBuffer.from(listOf(0x3D, 0xD8))))
        assertEquals("\uD83D", utf16.end())

        // High surrogate followed by non-low-surrogate emits both
        assertEquals("", utf16.write(KNodeBuffer.from(listOf(0x3D, 0xD8))))
        assertEquals("\uD83DB", utf16.write(KNodeBuffer.from(listOf(0x42, 0x00))))

        val b64 = StringDecoder(KNodeBufferEncoding.BASE64)
        assertEquals("", b64.write(KNodeBuffer.from(listOf(0x4D)))) // 'M'
        assertEquals("", b64.write(KNodeBuffer.from(listOf(0x61)))) // 'a'
        assertEquals("TWFu", b64.write(KNodeBuffer.from(listOf(0x6E, 0x5A)))) // 'n','Z'
        assertEquals("Wg==", b64.end())

        val b64url = StringDecoder(KNodeBufferEncoding.BASE64URL)
        assertEquals("", b64url.write(KNodeBuffer.from(byteArrayOf(0xFB.toByte()))))
        assertEquals("-___", b64url.end(KNodeBuffer.from(byteArrayOf(0xFF.toByte(), 0xFF.toByte()))))
        val b64urlPartial = StringDecoder(KNodeBufferEncoding.BASE64URL)
        assertEquals("", b64urlPartial.write(KNodeBuffer.from(byteArrayOf(0xFB.toByte()))))
        assertEquals("-_8", b64urlPartial.end(KNodeBuffer.from(byteArrayOf(0xFF.toByte()))))

        val hexDec = StringDecoder(KNodeBufferEncoding.HEX)
        assertEquals("4142", hexDec.write(KNodeBuffer.from("AB")))
        assertEquals("", hexDec.end())

        val asciiDec = KNodeStringDecoderApi.createDecoder(KNodeBufferEncoding.ASCII)
        assertEquals("hi", asciiDec.end(KNodeBuffer.from("hi")))

        val latin1Dec = KNodeStringDecoderApi.createDecoder(KNodeBufferEncoding.LATIN1)
        assertEquals("ab", latin1Dec.write(KNodeBuffer.from("ab")))

        KNodeModuleRegistry.registerProvider(KNodeStringDecoderModuleProvider)
        assertSame(KNodeStringDecoderApi, KNode.stringDecoder)
        assertSame(KNodeStringDecoderApi, KNode.require(KNodeModuleId.STRING_DECODER.specifier))
    }
}
