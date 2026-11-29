@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.api.KNodeAsyncHook
import com.nexustools.knode.api.KNodeAsyncHooksModule
import com.nexustools.knode.api.KNodeAsyncLocalStorage
import com.nexustools.knode.model.KNodeAsyncHookCallbacks
import kotlin.js.ExperimentalWasmJsInterop

/**
 * Browser implementation of `node:async_hooks` providing [KNodeAsyncLocalStorage] propagation
 * and execution async ID tracking in single-threaded browser/worker contexts.
 */
object WebAsyncHooksModule : KNodeAsyncHooksModule {
    private val hooks = mutableListOf<WebHook>()
    private var currentAsyncId: Long = 1L
    private var currentTriggerId: Long = 0L

    private class WebHook(
        val callbacks: KNodeAsyncHookCallbacks
    ) : KNodeAsyncHook {
        var enabled: Boolean = false
        override var isDisposed: Boolean = false

        override fun enable(): KNodeAsyncHook {
            if (!isDisposed && !enabled) {
                enabled = true
                hooks.add(this)
            }
            return this
        }

        override fun disable(): KNodeAsyncHook {
            enabled = false
            hooks.remove(this)
            return this
        }

        override fun dispose() {
            isDisposed = true
            disable()
        }
    }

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
        WebHook(callbacks)

    override fun <T> createAsyncLocalStorage(): KNodeAsyncLocalStorage<T> =
        WebAsyncLocalStorage()
}
