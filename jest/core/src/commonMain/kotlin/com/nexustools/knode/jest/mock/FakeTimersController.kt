package com.nexustools.knode.jest.mock

import com.nexustools.knode.jest.runner.JestPlatformRuntime
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeEventLoopHook
import com.nexustools.knode.loop.KNodeImmediateHandle
import com.nexustools.knode.loop.KNodeLoopPlatformSupport
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.yield
import kotlin.coroutines.CoroutineContext

/**
 * Deterministic Jest virtual clock and timer controller hooked directly into [KNodeEventLoop]
 * timers, monotonic/wall clocks, JS `Date`/`performance` globals (on JS/Wasm), and
 * async microtask + coroutine draining.
 */
class FakeTimersController {
    private class TrackedTimer(
        val id: Long,
        val delayMs: Long,
        val isInterval: Boolean,
        var generation: Long,
        var nextDeadlineNanos: Long,
        val callback: () -> Unit,
        var active: Boolean = true,
        var innerHandle: KNodeTimerHandle? = null
    )

    private class TrackedImmediate(
        var active: Boolean = true,
        var innerHandle: KNodeImmediateHandle? = null
    )

    private val lock = KNodePlatformLock()
    private val realHook: KNodeEventLoopHook = KNodeLoopPlatformSupport.createDefaultHook()

    private var enabledFlag: Boolean = false
    private var virtualNowMs: Long = realHook.currentTimeMillis()
    private var virtualMonotonicNanos: Long = 0L
    private var performanceOriginNanos: Long = 0L

    private var previousLoop: KNodeEventLoop? = null
    private var activeFakeLoop: KNodeEventLoop? = null
    private var globalClockRestore: (() -> Unit)? = null

    private val trackedTimers = mutableListOf<TrackedTimer>()
    private val trackedImmediates = mutableListOf<TrackedImmediate>()
    private var nextTimerId: Long = 1L
    private var currentGeneration: Long = 1L
    private var pendingCutoffGeneration: Long? = null

    private val directDispatcher = object : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            block.run()
        }
    }

    private val virtualHook = object : KNodeEventLoopHook {
        override val defaultDispatcher: CoroutineDispatcher = directDispatcher

        override fun currentTimeMillis(): Long = lock.withLock { virtualNowMs }

        override fun monotonicNanos(): Long = lock.withLock { virtualMonotonicNanos }

        override fun wakeUp() {
            // Virtual clock advances deterministically via advanceTimersByTime / runAllTimers.
        }
    }

    val isFakeTimersEnabled: Boolean
        get() = lock.withLock { enabledFlag }

    val eventLoop: KNodeEventLoop?
        get() = lock.withLock { activeFakeLoop }

    fun useFakeTimers(nowMs: Long? = null) {
        val startMs = nowMs ?: realHook.currentTimeMillis()
        lock.withLock {
            if (!enabledFlag) {
                previousLoop = KNodeLoopPlatformSupport.currentLoop()
            }
            virtualNowMs = startMs
            virtualMonotonicNanos = 0L
            performanceOriginNanos = 0L
            trackedTimers.clear()
            trackedImmediates.clear()
            currentGeneration = 1L
            pendingCutoffGeneration = null
            val loop = KNodeEventLoop(hook = virtualHook, callbackDispatcher = directDispatcher)
            activeFakeLoop = loop
            enabledFlag = true
            KNodeLoopPlatformSupport.setCurrentLoop(loop)
            if (globalClockRestore == null) {
                globalClockRestore = JestPlatformRuntime.tryPatchGlobalFakeTimers(this)
            }
        }
    }

    fun useRealTimers() {
        val restoreInfo = lock.withLock {
            if (!enabledFlag) return@withLock null
            enabledFlag = false
            for (timer in trackedTimers) {
                timer.active = false
                timer.innerHandle?.cancel()
            }
            for (imm in trackedImmediates) {
                imm.active = false
                imm.innerHandle?.cancel()
            }
            trackedTimers.clear()
            trackedImmediates.clear()
            pendingCutoffGeneration = null
            val prev = previousLoop
            previousLoop = null
            activeFakeLoop = null
            val clockRestore = globalClockRestore
            globalClockRestore = null
            prev to clockRestore
        } ?: return
        KNodeLoopPlatformSupport.setCurrentLoop(restoreInfo.first)
        restoreInfo.second?.invoke()
    }

    fun setSystemTime(nowMs: Long) {
        lock.withLock {
            virtualNowMs = nowMs
        }
    }

    fun getRealSystemTime(): Long = realHook.currentTimeMillis()

    fun now(): Long = lock.withLock {
        if (enabledFlag) virtualNowMs else realHook.currentTimeMillis()
    }

    fun performanceNow(): Double = lock.withLock {
        if (enabledFlag) {
            (virtualMonotonicNanos - performanceOriginNanos).coerceAtLeast(0L).toDouble() / 1_000_000.0
        } else {
            realHook.monotonicNanos().toDouble() / 1_000_000.0
        }
    }

    fun hrtimeNanos(): Long = lock.withLock {
        if (enabledFlag) virtualMonotonicNanos else realHook.monotonicNanos()
    }

    fun setTimeout(delayMs: Long = 0L, callback: () -> Unit): KNodeTimerHandle {
        val loop = requireFakeLoop("setTimeout")
        val cleanDelay = delayMs.coerceAtLeast(0L)
        val entry = lock.withLock {
            val deadline = virtualMonotonicNanos + cleanDelay * 1_000_000L
            TrackedTimer(
                id = nextTimerId++,
                delayMs = cleanDelay,
                isInterval = false,
                generation = currentGeneration,
                nextDeadlineNanos = deadline,
                callback = callback
            ).also { trackedTimers.add(it) }
        }
        val handle = loop.setTimeout(cleanDelay) {
            val shouldRun = lock.withLock {
                if (!entry.active) false
                else {
                    entry.active = false
                    trackedTimers.remove(entry)
                    true
                }
            }
            if (shouldRun) {
                callback()
            }
        }
        entry.innerHandle = handle
        return handle
    }

    fun clearTimeout(handle: KNodeTimerHandle) {
        handle.cancel()
        lock.withLock {
            val iter = trackedTimers.iterator()
            while (iter.hasNext()) {
                val item = iter.next()
                if (item.innerHandle === handle) {
                    item.active = false
                    iter.remove()
                }
            }
        }
    }

    fun setInterval(intervalMs: Long, callback: () -> Unit): KNodeTimerHandle {
        val loop = requireFakeLoop("setInterval")
        val cleanInterval = intervalMs.coerceAtLeast(1L)
        val entry = lock.withLock {
            val deadline = virtualMonotonicNanos + cleanInterval * 1_000_000L
            TrackedTimer(
                id = nextTimerId++,
                delayMs = cleanInterval,
                isInterval = true,
                generation = currentGeneration,
                nextDeadlineNanos = deadline,
                callback = callback
            ).also { trackedTimers.add(it) }
        }
        scheduleIntervalStep(loop, entry)
        return object : KNodeTimerHandle {
            override val id: Long = entry.id
            override val delayMs: Long = cleanInterval
            override val isInterval: Boolean = true
            override val isRef: Boolean get() = entry.innerHandle?.isRef ?: false
            override val isCancelled: Boolean get() = !entry.active

            override fun ref(): KNodeTimerHandle {
                entry.innerHandle?.ref()
                return this
            }

            override fun unref(): KNodeTimerHandle {
                entry.innerHandle?.unref()
                return this
            }

            override fun refresh(): KNodeTimerHandle {
                if (entry.active) {
                    entry.innerHandle?.cancel()
                    scheduleIntervalStep(loop, entry)
                }
                return this
            }

            override fun cancel() {
                lock.withLock {
                    entry.active = false
                    entry.innerHandle?.cancel()
                    trackedTimers.remove(entry)
                }
            }
        }
    }

    fun clearInterval(handle: KNodeTimerHandle) {
        handle.cancel()
    }

    fun setImmediate(callback: () -> Unit): KNodeImmediateHandle {
        val loop = requireFakeLoop("setImmediate")
        val tracked = TrackedImmediate()
        lock.withLock {
            trackedImmediates.add(tracked)
        }
        val handle = loop.setImmediate {
            val shouldRun = lock.withLock {
                if (!tracked.active) false
                else {
                    tracked.active = false
                    trackedImmediates.remove(tracked)
                    true
                }
            }
            if (shouldRun) {
                callback()
            }
        }
        tracked.innerHandle = handle
        return handle
    }

    fun clearImmediate(handle: KNodeImmediateHandle) {
        handle.cancel()
        lock.withLock {
            val iter = trackedImmediates.iterator()
            while (iter.hasNext()) {
                val item = iter.next()
                if (item.innerHandle === handle) {
                    item.active = false
                    iter.remove()
                }
            }
        }
    }

    fun nextTick(callback: () -> Unit) {
        requireFakeLoop("nextTick").nextTick(callback)
    }

    fun queueMicrotask(callback: () -> Unit) {
        requireFakeLoop("queueMicrotask").enqueueMicrotask(callback)
    }

    fun getTimerCount(): Int = lock.withLock {
        val activeTracked = trackedTimers.count { it.active } + trackedImmediates.count { it.active }
        val loop = activeFakeLoop
        if (activeTracked > 0) {
            activeTracked
        } else if (loop != null && loop.nextTimerDelayMs() != null) {
            1
        } else {
            0
        }
    }

    fun clearAllTimers() {
        lock.withLock {
            if (!enabledFlag) return@withLock
            for (timer in trackedTimers) {
                timer.active = false
                timer.innerHandle?.cancel()
            }
            for (imm in trackedImmediates) {
                imm.active = false
                imm.innerHandle?.cancel()
            }
            trackedTimers.clear()
            trackedImmediates.clear()
            pendingCutoffGeneration = null
            val freshLoop = KNodeEventLoop(hook = virtualHook, callbackDispatcher = directDispatcher)
            activeFakeLoop = freshLoop
            KNodeLoopPlatformSupport.setCurrentLoop(freshLoop)
        }
    }

    fun advanceTimersByTime(msToRun: Long) {
        val loop = requireFakeLoop("advanceTimersByTime")
        val cleanMs = msToRun.coerceAtLeast(0L)
        val startNowMs = lock.withLock { virtualNowMs }
        val startNanos = lock.withLock { virtualMonotonicNanos }
        val targetNanos = startNanos + cleanMs * 1_000_000L

        loop.withCurrent {
            loop.runOnce()
            var iterations = 0
            while (iterations < MAX_SYNC_TICKS) {
                iterations++
                val nextDelay = loop.nextTimerDelayMs() ?: break
                val nextDeadline = lock.withLock { virtualMonotonicNanos } + nextDelay * 1_000_000L
                if (nextDeadline > targetNanos) break
                advanceClockToNanos(startNowMs, startNanos, nextDeadline)
                loop.runOnce()
            }
            advanceClockToNanos(startNowMs, startNanos, targetNanos)
            loop.runOnce()
            loop.drainMicrotasks()
        }
    }

    suspend fun advanceTimersByTimeAsync(msToRun: Long) {
        val loop = requireFakeLoop("advanceTimersByTimeAsync")
        val cleanMs = msToRun.coerceAtLeast(0L)
        val startNowMs = lock.withLock { virtualNowMs }
        val startNanos = lock.withLock { virtualMonotonicNanos }
        val targetNanos = startNanos + cleanMs * 1_000_000L

        yieldAndDrain(loop)
        loop.withCurrent {
            loop.runOnce()
        }
        yieldAndDrain(loop)

        var iterations = 0
        while (iterations < MAX_SYNC_TICKS) {
            iterations++
            val nextDelay = loop.nextTimerDelayMs() ?: break
            val nextDeadline = lock.withLock { virtualMonotonicNanos } + nextDelay * 1_000_000L
            if (nextDeadline > targetNanos) break
            advanceClockToNanos(startNowMs, startNanos, nextDeadline)
            loop.withCurrent {
                loop.runOnce()
            }
            yieldAndDrain(loop)
        }
        advanceClockToNanos(startNowMs, startNanos, targetNanos)
        loop.withCurrent {
            loop.runOnce()
        }
        yieldAndDrain(loop)
    }

    fun runAllTimers(maxTicks: Int = DEFAULT_MAX_TICKS) {
        val loop = requireFakeLoop("runAllTimers")
        loop.withCurrent {
            loop.runOnce()
            var ticks = 0
            while (true) {
                val nextDelay = loop.nextTimerDelayMs() ?: break
                if (ticks >= maxTicks) {
                    throw IllegalStateException(
                        "Aborting runAllTimers after $maxTicks timer ticks (likely an infinite interval)"
                    )
                }
                ticks++
                advanceClockByMs(nextDelay)
                loop.runOnce()
            }
            loop.drainMicrotasks()
        }
    }

    suspend fun runAllTimersAsync(maxTicks: Int = DEFAULT_MAX_TICKS) {
        val loop = requireFakeLoop("runAllTimersAsync")
        yieldAndDrain(loop)
        loop.withCurrent {
            loop.runOnce()
        }
        yieldAndDrain(loop)
        var ticks = 0
        while (true) {
            val nextDelay = loop.nextTimerDelayMs() ?: break
            if (ticks >= maxTicks) {
                throw IllegalStateException(
                    "Aborting runAllTimersAsync after $maxTicks timer ticks (likely an infinite interval)"
                )
            }
            ticks++
            advanceClockByMs(nextDelay)
            loop.withCurrent {
                loop.runOnce()
            }
            yieldAndDrain(loop)
        }
    }

    fun runOnlyPendingTimers() {
        val loop = requireFakeLoop("runOnlyPendingTimers")
        val (cutoffGen, hasTracked, maxDeadline) = lock.withLock {
            val cutoff = ++currentGeneration
            pendingCutoffGeneration = cutoff
            val pending = trackedTimers.filter { it.active && it.generation < cutoff }
            val latest = pending.maxOfOrNull { it.nextDeadlineNanos }
            Triple(cutoff, pending.isNotEmpty(), latest)
        }
        try {
            loop.withCurrent {
                loop.runOnce()
                var ticks = 0
                while (ticks < MAX_SYNC_TICKS) {
                    ticks++
                    if (hasTracked) {
                        val stillPending = lock.withLock {
                            trackedTimers.any { it.active && it.generation < cutoffGen }
                        }
                        if (!stillPending) break
                    }
                    val nextDelay = loop.nextTimerDelayMs() ?: break
                    val nextDeadline = lock.withLock { virtualMonotonicNanos } + nextDelay * 1_000_000L
                    if (maxDeadline != null && nextDeadline > maxDeadline) break
                    advanceClockByMs(nextDelay)
                    loop.runOnce()
                }
                loop.drainMicrotasks()
            }
        } finally {
            lock.withLock {
                pendingCutoffGeneration = null
            }
        }
    }

    suspend fun runOnlyPendingTimersAsync() {
        val loop = requireFakeLoop("runOnlyPendingTimersAsync")
        yieldAndDrain(loop)
        val (cutoffGen, hasTracked, maxDeadline) = lock.withLock {
            val cutoff = ++currentGeneration
            pendingCutoffGeneration = cutoff
            val pending = trackedTimers.filter { it.active && it.generation < cutoff }
            val latest = pending.maxOfOrNull { it.nextDeadlineNanos }
            Triple(cutoff, pending.isNotEmpty(), latest)
        }
        try {
            loop.withCurrent {
                loop.runOnce()
            }
            yieldAndDrain(loop)
            var ticks = 0
            while (ticks < MAX_SYNC_TICKS) {
                ticks++
                if (hasTracked) {
                    val stillPending = lock.withLock {
                        trackedTimers.any { it.active && it.generation < cutoffGen }
                    }
                    if (!stillPending) break
                }
                val nextDelay = loop.nextTimerDelayMs() ?: break
                val nextDeadline = lock.withLock { virtualMonotonicNanos } + nextDelay * 1_000_000L
                if (maxDeadline != null && nextDeadline > maxDeadline) break
                advanceClockByMs(nextDelay)
                loop.withCurrent {
                    loop.runOnce()
                }
                yieldAndDrain(loop)
            }
        } finally {
            lock.withLock {
                pendingCutoffGeneration = null
            }
        }
    }

    fun advanceTimersToNextTimer(steps: Int = 1) {
        val loop = requireFakeLoop("advanceTimersToNextTimer")
        val cleanSteps = steps.coerceAtLeast(1)
        loop.withCurrent {
            repeat(cleanSteps) {
                val nextDelay = loop.nextTimerDelayMs() ?: return@repeat
                advanceClockByMs(nextDelay)
                loop.runOnce()
            }
            loop.drainMicrotasks()
        }
    }

    suspend fun advanceTimersToNextTimerAsync(steps: Int = 1) {
        val loop = requireFakeLoop("advanceTimersToNextTimerAsync")
        val cleanSteps = steps.coerceAtLeast(1)
        yieldAndDrain(loop)
        repeat(cleanSteps) {
            val nextDelay = loop.nextTimerDelayMs() ?: return@repeat
            advanceClockByMs(nextDelay)
            loop.withCurrent {
                loop.runOnce()
            }
            yieldAndDrain(loop)
        }
    }

    private fun scheduleIntervalStep(loop: KNodeEventLoop, entry: TrackedTimer) {
        val handle = loop.setTimeout(entry.delayMs) {
            val shouldRun = lock.withLock {
                if (!entry.active) {
                    false
                } else {
                    val cutoff = pendingCutoffGeneration
                    if (cutoff != null && entry.generation >= cutoff) {
                        // Rescheduled interval belongs to next generation; defer callback until next tick.
                        false
                    } else {
                        entry.generation = currentGeneration
                        entry.nextDeadlineNanos = virtualMonotonicNanos + entry.delayMs * 1_000_000L
                        true
                    }
                }
            }
            if (shouldRun) {
                entry.callback()
            }
            val stillActive = lock.withLock { entry.active }
            if (stillActive) {
                scheduleIntervalStep(loop, entry)
            }
        }
        entry.innerHandle = handle
    }

    private suspend fun yieldAndDrain(loop: KNodeEventLoop) {
        repeat(3) {
            loop.withCurrent {
                loop.drainMicrotasks()
            }
            yield()
            loop.withCurrent {
                loop.drainMicrotasks()
            }
        }
    }

    private fun advanceClockByMs(deltaMs: Long) {
        if (deltaMs <= 0L) return
        lock.withLock {
            virtualNowMs += deltaMs
            virtualMonotonicNanos += deltaMs * 1_000_000L
        }
    }

    private fun advanceClockToNanos(startNowMs: Long, startNanos: Long, targetNanos: Long) {
        lock.withLock {
            val elapsedMs = (targetNanos - startNanos).coerceAtLeast(0L) / 1_000_000L
            virtualNowMs = startNowMs + elapsedMs
            virtualMonotonicNanos = targetNanos
        }
    }

    private fun requireFakeLoop(operation: String): KNodeEventLoop = lock.withLock {
        if (!enabledFlag) {
            throw IllegalStateException(
                "FakeTimersController.$operation() requires fake timers to be enabled via jest.useFakeTimers()"
            )
        }
        activeFakeLoop ?: throw IllegalStateException("Fake event loop is not initialized")
    }

    companion object {
        private const val DEFAULT_MAX_TICKS = 100_000
        private const val MAX_SYNC_TICKS = 100_000
    }
}
