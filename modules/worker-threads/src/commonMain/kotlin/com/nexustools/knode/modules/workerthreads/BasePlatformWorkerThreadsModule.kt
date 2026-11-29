package com.nexustools.knode.modules.workerthreads

import com.nexustools.knode.api.KNodeMessageChannel
import com.nexustools.knode.api.KNodeMessagePort
import com.nexustools.knode.api.KNodeWorker
import com.nexustools.knode.api.KNodeWorkerThreadsModule
import com.nexustools.knode.model.KNodeWorkerOptions
import com.nexustools.knode.runtime.KNodePlatformLock

internal class BasePlatformWorkerThreadsModule : KNodeWorkerThreadsModule {
    private val idLock = KNodePlatformLock()
    private var nextThreadId = 1

    override val isMainThread: Boolean
        get() = WorkerThreadRuntime.currentContext() == null

    override val threadId: Int
        get() = WorkerThreadRuntime.currentContext()?.threadId ?: 0

    override val workerData: Any?
        get() = WorkerThreadRuntime.currentContext()?.workerData

    override val parentPort: KNodeMessagePort?
        get() = WorkerThreadRuntime.currentContext()?.parentPort

    override fun createWorker(scriptOrEntry: String, options: KNodeWorkerOptions): KNodeWorker {
        val id = idLock.withLock { nextThreadId++ }
        return Worker(id, scriptOrEntry, options).start()
    }

    override fun createMessageChannel(): KNodeMessageChannel = MessageChannel()
}
