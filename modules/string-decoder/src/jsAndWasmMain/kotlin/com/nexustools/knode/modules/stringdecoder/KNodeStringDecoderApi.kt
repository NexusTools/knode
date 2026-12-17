package com.nexustools.knode.modules.stringdecoder

import com.nexustools.knode.api.KNodeStringDecoder
import com.nexustools.knode.api.KNodeStringDecoderModule
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * JS/Wasm `node:string_decoder` entry point delegating to the registered Node.js or Web
 * implementation when installed, falling back to [DefaultStringDecoderModule].
 */
actual object KNodeStringDecoderApi : KNodeStringDecoderModule {
    private fun target(): KNodeStringDecoderModule {
        val loaded = KNodeModuleRegistry.getFastOrNull(KNodeModuleId.STRING_DECODER)
            ?: KNodeModuleRegistry.getOrNull(KNodeModuleId.STRING_DECODER)
        return if (loaded != null && loaded !== this) {
            loaded as KNodeStringDecoderModule
        } else {
            DefaultStringDecoderModule
        }
    }

    override fun createDecoder(encoding: KNodeBufferEncoding): KNodeStringDecoder =
        target().createDecoder(encoding)
}
