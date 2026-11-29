@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.modules.path

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.native.CName

@CName("knode_mod_path_register")
fun knodeModPathRegister() {
    KNodeModuleRegistry.registerProvider(KNodePathModuleProvider)
}
