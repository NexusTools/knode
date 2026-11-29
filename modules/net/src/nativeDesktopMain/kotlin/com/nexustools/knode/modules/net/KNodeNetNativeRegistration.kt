@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.modules.net

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.native.CName

@CName("knode_mod_net_register")
fun knodeModNetRegister() {
    KNodeModuleRegistry.registerProvider(KNodeNetModuleProvider)
}
