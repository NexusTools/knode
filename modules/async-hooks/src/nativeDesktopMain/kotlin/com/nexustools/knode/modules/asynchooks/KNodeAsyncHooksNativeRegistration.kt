@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.modules.asynchooks

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.native.CName

@CName("knode_mod_async_hooks_register")
fun knodeModAsyncHooksRegister() {
    KNodeModuleRegistry.registerProvider(KNodeAsyncHooksModuleProvider)
}
