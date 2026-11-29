@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.modules.tty

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.native.CName

@CName("knode_mod_tty_register")
fun knodeModTtyRegister() {
    KNodeModuleRegistry.registerProvider(KNodeTtyModuleProvider)
}
