package com.nexustools.knode.modules.workerthreads

import com.nexustools.knode.api.KNodeMessagePort
import com.nexustools.knode.api.KNodeWorkerThreadsModule
import com.nexustools.knode.io.KNodeWritable

/**
 * Built-in `node:worker_threads` module supporting isolated worker threads, [MessageChannel],
 * [MessagePort], `workerData`, `parentPort`, and `threadId`.
 */
expect object KNodeWorkerThreads : KNodeWorkerThreadsModule {
    internal fun isNativeBackend(): Boolean

    val workerStdout: KNodeWritable?
    val workerStderr: KNodeWritable?

    fun registerWorkerEntry(
        entryName: String,
        handler: (workerData: Any?, parentPort: KNodeMessagePort) -> Int
    )

    fun unregisterWorkerEntry(entryName: String)
}
