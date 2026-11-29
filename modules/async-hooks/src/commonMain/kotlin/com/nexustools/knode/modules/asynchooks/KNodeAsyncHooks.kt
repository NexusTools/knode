package com.nexustools.knode.modules.asynchooks

import com.nexustools.knode.api.KNodeAsyncHook
import com.nexustools.knode.api.KNodeAsyncHooksModule
import com.nexustools.knode.api.KNodeAsyncLocalStorage
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeImmediateHandle
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.model.KNodeAsyncHookCallbacks
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlin.coroutines.CoroutineContext

/**
 * Built-in `node:async_hooks` module implementation providing async ID tracking,
 * [AsyncHook] lifecycle callbacks, [AsyncLocalStorage], and [KNodeEventLoop] propagation.
 */
object KNodeAsyncHooks : KNodeAsyncHooksModule {
    private val lock = KNodePlatformLock()
    private var nextAsyncIdValue: Long = 2L
    private val activeHooks = mutableListOf<AsyncHook>()

    override fun executionAsyncId(): Long =
        AsyncContextStoragePlatform.currentSnapshot().executionAsyncId

    override fun triggerAsyncId(): Long =
        AsyncContextStoragePlatform.currentSnapshot().triggerAsyncId

    override fun executionAsyncResource(): Any? =
        AsyncContextStoragePlatform.currentSnapshot().executionResource

    override fun createHook(callbacks: KNodeAsyncHookCallbacks): KNodeAsyncHook =
        AsyncHook(callbacks)

    override fun <T> createAsyncLocalStorage(): KNodeAsyncLocalStorage<T> =
        AsyncLocalStorage()

    fun wrapCallback(callback: () -> Unit): () -> Unit {
        val captured = AsyncContextStoragePlatform.currentSnapshot()
        return {
            val prev = AsyncContextStoragePlatform.currentSnapshot()
            AsyncContextStoragePlatform.setSnapshot(captured)
            try {
                callback()
            } finally {
                AsyncContextStoragePlatform.setSnapshot(prev)
            }
        }
    }

    fun nextTick(
        eventLoop: KNodeEventLoop = KNodeEventLoop.current(),
        callback: () -> Unit
    ) {
        val resource = AsyncResource("TickObject")
        eventLoop.nextTick {
            try {
                resource.runInAsyncScope(callback)
            } finally {
                resource.emitDestroy()
            }
        }
    }

    fun setTimeout(
        delayMs: Long = 0L,
        eventLoop: KNodeEventLoop = KNodeEventLoop.current(),
        callback: () -> Unit
    ): KNodeTimerHandle {
        val resource = AsyncResource("Timeout")
        return eventLoop.setTimeout(delayMs) {
            try {
                resource.runInAsyncScope(callback)
            } finally {
                resource.emitDestroy()
            }
        }
    }

    fun setImmediate(
        eventLoop: KNodeEventLoop = KNodeEventLoop.current(),
        callback: () -> Unit
    ): KNodeImmediateHandle {
        val resource = AsyncResource("Immediate")
        return eventLoop.setImmediate {
            try {
                resource.runInAsyncScope(callback)
            } finally {
                resource.emitDestroy()
            }
        }
    }

    fun installLoopContextPropagation(loop: KNodeEventLoop = KNodeEventLoop.default): CoroutineDispatcher {
        val delegate = loop.callbackDispatcher
        val wrapped = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                val captured = context[AsyncContextElement.Key]?.snapshot
                    ?: AsyncContextStoragePlatform.currentSnapshot()
                delegate.dispatch(context, Runnable {
                    val prev = AsyncContextStoragePlatform.currentSnapshot()
                    AsyncContextStoragePlatform.setSnapshot(captured)
                    try {
                        block.run()
                    } finally {
                        AsyncContextStoragePlatform.setSnapshot(prev)
                    }
                })
            }
        }
        loop.callbackDispatcher = wrapped
        return wrapped
    }

    internal fun allocateAsyncId(): Long = lock.withLock {
        nextAsyncIdValue++
    }

    internal fun enableHook(hook: AsyncHook) {
        lock.withLock {
            if (!activeHooks.contains(hook)) {
                activeHooks.add(hook)
            }
        }
    }

    internal fun disableHook(hook: AsyncHook) {
        lock.withLock {
            activeHooks.remove(hook)
        }
    }

    internal fun notifyInit(asyncId: Long, type: String, triggerAsyncId: Long, resource: Any?) {
        val snapshot = lock.withLock { activeHooks.toList() }
        for (hook in snapshot) {
            hook.callbacks.init?.invoke(asyncId, type, triggerAsyncId, resource)
        }
    }

    internal fun notifyBefore(asyncId: Long) {
        val snapshot = lock.withLock { activeHooks.toList() }
        for (hook in snapshot) {
            hook.callbacks.before?.invoke(asyncId)
        }
    }

    internal fun notifyAfter(asyncId: Long) {
        val snapshot = lock.withLock { activeHooks.toList() }
        for (hook in snapshot) {
            hook.callbacks.after?.invoke(asyncId)
        }
    }

    internal fun notifyDestroy(asyncId: Long) {
        val snapshot = lock.withLock { activeHooks.toList() }
        for (hook in snapshot) {
            hook.callbacks.destroy?.invoke(asyncId)
        }
    }

    internal fun notifyPromiseResolve(asyncId: Long) {
        val snapshot = lock.withLock { activeHooks.toList() }
        for (hook in snapshot) {
            hook.callbacks.promiseResolve?.invoke(asyncId)
        }
    }
}
