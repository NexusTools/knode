package com.nexustools.knode.modules.asynchooks

import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Asynchronous resource tracking async IDs, hook lifecycle callbacks (`init`/`before`/`after`/`destroy`),
 * and captured [AsyncExecutionSnapshot] context across callbacks.
 */
open class AsyncResource(
    val type: String,
    triggerAsyncId: Long = KNodeAsyncHooks.executionAsyncId()
) {
    private val id: Long = KNodeAsyncHooks.allocateAsyncId()
    private val triggerId: Long = triggerAsyncId
    private val capturedStores = AsyncContextStoragePlatform.currentSnapshot().stores
    private val stateLock = KNodePlatformLock()
    private var destroyed: Boolean = false

    init {
        KNodeAsyncHooks.notifyInit(id, type, triggerId, this)
    }

    fun asyncId(): Long = id

    fun triggerAsyncId(): Long = triggerId

    fun <R> runInAsyncScope(fn: () -> R): R {
        val prev = AsyncContextStoragePlatform.currentSnapshot()
        val scopedSnapshot = AsyncExecutionSnapshot(
            executionAsyncId = id,
            triggerAsyncId = triggerId,
            executionResource = this,
            stores = capturedStores
        )
        AsyncContextStoragePlatform.setSnapshot(scopedSnapshot)
        KNodeAsyncHooks.notifyBefore(id)
        return try {
            fn()
        } finally {
            try {
                KNodeAsyncHooks.notifyAfter(id)
            } finally {
                AsyncContextStoragePlatform.setSnapshot(prev)
            }
        }
    }

    fun <R> bind(fn: () -> R): () -> R = {
        runInAsyncScope(fn)
    }

    fun emitDestroy(): AsyncResource {
        val shouldNotify = stateLock.withLock {
            if (destroyed) false
            else {
                destroyed = true
                true
            }
        }
        if (shouldNotify) {
            KNodeAsyncHooks.notifyDestroy(id)
        }
        return this
    }
}
