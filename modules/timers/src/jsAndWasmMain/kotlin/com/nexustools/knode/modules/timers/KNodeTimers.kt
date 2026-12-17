package com.nexustools.knode.modules.timers

import com.nexustools.knode.api.KNodeTimersModule
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.loop.KNodeImmediateHandle
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * JS/Wasm `node:timers` entry point delegating to the registered Node.js or Web implementation
 * when installed, falling back to [DefaultTimersModule].
 */
actual object KNodeTimers : KNodeTimersModule {
    actual val promises: KNodeTimersPromises
        get() = KNodeTimersPromises

    private fun target(): KNodeTimersModule {
        val loaded = KNodeModuleRegistry.getFastOrNull(KNodeModuleId.TIMERS)
            ?: KNodeModuleRegistry.getOrNull(KNodeModuleId.TIMERS)
        return if (loaded != null && loaded !== this) {
            loaded as KNodeTimersModule
        } else {
            DefaultTimersModule
        }
    }

    override fun setTimeout(delayMs: Long, callback: () -> Unit): KNodeTimerHandle =
        target().setTimeout(delayMs, callback)

    override fun clearTimeout(handle: KNodeTimerHandle) =
        target().clearTimeout(handle)

    override fun setInterval(intervalMs: Long, callback: () -> Unit): KNodeTimerHandle =
        target().setInterval(intervalMs, callback)

    override fun clearInterval(handle: KNodeTimerHandle) =
        target().clearInterval(handle)

    override fun setImmediate(callback: () -> Unit): KNodeImmediateHandle =
        target().setImmediate(callback)

    override fun clearImmediate(handle: KNodeImmediateHandle) =
        target().clearImmediate(handle)

    override fun setTimeoutPromise(delayMs: Long, signal: KNodeAbortSignal?): KNodePromise<Unit> =
        target().setTimeoutPromise(delayMs, signal)

    override fun setImmediatePromise(signal: KNodeAbortSignal?): KNodePromise<Unit> =
        target().setImmediatePromise(signal)
}
