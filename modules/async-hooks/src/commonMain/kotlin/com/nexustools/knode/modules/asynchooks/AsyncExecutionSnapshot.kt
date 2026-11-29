package com.nexustools.knode.modules.asynchooks

/**
 * Immutable snapshot of the active async execution IDs, resource, and [AsyncLocalStorage] bindings.
 */
class AsyncExecutionSnapshot(
    val executionAsyncId: Long = 1L,
    val triggerAsyncId: Long = 0L,
    val executionResource: Any? = null,
    val stores: Map<AsyncLocalStorage<*>, Any?> = emptyMap()
) {
    fun withBinding(storage: AsyncLocalStorage<*>, value: Any?): AsyncExecutionSnapshot {
        val next = HashMap<AsyncLocalStorage<*>, Any?>(stores.size + 1)
        next.putAll(stores)
        next[storage] = value
        return AsyncExecutionSnapshot(executionAsyncId, triggerAsyncId, executionResource, next)
    }

    fun withoutBinding(storage: AsyncLocalStorage<*>): AsyncExecutionSnapshot {
        if (!stores.containsKey(storage)) return this
        val next = HashMap<AsyncLocalStorage<*>, Any?>(stores.size)
        next.putAll(stores)
        next.remove(storage)
        return AsyncExecutionSnapshot(executionAsyncId, triggerAsyncId, executionResource, next)
    }

    fun withExecutionFrame(
        asyncId: Long,
        triggerId: Long,
        resource: Any?
    ): AsyncExecutionSnapshot = AsyncExecutionSnapshot(
        executionAsyncId = asyncId,
        triggerAsyncId = triggerId,
        executionResource = resource,
        stores = stores
    )

    companion object {
        val ROOT: AsyncExecutionSnapshot = AsyncExecutionSnapshot()
    }
}
