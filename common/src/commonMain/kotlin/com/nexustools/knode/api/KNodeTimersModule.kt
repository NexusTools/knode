package com.nexustools.knode.api

import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.loop.KNodeImmediateHandle
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:timers` module contract backed by [com.nexustools.knode.loop.KNodeEventLoop].
 */
interface KNodeTimersModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.TIMERS

    fun setTimeout(delayMs: Long = 0L, callback: () -> Unit): KNodeTimerHandle
    fun clearTimeout(handle: KNodeTimerHandle)
    fun setInterval(intervalMs: Long, callback: () -> Unit): KNodeTimerHandle
    fun clearInterval(handle: KNodeTimerHandle)
    fun setImmediate(callback: () -> Unit): KNodeImmediateHandle
    fun clearImmediate(handle: KNodeImmediateHandle)
    fun setTimeoutPromise(delayMs: Long = 0L, signal: KNodeAbortSignal? = null): KNodePromise<Unit>
    fun setImmediatePromise(signal: KNodeAbortSignal? = null): KNodePromise<Unit>
}
