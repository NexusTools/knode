package com.nexustools.knode.modules.path

import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodePath] for `node:path`.
 */
object KNodePathModuleProvider : KNodeBuiltinModuleProvider<KNodePathModule> {
    override val moduleId: KNodeModuleId = KNodeModuleId.PATH

    override fun create(): KNodePathModule = KNodePath
}
