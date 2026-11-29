package com.nexustools.knode.modules.readline

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Asynchronous line iterator over a [ReadlineInterface], exposing Promise-based [next]
 * and Kotlin Coroutines [asFlow].
 */
class ReadlineAsyncIterator(
    private val iface: ReadlineInterface,
    private val loop: KNodeEventLoop = KNodeEventLoop.current()
) : KNodeDisposable {
    private val lock = KNodePlatformLock()
    private val bufferedLines = ArrayDeque<String>()
    private val pendingWaiters = ArrayDeque<KNodePromiseResolvers<String?>>()
    private var closed: Boolean = false
    private val lineDisp: KNodeDisposable
    private val closeDisp: KNodeDisposable

    init {
        lineDisp = iface.onLine { line ->
            onIncomingLine(line)
        }
        closeDisp = iface.onClose {
            onInterfaceClosed()
        }
        if (iface.isDisposed) {
            onInterfaceClosed()
        }
    }

    override val isDisposed: Boolean
        get() = lock.withLock { closed }

    fun next(): KNodePromise<String?> {
        return lock.withLock {
            if (bufferedLines.isNotEmpty()) {
                KNodePromise.resolve(bufferedLines.removeFirst(), loop)
            } else if (closed) {
                KNodePromise.resolve(null, loop)
            } else {
                val resolvers = KNodePromise.withResolvers<String?>(loop)
                pendingWaiters.addLast(resolvers)
                resolvers.promise
            }
        }
    }

    fun asFlow(): Flow<String> = flow {
        try {
            while (true) {
                val nextLine = next().await() ?: break
                emit(nextLine)
            }
        } finally {
            dispose()
        }
    }

    override fun dispose() {
        lineDisp.dispose()
        closeDisp.dispose()
        onInterfaceClosed()
    }

    private fun onIncomingLine(line: String) {
        val waiter = lock.withLock {
            if (closed) {
                null
            } else if (pendingWaiters.isNotEmpty()) {
                pendingWaiters.removeFirst()
            } else {
                bufferedLines.addLast(line)
                null
            }
        }
        waiter?.resolve(line)
    }

    private fun onInterfaceClosed() {
        val toFinish = lock.withLock {
            if (closed) {
                emptyList()
            } else {
                closed = true
                val copy = pendingWaiters.toList()
                pendingWaiters.clear()
                copy
            }
        }
        lineDisp.dispose()
        closeDisp.dispose()
        for (waiter in toFinish) {
            waiter.resolve(null)
        }
    }
}
