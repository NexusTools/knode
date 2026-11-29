@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.modules.url

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.native.CName

@CName("knode_mod_url_register")
fun knodeModUrlRegister() {
    KNodeModuleRegistry.registerProvider(KNodeUrlModuleProvider)
}
