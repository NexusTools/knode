package com.nexustools.knode.modules.readline

import com.nexustools.knode.api.KNodeReadlineModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodeReadline] for `node:readline`.
 */
object KNodeReadlineModuleProvider : KNodeBuiltinModuleProvider<KNodeReadlineModule> {
    override val moduleId: KNodeModuleId = KNodeModuleId.READLINE

    override fun create(): KNodeReadlineModule = KNodeReadline
}
