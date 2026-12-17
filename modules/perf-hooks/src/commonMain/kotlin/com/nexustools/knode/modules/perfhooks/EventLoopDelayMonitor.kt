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
    private val histogramCounts = LongArray(HISTOGRAM_SLOT_COUNT)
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
            histogramCounts.fill(0L)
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
            if (sampleCount == 0L) return@withLock 0L
            val targetCount = ceil((percentile / 100.0) * sampleCount.toDouble())
                .toLong()
                .coerceIn(1L, sampleCount)
            var running = 0L
            for (index in histogramCounts.indices) {
                val count = histogramCounts[index]
                if (count == 0L) continue
                running += count
                if (running >= targetCount) {
                    return@withLock slotHighestValue(index).coerceIn(minVal, maxVal)
                }
            }
            maxVal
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
            histogramCounts[slotIndex(delay)]++
            if (sampleCount == 0L || delay < minVal) minVal = delay
            if (sampleCount == 0L || delay > maxVal) maxVal = delay
            sampleCount++
            val delta = delay.toDouble() - meanVal
            meanVal += delta / sampleCount.toDouble()
            val delta2 = delay.toDouble() - meanVal
            m2Val += delta * delta2
        }
    }

    private companion object {
        private const val SUB_BUCKET_HALF_COUNT_MAGNITUDE = 8
        private const val SUB_BUCKET_HALF_COUNT = 1 shl SUB_BUCKET_HALF_COUNT_MAGNITUDE
        private const val SUB_BUCKET_COUNT = SUB_BUCKET_HALF_COUNT shl 1
        private const val MAX_BUCKET_INDEX = 36
        private const val HISTOGRAM_SLOT_COUNT = (MAX_BUCKET_INDEX + 2) * SUB_BUCKET_HALF_COUNT

        private fun slotIndex(value: Long): Int {
            val v = value.coerceAtLeast(0L)
            if (v < SUB_BUCKET_COUNT) {
                return v.toInt()
            }
            val highestBit = 63 - v.countLeadingZeroBits()
            val bucket = highestBit - SUB_BUCKET_HALF_COUNT_MAGNITUDE
            if (bucket > MAX_BUCKET_INDEX) {
                return HISTOGRAM_SLOT_COUNT - 1
            }
            val subBucket = (v ushr bucket).toInt()
            return bucket * SUB_BUCKET_HALF_COUNT + subBucket
        }

        private fun slotHighestValue(index: Int): Long {
            if (index < SUB_BUCKET_COUNT) {
                return index.toLong()
            }
            val shifted = index - SUB_BUCKET_HALF_COUNT
            val bucket = shifted / SUB_BUCKET_HALF_COUNT
            val subBucket = SUB_BUCKET_HALF_COUNT + (shifted % SUB_BUCKET_HALF_COUNT)
            return (((subBucket + 1).toLong()) shl bucket) - 1L
        }
    }
}
