package com.nexustools.knode.modules.punycode

import com.nexustools.knode.api.KNodePunycodeModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodePunycode] for `node:punycode`.
 */
object KNodePunycodeModuleProvider : KNodeBuiltinModuleProvider<KNodePunycodeModule> {
    override val moduleId: KNodeModuleId = KNodeModuleId.PUNYCODE

    override fun create(): KNodePunycodeModule = KNodePunycode
}
