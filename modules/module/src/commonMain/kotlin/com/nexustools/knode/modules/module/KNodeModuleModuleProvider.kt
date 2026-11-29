package com.nexustools.knode.modules.module

import com.nexustools.knode.api.KNodeModuleModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodeModuleSystem] for `node:module`.
 */
object KNodeModuleModuleProvider : KNodeBuiltinModuleProvider<KNodeModuleModule> {
    override val moduleId: KNodeModuleId = KNodeModuleId.MODULE

    override fun create(): KNodeModuleModule = KNodeModuleSystem
}
