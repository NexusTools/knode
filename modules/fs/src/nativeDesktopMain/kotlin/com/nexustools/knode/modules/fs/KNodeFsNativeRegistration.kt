package com.nexustools.knode.modules.fs

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.CName

@OptIn(ExperimentalNativeApi::class)
@CName("knode_mod_fs_register")
fun knode_mod_fs_register() {
    KNodeModuleRegistry.registerProvider(KNodeFsModuleProvider)
}
