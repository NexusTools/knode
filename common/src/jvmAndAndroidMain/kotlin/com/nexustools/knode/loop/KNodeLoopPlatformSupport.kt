package com.nexustools.knode.loop

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.util.concurrent.locks.ReentrantLock

internal actual class KNodePlatformWaitSignal actual constructor() {
    private val lock = ReentrantLock()
    private val condition = lock.newCondition()
    private var signaled = false

    actual fun signal() {
        lock.lock()
        try {
            signaled = true
            condition.signalAll()
        } finally {
            lock.unlock()
        }
    }

    actual fun awaitMillis(timeoutMs: Long) {
        lock.lock()
        try {
            if (signaled) {
                signaled = false
                return
            }
            if (timeoutMs == 0L) return
            if (timeoutMs < 0L) {
                while (!signaled) {
                    condition.await()
                }
            } else {
                var remainingNanos = timeoutMs * 1_000_000L
                while (!signaled && remainingNanos > 0L) {
                    remainingNanos = condition.awaitNanos(remainingNanos)
                }
            }
            signaled = false
        } finally {
            lock.unlock()
        }
    }
}

internal actual object KNodeLoopPlatformSupport {
    private val currentLoopLocal = ThreadLocal<KNodeEventLoop?>()
    private val internalFrameDepthLocal = ThreadLocal<Int>()
    private val defaultHook: KNodeEventLoopHook = object : KNodeEventLoopHook {
        override val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default

        override fun currentTimeMillis(): Long = System.currentTimeMillis()

        override fun monotonicNanos(): Long = knodeMonotonicNanos()

        override fun wakeUp() {
            // Loop wait signals handle direct wakeups; no external OS wake required by default.
        }
    }

    actual fun currentLoop(): KNodeEventLoop? = currentLoopLocal.get()

    actual fun setCurrentLoop(loop: KNodeEventLoop?) {
        if (loop == null) {
            currentLoopLocal.remove()
        } else {
            currentLoopLocal.set(loop)
        }
    }

    actual fun internalFrameDepth(): Int = internalFrameDepthLocal.get() ?: 0

    actual fun setInternalFrameDepth(depth: Int) {
        if (depth <= 0) {
            internalFrameDepthLocal.remove()
        } else {
            internalFrameDepthLocal.set(depth)
        }
    }

    actual fun createDefaultHook(): KNodeEventLoopHook = defaultHook
}
