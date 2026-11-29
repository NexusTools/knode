package com.nexustools.knode.modules.https

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.CName

@OptIn(ExperimentalNativeApi::class)
@CName("knode_mod_https_register")
fun knode_mod_https_register() {
    KNodeModuleRegistry.registerProvider(KNodeHttpsModuleProvider)
}
