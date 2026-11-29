package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.CName

@OptIn(ExperimentalNativeApi::class)
@CName("knode_mod_child_process_register")
fun knode_mod_child_process_register() {
    KNodeModuleRegistry.registerProvider(KNodeChildProcessModuleProvider)
}
