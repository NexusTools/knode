package com.nexustools.knode.modules.fetch

import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in module provider registering [KNodeFetch] for `node:fetch`.
 */
object KNodeFetchModuleProvider : KNodeBuiltinModuleProvider<KNodeFetchModule> {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.FETCH

    override fun create(): KNodeFetchModule = KNodeFetch
}
