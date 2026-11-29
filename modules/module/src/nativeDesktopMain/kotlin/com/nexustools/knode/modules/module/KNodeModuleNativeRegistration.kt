@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.modules.module

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.native.CName

@CName("knode_mod_module_register")
fun knodeModModuleRegister() {
    KNodeModuleRegistry.registerProvider(KNodeModuleModuleProvider)
}
