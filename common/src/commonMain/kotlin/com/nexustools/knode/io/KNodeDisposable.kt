package com.nexustools.knode.io

/**
 * Resource cleanup contract implemented by streams, watchers, hooks, and subscriptions.
 */
interface KNodeDisposable {
    val isDisposed: Boolean
        get() = false

    fun dispose()
}
