@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package com.nexustools.knode.promise

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.decrementAndFetch
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Promises/A+ compliant asynchronous value container integrated with [KNodeEventLoop] microtasks
 * and Kotlin coroutines ([await]), backed by a lock-free atomic state machine.
 */
class KNodePromise<out T> private constructor(
    private val boundLoop: KNodeEventLoop?,
    initialState: KNodePromiseState,
    initialValue: Any?,
    initialReason: Throwable?
) {
    private object PendingUnobserved

    private class PendingNode(
        val handler: (KNodePromiseState, Any?, Throwable?) -> Unit,
        var next: PendingNode?
    )

    private class FulfilledState(
        val value: Any?,
        val hasReaction: Boolean
    )

    private class RejectedState(
        val reason: Throwable,
        val hasReaction: Boolean,
        val unhandledNotified: Boolean,
        val rejectionHandled: Boolean
    )

    private val stateRef = AtomicReference<Any?>(
        when (initialState) {
            KNodePromiseState.PENDING -> PendingUnobserved
            KNodePromiseState.FULFILLED -> FulfilledState(initialValue, hasReaction = false)
            KNodePromiseState.REJECTED -> RejectedState(
                reason = initialReason ?: KNodeException("Promise rejected without reason"),
                hasReaction = false,
                unhandledNotified = false,
                rejectionHandled = false
            )
        }
    )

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
        get() = when (stateRef.load()) {
            is FulfilledState -> KNodePromiseState.FULFILLED
            is RejectedState -> KNodePromiseState.REJECTED
            else -> KNodePromiseState.PENDING
        }

    val isRejectionHandled: Boolean
        get() = when (val cur = stateRef.load()) {
            is PendingNode -> true
            is FulfilledState -> cur.hasReaction
            is RejectedState -> cur.hasReaction || cur.rejectionHandled
            else -> false
        }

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
        var cur = stateRef.load()
        while (true) {
            when (cur) {
                is FulfilledState -> {
                    if (!cur.hasReaction) {
                        val witness = stateRef.compareAndExchange(cur, FulfilledState(cur.value, hasReaction = true))
                        if (witness !== cur) {
                            cur = witness
                            continue
                        }
                    }
                    @Suppress("UNCHECKED_CAST")
                    return cur.value as T
                }
                is RejectedState -> {
                    if (!cur.hasReaction || !cur.rejectionHandled) {
                        val next = RejectedState(
                            reason = cur.reason,
                            hasReaction = true,
                            unhandledNotified = cur.unhandledNotified,
                            rejectionHandled = true
                        )
                        val witness = stateRef.compareAndExchange(cur, next)
                        if (witness !== cur) {
                            cur = witness
                            continue
                        }
                        if (cur.unhandledNotified && !cur.rejectionHandled) {
                            scheduleMicrotask {
                                notifyRejectionHandled(this)
                            }
                        }
                    }
                    throw cur.reason
                }
                else -> {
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
            }
        }
    }

    private fun attachReaction(handler: (KNodePromiseState, Any?, Throwable?) -> Unit) {
        var cur = stateRef.load()
        while (true) {
            when (cur) {
                is FulfilledState -> {
                    if (!cur.hasReaction) {
                        val witness = stateRef.compareAndExchange(cur, FulfilledState(cur.value, hasReaction = true))
                        if (witness !== cur) {
                            cur = witness
                            continue
                        }
                    }
                    val resolvedValue = cur.value
                    scheduleMicrotask {
                        handler(KNodePromiseState.FULFILLED, resolvedValue, null)
                    }
                    return
                }
                is RejectedState -> {
                    if (!cur.hasReaction || !cur.rejectionHandled) {
                        val next = RejectedState(
                            reason = cur.reason,
                            hasReaction = true,
                            unhandledNotified = cur.unhandledNotified,
                            rejectionHandled = true
                        )
                        val witness = stateRef.compareAndExchange(cur, next)
                        if (witness !== cur) {
                            cur = witness
                            continue
                        }
                        if (cur.unhandledNotified && !cur.rejectionHandled) {
                            scheduleMicrotask {
                                notifyRejectionHandled(this)
                            }
                        }
                    }
                    val rejectedReason = cur.reason
                    scheduleMicrotask {
                        handler(KNodePromiseState.REJECTED, null, rejectedReason)
                    }
                    return
                }
                else -> {
                    val prevNode = cur as? PendingNode
                    val node = PendingNode(handler, prevNode)
                    val witness = stateRef.compareAndExchange(cur, node)
                    if (witness === cur) return
                    cur = witness
                }
            }
        }
    }

    internal fun fulfillInternal(value: @UnsafeVariance T) {
        if (value === this) {
            rejectInternal(KNodeException("Chaining cycle detected for promise", code = "ERR_PROMISE_CYCLE"))
            return
        }
        var cur = stateRef.load()
        while (true) {
            if (cur is FulfilledState || cur is RejectedState) return
            val next = FulfilledState(value, hasReaction = cur is PendingNode)
            val witness = stateRef.compareAndExchange(cur, next)
            if (witness === cur) {
                if (cur is PendingNode) {
                    var head = reverseReactions(cur)
                    while (head != null) {
                        val fn = head.handler
                        head = head.next
                        scheduleMicrotask {
                            fn(KNodePromiseState.FULFILLED, value, null)
                        }
                    }
                }
                return
            }
            cur = witness
        }
    }

    internal fun rejectInternal(reason: Throwable) {
        var cur = stateRef.load()
        while (true) {
            if (cur is FulfilledState || cur is RejectedState) return
            val hasReaction = cur is PendingNode
            val next = RejectedState(
                reason = reason,
                hasReaction = hasReaction,
                unhandledNotified = false,
                rejectionHandled = false
            )
            val witness = stateRef.compareAndExchange(cur, next)
            if (witness === cur) {
                if (cur is PendingNode) {
                    var head = reverseReactions(cur)
                    while (head != null) {
                        val fn = head.handler
                        head = head.next
                        scheduleMicrotask {
                            fn(KNodePromiseState.REJECTED, null, reason)
                        }
                    }
                } else {
                    scheduleUnhandledRejectionCheck()
                }
                return
            }
            cur = witness
        }
    }

    private fun reverseReactions(tail: PendingNode): PendingNode? {
        var prev: PendingNode? = null
        var current: PendingNode? = tail
        while (current != null) {
            val next = current.next
            current.next = prev
            prev = current
            current = next
        }
        return prev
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
        var cur = stateRef.load()
        while (cur is RejectedState && !cur.hasReaction && !cur.rejectionHandled && !cur.unhandledNotified) {
            val next = RejectedState(
                reason = cur.reason,
                hasReaction = false,
                unhandledNotified = true,
                rejectionHandled = false
            )
            val witness = stateRef.compareAndExchange(cur, next)
            if (witness === cur) {
                notifyUnhandledRejection(cur.reason, this)
                return
            }
            cur = witness
        }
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
        private val unhandledRejectionListenersRef =
            AtomicReference<List<(Throwable, KNodePromise<*>) -> Unit>>(emptyList())
        private val rejectionHandledListenersRef =
            AtomicReference<List<(KNodePromise<*>) -> Unit>>(emptyList())

        fun addUnhandledRejectionListener(
            listener: (reason: Throwable, promise: KNodePromise<*>) -> Unit
        ): KNodeDisposable {
            appendListener(unhandledRejectionListenersRef, listener)
            return ListenerDisposable(unhandledRejectionListenersRef, listener)
        }

        fun addRejectionHandledListener(
            listener: (promise: KNodePromise<*>) -> Unit
        ): KNodeDisposable {
            appendListener(rejectionHandledListenersRef, listener)
            return ListenerDisposable(rejectionHandledListenersRef, listener)
        }

        private class ListenerDisposable<L>(
            private val ref: AtomicReference<List<L>>,
            private val listener: L
        ) : KNodeDisposable {
            private val disposed = AtomicBoolean(false)

            override val isDisposed: Boolean
                get() = disposed.load()

            override fun dispose() {
                if (disposed.compareAndSet(false, true)) {
                    removeListener(ref, listener)
                }
            }
        }

        private fun <L> appendListener(ref: AtomicReference<List<L>>, listener: L) {
            var cur = ref.load()
            while (true) {
                val next = ArrayList<L>(cur.size + 1).apply {
                    addAll(cur)
                    add(listener)
                }
                val witness = ref.compareAndExchange(cur, next)
                if (witness === cur) return
                cur = witness
            }
        }

        private fun <L> removeListener(ref: AtomicReference<List<L>>, listener: L) {
            var cur = ref.load()
            while (true) {
                val idx = cur.indexOf(listener)
                if (idx < 0) return
                val next = ArrayList<L>(cur.size - 1).apply {
                    for (i in cur.indices) {
                        if (i != idx) add(cur[i])
                    }
                }
                val witness = ref.compareAndExchange(cur, next)
                if (witness === cur) return
                cur = witness
            }
        }

        private fun notifyUnhandledRejection(reason: Throwable, promise: KNodePromise<*>) {
            val listeners = unhandledRejectionListenersRef.load()
            for (listener in listeners) {
                listener(reason, promise)
            }
        }

        private fun notifyRejectionHandled(promise: KNodePromise<*>) {
            val listeners = rejectionHandledListenersRef.load()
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
            val remaining = AtomicInt(items.size)
            val settled = AtomicBoolean(false)
            items.forEachIndexed { index, promise ->
                promise.attachReaction { settledState, value, reason ->
                    if (settledState == KNodePromiseState.FULFILLED) {
                        if (settled.load()) return@attachReaction
                        results[index] = value
                        if (remaining.decrementAndFetch() == 0 && settled.compareAndSet(false, true)) {
                            @Suppress("UNCHECKED_CAST")
                            val completed = List(items.size) { i -> results[i] as T }
                            resolvers.resolve(completed)
                        }
                    } else if (settled.compareAndSet(false, true)) {
                        resolvers.reject(reason ?: KNodeException("Promise rejected without reason"))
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
            val remaining = AtomicInt(items.size)
            items.forEachIndexed { index, promise ->
                promise.attachReaction { settledState, value, reason ->
                    @Suppress("UNCHECKED_CAST")
                    results[index] = if (settledState == KNodePromiseState.FULFILLED) {
                        KNodeSettledFulfilled(value as T)
                    } else {
                        KNodeSettledRejected(reason ?: KNodeException("Promise rejected without reason"))
                    }
                    if (remaining.decrementAndFetch() == 0) {
                        resolvers.resolve(List(items.size) { i -> results[i]!! })
                    }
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
            val settled = AtomicBoolean(false)
            for (promise in items) {
                promise.attachReaction { settledState, value, reason ->
                    if (settled.compareAndSet(false, true)) {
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
            val remaining = AtomicInt(items.size)
            val settled = AtomicBoolean(false)
            items.forEachIndexed { index, promise ->
                promise.attachReaction { settledState, value, reason ->
                    if (settledState == KNodePromiseState.FULFILLED) {
                        if (settled.compareAndSet(false, true)) {
                            @Suppress("UNCHECKED_CAST")
                            resolvers.resolve(value as T)
                        }
                    } else {
                        if (settled.load()) return@attachReaction
                        errors[index] = reason ?: KNodeException("Promise rejected without reason")
                        if (remaining.decrementAndFetch() == 0 && settled.compareAndSet(false, true)) {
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
                            resolvers.reject(err)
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
