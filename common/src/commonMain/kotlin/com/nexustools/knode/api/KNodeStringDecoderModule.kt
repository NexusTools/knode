package com.nexustools.knode.api

import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:string_decoder` module contract.
 */
interface KNodeStringDecoderModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.STRING_DECODER

    fun createDecoder(encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8): KNodeStringDecoder
}
