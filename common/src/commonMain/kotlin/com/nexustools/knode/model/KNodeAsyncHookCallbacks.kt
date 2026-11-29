package com.nexustools.knode.model

/**
 * Lifecycle callback hooks registered via `async_hooks.createHook`.
 */
data class KNodeAsyncHookCallbacks(
    val init: ((asyncId: Long, type: String, triggerAsyncId: Long, resource: Any?) -> Unit)? = null,
    val before: ((asyncId: Long) -> Unit)? = null,
    val after: ((asyncId: Long) -> Unit)? = null,
    val destroy: ((asyncId: Long) -> Unit)? = null,
    val promiseResolve: ((asyncId: Long) -> Unit)? = null
)
