package com.nexustools.knode.modules.stringdecoder

import com.nexustools.knode.api.KNodeStringDecoder
import com.nexustools.knode.api.KNodeStringDecoderModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class FakeStringDecoderModule : KNodeStringDecoderModule {
    override fun createDecoder(encoding: KNodeBufferEncoding): KNodeStringDecoder =
        object : KNodeStringDecoder {
            override val encoding: KNodeBufferEncoding = encoding
            override fun write(buffer: KNodeBuffer): String = "fake:${buffer.toString()}"
            override fun end(buffer: KNodeBuffer?): String = "fake-end:${buffer?.toString().orEmpty()}"
        }
}

@JestSuite("StringDecoderJsDelegation")
val stringDecoderJsDelegationSuite = jestSuite("StringDecoderJsDelegation") {
    afterEach { KNodeModuleRegistry.clear() }

    describe("StringDecoderJsDelegation") {
        it("fallsBackWhenUnregisteredOrSelfAndDelegatesWhenRegistered") {
            expect(KNodeStringDecoderApi.createDecoder(KNodeBufferEncoding.UTF8).write(KNodeBuffer.from("hi"))).toBe("hi")

            KNodeModuleRegistry.registerProvider(KNodeStringDecoderModuleProvider)
            expect(KNodeStringDecoderApi.createDecoder(KNodeBufferEncoding.UTF8).write(KNodeBuffer.from("ok"))).toBe("ok")

            KNodeModuleRegistry.registerInstance(KNodeModuleId.STRING_DECODER, FakeStringDecoderModule())
            val dec = KNodeStringDecoderApi.createDecoder(KNodeBufferEncoding.UTF8)
            expect(dec.write(KNodeBuffer.from("a"))).toBe("fake:a")
            expect(dec.end(KNodeBuffer.from("b"))).toBe("fake-end:b")
        }
    }
}
