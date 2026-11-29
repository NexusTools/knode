@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.modules.readline

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.native.CName

@CName("knode_mod_readline_register")
fun knodeModReadlineRegister() {
    KNodeModuleRegistry.registerProvider(KNodeReadlineModuleProvider)
}
