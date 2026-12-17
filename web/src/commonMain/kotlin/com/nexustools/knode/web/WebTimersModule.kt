@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.api.KNodeTimersModule
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeImmediateHandle
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 Web `setTimeout` / `setInterval` / `queueMicrotask` / `MessageChannel` implementation for `node:timers`.
 */
class WebTimersModule : KNodeTimersModule {
    private var nextId: Long = 1L

    private fun scopedEventLoopOrNull(): KNodeEventLoop? =
        KNodeEventLoop.currentOrNull()?.takeIf { it !== KNodeEventLoop.default }

    override fun setTimeout(delayMs: Long, callback: () -> Unit): KNodeTimerHandle {
        scopedEventLoopOrNull()?.let { loop ->
            return loop.setTimeout(delayMs, callback)
        }
        val clean = delayMs.coerceAtLeast(0L)
        val handle = BrowserTimerHandle(nextId++, clean, isInterval = false, callback = callback)
        handle.arm()
        return handle
    }

    override fun clearTimeout(handle: KNodeTimerHandle) {
        handle.cancel()
    }

    override fun setInterval(intervalMs: Long, callback: () -> Unit): KNodeTimerHandle {
        scopedEventLoopOrNull()?.let { loop ->
            return loop.setInterval(intervalMs, callback)
        }
        val clean = intervalMs.coerceAtLeast(1L)
        val handle = BrowserTimerHandle(nextId++, clean, isInterval = true, callback = callback)
        handle.arm()
        return handle
    }

    override fun clearInterval(handle: KNodeTimerHandle) {
        handle.cancel()
    }

    override fun setImmediate(callback: () -> Unit): KNodeImmediateHandle {
        scopedEventLoopOrNull()?.let { loop ->
            return loop.setImmediate(callback)
        }
        val id = nextId++
        val handle = BrowserImmediateHandle(id)
        val cancelFn = WebPlatformBridge.scheduleImmediate {
            if (!handle.isCancelled) {
                callback()
            }
        }
        handle.cancelAction = cancelFn
        return handle
    }

    override fun clearImmediate(handle: KNodeImmediateHandle) {
        handle.cancel()
    }

    override fun setTimeoutPromise(delayMs: Long, signal: KNodeAbortSignal?): KNodePromise<Unit> {
        if (signal != null && signal.aborted) {
            return KNodePromise.reject(signal.reason ?: KNodeAbortError())
        }
        val resolvers = KNodePromise.withResolvers<Unit>(WebHelpers.activeEventLoop() ?: scopedEventLoopOrNull())
        var abortDisp: KNodeDisposable? = null
        val timer = setTimeout(delayMs) {
            abortDisp?.dispose()
            resolvers.resolve(Unit)
        }
        if (signal != null) {
            abortDisp = signal.addAbortListener { reason ->
                timer.cancel()
                resolvers.reject(reason)
            }
        }
        return resolvers.promise
    }

    override fun setImmediatePromise(signal: KNodeAbortSignal?): KNodePromise<Unit> {
        if (signal != null && signal.aborted) {
            return KNodePromise.reject(signal.reason ?: KNodeAbortError())
        }
        val resolvers = KNodePromise.withResolvers<Unit>(WebHelpers.activeEventLoop() ?: scopedEventLoopOrNull())
        var abortDisp: KNodeDisposable? = null
        val imm = setImmediate {
            abortDisp?.dispose()
            resolvers.resolve(Unit)
        }
        if (signal != null) {
            abortDisp = signal.addAbortListener { reason ->
                imm.cancel()
                resolvers.reject(reason)
            }
        }
        return resolvers.promise
    }

    fun enqueueMicrotask(callback: () -> Unit) {
        WebPlatformBridge.queueMicrotask(callback)
    }

    private class BrowserTimerHandle(
        override val id: Long,
        override val delayMs: Long,
        override val isInterval: Boolean,
        private val callback: () -> Unit
    ) : KNodeTimerHandle {
        private var rawHandle: JsAny? = null
        override var isRef: Boolean = true
            private set
        override var isCancelled: Boolean = false
            private set

        fun arm() {
            if (isCancelled) return
            rawHandle = if (isInterval) {
                WebPlatformBridge.setInterval(delayMs) {
                    if (!isCancelled) callback()
                }
            } else {
                WebPlatformBridge.setTimeout(delayMs) {
                    if (!isCancelled) callback()
                }
            }
        }

        override fun ref(): KNodeTimerHandle {
            isRef = true
            return this
        }

        override fun unref(): KNodeTimerHandle {
            isRef = false
            return this
        }

        override fun refresh(): KNodeTimerHandle {
            if (!isCancelled) {
                clearRaw()
                arm()
            }
            return this
        }

        override fun cancel() {
            if (!isCancelled) {
                isCancelled = true
                clearRaw()
            }
        }

        private fun clearRaw() {
            val h = rawHandle ?: return
            rawHandle = null
            if (isInterval) WebPlatformBridge.clearInterval(h) else WebPlatformBridge.clearTimeout(h)
        }
    }

    private class BrowserImmediateHandle(
        override val id: Long
    ) : KNodeImmediateHandle {
        var cancelAction: (() -> Unit)? = null
        override var isRef: Boolean = true
            private set
        override var isCancelled: Boolean = false
            private set

        override fun ref(): KNodeImmediateHandle {
            isRef = true
            return this
        }

        override fun unref(): KNodeImmediateHandle {
            isRef = false
            return this
        }

        override fun cancel() {
            if (!isCancelled) {
                isCancelled = true
                cancelAction?.invoke()
            }
        }
    }
}
