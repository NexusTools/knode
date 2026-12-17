@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeAsyncHook
import com.nexustools.knode.api.KNodeAsyncHooksModule
import com.nexustools.knode.api.KNodeAsyncLocalStorage
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.model.KNodeAsyncHookCallbacks
import kotlin.js.ExperimentalWasmJsInterop

/**
 * 1:1 lazy wrapper over Node.js `node:async_hooks`.
 */
class NodeJsAsyncHooksModule : KNodeAsyncHooksModule {
    private var cached: NodeAsyncHooksExternal? = null

    private inline fun raw(): NodeAsyncHooksExternal =
        cached ?: loadNodeBuiltin<NodeAsyncHooksExternal>("node:async_hooks").also { cached = it }

    override fun executionAsyncId(): Long =
        raw().executionAsyncId().toLong()

    override fun triggerAsyncId(): Long =
        raw().triggerAsyncId().toLong()

    override fun executionAsyncResource(): Any? =
        raw().executionAsyncResource()

    override fun createHook(callbacks: KNodeAsyncHookCallbacks): KNodeAsyncHook {
        val opts = newJsObjectAs<NodeAsyncHookCallbacksExternal>()
        callbacks.init?.let { cb ->
            opts.init = jsFn4 { asyncId, type, triggerAsyncId, resource ->
                cb(
                    jsAsDouble(asyncId)?.toLong() ?: 0L,
                    jsAsString(type) ?: "",
                    jsAsDouble(triggerAsyncId)?.toLong() ?: 0L,
                    resource
                )
            }
        }
        callbacks.before?.let { cb ->
            opts.before = jsFn1 { asyncId -> cb(jsAsDouble(asyncId)?.toLong() ?: 0L) }
        }
        callbacks.after?.let { cb ->
            opts.after = jsFn1 { asyncId -> cb(jsAsDouble(asyncId)?.toLong() ?: 0L) }
        }
        callbacks.destroy?.let { cb ->
            opts.destroy = jsFn1 { asyncId -> cb(jsAsDouble(asyncId)?.toLong() ?: 0L) }
        }
        callbacks.promiseResolve?.let { cb ->
            opts.promiseResolve = jsFn1 { asyncId -> cb(jsAsDouble(asyncId)?.toLong() ?: 0L) }
        }
        return NativeAsyncHook(raw().createHook(opts))
    }

    override fun <T> createAsyncLocalStorage(): KNodeAsyncLocalStorage<T> =
        NativeAsyncLocalStorage(castJsAny(jsConstruct0(raw().AsyncLocalStorage)))

    private class NativeAsyncHook(private val raw: NodeAsyncHookExternal) : KNodeAsyncHook {
        override var isDisposed: Boolean = false

        override fun enable(): KNodeAsyncHook {
            raw.enable()
            return this
        }

        override fun disable(): KNodeAsyncHook {
            raw.disable()
            return this
        }

        override fun dispose() {
            if (!isDisposed) {
                isDisposed = true
                disable()
            }
        }
    }

    private class NativeAsyncLocalStorage<T>(private val raw: NodeAsyncLocalStorageExternal) : KNodeAsyncLocalStorage<T> {
        private class StoreBox<T>(val value: T)

        override fun <R> run(store: T, callback: () -> R): R {
            var result: R? = null
            var hasResult = false
            val boxRef = toOpaqueKotlinRef(StoreBox(store))
            raw.run(
                boxRef,
                jsFn0 {
                    result = callback()
                    hasResult = true
                }
            )
            @Suppress("UNCHECKED_CAST")
            if (hasResult) return result as R
            throw KNodeException(
                message = "AsyncLocalStorage.run callback did not complete",
                code = "ERR_ASYNC_HOOKS_INTERNAL"
            )
        }

        override fun <R> exit(callback: () -> R): R {
            var result: R? = null
            var hasResult = false
            raw.exit(
                jsFn0 {
                    result = callback()
                    hasResult = true
                }
            )
            @Suppress("UNCHECKED_CAST")
            if (hasResult) return result as R
            throw KNodeException(
                message = "AsyncLocalStorage.exit callback did not complete",
                code = "ERR_ASYNC_HOOKS_INTERNAL"
            )
        }

        override fun getStore(): T? {
            val ref = raw.getStore() ?: return null
            @Suppress("UNCHECKED_CAST")
            val box = fromOpaqueKotlinRef(ref) as? StoreBox<T> ?: return null
            return box.value
        }

        override fun enterWith(store: T) {
            raw.enterWith(toOpaqueKotlinRef(StoreBox(store)))
        }

        override fun disable() {
            raw.disable()
        }
    }
}
