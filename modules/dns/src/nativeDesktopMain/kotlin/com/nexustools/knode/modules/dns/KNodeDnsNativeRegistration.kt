@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.modules.dns

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.native.CName

@CName("knode_mod_dns_register")
fun knodeModDnsRegister() {
    KNodeModuleRegistry.registerProvider(KNodeDnsModuleProvider)
}
