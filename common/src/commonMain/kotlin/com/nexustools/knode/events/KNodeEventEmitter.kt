@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package com.nexustools.knode.events

import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference

/**
 * Node.js-compatible event emitter with lock-free copy-on-write listener management,
 * `newListener`/`removeListener` lifecycle events, `'error'` fast-fail semantics,
 * `once`/`prependListener`/`prependOnceListener`, and [KNodePromise]-based [once].
 */
open class KNodeEventEmitter {
    private class OnceListenerWrapper(
        val emitter: KNodeEventEmitter,
        val event: String,
        val original: KNodeEventListener
    ) : KNodeEventListener {
        override fun onEvent(vararg args: Any?) {
            emitter.removeListener(event, this)
            original.onEvent(*args)
        }
    }

    private val listenersRef = AtomicReference<Map<String, Array<KNodeEventListener>>>(emptyMap())

    @Volatile
    private var maxListenersOverride: Int = -1

    fun setMaxListeners(n: Int): KNodeEventEmitter {
        if (n < 0) {
            throw KNodeException(
                message = "The value of \"n\" is out of range. It must be >= 0. Received $n",
                code = "ERR_OUT_OF_RANGE"
            )
        }
        maxListenersOverride = n
        return this
    }

    fun getMaxListeners(): Int {
        val override = maxListenersOverride
        return if (override >= 0) override else defaultMaxListeners
    }

    fun addListener(event: String, listener: KNodeEventListener): KNodeEventEmitter =
        appendListener(event, listener, prepend = false, unwrapTarget = listener)

    fun on(event: String, listener: KNodeEventListener): KNodeEventEmitter =
        addListener(event, listener)

    fun subscribe(event: String, listener: KNodeEventListener): KNodeDisposable {
        on(event, listener)
        val disposedFlag = AtomicBoolean(false)
        return object : KNodeDisposable {
            override val isDisposed: Boolean
                get() = disposedFlag.load()

            override fun dispose() {
                if (disposedFlag.compareAndSet(false, true)) {
                    removeListener(event, listener)
                }
            }
        }
    }

    fun prependListener(event: String, listener: KNodeEventListener): KNodeEventEmitter =
        appendListener(event, listener, prepend = true, unwrapTarget = listener)

    fun once(event: String, listener: KNodeEventListener): KNodeEventEmitter {
        val wrapper = OnceListenerWrapper(this, event, listener)
        return appendListener(event, wrapper, prepend = false, unwrapTarget = listener)
    }

    fun prependOnceListener(event: String, listener: KNodeEventListener): KNodeEventEmitter {
        val wrapper = OnceListenerWrapper(this, event, listener)
        return appendListener(event, wrapper, prepend = true, unwrapTarget = listener)
    }

    fun removeListener(event: String, listener: KNodeEventListener): KNodeEventEmitter {
        var removed: KNodeEventListener? = null
        var emitRemoveEvent = false
        var cur = listenersRef.load()
        while (true) {
            val existing = cur[event] ?: return this
            var matchIdx = -1
            for (i in existing.size - 1 downTo 0) {
                val entry = existing[i]
                if (entry === listener || (entry is OnceListenerWrapper && entry.original === listener)) {
                    matchIdx = i
                    break
                }
            }
            if (matchIdx < 0) return this
            val target = unwrapListener(existing[matchIdx])
            val nextMap = LinkedHashMap<String, Array<KNodeEventListener>>(cur.size)
            nextMap.putAll(cur)
            if (existing.size == 1) {
                nextMap.remove(event)
            } else {
                nextMap[event] = Array(existing.size - 1) { idx ->
                    if (idx < matchIdx) existing[idx] else existing[idx + 1]
                }
            }
            val hasRemoveListener = nextMap.containsKey("removeListener")
            val witness = listenersRef.compareAndExchange(cur, nextMap)
            if (witness === cur) {
                removed = target
                emitRemoveEvent = hasRemoveListener
                break
            }
            cur = witness
        }
        val target = removed
        if (target != null && emitRemoveEvent) {
            emit("removeListener", event, target)
        }
        return this
    }

    fun off(event: String, listener: KNodeEventListener): KNodeEventEmitter =
        removeListener(event, listener)

    fun removeAllListeners(event: String? = null): KNodeEventEmitter {
        var removedPairs: List<Pair<String, Array<KNodeEventListener>>>? = null
        var hasRemoveListener = false
        var cur = listenersRef.load()
        while (true) {
            if (cur.isEmpty()) return this
            hasRemoveListener = cur.containsKey("removeListener")
            if (event == null) {
                val nextMap = LinkedHashMap<String, Array<KNodeEventListener>>(1)
                val removeArr = cur["removeListener"]
                if (removeArr != null) {
                    nextMap["removeListener"] = removeArr
                }
                val pairs = if (hasRemoveListener) {
                    ArrayList<Pair<String, Array<KNodeEventListener>>>(cur.size)
                } else {
                    null
                }
                if (pairs != null) {
                    for ((k, arr) in cur) {
                        if (k != "removeListener") {
                            pairs.add(k to arr)
                        }
                    }
                }
                val witness = listenersRef.compareAndExchange(cur, nextMap)
                if (witness === cur) {
                    removedPairs = pairs
                    break
                }
                cur = witness
            } else {
                val arr = cur[event] ?: return this
                val nextMap = LinkedHashMap<String, Array<KNodeEventListener>>(cur.size)
                nextMap.putAll(cur)
                nextMap.remove(event)
                val pairs = if (hasRemoveListener && event != "removeListener") {
                    listOf(event to arr)
                } else {
                    null
                }
                val witness = listenersRef.compareAndExchange(cur, nextMap)
                if (witness === cur) {
                    removedPairs = pairs
                    break
                }
                cur = witness
            }
        }
        if (hasRemoveListener && removedPairs != null) {
            for ((evt, arr) in removedPairs) {
                for (i in arr.size - 1 downTo 0) {
                    emit("removeListener", evt, unwrapListener(arr[i]))
                }
            }
        }
        if (event == null) {
            var tail = listenersRef.load()
            while (tail.containsKey("removeListener")) {
                val nextMap = LinkedHashMap<String, Array<KNodeEventListener>>(tail.size)
                nextMap.putAll(tail)
                nextMap.remove("removeListener")
                val witness = listenersRef.compareAndExchange(tail, nextMap)
                if (witness === tail) break
                tail = witness
            }
        }
        return this
    }

    fun emit(event: String, vararg args: Any?): Boolean {
        val snapshot = listenersRef.load()[event]
        if (snapshot == null || snapshot.isEmpty()) {
            if (event == "error") {
                val err = args.firstOrNull()
                if (err is Throwable) throw err
                throw KNodeException(
                    message = if (err != null) "Unhandled 'error' event: $err" else "Unhandled 'error' event",
                    code = "ERR_UNHANDLED_ERROR"
                )
            }
            return false
        }
        for (entry in snapshot) {
            entry.onEvent(*args)
        }
        return true
    }

    fun listeners(event: String): List<KNodeEventListener> =
        listenersRef.load()[event]?.map { unwrapListener(it) } ?: emptyList()

    fun rawListeners(event: String): List<KNodeEventListener> =
        listenersRef.load()[event]?.toList() ?: emptyList()

    fun listenerCount(event: String): Int =
        listenersRef.load()[event]?.size ?: 0

    fun eventNames(): List<String> =
        listenersRef.load().keys.toList()

    private fun appendListener(
        event: String,
        entry: KNodeEventListener,
        prepend: Boolean,
        unwrapTarget: KNodeEventListener
    ): KNodeEventEmitter {
        if (listenersRef.load().containsKey("newListener")) {
            emit("newListener", event, unwrapTarget)
        }
        var cur = listenersRef.load()
        while (true) {
            val existing = cur[event]
            val updatedArray = if (existing == null) {
                arrayOf(entry)
            } else if (prepend) {
                Array(existing.size + 1) { idx -> if (idx == 0) entry else existing[idx - 1] }
            } else {
                Array(existing.size + 1) { idx -> if (idx < existing.size) existing[idx] else entry }
            }
            val nextMap = LinkedHashMap<String, Array<KNodeEventListener>>(cur.size + 1)
            nextMap.putAll(cur)
            nextMap[event] = updatedArray
            val witness = listenersRef.compareAndExchange(cur, nextMap)
            if (witness === cur) return this
            cur = witness
        }
    }

    private fun unwrapListener(entry: KNodeEventListener): KNodeEventListener =
        if (entry is OnceListenerWrapper) entry.original else entry

    companion object {
        @Volatile
        private var backingDefaultMaxListeners: Int = 10

        var defaultMaxListeners: Int
            get() = backingDefaultMaxListeners
            set(value) {
                if (value < 0) {
                    throw KNodeException(
                        message = "The value of \"defaultMaxListeners\" is out of range. It must be >= 0. Received $value",
                        code = "ERR_OUT_OF_RANGE"
                    )
                }
                backingDefaultMaxListeners = value
            }

        fun once(
            emitter: KNodeEventEmitter,
            event: String,
            signal: KNodeAbortSignal? = null,
            eventLoop: KNodeEventLoop? = null
        ): KNodePromise<List<Any?>> {
            if (signal != null && signal.aborted) {
                return KNodePromise.reject(
                    signal.reason ?: KNodeAbortError(),
                    eventLoop
                )
            }
            val resolvers = KNodePromise.withResolvers<List<Any?>>(eventLoop)
            val finished = AtomicBoolean(false)
            var eventListener: KNodeEventListener? = null
            var errorListener: KNodeEventListener? = null
            var abortDisposable: KNodeDisposable? = null

            fun cleanup() {
                eventListener?.let { emitter.removeListener(event, it) }
                errorListener?.let { emitter.removeListener("error", it) }
                abortDisposable?.dispose()
            }

            fun claimFinish(): Boolean = finished.compareAndSet(false, true)

            val onTarget = KNodeEventListener { args ->
                if (claimFinish()) {
                    cleanup()
                    resolvers.resolve(args.toList())
                }
            }
            eventListener = onTarget

            if (event != "error") {
                val onErr = KNodeEventListener { args ->
                    if (claimFinish()) {
                        cleanup()
                        val err = args.firstOrNull()
                        val throwable = (err as? Throwable)
                            ?: KNodeException(
                                message = if (err != null) "Emitter error: $err" else "Emitter error",
                                code = "ERR_UNHANDLED_ERROR"
                            )
                        resolvers.reject(throwable)
                    }
                }
                errorListener = onErr
                emitter.once("error", onErr)
            }

            emitter.once(event, onTarget)

            if (signal != null) {
                abortDisposable = signal.addAbortListener { reason ->
                    if (claimFinish()) {
                        cleanup()
                        resolvers.reject(reason)
                    }
                }
            }

            return resolvers.promise
        }
    }
}
