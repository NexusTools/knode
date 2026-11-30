package com.nexustools.knode.promise

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Promises/A+ compliant asynchronous value container integrated with [KNodeEventLoop] microtasks
 * and Kotlin coroutines ([await]).
 */
class KNodePromise<out T> private constructor(
    private val boundLoop: KNodeEventLoop?,
    initialState: KNodePromiseState,
    initialValue: Any?,
    initialReason: Throwable?
) {
    private class Reaction<T>(
        val onSettled: (KNodePromiseState, Any?, Throwable?) -> Unit
    )

    private val lock = KNodePlatformLock()
    private var currentState: KNodePromiseState = initialState
    private var fulfilledValue: Any? = initialValue
    private var rejectedReason: Throwable? = initialReason
    private val reactions = mutableListOf<Reaction<T>>()
    private var hasReactionAttached: Boolean = false
    private var unhandledNotified: Boolean = false
    private var rejectionHandled: Boolean = false

    constructor(
        eventLoop: KNodeEventLoop? = null,
        executor: (resolve: (T) -> Unit, reject: (Throwable) -> Unit) -> Unit
    ) : this(
        boundLoop = eventLoop ?: KNodeEventLoop.currentOrNull(),
        initialState = KNodePromiseState.PENDING,
        initialValue = null,
        initialReason = null
    ) {
        try {
            executor(::fulfillInternal, ::rejectInternal)
        } catch (t: Throwable) {
            rejectInternal(t)
        }
    }

    init {
        if (initialState == KNodePromiseState.REJECTED) {
            scheduleUnhandledRejectionCheck()
        }
    }

    val state: KNodePromiseState
        get() = lock.withLock { currentState }

    val isRejectionHandled: Boolean
        get() = lock.withLock { hasReactionAttached || rejectionHandled }

    fun <R> then(onFulfilled: (T) -> R): KNodePromise<R> =
        then(onFulfilled = onFulfilled, onRejected = null)

    fun <R> then(
        onFulfilled: ((T) -> R)?,
        onRejected: ((Throwable) -> R)?
    ): KNodePromise<R> {
        val child = createPending<R>(KNodeEventLoop.currentOrNull() ?: boundLoop)
        attachReaction { settledState, value, reason ->
            if (settledState == KNodePromiseState.FULFILLED) {
                @Suppress("UNCHECKED_CAST")
                val typed = value as T
                if (onFulfilled == null) {
                    try {
                        @Suppress("UNCHECKED_CAST")
                        child.fulfillInternal(typed as R)
                    } catch (t: Throwable) {
                        child.rejectInternal(t)
                    }
                } else {
                    try {
                        child.fulfillInternal(onFulfilled(typed))
                    } catch (t: Throwable) {
                        child.rejectInternal(t)
                    }
                }
            } else {
                val err = reason ?: KNodeException("Promise rejected without reason")
                if (onRejected == null) {
                    child.rejectInternal(err)
                } else {
                    try {
                        child.fulfillInternal(onRejected(err))
                    } catch (t: Throwable) {
                        child.rejectInternal(t)
                    }
                }
            }
        }
        return child
    }

    fun <R> thenCompose(onFulfilled: (T) -> KNodePromise<R>): KNodePromise<R> =
        thenCompose(onFulfilled = onFulfilled, onRejected = null)

    fun <R> thenCompose(
        onFulfilled: ((T) -> KNodePromise<R>)?,
        onRejected: ((Throwable) -> KNodePromise<R>)?
    ): KNodePromise<R> {
        val child = createPending<R>(KNodeEventLoop.currentOrNull() ?: boundLoop)
        attachReaction { settledState, value, reason ->
            if (settledState == KNodePromiseState.FULFILLED) {
                @Suppress("UNCHECKED_CAST")
                val typed = value as T
                if (onFulfilled == null) {
                    try {
                        @Suppress("UNCHECKED_CAST")
                        child.fulfillInternal(typed as R)
                    } catch (t: Throwable) {
                        child.rejectInternal(t)
                    }
                } else {
                    try {
                        adopt(onFulfilled(typed), child)
                    } catch (t: Throwable) {
                        child.rejectInternal(t)
                    }
                }
            } else {
                val err = reason ?: KNodeException("Promise rejected without reason")
                if (onRejected == null) {
                    child.rejectInternal(err)
                } else {
                    try {
                        adopt(onRejected(err), child)
                    } catch (t: Throwable) {
                        child.rejectInternal(t)
                    }
                }
            }
        }
        return child
    }

    fun catchError(onRejected: (Throwable) -> @UnsafeVariance T): KNodePromise<T> =
        then(onFulfilled = null, onRejected = onRejected)

    fun catchCompose(onRejected: (Throwable) -> KNodePromise<@UnsafeVariance T>): KNodePromise<T> =
        thenCompose(onFulfilled = null, onRejected = onRejected)

    fun finallyDo(onFinally: () -> Unit): KNodePromise<T> =
        then(
            onFulfilled = { value ->
                onFinally()
                value
            },
            onRejected = { reason ->
                onFinally()
                throw reason
            }
        )

    suspend fun await(): T {
        var notifyHandledFast = false
        val fast = lock.withLock {
            when (currentState) {
                KNodePromiseState.FULFILLED -> 1 to fulfilledValue
                KNodePromiseState.REJECTED -> {
                    hasReactionAttached = true
                    notifyHandledFast = markRejectionHandledLocked()
                    2 to rejectedReason
                }
                KNodePromiseState.PENDING -> null
            }
        }
        if (notifyHandledFast) {
            scheduleMicrotask {
                notifyRejectionHandled(this)
            }
        }
        if (fast != null) {
            if (fast.first == 1) {
                @Suppress("UNCHECKED_CAST")
                return fast.second as T
            }
            throw (fast.second as Throwable)
        }
        return suspendCancellableCoroutine { cont ->
            attachReaction { settledState, value, reason ->
                if (!cont.isActive) return@attachReaction
                if (settledState == KNodePromiseState.FULFILLED) {
                    @Suppress("UNCHECKED_CAST")
                    cont.resume(value as T)
                } else {
                    cont.resumeWithException(reason ?: KNodeException("Promise rejected without reason"))
                }
            }
        }
    }

    private fun attachReaction(handler: (KNodePromiseState, Any?, Throwable?) -> Unit) {
        var immediateState: KNodePromiseState? = null
        var immediateValue: Any? = null
        var immediateReason: Throwable? = null
        var notifyHandled = false
        lock.withLock {
            hasReactionAttached = true
            if (currentState == KNodePromiseState.PENDING) {
                reactions.add(Reaction(handler))
            } else {
                immediateState = currentState
                immediateValue = fulfilledValue
                immediateReason = rejectedReason
                if (currentState == KNodePromiseState.REJECTED) {
                    notifyHandled = markRejectionHandledLocked()
                }
            }
        }
        if (notifyHandled) {
            scheduleMicrotask {
                notifyRejectionHandled(this)
            }
        }
        val st = immediateState
        if (st != null) {
            scheduleMicrotask {
                handler(st, immediateValue, immediateReason)
            }
        }
    }

    internal fun fulfillInternal(value: @UnsafeVariance T) {
        if (value === this) {
            rejectInternal(KNodeException("Chaining cycle detected for promise", code = "ERR_PROMISE_CYCLE"))
            return
        }
        val toRun = lock.withLock {
            if (currentState != KNodePromiseState.PENDING) return@withLock null
            currentState = KNodePromiseState.FULFILLED
            fulfilledValue = value
            val copy = reactions.toList()
            reactions.clear()
            copy
        } ?: return
        for (reaction in toRun) {
            scheduleMicrotask {
                reaction.onSettled(KNodePromiseState.FULFILLED, value, null)
            }
        }
    }

    internal fun rejectInternal(reason: Throwable) {
        var shouldCheckUnhandled = false
        val toRun = lock.withLock {
            if (currentState != KNodePromiseState.PENDING) return@withLock null
            currentState = KNodePromiseState.REJECTED
            rejectedReason = reason
            shouldCheckUnhandled = !hasReactionAttached
            val copy = reactions.toList()
            reactions.clear()
            copy
        } ?: return
        for (reaction in toRun) {
            scheduleMicrotask {
                reaction.onSettled(KNodePromiseState.REJECTED, null, reason)
            }
        }
        if (shouldCheckUnhandled) {
            scheduleUnhandledRejectionCheck()
        }
    }

    private fun activeTargetLoop(): KNodeEventLoop? {
        val targetLoop = KNodeEventLoop.currentOrNull() ?: boundLoop
        return if (
            targetLoop != null &&
            (targetLoop.isRunning || targetLoop.isAutoPumpEnabled || targetLoop !== KNodeEventLoop.default)
        ) {
            targetLoop
        } else {
            null
        }
    }

    private fun scheduleUnhandledRejectionCheck() {
        val targetLoop = activeTargetLoop()
        if (targetLoop != null) {
            targetLoop.enqueueMicrotask {
                checkAndNotifyUnhandledRejection()
            }
        } else {
            // Defer across two dispatcher hops outside an active loop so synchronous `.catchError` chaining completes first.
            KNodeEventLoop.default.dispatchCallback {
                KNodeEventLoop.default.dispatchCallback {
                    checkAndNotifyUnhandledRejection()
                }
            }
        }
    }

    private fun checkAndNotifyUnhandledRejection() {
        val reasonToNotify = lock.withLock {
            if (currentState == KNodePromiseState.REJECTED && !hasReactionAttached && !rejectionHandled && !unhandledNotified) {
                unhandledNotified = true
                rejectedReason
            } else {
                null
            }
        }
        if (reasonToNotify != null) {
            notifyUnhandledRejection(reasonToNotify, this)
        }
    }

    private fun markRejectionHandledLocked(): Boolean {
        val shouldNotify = unhandledNotified && !rejectionHandled
        rejectionHandled = true
        return shouldNotify
    }

    private fun scheduleMicrotask(task: () -> Unit) {
        val targetLoop = activeTargetLoop()
        if (targetLoop != null) {
            targetLoop.enqueueMicrotask(task)
        } else {
            KNodeEventLoop.default.dispatchCallback(task)
        }
    }

    companion object {
        private val callbackLock = KNodePlatformLock()
        private val unhandledRejectionListeners = mutableListOf<(Throwable, KNodePromise<*>) -> Unit>()
        private val rejectionHandledListeners = mutableListOf<(KNodePromise<*>) -> Unit>()

        fun addUnhandledRejectionListener(
            listener: (reason: Throwable, promise: KNodePromise<*>) -> Unit
        ): KNodeDisposable = callbackLock.withLock {
            unhandledRejectionListeners.add(listener)
            object : KNodeDisposable {
                override var isDisposed: Boolean = false
                override fun dispose() {
                    callbackLock.withLock {
                        if (!isDisposed) {
                            isDisposed = true
                            unhandledRejectionListeners.remove(listener)
                        }
                    }
                }
            }
        }

        fun addRejectionHandledListener(
            listener: (promise: KNodePromise<*>) -> Unit
        ): KNodeDisposable = callbackLock.withLock {
            rejectionHandledListeners.add(listener)
            object : KNodeDisposable {
                override var isDisposed: Boolean = false
                override fun dispose() {
                    callbackLock.withLock {
                        if (!isDisposed) {
                            isDisposed = true
                            rejectionHandledListeners.remove(listener)
                        }
                    }
                }
            }
        }

        private fun notifyUnhandledRejection(reason: Throwable, promise: KNodePromise<*>) {
            val listeners = callbackLock.withLock { unhandledRejectionListeners.toList() }
            for (listener in listeners) {
                listener(reason, promise)
            }
        }

        private fun notifyRejectionHandled(promise: KNodePromise<*>) {
            val listeners = callbackLock.withLock { rejectionHandledListeners.toList() }
            for (listener in listeners) {
                listener(promise)
            }
        }

        private fun <T> createPending(eventLoop: KNodeEventLoop?): KNodePromise<T> =
            KNodePromise(
                boundLoop = eventLoop ?: KNodeEventLoop.currentOrNull(),
                initialState = KNodePromiseState.PENDING,
                initialValue = null,
                initialReason = null
            )

        private fun <R> adopt(source: KNodePromise<R>, target: KNodePromise<R>) {
            if (source === target) {
                target.rejectInternal(
                    KNodeException("Chaining cycle detected for promise", code = "ERR_PROMISE_CYCLE")
                )
                return
            }
            source.attachReaction { settledState, value, reason ->
                if (settledState == KNodePromiseState.FULFILLED) {
                    @Suppress("UNCHECKED_CAST")
                    target.fulfillInternal(value as R)
                } else {
                    target.rejectInternal(reason ?: KNodeException("Promise rejected without reason"))
                }
            }
        }

        fun <T> resolve(value: T, eventLoop: KNodeEventLoop? = null): KNodePromise<T> =
            KNodePromise(
                boundLoop = eventLoop ?: KNodeEventLoop.currentOrNull(),
                initialState = KNodePromiseState.FULFILLED,
                initialValue = value,
                initialReason = null
            )

        fun <T> reject(reason: Throwable, eventLoop: KNodeEventLoop? = null): KNodePromise<T> =
            KNodePromise(
                boundLoop = eventLoop ?: KNodeEventLoop.currentOrNull(),
                initialState = KNodePromiseState.REJECTED,
                initialValue = null,
                initialReason = reason
            )

        fun <T> withResolvers(eventLoop: KNodeEventLoop? = null): KNodePromiseResolvers<T> {
            val promise = createPending<T>(eventLoop)
            return KNodePromiseResolvers(
                promise = promise,
                resolve = { value -> promise.fulfillInternal(value) },
                reject = { reason -> promise.rejectInternal(reason) }
            )
        }

        fun <T> all(
            promises: Iterable<KNodePromise<T>>,
            eventLoop: KNodeEventLoop? = null
        ): KNodePromise<List<T>> {
            val items = promises.toList()
            if (items.isEmpty()) return resolve(emptyList(), eventLoop)
            val resolvers = withResolvers<List<T>>(eventLoop)
            val results = arrayOfNulls<Any?>(items.size)
            val stateLock = KNodePlatformLock()
            var remaining = items.size
            var settled = false
            items.forEachIndexed { index, promise ->
                promise.attachReaction { settledState, value, reason ->
                    if (settledState == KNodePromiseState.FULFILLED) {
                        var completed: List<T>? = null
                        stateLock.withLock {
                            if (!settled) {
                                results[index] = value
                                remaining--
                                if (remaining == 0) {
                                    settled = true
                                    @Suppress("UNCHECKED_CAST")
                                    completed = List(items.size) { i -> results[i] as T }
                                }
                            }
                        }
                        val out = completed
                        if (out != null) resolvers.resolve(out)
                    } else {
                        val shouldReject = stateLock.withLock {
                            if (settled) false
                            else {
                                settled = true
                                true
                            }
                        }
                        if (shouldReject) {
                            resolvers.reject(reason ?: KNodeException("Promise rejected without reason"))
                        }
                    }
                }
            }
            return resolvers.promise
        }

        fun <T> allSettled(
            promises: Iterable<KNodePromise<T>>,
            eventLoop: KNodeEventLoop? = null
        ): KNodePromise<List<KNodeSettledResult<T>>> {
            val items = promises.toList()
            if (items.isEmpty()) return resolve(emptyList(), eventLoop)
            val resolvers = withResolvers<List<KNodeSettledResult<T>>>(eventLoop)
            val results = arrayOfNulls<KNodeSettledResult<T>>(items.size)
            val stateLock = KNodePlatformLock()
            var remaining = items.size
            items.forEachIndexed { index, promise ->
                promise.attachReaction { settledState, value, reason ->
                    var completed: List<KNodeSettledResult<T>>? = null
                    stateLock.withLock {
                        @Suppress("UNCHECKED_CAST")
                        results[index] = if (settledState == KNodePromiseState.FULFILLED) {
                            KNodeSettledFulfilled(value as T)
                        } else {
                            KNodeSettledRejected(reason ?: KNodeException("Promise rejected without reason"))
                        }
                        remaining--
                        if (remaining == 0) {
                            completed = List(items.size) { i -> results[i]!! }
                        }
                    }
                    val out = completed
                    if (out != null) resolvers.resolve(out)
                }
            }
            return resolvers.promise
        }

        fun <T> race(
            promises: Iterable<KNodePromise<T>>,
            eventLoop: KNodeEventLoop? = null
        ): KNodePromise<T> {
            val items = promises.toList()
            val resolvers = withResolvers<T>(eventLoop)
            if (items.isEmpty()) return resolvers.promise
            val stateLock = KNodePlatformLock()
            var settled = false
            for (promise in items) {
                promise.attachReaction { settledState, value, reason ->
                    val won = stateLock.withLock {
                        if (settled) false
                        else {
                            settled = true
                            true
                        }
                    }
                    if (won) {
                        if (settledState == KNodePromiseState.FULFILLED) {
                            @Suppress("UNCHECKED_CAST")
                            resolvers.resolve(value as T)
                        } else {
                            resolvers.reject(reason ?: KNodeException("Promise rejected without reason"))
                        }
                    }
                }
            }
            return resolvers.promise
        }

        fun <T> any(
            promises: Iterable<KNodePromise<T>>,
            eventLoop: KNodeEventLoop? = null
        ): KNodePromise<T> {
            val items = promises.toList()
            if (items.isEmpty()) {
                return reject(
                    KNodeException("All promises were rejected", code = "ERR_AGGREGATE_ERROR"),
                    eventLoop
                )
            }
            val resolvers = withResolvers<T>(eventLoop)
            val errors = arrayOfNulls<Throwable>(items.size)
            val stateLock = KNodePlatformLock()
            var remaining = items.size
            var settled = false
            items.forEachIndexed { index, promise ->
                promise.attachReaction { settledState, value, reason ->
                    if (settledState == KNodePromiseState.FULFILLED) {
                        val won = stateLock.withLock {
                            if (settled) false
                            else {
                                settled = true
                                true
                            }
                        }
                        if (won) {
                            @Suppress("UNCHECKED_CAST")
                            resolvers.resolve(value as T)
                        }
                    } else {
                        var aggregate: KNodeException? = null
                        stateLock.withLock {
                            if (!settled) {
                                errors[index] = reason ?: KNodeException("Promise rejected without reason")
                                remaining--
                                if (remaining == 0) {
                                    settled = true
                                    val err = KNodeException(
                                        message = "All promises were rejected",
                                        cause = errors.firstOrNull(),
                                        code = "ERR_AGGREGATE_ERROR"
                                    )
                                    for (e in errors) {
                                        if (e != null && e !== err.cause) {
                                            err.addSuppressed(e)
                                        }
                                    }
                                    aggregate = err
                                }
                            }
                        }
                        val toReject = aggregate
                        if (toReject != null) {
                            resolvers.reject(toReject)
                        }
                    }
                }
            }
            return resolvers.promise
        }

        fun <T> async(
            scope: CoroutineScope,
            eventLoop: KNodeEventLoop? = null,
            block: suspend CoroutineScope.() -> T
        ): KNodePromise<T> {
            val resolvers = withResolvers<T>(eventLoop)
            scope.launch {
                try {
                    resolvers.resolve(block())
                } catch (t: Throwable) {
                    resolvers.reject(t)
                }
            }
            return resolvers.promise
        }
    }
}
