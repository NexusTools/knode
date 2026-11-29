package com.nexustools.knode.modules.stringdecoder

import com.nexustools.knode.api.KNodeStringDecoder
import com.nexustools.knode.api.KNodeStringDecoderModule
import com.nexustools.knode.buffer.KNodeBufferEncoding

/**
 * Built-in `node:string_decoder` module exposing stateful [StringDecoder] instances.
 */
object KNodeStringDecoderApi : KNodeStringDecoderModule {
    override fun createDecoder(encoding: KNodeBufferEncoding): KNodeStringDecoder =
        StringDecoder(encoding)
}
