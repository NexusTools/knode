@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.modules.util

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.native.CName

@CName("knode_mod_util_register")
fun knodeModUtilRegister() {
    KNodeModuleRegistry.registerProvider(KNodeUtilModuleProvider)
}
