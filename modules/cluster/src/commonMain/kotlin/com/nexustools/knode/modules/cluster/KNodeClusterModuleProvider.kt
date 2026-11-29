package com.nexustools.knode.modules.cluster

import com.nexustools.knode.api.KNodeClusterModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in module provider registering [KNodeCluster] for `node:cluster`.
 */
object KNodeClusterModuleProvider : KNodeBuiltinModuleProvider<KNodeClusterModule> {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.CLUSTER

    override fun create(): KNodeClusterModule = KNodeCluster
}
