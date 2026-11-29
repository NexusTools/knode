@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.modules.zlib

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.native.CName

@CName("knode_mod_zlib_register")
fun knodeModZlibRegister() {
    KNodeModuleRegistry.registerProvider(KNodeZlibModuleProvider)
}
