package com.nexustools.knode.loop

/**
 * Handle returned by [KNodeEventLoop.setTimeout] and [KNodeEventLoop.setInterval].
 */
interface KNodeTimerHandle {
    val id: Long
    val delayMs: Long
    val isInterval: Boolean
    val isRef: Boolean
    val isCancelled: Boolean

    fun ref(): KNodeTimerHandle
    fun unref(): KNodeTimerHandle
    fun refresh(): KNodeTimerHandle
    fun cancel()
}
