@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.modules.timers

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.native.CName

@CName("knode_mod_timers_register")
fun knodeModTimersRegister() {
    KNodeModuleRegistry.registerProvider(KNodeTimersModuleProvider)
}
