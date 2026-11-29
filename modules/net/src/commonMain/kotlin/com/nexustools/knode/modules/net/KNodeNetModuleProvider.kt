package com.nexustools.knode.modules.net

import com.nexustools.knode.api.KNodeNetModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodeNet] for `node:net`.
 */
object KNodeNetModuleProvider : KNodeBuiltinModuleProvider<KNodeNetModule> {
    override val moduleId: KNodeModuleId = KNodeModuleId.NET

    override fun create(): KNodeNetModule = KNodeNet
}
