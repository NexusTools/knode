@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.api.KNodeAsyncHook
import com.nexustools.knode.api.KNodeAsyncHooksModule
import com.nexustools.knode.api.KNodeAsyncLocalStorage
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeAsyncHookCallbacks
import kotlin.js.ExperimentalWasmJsInterop

/**
 * Browser implementation of `node:async_hooks` providing [KNodeAsyncLocalStorage] propagation
 * and execution async ID tracking in single-threaded browser/worker contexts, while failing fast
 * with [KNodeUnsupportedCapabilityException] for native `createHook` lifecycle instrumentation.
 */
object WebAsyncHooksModule : KNodeAsyncHooksModule {
    private var currentAsyncId: Long = 1L
    private var currentTriggerId: Long = 0L

    private class WebAsyncLocalStorage<T> : KNodeAsyncLocalStorage<T> {
        private var hasStore: Boolean = false
        private var storeValue: T? = null

        override fun <R> run(store: T, callback: () -> R): R {
            val prevHas = hasStore
            val prevValue = storeValue
            hasStore = true
            storeValue = store
            return try {
                callback()
            } finally {
                hasStore = prevHas
                storeValue = prevValue
            }
        }

        override fun <R> exit(callback: () -> R): R {
            val prevHas = hasStore
            val prevValue = storeValue
            hasStore = false
            storeValue = null
            return try {
                callback()
            } finally {
                hasStore = prevHas
                storeValue = prevValue
            }
        }

        override fun getStore(): T? = if (hasStore) storeValue else null

        override fun enterWith(store: T) {
            hasStore = true
            storeValue = store
        }

        override fun disable() {
            hasStore = false
            storeValue = null
        }
    }

    override fun executionAsyncId(): Long = currentAsyncId

    override fun triggerAsyncId(): Long = currentTriggerId

    override fun executionAsyncResource(): Any? =
        WebOpaqueHandle(WebPlatformBridge.globalThisObject())

    override fun createHook(callbacks: KNodeAsyncHookCallbacks): KNodeAsyncHook =
        throw KNodeUnsupportedCapabilityException(
            capability = "async_hooks.createHook",
            message = "async_hooks.createHook is unsupported in browser sandboxes"
        )

    override fun <T> createAsyncLocalStorage(): KNodeAsyncLocalStorage<T> =
        WebAsyncLocalStorage()
}
