package com.nexustools.knode.events

import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Node.js-compatible event emitter with thread-safe listener management,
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

    private val lock = KNodePlatformLock()
    private val listenerMap = linkedMapOf<String, MutableList<KNodeEventListener>>()
    private var maxListenersOverride: Int? = null

    fun setMaxListeners(n: Int): KNodeEventEmitter {
        if (n < 0) {
            throw KNodeException(
                message = "The value of \"n\" is out of range. It must be >= 0. Received $n",
                code = "ERR_OUT_OF_RANGE"
            )
        }
        lock.withLock {
            maxListenersOverride = n
        }
        return this
    }

    fun getMaxListeners(): Int = lock.withLock {
        maxListenersOverride ?: defaultMaxListeners
    }

    fun addListener(event: String, listener: KNodeEventListener): KNodeEventEmitter =
        appendListener(event, listener, prepend = false, unwrapTarget = listener)

    fun on(event: String, listener: KNodeEventListener): KNodeEventEmitter =
        addListener(event, listener)

    fun subscribe(event: String, listener: KNodeEventListener): KNodeDisposable {
        on(event, listener)
        var disposedFlag = false
        return object : KNodeDisposable {
            override val isDisposed: Boolean
                get() = lock.withLock { disposedFlag }

            override fun dispose() {
                val shouldRemove = lock.withLock {
                    if (disposedFlag) false
                    else {
                        disposedFlag = true
                        true
                    }
                }
                if (shouldRemove) {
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
        lock.withLock {
            val list = listenerMap[event] ?: return@withLock
            for (i in list.size - 1 downTo 0) {
                val entry = list[i]
                val matches = entry === listener ||
                    (entry is OnceListenerWrapper && entry.original === listener)
                if (matches) {
                    removed = if (entry is OnceListenerWrapper) entry.original else entry
                    list.removeAt(i)
                    if (list.isEmpty()) {
                        listenerMap.remove(event)
                    }
                    emitRemoveEvent = listenerMap.containsKey("removeListener")
                    break
                }
            }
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
        val removedPairs = mutableListOf<Pair<String, List<KNodeEventListener>>>()
        var hasRemoveListener = false
        lock.withLock {
            hasRemoveListener = listenerMap.containsKey("removeListener")
            if (event == null) {
                val keys = listenerMap.keys.toList()
                for (key in keys) {
                    if (key == "removeListener") continue
                    val list = listenerMap.remove(key) ?: continue
                    removedPairs.add(key to list.asReversed().map { unwrapListener(it) })
                }
                val removeListenersList = listenerMap.remove("removeListener")
                if (removeListenersList != null && hasRemoveListener) {
                    // Node.js removes removeListener listeners without emitting recursively on empty map.
                    removedPairs.add("removeListener" to emptyList())
                }
            } else {
                val list = listenerMap.remove(event)
                if (list != null) {
                    removedPairs.add(event to list.asReversed().map { unwrapListener(it) })
                }
            }
        }
        if (hasRemoveListener) {
            for ((evt, listeners) in removedPairs) {
                if (evt == "removeListener") continue
                for (listener in listeners) {
                    emit("removeListener", evt, listener)
                }
            }
        }
        return this
    }

    fun emit(event: String, vararg args: Any?): Boolean {
        val snapshot = lock.withLock {
            listenerMap[event]?.toList()
        }
        if (snapshot.isNullOrEmpty()) {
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

    fun listeners(event: String): List<KNodeEventListener> = lock.withLock {
        listenerMap[event]?.map { unwrapListener(it) } ?: emptyList()
    }

    fun rawListeners(event: String): List<KNodeEventListener> = lock.withLock {
        listenerMap[event]?.toList() ?: emptyList()
    }

    fun listenerCount(event: String): Int = lock.withLock {
        listenerMap[event]?.size ?: 0
    }

    fun eventNames(): List<String> = lock.withLock {
        listenerMap.keys.toList()
    }

    private fun appendListener(
        event: String,
        entry: KNodeEventListener,
        prepend: Boolean,
        unwrapTarget: KNodeEventListener
    ): KNodeEventEmitter {
        val shouldEmitNewListener = lock.withLock {
            listenerMap.containsKey("newListener")
        }
        if (shouldEmitNewListener) {
            emit("newListener", event, unwrapTarget)
        }
        lock.withLock {
            val list = listenerMap.getOrPut(event) { mutableListOf() }
            if (prepend) {
                list.add(0, entry)
            } else {
                list.add(entry)
            }
        }
        return this
    }

    private fun unwrapListener(entry: KNodeEventListener): KNodeEventListener =
        if (entry is OnceListenerWrapper) entry.original else entry

    companion object {
        private val defaultMaxLock = KNodePlatformLock()
        private var backingDefaultMaxListeners: Int = 10

        var defaultMaxListeners: Int
            get() = defaultMaxLock.withLock { backingDefaultMaxListeners }
            set(value) {
                if (value < 0) {
                    throw KNodeException(
                        message = "The value of \"defaultMaxListeners\" is out of range. It must be >= 0. Received $value",
                        code = "ERR_OUT_OF_RANGE"
                    )
                }
                defaultMaxLock.withLock {
                    backingDefaultMaxListeners = value
                }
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
            val stateLock = KNodePlatformLock()
            var finished = false
            var eventListener: KNodeEventListener? = null
            var errorListener: KNodeEventListener? = null
            var abortDisposable: KNodeDisposable? = null

            fun cleanup() {
                eventListener?.let { emitter.removeListener(event, it) }
                errorListener?.let { emitter.removeListener("error", it) }
                abortDisposable?.dispose()
            }

            fun claimFinish(): Boolean = stateLock.withLock {
                if (finished) false
                else {
                    finished = true
                    true
                }
            }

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
