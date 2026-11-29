package com.nexustools.knode.modules.workerthreads

import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.CName

@OptIn(ExperimentalNativeApi::class)
@CName("knode_mod_worker_threads_register")
fun knode_mod_worker_threads_register() {
    KNodeModuleRegistry.registerProvider(KNodeWorkerThreadsModuleProvider)
}
