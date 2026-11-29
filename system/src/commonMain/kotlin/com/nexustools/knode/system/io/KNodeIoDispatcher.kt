package com.nexustools.knode.system.io

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Bounded non-blocking I/O worker pool and coroutine dispatcher that runs blocking OS syscalls
 * off [KNodeEventLoop] and dispatches completion callbacks + loop wakeups back onto the loop.
 */
class KNodeIoDispatcher(
    val maxWorkers: Int = DEFAULT_MAX_WORKERS
) {
    init {
        if (maxWorkers <= 0) {
            throw KNodeException("KNodeIoDispatcher maxWorkers must be > 0, got $maxWorkers", code = "ERR_OUT_OF_RANGE")
        }
    }

    private val lock = KNodePlatformLock()
    private val supervisor = SupervisorJob()
    private var activeCount: Int = 0
    private var completedCount: Long = 0L
    private var closedFlag: Boolean = false

    val dispatcher: CoroutineDispatcher = KNodeIoPlatformSupport.createBoundedIoDispatcher(maxWorkers)
    val scope: CoroutineScope = CoroutineScope(supervisor + dispatcher)

    val activeTasks: Int
        get() = lock.withLock { activeCount }

    val completedTasks: Long
        get() = lock.withLock { completedCount }

    val isClosed: Boolean
        get() = lock.withLock { closedFlag }

    suspend fun <T> run(block: () -> T): T {
        ensureOpen()
        incrementActive()
        return try {
            withContext(dispatcher) {
                block()
            }
        } finally {
            decrementActive()
        }
    }

    fun <T> submit(
        eventLoop: KNodeEventLoop = KNodeEventLoop.current(),
        work: () -> T
    ): KNodePromise<T> {
        ensureOpen()
        val resolvers = KNodePromise.withResolvers<T>(eventLoop)
        eventLoop.addRef()
        incrementActive()
        scope.launch {
            val outcome = try {
                Result.success(work())
            } catch (t: Throwable) {
                Result.failure(t)
            } finally {
                decrementActive()
            }
            eventLoop.dispatchCallback {
                try {
                    outcome.fold(
                        onSuccess = { value -> resolvers.resolve(value) },
                        onFailure = { error -> resolvers.reject(error) }
                    )
                } finally {
                    eventLoop.removeRef()
                }
            }
            eventLoop.hook.wakeUp()
        }
        return resolvers.promise
    }

    fun execute(
        eventLoop: KNodeEventLoop = KNodeEventLoop.current(),
        work: () -> Unit,
        onComplete: (Throwable?) -> Unit
    ) {
        ensureOpen()
        eventLoop.addRef()
        incrementActive()
        scope.launch {
            val error = try {
                work()
                null
            } catch (t: Throwable) {
                t
            } finally {
                decrementActive()
            }
            eventLoop.dispatchCallback {
                try {
                    onComplete(error)
                } finally {
                    eventLoop.removeRef()
                }
            }
            eventLoop.hook.wakeUp()
        }
    }

    fun close() {
        val shouldCancel = lock.withLock {
            if (closedFlag) false
            else {
                closedFlag = true
                true
            }
        }
        if (shouldCancel) {
            scope.cancel("KNodeIoDispatcher closed")
        }
    }

    private fun incrementActive() {
        lock.withLock {
            activeCount++
        }
    }

    private fun decrementActive() {
        lock.withLock {
            if (activeCount > 0) activeCount--
            completedCount++
        }
    }

    private fun ensureOpen() {
        if (lock.withLock { closedFlag }) {
            throw KNodeException("KNodeIoDispatcher has been closed", code = "ERR_INVALID_STATE")
        }
    }

    companion object {
        const val DEFAULT_MAX_WORKERS: Int = 16

        val shared: KNodeIoDispatcher by lazy { KNodeIoDispatcher(DEFAULT_MAX_WORKERS) }
    }
}
