package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.api.KNodeChildProcessModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in module provider registering [KNodeChildProcessModuleImpl] under [KNodeModuleId.CHILD_PROCESS].
 */
object KNodeChildProcessModuleProvider : KNodeBuiltinModuleProvider<KNodeChildProcessModule> {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.CHILD_PROCESS

    override fun create(): KNodeChildProcessModule = KNodeChildProcessModuleImpl
}
