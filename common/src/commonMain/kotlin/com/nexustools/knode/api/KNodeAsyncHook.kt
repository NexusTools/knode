package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable

/**
 * Active async-lifecycle hook instance returned by `async_hooks.createHook`.
 */
interface KNodeAsyncHook : KNodeDisposable {
    fun enable(): KNodeAsyncHook
    fun disable(): KNodeAsyncHook
}
