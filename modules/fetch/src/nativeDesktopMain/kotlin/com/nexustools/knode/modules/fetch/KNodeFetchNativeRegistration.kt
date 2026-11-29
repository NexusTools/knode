package com.nexustools.knode.modules.fetch

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.CName

@OptIn(ExperimentalNativeApi::class)
@CName("knode_mod_fetch_register")
fun knode_mod_fetch_register() {
    KNodeModuleRegistry.registerProvider(KNodeFetchModuleProvider)
}
