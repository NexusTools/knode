package com.nexustools.knode.loop

/**
 * Handle returned by [KNodeEventLoop.setImmediate].
 */
interface KNodeImmediateHandle {
    val id: Long
    val isRef: Boolean
    val isCancelled: Boolean

    fun ref(): KNodeImmediateHandle
    fun unref(): KNodeImmediateHandle
    fun cancel()
}
