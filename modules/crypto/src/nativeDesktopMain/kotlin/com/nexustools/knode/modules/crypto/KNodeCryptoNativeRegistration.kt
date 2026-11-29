@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.modules.crypto

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.native.CName

@CName("knode_mod_crypto_register")
fun knodeModCryptoRegister() {
    KNodeModuleRegistry.registerProvider(KNodeCryptoModuleProvider)
}
