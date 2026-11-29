package com.nexustools.knode.modules.stringdecoder

import com.nexustools.knode.api.KNodeStringDecoderModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodeStringDecoderApi] for `node:string_decoder`.
 */
object KNodeStringDecoderModuleProvider : KNodeBuiltinModuleProvider<KNodeStringDecoderModule> {
    override val moduleId: KNodeModuleId = KNodeModuleId.STRING_DECODER

    override fun create(): KNodeStringDecoderModule = KNodeStringDecoderApi
}
