@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.modules.stream

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.native.CName

@CName("knode_mod_stream_register")
fun knodeModStreamRegister() {
    KNodeModuleRegistry.registerProvider(KNodeStreamModuleProvider)
}
