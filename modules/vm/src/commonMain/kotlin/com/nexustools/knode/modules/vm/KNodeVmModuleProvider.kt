package com.nexustools.knode.modules.vm

import com.nexustools.knode.api.KNodeVmModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in provider registering [KNodeVm] for `node:vm`.
 */
object KNodeVmModuleProvider : KNodeBuiltinModuleProvider<KNodeVmModule> {
    override val moduleId: KNodeModuleId = KNodeModuleId.VM

    override fun create(): KNodeVmModule = KNodeVm
}
