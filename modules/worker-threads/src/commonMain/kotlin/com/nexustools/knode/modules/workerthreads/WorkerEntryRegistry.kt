package com.nexustools.knode.modules.workerthreads

import com.nexustools.knode.api.KNodeMessagePort
import com.nexustools.knode.runtime.KNodePlatformLock

internal fun interface WorkerEntryHandler {
    fun run(workerData: Any?, parentPort: KNodeMessagePort): Int
}

internal object WorkerEntryRegistry {
    private val lock = KNodePlatformLock()
    private val entries = HashMap<String, WorkerEntryHandler>()

    fun register(entryName: String, handler: WorkerEntryHandler) {
        lock.withLock {
            entries[entryName] = handler
        }
    }

    fun unregister(entryName: String) {
        lock.withLock {
            entries.remove(entryName)
        }
    }

    fun find(entryName: String): WorkerEntryHandler? =
        lock.withLock { entries[entryName] }
}
