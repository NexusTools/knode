@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeAsyncHook
import com.nexustools.knode.api.KNodeAsyncHooksModule
import com.nexustools.knode.api.KNodeAsyncLocalStorage
import com.nexustools.knode.model.KNodeAsyncHookCallbacks
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:async_hooks`.
 */
class NodeJsAsyncHooksModule : KNodeAsyncHooksModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:async_hooks")
    }

    override fun executionAsyncId(): Long =
        NodeJsModuleBridge.asDouble(NodeJsModuleBridge.call0(rawModule, "executionAsyncId"))?.toLong() ?: 0L

    override fun triggerAsyncId(): Long =
        NodeJsModuleBridge.asDouble(NodeJsModuleBridge.call0(rawModule, "triggerAsyncId"))?.toLong() ?: 0L

    override fun executionAsyncResource(): Any? =
        NodeJsModuleBridge.call0(rawModule, "executionAsyncResource")

    override fun createHook(callbacks: KNodeAsyncHookCallbacks): KNodeAsyncHook {
        val opts = NodeJsModuleBridge.newObject()
        callbacks.init?.let { cb ->
            NodeJsModuleBridge.setProp(
                opts,
                "init",
                NodeJsModuleBridge.fn4 { asyncId, type, triggerAsyncId, resource ->
                    cb(
                        NodeJsModuleBridge.asDouble(asyncId)?.toLong() ?: 0L,
                        NodeJsModuleBridge.asString(type) ?: "",
                        NodeJsModuleBridge.asDouble(triggerAsyncId)?.toLong() ?: 0L,
                        resource
                    )
                }
            )
        }
        callbacks.before?.let { cb ->
            NodeJsModuleBridge.setProp(
                opts,
                "before",
                NodeJsModuleBridge.fn1 { asyncId -> cb(NodeJsModuleBridge.asDouble(asyncId)?.toLong() ?: 0L) }
            )
        }
        callbacks.after?.let { cb ->
            NodeJsModuleBridge.setProp(
                opts,
                "after",
                NodeJsModuleBridge.fn1 { asyncId -> cb(NodeJsModuleBridge.asDouble(asyncId)?.toLong() ?: 0L) }
            )
        }
        callbacks.destroy?.let { cb ->
            NodeJsModuleBridge.setProp(
                opts,
                "destroy",
                NodeJsModuleBridge.fn1 { asyncId -> cb(NodeJsModuleBridge.asDouble(asyncId)?.toLong() ?: 0L) }
            )
        }
        callbacks.promiseResolve?.let { cb ->
            NodeJsModuleBridge.setProp(
                opts,
                "promiseResolve",
                NodeJsModuleBridge.fn1 { asyncId -> cb(NodeJsModuleBridge.asDouble(asyncId)?.toLong() ?: 0L) }
            )
        }
        val rawHook = NodeJsModuleBridge.call1(rawModule, "createHook", opts)!!
        return NativeAsyncHook(rawHook)
    }

    override fun <T> createAsyncLocalStorage(): KNodeAsyncLocalStorage<T> {
        val rawAls = NodeJsModuleBridge.construct0(rawModule, "AsyncLocalStorage")
        return NativeAsyncLocalStorage(rawAls)
    }

    private class NativeAsyncHook(private val raw: JsAny) : KNodeAsyncHook {
        override var isDisposed: Boolean = false

        override fun enable(): KNodeAsyncHook {
            NodeJsModuleBridge.call0(raw, "enable")
            return this
        }

        override fun disable(): KNodeAsyncHook {
            NodeJsModuleBridge.call0(raw, "disable")
            return this
        }

        override fun dispose() {
            if (!isDisposed) {
                isDisposed = true
                disable()
            }
        }
    }

    private class NativeAsyncLocalStorage<T>(private val raw: JsAny) : KNodeAsyncLocalStorage<T> {
        private var nextToken = 1
        private val storeValues = mutableMapOf<Int, T>()

        override fun <R> run(store: T, callback: () -> R): R {
            val token = nextToken++
            storeValues[token] = store
            var result: R? = null
            var hasResult = false
            try {
                NodeJsModuleBridge.call2(
                    raw,
                    "run",
                    NodeJsModuleBridge.fromInt(token),
                    NodeJsModuleBridge.fn0 {
                        result = callback()
                        hasResult = true
                    }
                )
            } finally {
                storeValues.remove(token)
            }
            @Suppress("UNCHECKED_CAST")
            if (hasResult) return result as R
            throw IllegalStateException("AsyncLocalStorage.run callback did not complete")
        }

        override fun <R> exit(callback: () -> R): R {
            var result: R? = null
            var hasResult = false
            NodeJsModuleBridge.call1(
                raw,
                "exit",
                NodeJsModuleBridge.fn0 {
                    result = callback()
                    hasResult = true
                }
            )
            @Suppress("UNCHECKED_CAST")
            if (hasResult) return result as R
            throw IllegalStateException("AsyncLocalStorage.exit callback did not complete")
        }

        override fun getStore(): T? {
            val token = NodeJsModuleBridge.asInt(NodeJsModuleBridge.call0(raw, "getStore")) ?: return null
            return storeValues[token]
        }

        override fun enterWith(store: T) {
            val token = nextToken++
            storeValues[token] = store
            NodeJsModuleBridge.call1(raw, "enterWith", NodeJsModuleBridge.fromInt(token))
        }

        override fun disable() {
            NodeJsModuleBridge.call0(raw, "disable")
            storeValues.clear()
        }
    }
}
