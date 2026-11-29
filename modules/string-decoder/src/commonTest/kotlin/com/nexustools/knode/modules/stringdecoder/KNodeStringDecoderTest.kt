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
    fun decodesSplitUtf8EmojiAndInvalidSequencesAcrossChunks() {
        val decoder = StringDecoder(KNodeBufferEncoding.UTF8)
        // Euro sign U+20AC = E2 82 AC, rocket U+1F680 = F0 9F 9A 80
        assertEquals("", decoder.write(KNodeBuffer.from(listOf(0xE2))))
        assertEquals("", decoder.write(KNodeBuffer.from(listOf(0x82))))
        assertEquals("€", decoder.write(KNodeBuffer.from(listOf(0xAC))))

        assertEquals("", decoder.write(KNodeBuffer.from(listOf(0xF0, 0x9F))))
        assertEquals("🚀!", decoder.write(KNodeBuffer.from(listOf(0x9A, 0x80, 0x21))))

        // Truncated lead byte flushed at end()
        assertEquals("", decoder.write(KNodeBuffer.from(listOf(0xE2, 0x82))))
        assertEquals("\uFFFD", decoder.end())
    }

    @Test
    fun decodesSplitUtf16LeAndBase64AcrossChunks() {
        val utf16 = StringDecoder(KNodeBufferEncoding.UTF16LE)
        // "A🚀" in UTF-16LE: 41 00 | 3D D8 80 DE
        assertEquals("", utf16.write(KNodeBuffer.from(listOf(0x41))))
        assertEquals("A", utf16.write(KNodeBuffer.from(listOf(0x00, 0x3D))))
        assertEquals("", utf16.write(KNodeBuffer.from(listOf(0xD8, 0x80))))
        assertEquals("🚀", utf16.write(KNodeBuffer.from(listOf(0xDE))))
        assertEquals("", utf16.end())

        val b64 = StringDecoder(KNodeBufferEncoding.BASE64)
        assertEquals("", b64.write(KNodeBuffer.from(listOf(0x4D)))) // 'M'
        assertEquals("", b64.write(KNodeBuffer.from(listOf(0x61)))) // 'a'
        assertEquals("TWFu", b64.write(KNodeBuffer.from(listOf(0x6E, 0x5A)))) // 'n','Z'
        assertEquals("Wg==", b64.end())

        KNodeModuleRegistry.registerProvider(KNodeStringDecoderModuleProvider)
        assertSame(KNodeStringDecoderApi, KNode.stringDecoder)
        assertSame(KNodeStringDecoderApi, KNode.require(KNodeModuleId.STRING_DECODER.specifier))
    }
}
