package com.nexustools.knode.modules.dgram

import com.nexustools.knode.api.KNodeDgramModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in module provider registering [KNodeDgram] under [KNodeModuleId.DGRAM].
 */
object KNodeDgramModuleProvider : KNodeBuiltinModuleProvider<KNodeDgramModule> {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.DGRAM

    override fun create(): KNodeDgramModule = KNodeDgram
}
