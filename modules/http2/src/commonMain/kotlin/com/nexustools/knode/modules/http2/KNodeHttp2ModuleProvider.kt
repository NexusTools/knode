package com.nexustools.knode.modules.http2

import com.nexustools.knode.api.KNodeHttp2Module
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in module provider registering [KNodeHttp2] for `node:http2`.
 */
object KNodeHttp2ModuleProvider : KNodeBuiltinModuleProvider<KNodeHttp2Module> {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.HTTP2

    override fun create(): KNodeHttp2Module = KNodeHttp2
}
