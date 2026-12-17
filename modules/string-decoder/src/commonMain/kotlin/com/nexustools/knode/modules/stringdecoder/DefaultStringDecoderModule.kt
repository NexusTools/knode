package com.nexustools.knode.modules.stringdecoder

import com.nexustools.knode.api.KNodeStringDecoder
import com.nexustools.knode.api.KNodeStringDecoderModule
import com.nexustools.knode.buffer.KNodeBufferEncoding

internal object DefaultStringDecoderModule : KNodeStringDecoderModule {
    override fun createDecoder(encoding: KNodeBufferEncoding): KNodeStringDecoder =
        StringDecoder(encoding)
}
