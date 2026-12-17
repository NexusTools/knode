package com.nexustools.knode.modules.timers

import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Async-iterable periodic interval stream returned by `timers/promises.setInterval`.
 */
class KNodeTimersInterval<T> internal constructor(
    intervalMs: Long,
    private val value: T,
    private val loop: KNodeEventLoop,
    options: KNodeTimersPromiseOptions
) : KNodeDisposable {
    private val lock = KNodePlatformLock()
    private var bufferedTicks: Int = 0
    private val waiters = ArrayDeque<KNodePromiseResolvers<KNodeTimersIntervalResult<T>>>()
    private var closed: Boolean = false
    private var abortError: Throwable? = null
    private var abortDisposable: KNodeDisposable? = null
    private val handle: KNodeTimerHandle?

    init {
        val signal: KNodeAbortSignal? = options.signal
        if (signal != null && signal.aborted) {
            closed = true
            abortError = signal.reason ?: KNodeAbortError()
            handle = null
        } else {
            val h = loop.setInterval(intervalMs) {
                onTick()
            }
            if (!options.ref) {
                h.unref()
            }
            handle = h
            if (signal != null) {
                val disp = signal.addAbortListener { reason ->
                    abort(reason)
                }
                val alreadyClosed = lock.withLock {
                    if (closed) {
                        true
                    } else {
                        abortDisposable = disp
                        false
                    }
                }
                if (alreadyClosed) {
                    disp.dispose()
                }
            }
        }
    }

    override val isDisposed: Boolean
        get() = lock.withLock { closed }

    fun next(): KNodePromise<KNodeTimersIntervalResult<T>> {
        val immediate: KNodePromise<KNodeTimersIntervalResult<T>>? = lock.withLock {
            if (bufferedTicks > 0) {
                bufferedTicks--
                KNodePromise.resolve(KNodeTimersIntervalResult(value = value, done = false), loop)
            } else {
                val err = abortError
                if (err != null) {
                    KNodePromise.reject(err, loop)
                } else if (closed) {
                    KNodePromise.resolve(KNodeTimersIntervalResult(value = null, done = true), loop)
                } else {
                    val resolvers = KNodePromise.withResolvers<KNodeTimersIntervalResult<T>>(loop)
                    waiters.addLast(resolvers)
                    resolvers.promise
                }
            }
        }
        return immediate!!
    }

    fun asFlow(): Flow<T> = flow {
        try {
            while (true) {
                val step = next().await()
                if (step.done) break
                @Suppress("UNCHECKED_CAST")
                emit(step.value as T)
            }
        } finally {
            close()
        }
    }

    fun close() {
        val (pending, disp) = lock.withLock {
            if (closed) {
                emptyList<KNodePromiseResolvers<KNodeTimersIntervalResult<T>>>() to null
            } else {
                closed = true
                handle?.cancel()
                val copy = waiters.toList()
                waiters.clear()
                val d = abortDisposable
                abortDisposable = null
                copy to d
            }
        }
        disp?.dispose()
        for (waiter in pending) {
            waiter.resolve(KNodeTimersIntervalResult(value = null, done = true))
        }
    }

    override fun dispose() {
        close()
    }

    private fun onTick() {
        val waiter = lock.withLock {
            if (closed) {
                null
            } else if (waiters.isNotEmpty()) {
                waiters.removeFirst()
            } else {
                bufferedTicks++
                null
            }
        }
        waiter?.resolve(KNodeTimersIntervalResult(value = value, done = false))
    }

    private fun abort(reason: Throwable) {
        val (pending, disp) = lock.withLock {
            if (closed) {
                emptyList<KNodePromiseResolvers<KNodeTimersIntervalResult<T>>>() to null
            } else {
                closed = true
                abortError = reason
                handle?.cancel()
                val copy = waiters.toList()
                waiters.clear()
                val d = abortDisposable
                abortDisposable = null
                copy to d
            }
        }
        disp?.dispose()
        for (waiter in pending) {
            waiter.reject(reason)
        }
    }
}
