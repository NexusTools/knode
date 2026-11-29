@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.modules.webstreams

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.native.CName

@CName("knode_mod_webstreams_register")
fun knodeModWebstreamsRegister() {
    KNodeModuleRegistry.registerProvider(KNodeWebstreamsModuleProvider)
}
