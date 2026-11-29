package com.nexustools.knode.modules.crypto

import com.nexustools.knode.api.KNodeCryptoModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodeCrypto] for `node:crypto`.
 */
object KNodeCryptoModuleProvider : KNodeBuiltinModuleProvider<KNodeCryptoModule> {
    override val moduleId: KNodeModuleId = KNodeModuleId.CRYPTO

    override fun create(): KNodeCryptoModule = KNodeCrypto
}
