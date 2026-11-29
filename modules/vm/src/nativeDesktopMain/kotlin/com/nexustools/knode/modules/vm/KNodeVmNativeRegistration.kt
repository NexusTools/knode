@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.modules.vm

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.native.CName

@CName("knode_mod_vm_register")
fun knodeModVmRegister() {
    KNodeModuleRegistry.registerProvider(KNodeVmModuleProvider)
}
