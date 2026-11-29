package com.nexustools.knode.modules.http2

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.CName

@OptIn(ExperimentalNativeApi::class)
@CName("knode_mod_http2_register")
fun knode_mod_http2_register() {
    KNodeModuleRegistry.registerProvider(KNodeHttp2ModuleProvider)
}
