package com.nexustools.knode.modules.workerthreads

import com.nexustools.knode.api.KNodeWorkerThreadsModule
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in module provider registering [KNodeWorkerThreads] under [KNodeModuleId.WORKER_THREADS].
 */
object KNodeWorkerThreadsModuleProvider : KNodeBuiltinModuleProvider<KNodeWorkerThreadsModule> {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.WORKER_THREADS

    override fun create(): KNodeWorkerThreadsModule = KNodeWorkerThreads
}
