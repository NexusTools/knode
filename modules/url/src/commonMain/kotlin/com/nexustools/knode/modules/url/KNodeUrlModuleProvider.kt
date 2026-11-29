package com.nexustools.knode.modules.url

import com.nexustools.knode.api.KNodeUrlModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodeUrl] for `node:url`.
 */
object KNodeUrlModuleProvider : KNodeBuiltinModuleProvider<KNodeUrlModule> {
    override val moduleId: KNodeModuleId = KNodeModuleId.URL

    override fun create(): KNodeUrlModule = KNodeUrl
}
