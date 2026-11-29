package com.nexustools.knode.modules.dns

import com.nexustools.knode.api.KNodeDnsModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodeDns] for `node:dns`.
 */
object KNodeDnsModuleProvider : KNodeBuiltinModuleProvider<KNodeDnsModule> {
    override val moduleId: KNodeModuleId = KNodeModuleId.DNS

    override fun create(): KNodeDnsModule = KNodeDns
}
