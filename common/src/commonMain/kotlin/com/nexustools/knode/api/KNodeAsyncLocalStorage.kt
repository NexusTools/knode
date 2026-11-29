package com.nexustools.knode.api

/**
 * Async execution context store created by `async_hooks.createAsyncLocalStorage`.
 */
interface KNodeAsyncLocalStorage<T> {
    fun <R> run(store: T, callback: () -> R): R
    fun <R> exit(callback: () -> R): R
    fun getStore(): T?
    fun enterWith(store: T)
    fun disable()
}
