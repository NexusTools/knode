package com.nexustools.knode.modules.timers

import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Node.js `timers/promises` API returning [KNodePromise] and [KNodeTimersInterval].
 */
object KNodeTimersPromises {
    val scheduler: KNodeTimersScheduler
        get() = KNodeTimersScheduler

    fun setTimeout(
        delayMs: Long = 0L,
        options: KNodeTimersPromiseOptions = KNodeTimersPromiseOptions(),
        eventLoop: KNodeEventLoop = KNodeEventLoop.current()
    ): KNodePromise<Unit> = setTimeout(delayMs, Unit, options, eventLoop)

    fun <T> setTimeout(
        delayMs: Long = 0L,
        value: T,
        options: KNodeTimersPromiseOptions = KNodeTimersPromiseOptions(),
        eventLoop: KNodeEventLoop = KNodeEventLoop.current()
    ): KNodePromise<T> {
        val signal: KNodeAbortSignal? = options.signal
        if (signal != null && signal.aborted) {
            return KNodePromise.reject(signal.reason ?: KNodeAbortError(), eventLoop)
        }
        val resolvers = KNodePromise.withResolvers<T>(eventLoop)
        val stateLock = KNodePlatformLock()
        var settled = false
        var abortDisposable: KNodeDisposable? = null

        fun claim(): Boolean = stateLock.withLock {
            if (settled) false
            else {
                settled = true
                true
            }
        }

        val handle = eventLoop.setTimeout(delayMs) {
            if (claim()) {
                abortDisposable?.dispose()
                resolvers.resolve(value)
            }
        }
        if (!options.ref) {
            handle.unref()
        }
        if (signal != null) {
            abortDisposable = signal.addAbortListener { reason ->
                if (claim()) {
                    handle.cancel()
                    resolvers.reject(reason)
                }
            }
        }
        return resolvers.promise
    }

    fun setImmediate(
        options: KNodeTimersPromiseOptions = KNodeTimersPromiseOptions(),
        eventLoop: KNodeEventLoop = KNodeEventLoop.current()
    ): KNodePromise<Unit> = setImmediate(Unit, options, eventLoop)

    fun <T> setImmediate(
        value: T,
        options: KNodeTimersPromiseOptions = KNodeTimersPromiseOptions(),
        eventLoop: KNodeEventLoop = KNodeEventLoop.current()
    ): KNodePromise<T> {
        val signal: KNodeAbortSignal? = options.signal
        if (signal != null && signal.aborted) {
            return KNodePromise.reject(signal.reason ?: KNodeAbortError(), eventLoop)
        }
        val resolvers = KNodePromise.withResolvers<T>(eventLoop)
        val stateLock = KNodePlatformLock()
        var settled = false
        var abortDisposable: KNodeDisposable? = null

        fun claim(): Boolean = stateLock.withLock {
            if (settled) false
            else {
                settled = true
                true
            }
        }

        val handle = eventLoop.setImmediate {
            if (claim()) {
                abortDisposable?.dispose()
                resolvers.resolve(value)
            }
        }
        if (!options.ref) {
            handle.unref()
        }
        if (signal != null) {
            abortDisposable = signal.addAbortListener { reason ->
                if (claim()) {
                    handle.cancel()
                    resolvers.reject(reason)
                }
            }
        }
        return resolvers.promise
    }

    fun <T> setInterval(
        intervalMs: Long = 1L,
        value: T,
        options: KNodeTimersPromiseOptions = KNodeTimersPromiseOptions(),
        eventLoop: KNodeEventLoop = KNodeEventLoop.current()
    ): KNodeTimersInterval<T> = KNodeTimersInterval(intervalMs, value, eventLoop, options)

    fun setInterval(
        intervalMs: Long = 1L,
        options: KNodeTimersPromiseOptions = KNodeTimersPromiseOptions(),
        eventLoop: KNodeEventLoop = KNodeEventLoop.current()
    ): KNodeTimersInterval<Unit> = KNodeTimersInterval(intervalMs, Unit, eventLoop, options)
}
