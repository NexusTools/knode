package com.nexustools.knode.events

import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Cancellation signal passed to async operations, timers, streams, and event listeners.
 */
class KNodeAbortSignal internal constructor() : KNodeEventTarget() {
    private val signalLock = KNodePlatformLock()
    private val abortListeners = mutableListOf<(Throwable) -> Unit>()

    var aborted: Boolean = false
        private set

    var reason: Throwable? = null
        private set

    var onabort: ((KNodeEvent) -> Unit)? = null

    fun throwIfAborted() {
        val r = signalLock.withLock {
            if (aborted) reason ?: KNodeAbortError() else null
        }
        if (r != null) throw r
    }

    fun addAbortListener(listener: (Throwable) -> Unit): KNodeDisposable {
        val alreadyAbortedReason = signalLock.withLock {
            if (aborted) {
                reason ?: KNodeAbortError()
            } else {
                abortListeners.add(listener)
                null
            }
        }
        if (alreadyAbortedReason != null) {
            listener(alreadyAbortedReason)
            return object : KNodeDisposable {
                override val isDisposed: Boolean = true
                override fun dispose() {}
            }
        }
        return object : KNodeDisposable {
            override var isDisposed: Boolean = false
            override fun dispose() {
                signalLock.withLock {
                    if (!isDisposed) {
                        isDisposed = true
                        abortListeners.remove(listener)
                    }
                }
            }
        }
    }

    internal fun triggerAbort(abortReason: Throwable?) {
        val resolvedReason = abortReason ?: KNodeAbortError()
        val toNotify = signalLock.withLock {
            if (aborted) return@withLock null
            aborted = true
            reason = resolvedReason
            val copy = abortListeners.toList()
            abortListeners.clear()
            copy
        } ?: return
        val event = KNodeEvent("abort")
        onabort?.invoke(event)
        dispatchEvent(event)
        for (listener in toNotify) {
            listener(resolvedReason)
        }
    }

    companion object {
        fun abort(reason: Throwable? = null): KNodeAbortSignal {
            val signal = KNodeAbortSignal()
            signal.triggerAbort(reason)
            return signal
        }

        fun timeout(
            delayMs: Long,
            eventLoop: KNodeEventLoop = KNodeEventLoop.current()
        ): KNodeAbortSignal {
            val signal = KNodeAbortSignal()
            eventLoop.setTimeout(delayMs.coerceAtLeast(0L)) {
                signal.triggerAbort(
                    KNodeException(
                        message = "The operation was aborted due to timeout",
                        code = "TimeoutError"
                    )
                )
            }
            return signal
        }

        fun any(signals: Iterable<KNodeAbortSignal>): KNodeAbortSignal {
            val list = signals.toList()
            for (input in list) {
                if (input.aborted) {
                    return abort(input.reason)
                }
            }
            val composite = KNodeAbortSignal()
            val subDisposables = mutableListOf<KNodeDisposable>()
            val compositeLock = KNodePlatformLock()
            var triggered = false
            for (input in list) {
                val disp = input.addAbortListener { reason ->
                    val cleanup = compositeLock.withLock {
                        if (triggered) emptyList()
                        else {
                            triggered = true
                            val copy = subDisposables.toList()
                            subDisposables.clear()
                            copy
                        }
                    }
                    if (cleanup.isNotEmpty()) {
                        for (d in cleanup) d.dispose()
                        composite.triggerAbort(reason)
                    }
                }
                compositeLock.withLock {
                    if (triggered) {
                        disp.dispose()
                    } else {
                        subDisposables.add(disp)
                    }
                }
            }
            return composite
        }
    }
}
