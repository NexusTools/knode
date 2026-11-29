package com.nexustools.knode.jvm

import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.system.loop.KNodeSystemEventLoopDriver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.io.IOException
import java.nio.channels.Selector
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Headless JVM/Android [com.nexustools.knode.loop.KNodeEventLoopHook] backed by
 * [ScheduledExecutorService], [Selector] NIO wakeup, and [System.nanoTime].
 */
open class KNodeJvmEventLoopHook(
    override val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    threadNamePrefix: String = "knode-jvm-loop"
) : KNodeSystemEventLoopDriver(defaultDispatcher = defaultDispatcher) {
    private val closedFlag = AtomicBoolean(false)
    private val pendingWakeFlag = AtomicBoolean(false)

    val selector: Selector = try {
        Selector.open()
    } catch (err: IOException) {
        throw KNodeSystemException("EIO", -5, "selector_open", message = err.message ?: "Selector.open() failed", cause = err)
    }

    val scheduledExecutor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "$threadNamePrefix-timer").apply {
            isDaemon = true
        }
    }

    val isClosed: Boolean
        get() = closedFlag.get()

    override fun currentTimeMillis(): Long = System.currentTimeMillis()

    override fun monotonicNanos(): Long = System.nanoTime()

    override fun wakeUp() {
        pendingWakeFlag.set(true)
        if (!closedFlag.get() && selector.isOpen) {
            selector.wakeup()
        }
        super.wakeUp()
    }

    fun scheduleTimer(delayMs: Long, action: () -> Unit): ScheduledFuture<*> {
        val normalized = delayMs.coerceAtLeast(0L)
        return scheduledExecutor.schedule({
            action()
            wakeUp()
        }, normalized, TimeUnit.MILLISECONDS)
    }

    fun selectAndWake(timeoutMs: Long = 0L): Int {
        if (closedFlag.get() || !selector.isOpen) return 0
        if (pendingWakeFlag.getAndSet(false)) {
            return selector.selectNow()
        }
        return when {
            timeoutMs < 0L -> selector.select()
            timeoutMs == 0L -> selector.selectNow()
            else -> selector.select(timeoutMs)
        }
    }

    fun close() {
        if (!closedFlag.compareAndSet(false, true)) return
        try {
            selector.wakeup()
            selector.close()
        } catch (err: IOException) {
            scheduledExecutor.shutdownNow()
            throw KNodeSystemException("EIO", -5, "selector_close", message = err.message ?: "Selector.close() failed", cause = err)
        } finally {
            scheduledExecutor.shutdownNow()
        }
    }
}
