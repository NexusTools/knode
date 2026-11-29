package com.nexustools.knode.modules.perfhooks

import com.nexustools.knode.api.KNodeEventLoopDelayMonitor
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * Event loop latency monitor sampling timer drift on [KNodeEventLoop] in nanoseconds.
 */
class EventLoopDelayMonitor(
    val resolutionMs: Int = 10,
    private val loop: KNodeEventLoop = KNodeEventLoop.current()
) : KNodeEventLoopDelayMonitor {
    init {
        if (resolutionMs <= 0) {
            throw KNodeException(
                message = "The value of \"resolution\" is out of range. It must be >= 1. Received $resolutionMs",
                code = "ERR_OUT_OF_RANGE"
            )
        }
    }

    private val lock = KNodePlatformLock()
    private val resolutionNanos: Long = resolutionMs.toLong() * 1_000_000L
    private val samples = mutableListOf<Long>()
    private var timerHandle: KNodeTimerHandle? = null
    private var expectedTickNanos: Long = 0L
    private var minVal: Long = 0L
    private var maxVal: Long = 0L
    private var sampleCount: Long = 0L
    private var meanVal: Double = 0.0
    private var m2Val: Double = 0.0
    private var disposedFlag: Boolean = false

    override val isDisposed: Boolean
        get() = lock.withLock { disposedFlag }

    override val min: Long
        get() = lock.withLock { minVal }

    override val max: Long
        get() = lock.withLock { maxVal }

    override val mean: Double
        get() = lock.withLock { meanVal }

    override val stddev: Double
        get() = lock.withLock {
            if (sampleCount <= 1L) 0.0 else sqrt(m2Val / sampleCount.toDouble())
        }

    override fun enable(): Boolean = lock.withLock {
        if (disposedFlag || timerHandle != null) return@withLock false
        expectedTickNanos = loop.hook.monotonicNanos() + resolutionNanos
        val handle = loop.setInterval(resolutionMs.toLong()) {
            recordSample()
        }
        handle.unref()
        timerHandle = handle
        true
    }

    override fun disable(): Boolean = lock.withLock {
        val handle = timerHandle ?: return@withLock false
        handle.cancel()
        timerHandle = null
        true
    }

    override fun reset() {
        lock.withLock {
            samples.clear()
            minVal = 0L
            maxVal = 0L
            sampleCount = 0L
            meanVal = 0.0
            m2Val = 0.0
            if (timerHandle != null) {
                expectedTickNanos = loop.hook.monotonicNanos() + resolutionNanos
            }
        }
    }

    override fun percentile(percentile: Double): Long {
        if (percentile.isNaN() || percentile <= 0.0 || percentile > 100.0) {
            throw KNodeException(
                message = "The value of \"percentile\" is out of range. It must be > 0 and <= 100. Received $percentile",
                code = "ERR_OUT_OF_RANGE"
            )
        }
        return lock.withLock {
            if (samples.isEmpty()) return@withLock 0L
            val sorted = samples.sorted()
            val rank = ceil((percentile / 100.0) * sorted.size).toInt().coerceIn(1, sorted.size)
            sorted[rank - 1]
        }
    }

    override fun dispose() {
        lock.withLock {
            disposedFlag = true
            timerHandle?.cancel()
            timerHandle = null
        }
    }

    private fun recordSample() {
        val now = loop.hook.monotonicNanos()
        lock.withLock {
            if (timerHandle == null) return@withLock
            val delay = (now - expectedTickNanos).coerceAtLeast(0L)
            expectedTickNanos = now + resolutionNanos
            samples.add(delay)
            if (sampleCount == 0L || delay < minVal) minVal = delay
            if (sampleCount == 0L || delay > maxVal) maxVal = delay
            sampleCount++
            val delta = delay.toDouble() - meanVal
            meanVal += delta / sampleCount.toDouble()
            val delta2 = delay.toDouble() - meanVal
            m2Val += delta * delta2
        }
    }
}
