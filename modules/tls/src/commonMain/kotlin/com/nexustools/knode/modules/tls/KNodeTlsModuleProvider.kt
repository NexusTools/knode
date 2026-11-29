package com.nexustools.knode.modules.tls

import com.nexustools.knode.api.KNodeTlsModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in module provider registering [KNodeTls] under [KNodeModuleId.TLS].
 */
object KNodeTlsModuleProvider : KNodeBuiltinModuleProvider<KNodeTlsModule> {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.TLS

    override fun create(): KNodeTlsModule = KNodeTls
}
