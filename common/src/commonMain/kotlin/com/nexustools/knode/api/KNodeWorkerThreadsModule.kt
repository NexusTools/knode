package com.nexustools.knode.api

import com.nexustools.knode.model.KNodeWorkerOptions
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:worker_threads` module contract for isolated concurrent worker execution.
 */
interface KNodeWorkerThreadsModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.WORKER_THREADS

    val isMainThread: Boolean
    val threadId: Int
    val workerData: Any?
    val parentPort: KNodeMessagePort?

    fun createWorker(
        scriptOrEntry: String,
        options: KNodeWorkerOptions = KNodeWorkerOptions()
    ): KNodeWorker

    fun createMessageChannel(): KNodeMessageChannel
}
