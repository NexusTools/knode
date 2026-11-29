@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.modules.querystring

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.native.CName

@CName("knode_mod_querystring_register")
fun knodeModQuerystringRegister() {
    KNodeModuleRegistry.registerProvider(KNodeQuerystringModuleProvider)
}
