package com.nexustools.knode.modules.fs

import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in module provider registering [KNodeFs] under [KNodeModuleId.FS].
 */
object KNodeFsModuleProvider : KNodeBuiltinModuleProvider<KNodeFsModule> {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.FS

    override fun create(): KNodeFsModule = KNodeFs
}
