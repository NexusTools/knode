package com.nexustools.knode.modules.cluster

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.CName

@OptIn(ExperimentalNativeApi::class)
@CName("knode_mod_cluster_register")
fun knode_mod_cluster_register() {
    KNodeModuleRegistry.registerProvider(KNodeClusterModuleProvider)
}
