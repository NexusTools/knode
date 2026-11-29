package com.nexustools.knode.modules.timers

import com.nexustools.knode.api.KNodeTimersModule
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeImmediateHandle
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.promise.KNodePromise

/**
 * Built-in `node:timers` module implementation backed by [KNodeEventLoop].
 */
object KNodeTimers : KNodeTimersModule {
    val promises: KNodeTimersPromises
        get() = KNodeTimersPromises

    override fun setTimeout(delayMs: Long, callback: () -> Unit): KNodeTimerHandle =
        KNodeEventLoop.current().setTimeout(delayMs, callback)

    override fun clearTimeout(handle: KNodeTimerHandle) {
        handle.cancel()
    }

    override fun setInterval(intervalMs: Long, callback: () -> Unit): KNodeTimerHandle =
        KNodeEventLoop.current().setInterval(intervalMs, callback)

    override fun clearInterval(handle: KNodeTimerHandle) {
        handle.cancel()
    }

    override fun setImmediate(callback: () -> Unit): KNodeImmediateHandle =
        KNodeEventLoop.current().setImmediate(callback)

    override fun clearImmediate(handle: KNodeImmediateHandle) {
        handle.cancel()
    }

    override fun setTimeoutPromise(delayMs: Long, signal: KNodeAbortSignal?): KNodePromise<Unit> =
        KNodeTimersPromises.setTimeout(
            delayMs = delayMs,
            value = Unit,
            options = KNodeTimersPromiseOptions(signal = signal)
        )

    override fun setImmediatePromise(signal: KNodeAbortSignal?): KNodePromise<Unit> =
        KNodeTimersPromises.setImmediate(
            value = Unit,
            options = KNodeTimersPromiseOptions(signal = signal)
        )
}
