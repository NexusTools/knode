package com.nexustools.knode.modules.https

import com.nexustools.knode.api.KNodeHttpsModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in module provider registering [KNodeHttps] for `node:https`.
 */
object KNodeHttpsModuleProvider : KNodeBuiltinModuleProvider<KNodeHttpsModule> {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.HTTPS

    override fun create(): KNodeHttpsModule = KNodeHttps
}
