package com.nexustools.knode.modules.workerthreads

import com.nexustools.knode.api.KNodeMessageChannel
import com.nexustools.knode.api.KNodeMessagePort
import com.nexustools.knode.api.KNodeWorker
import com.nexustools.knode.api.KNodeWorkerThreadsModule
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.model.KNodeWorkerOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * JS/Wasm `node:worker_threads` entry point delegating to a registered Node.js or Web
 * implementation, with local [MessageChannel] fallback when unregistered.
 */
actual object KNodeWorkerThreads : KNodeWorkerThreadsModule {
    internal actual fun isNativeBackend(): Boolean = false

    private fun findRegisteredOrNull(): KNodeWorkerThreadsModule? {
        val loaded = KNodeModuleRegistry.getFastOrNull(KNodeModuleId.WORKER_THREADS)
            ?: KNodeModuleRegistry.getOrNull(KNodeModuleId.WORKER_THREADS)
        if (loaded != null && loaded !== this) {
            return loaded as KNodeWorkerThreadsModule
        }
        return null
    }

    override val isMainThread: Boolean
        get() = findRegisteredOrNull()?.isMainThread ?: true

    override val threadId: Int
        get() = findRegisteredOrNull()?.threadId ?: 0

    override val workerData: Any?
        get() = findRegisteredOrNull()?.workerData

    override val parentPort: KNodeMessagePort?
        get() = findRegisteredOrNull()?.parentPort

    actual val workerStdout: KNodeWritable?
        get() = WorkerThreadRuntime.currentContext()?.stdout

    actual val workerStderr: KNodeWritable?
        get() = WorkerThreadRuntime.currentContext()?.stderr

    override fun createWorker(scriptOrEntry: String, options: KNodeWorkerOptions): KNodeWorker {
        val reg = findRegisteredOrNull()
            ?: throw KNodeUnsupportedCapabilityException(
                capability = "worker_threads",
                message = "node:worker_threads Worker requires registered JS/Node worker runtime"
            )
        return reg.createWorker(scriptOrEntry, options)
    }

    override fun createMessageChannel(): KNodeMessageChannel =
        findRegisteredOrNull()?.createMessageChannel() ?: MessageChannel()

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
