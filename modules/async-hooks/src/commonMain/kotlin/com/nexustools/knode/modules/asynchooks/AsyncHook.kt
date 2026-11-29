package com.nexustools.knode.modules.asynchooks

import com.nexustools.knode.api.KNodeAsyncHook
import com.nexustools.knode.model.KNodeAsyncHookCallbacks

/**
 * Lifecycle hook registration returned by `async_hooks.createHook`.
 */
class AsyncHook internal constructor(
    internal val callbacks: KNodeAsyncHookCallbacks
) : KNodeAsyncHook {
    override var isDisposed: Boolean = false
        private set

    override fun enable(): KNodeAsyncHook {
        if (!isDisposed) {
            KNodeAsyncHooks.enableHook(this)
        }
        return this
    }

    override fun disable(): KNodeAsyncHook {
        KNodeAsyncHooks.disableHook(this)
        return this
    }

    override fun dispose() {
        isDisposed = true
        KNodeAsyncHooks.disableHook(this)
    }
}
