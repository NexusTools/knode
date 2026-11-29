package com.nexustools.knode.modules.http

import com.nexustools.knode.api.KNodeHttpModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in module provider registering [KNodeHttp] for `node:http`.
 */
object KNodeHttpModuleProvider : KNodeBuiltinModuleProvider<KNodeHttpModule> {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.HTTP

    override fun create(): KNodeHttpModule = KNodeHttp
}
