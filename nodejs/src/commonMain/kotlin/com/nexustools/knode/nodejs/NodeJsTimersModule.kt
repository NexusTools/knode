@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeTimersModule
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.loop.KNodeImmediateHandle
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop

/**
 * 1:1 lazy wrapper over Node.js `node:timers` and `node:timers/promises`.
 */
class NodeJsTimersModule : KNodeTimersModule {
    private var cached: NodeTimersExternal? = null
    private var cachedPromises: NodeTimersPromisesExternal? = null
    private var nextId: Long = 1L

    private inline fun raw(): NodeTimersExternal =
        cached ?: loadNodeBuiltin<NodeTimersExternal>("node:timers").also { cached = it }

    private inline fun promises(): NodeTimersPromisesExternal =
        cachedPromises ?: loadNodeBuiltin<NodeTimersPromisesExternal>("node:timers/promises").also { cachedPromises = it }

    override fun setTimeout(delayMs: Long, callback: () -> Unit): KNodeTimerHandle {
        val delay = delayMs.coerceAtLeast(0L)
        val handle = raw().setTimeout(jsFn0(callback), delay.toDouble())
        return NativeTimerHandle(nextId++, delay, isInterval = false, raw = handle, timersModule = raw())
    }

    override fun clearTimeout(handle: KNodeTimerHandle) {
        handle.cancel()
    }

    override fun setInterval(intervalMs: Long, callback: () -> Unit): KNodeTimerHandle {
        val interval = intervalMs.coerceAtLeast(1L)
        val handle = raw().setInterval(jsFn0(callback), interval.toDouble())
        return NativeTimerHandle(nextId++, interval, isInterval = true, raw = handle, timersModule = raw())
    }

    override fun clearInterval(handle: KNodeTimerHandle) {
        handle.cancel()
    }

    override fun setImmediate(callback: () -> Unit): KNodeImmediateHandle {
        val handle = raw().setImmediate(jsFn0(callback))
        return NativeImmediateHandle(nextId++, handle, raw())
    }

    override fun clearImmediate(handle: KNodeImmediateHandle) {
        handle.cancel()
    }

    override fun setTimeoutPromise(delayMs: Long, signal: KNodeAbortSignal?): KNodePromise<Unit> {
        val opts = newJsObjectAs<NodeSignalOptionExternal>()
        val (jsSig, disp) = NodeJsHelpers.attachAbortSignal(signal) {}
        if (jsSig != null) opts.signal = jsSig
        val p = promises().setTimeout(delayMs.coerceAtLeast(0L).toDouble(), null, opts)
        return jsPromiseToKNodeFinally(rawPromise = p, onFinally = { disp?.dispose() }) { Unit }
    }

    override fun setImmediatePromise(signal: KNodeAbortSignal?): KNodePromise<Unit> {
        val opts = newJsObjectAs<NodeSignalOptionExternal>()
        val (jsSig, disp) = NodeJsHelpers.attachAbortSignal(signal) {}
        if (jsSig != null) opts.signal = jsSig
        val p = promises().setImmediate(null, opts)
        return jsPromiseToKNodeFinally(rawPromise = p, onFinally = { disp?.dispose() }) { Unit }
    }

    private class NativeTimerHandle(
        override val id: Long,
        override val delayMs: Long,
        override val isInterval: Boolean,
        private val raw: NodeTimerHandleExternal,
        private val timersModule: NodeTimersExternal
    ) : KNodeTimerHandle {
        override var isRef: Boolean = true
            private set
        override var isCancelled: Boolean = false
            private set

        override fun ref(): KNodeTimerHandle {
            isRef = true
            raw.ref()
            return this
        }

        override fun unref(): KNodeTimerHandle {
            isRef = false
            raw.unref()
            return this
        }

        override fun refresh(): KNodeTimerHandle {
            raw.refresh()
            return this
        }

        override fun cancel() {
            if (!isCancelled) {
                isCancelled = true
                if (isInterval) timersModule.clearInterval(raw) else timersModule.clearTimeout(raw)
            }
        }
    }

    private class NativeImmediateHandle(
        override val id: Long,
        private val raw: NodeTimerHandleExternal,
        private val timersModule: NodeTimersExternal
    ) : KNodeImmediateHandle {
        override var isRef: Boolean = true
            private set
        override var isCancelled: Boolean = false
            private set

        override fun ref(): KNodeImmediateHandle {
            isRef = true
            raw.ref()
            return this
        }

        override fun unref(): KNodeImmediateHandle {
            isRef = false
            raw.unref()
            return this
        }

        override fun cancel() {
            if (!isCancelled) {
                isCancelled = true
                timersModule.clearImmediate(raw)
            }
        }
    }
}
