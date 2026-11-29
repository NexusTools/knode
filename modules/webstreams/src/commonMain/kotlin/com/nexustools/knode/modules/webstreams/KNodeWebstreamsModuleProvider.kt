package com.nexustools.knode.modules.webstreams

import com.nexustools.knode.api.KNodeWebstreamsModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodeWebstreams] for `node:stream/web` (`webstreams`).
 */
object KNodeWebstreamsModuleProvider : KNodeBuiltinModuleProvider<KNodeWebstreamsModule> {
    override val moduleId: KNodeModuleId = KNodeModuleId.WEBSTREAMS

    override fun create(): KNodeWebstreamsModule = KNodeWebstreams
}
