package com.nexustools.knode.modules.dgram

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.CName

@OptIn(ExperimentalNativeApi::class)
@CName("knode_mod_dgram_register")
fun knode_mod_dgram_register() {
    KNodeModuleRegistry.registerProvider(KNodeDgramModuleProvider)
}
