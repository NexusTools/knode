package com.nexustools.knode.modules.os

import com.nexustools.knode.api.KNodeOsModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodeOs] for `node:os`.
 */
object KNodeOsModuleProvider : KNodeBuiltinModuleProvider<KNodeOsModule> {
    override val moduleId: KNodeModuleId = KNodeModuleId.OS

    override fun create(): KNodeOsModule = KNodeOs
}
