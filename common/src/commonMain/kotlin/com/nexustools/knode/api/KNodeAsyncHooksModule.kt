package com.nexustools.knode.api

import com.nexustools.knode.model.KNodeAsyncHookCallbacks
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:async_hooks` module contract for async ID tracking and local storage.
 */
interface KNodeAsyncHooksModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.ASYNC_HOOKS

    fun executionAsyncId(): Long
    fun triggerAsyncId(): Long
    fun executionAsyncResource(): Any?
    fun createHook(callbacks: KNodeAsyncHookCallbacks): KNodeAsyncHook
    fun <T> createAsyncLocalStorage(): KNodeAsyncLocalStorage<T>
}
