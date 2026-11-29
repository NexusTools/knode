package com.nexustools.knode.modules.workerthreads

import com.nexustools.knode.api.KNodeMessageChannel
import com.nexustools.knode.api.KNodeMessagePort
import com.nexustools.knode.api.KNodeWorker
import com.nexustools.knode.api.KNodeWorkerThreadsModule
import com.nexustools.knode.model.KNodeWorkerOptions

/**
 * Built-in `node:worker_threads` module supporting isolated worker threads, [MessageChannel],
 * [MessagePort], `workerData`, `parentPort`, and `threadId`.
 */
object KNodeWorkerThreads : KNodeWorkerThreadsModule {
    private val delegate: KNodeWorkerThreadsModule by lazy { createPlatformWorkerThreadsModule() }

    internal fun isNativeBackend(): Boolean = delegate is BasePlatformWorkerThreadsModule

    override val isMainThread: Boolean
        get() = delegate.isMainThread

    override val threadId: Int
        get() = delegate.threadId

    override val workerData: Any?
        get() = delegate.workerData

    override val parentPort: KNodeMessagePort?
        get() = delegate.parentPort

    override fun createWorker(scriptOrEntry: String, options: KNodeWorkerOptions): KNodeWorker =
        delegate.createWorker(scriptOrEntry, options)

    override fun createMessageChannel(): KNodeMessageChannel =
        delegate.createMessageChannel()

    fun registerWorkerEntry(
        entryName: String,
        handler: (workerData: Any?, parentPort: KNodeMessagePort) -> Int
    ) {
        WorkerEntryRegistry.register(entryName) { data, port ->
            handler(data, port)
        }
    }

    fun unregisterWorkerEntry(entryName: String) {
        WorkerEntryRegistry.unregister(entryName)
    }
}
