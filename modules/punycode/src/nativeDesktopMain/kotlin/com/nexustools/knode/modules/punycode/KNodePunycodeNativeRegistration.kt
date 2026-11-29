@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.modules.punycode

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.native.CName

@CName("knode_mod_punycode_register")
fun knodeModPunycodeRegister() {
    KNodeModuleRegistry.registerProvider(KNodePunycodeModuleProvider)
}
