@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.modules.perfhooks

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.native.CName

@CName("knode_mod_perf_hooks_register")
fun knodeModPerfHooksRegister() {
    KNodeModuleRegistry.registerProvider(KNodePerfHooksModuleProvider)
}
