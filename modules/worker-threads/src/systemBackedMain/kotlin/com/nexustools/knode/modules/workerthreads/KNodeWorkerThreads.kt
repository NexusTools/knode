package com.nexustools.knode.modules.workerthreads

import com.nexustools.knode.api.KNodeMessageChannel
import com.nexustools.knode.api.KNodeMessagePort
import com.nexustools.knode.api.KNodeWorker
import com.nexustools.knode.api.KNodeWorkerThreadsModule
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.model.KNodeWorkerOptions
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Built-in `node:worker_threads` module backed by OS threads and [WorkerThreadRuntime].
 */
actual object KNodeWorkerThreads : KNodeWorkerThreadsModule {
    private val idLock = KNodePlatformLock()
    private var nextThreadId = 1

    internal actual fun isNativeBackend(): Boolean = true

    override val isMainThread: Boolean
        get() = WorkerThreadRuntime.currentContext() == null

    override val threadId: Int
        get() = WorkerThreadRuntime.currentContext()?.threadId ?: 0

    override val workerData: Any?
        get() = WorkerThreadRuntime.currentContext()?.workerData

    override val parentPort: KNodeMessagePort?
        get() = WorkerThreadRuntime.currentContext()?.parentPort

    actual val workerStdout: KNodeWritable?
        get() = WorkerThreadRuntime.currentContext()?.stdout

    actual val workerStderr: KNodeWritable?
        get() = WorkerThreadRuntime.currentContext()?.stderr

    override fun createWorker(scriptOrEntry: String, options: KNodeWorkerOptions): KNodeWorker {
        val id = idLock.withLock { nextThreadId++ }
        return Worker(id, scriptOrEntry, options).start()
    }

    override fun createMessageChannel(): KNodeMessageChannel = MessageChannel()

    actual fun registerWorkerEntry(
        entryName: String,
        handler: (workerData: Any?, parentPort: KNodeMessagePort) -> Int
    ) {
        WorkerEntryRegistry.register(entryName) { data, port ->
            handler(data, port)
        }
    }

    actual fun unregisterWorkerEntry(entryName: String) {
        WorkerEntryRegistry.unregister(entryName)
    }
}
