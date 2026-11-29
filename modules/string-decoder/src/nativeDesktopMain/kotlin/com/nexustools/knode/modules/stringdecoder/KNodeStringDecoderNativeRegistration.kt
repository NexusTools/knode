@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.modules.stringdecoder

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.native.CName

@CName("knode_mod_string_decoder_register")
fun knodeModStringDecoderRegister() {
    KNodeModuleRegistry.registerProvider(KNodeStringDecoderModuleProvider)
}
