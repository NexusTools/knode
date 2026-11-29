package com.nexustools.knode.system.loop

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoopHook
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.system.io.KNodeIoDispatcher
import com.nexustools.knode.system.io.KNodeIoPlatformSupport
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Shared multiplatform implementation of [KNodeEventLoopHook] backed by [KNodeIoDispatcher],
 * platform high-resolution monotonic clocks, and pluggable OS wakeup listeners.
 */
open class KNodeSystemEventLoopDriver(
    override val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    val ioDispatcher: KNodeIoDispatcher = KNodeIoDispatcher.shared
) : KNodeEventLoopHook {
    private val lock = KNodePlatformLock()
    private val wakeChannel = Channel<Unit>(Channel.CONFLATED)
    private val wakeListeners = mutableListOf<() -> Unit>()
    private var wakeCounter: Long = 0L

    val wakeCount: Long
        get() = lock.withLock { wakeCounter }

    override fun currentTimeMillis(): Long = KNodeIoPlatformSupport.currentTimeMillis()

    override fun monotonicNanos(): Long = KNodeIoPlatformSupport.monotonicNanos()

    override fun wakeUp() {
        val listeners = lock.withLock {
            wakeCounter++
            wakeListeners.toList()
        }
        wakeChannel.trySend(Unit)
        for (listener in listeners) {
            listener()
        }
    }

    suspend fun awaitWakeUp(timeoutMs: Long = -1L): Boolean {
        if (timeoutMs == 0L) {
            return wakeChannel.tryReceive().isSuccess
        }
        if (timeoutMs < 0L) {
            wakeChannel.receive()
            return true
        }
        return withTimeoutOrNull(timeoutMs) {
            wakeChannel.receive()
            true
        } ?: false
    }

    fun addWakeUpListener(listener: () -> Unit): KNodeDisposable = lock.withLock {
        wakeListeners.add(listener)
        object : KNodeDisposable {
            override var isDisposed: Boolean = false
            override fun dispose() {
                lock.withLock {
                    if (!isDisposed) {
                        isDisposed = true
                        wakeListeners.remove(listener)
                    }
                }
            }
        }
    }
}
