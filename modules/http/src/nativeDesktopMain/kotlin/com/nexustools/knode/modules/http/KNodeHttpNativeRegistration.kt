package com.nexustools.knode.modules.http

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.CName

@OptIn(ExperimentalNativeApi::class)
@CName("knode_mod_http_register")
fun knode_mod_http_register() {
    KNodeModuleRegistry.registerProvider(KNodeHttpModuleProvider)
}
