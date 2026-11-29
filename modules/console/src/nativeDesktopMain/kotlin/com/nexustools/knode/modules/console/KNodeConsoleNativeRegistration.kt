@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.modules.console

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.native.CName

@CName("knode_mod_console_register")
fun knodeModConsoleRegister() {
    KNodeModuleRegistry.registerProvider(KNodeConsoleModuleProvider)
}
