@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.modules.v8

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.native.CName

@CName("knode_mod_v8_register")
fun knodeModV8Register() {
    KNodeModuleRegistry.registerProvider(KNodeV8ModuleProvider)
}
