package com.nexustools.knode.modules.tls

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.CName

@OptIn(ExperimentalNativeApi::class)
@CName("knode_mod_tls_register")
fun knode_mod_tls_register() {
    KNodeModuleRegistry.registerProvider(KNodeTlsModuleProvider)
}
