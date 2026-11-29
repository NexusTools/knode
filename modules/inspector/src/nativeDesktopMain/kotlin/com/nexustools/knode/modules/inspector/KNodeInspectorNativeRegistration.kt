@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.modules.inspector

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.native.CName

@CName("knode_mod_inspector_register")
fun knodeModInspectorRegister() {
    KNodeModuleRegistry.registerProvider(KNodeInspectorModuleProvider)
}
