package com.nexustools.knode.modules.assert

import com.nexustools.knode.api.KNodeAssertModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodeAssert] for `node:assert`.
 */
object KNodeAssertModuleProvider : KNodeBuiltinModuleProvider<KNodeAssertModule> {
    override val moduleId: KNodeModuleId = KNodeModuleId.ASSERT

    override fun create(): KNodeAssertModule = KNodeAssert
}
