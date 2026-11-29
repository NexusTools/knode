package com.nexustools.knode.loop

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Six-phase libuv-aligned event loop supporting `nextTick`, Promise microtasks,
 * ref/unref/refresh timers, pending callbacks, idle/prepare, poll, `setImmediate`,
 * close callbacks, `beforeExit`/`exit` lifecycle events, and pluggable callback dispatch.
 */
class KNodeEventLoop(
    val hook: KNodeEventLoopHook = KNodeLoopPlatformSupport.createDefaultHook(),
    callbackDispatcher: CoroutineDispatcher? = null
) {
    private class TimerEntry(
        override val id: Long,
        override val delayMs: Long,
        override val isInterval: Boolean,
        var deadlineNanos: Long,
        var sequence: Long,
        val callback: () -> Unit,
        val loop: KNodeEventLoop
    ) : KNodeTimerHandle {
        override var isRef: Boolean = true
        override var isCancelled: Boolean = false
        var active: Boolean = true

        override fun ref(): KNodeTimerHandle = loop.updateTimerRef(this, ref = true)

        override fun unref(): KNodeTimerHandle = loop.updateTimerRef(this, ref = false)

        override fun refresh(): KNodeTimerHandle = loop.refreshTimer(this)

        override fun cancel() {
            loop.cancelTimer(this)
        }
    }

    private class ImmediateEntry(
        override val id: Long,
        val callback: () -> Unit,
        val loop: KNodeEventLoop
    ) : KNodeImmediateHandle {
        override var isRef: Boolean = true
        override var isCancelled: Boolean = false
        var executed: Boolean = false

        override fun ref(): KNodeImmediateHandle = loop.updateImmediateRef(this, ref = true)

        override fun unref(): KNodeImmediateHandle = loop.updateImmediateRef(this, ref = false)

        override fun cancel() {
            loop.cancelImmediate(this)
        }
    }

    private class PollWatcherEntry(
        val id: Long,
        val watcher: () -> Boolean,
        val loop: KNodeEventLoop
    ) : KNodeDisposable {
        override var isDisposed: Boolean = false

        override fun dispose() {
            loop.removePollWatcher(this)
        }
    }

    private class ListenerHandle<T>(
        val list: MutableList<T>,
        val listener: T,
        val lock: KNodePlatformLock
    ) : KNodeDisposable {
        override var isDisposed: Boolean = false

        override fun dispose() {
            lock.withLock {
                if (!isDisposed) {
                    isDisposed = true
                    list.remove(listener)
                }
            }
        }
    }

    private val lock = KNodePlatformLock()
    private val waitSignal = KNodePlatformWaitSignal()
    private val asyncWakeChannel = Channel<Unit>(Channel.CONFLATED)

    private val nextTickQueue = ArrayDeque<() -> Unit>()
    private val microtaskQueue = ArrayDeque<() -> Unit>()
    private val timers = mutableListOf<TimerEntry>()
    private val pendingCallbacks = ArrayDeque<() -> Unit>()
    private val idlePrepareCallbacks = ArrayDeque<() -> Unit>()
    private val pollCallbacks = ArrayDeque<() -> Unit>()
    private val pollWatchers = mutableListOf<PollWatcherEntry>()
    private val immediateQueue = ArrayDeque<ImmediateEntry>()
    private val closeCallbacks = ArrayDeque<() -> Unit>()
    private val beforeExitListeners = mutableListOf<(Int) -> Unit>()
    private val exitListeners = mutableListOf<(Int) -> Unit>()

    private var nextHandleId: Long = 1L
    private var nextTimerSeq: Long = 1L
    private var activeExternalRefs: Int = 0
    private var runningFlag: Boolean = false
    private var stopRequested: Boolean = false
    private var exitCode: Int = 0

    var callbackDispatcher: CoroutineDispatcher = callbackDispatcher ?: hook.defaultDispatcher
    var uncaughtExceptionHandler: ((Throwable) -> Unit)? = null

    var currentPhase: KNodeEventLoopPhase? = null
        private set

    val isRunning: Boolean
        get() = lock.withLock { runningFlag }

    val isAlive: Boolean
        get() = lock.withLock { hasKeepAliveWorkLocked() }

    fun <T> withCurrent(block: () -> T): T {
        val previous = KNodeLoopPlatformSupport.currentLoop()
        KNodeLoopPlatformSupport.setCurrentLoop(this)
        try {
            return block()
        } finally {
            KNodeLoopPlatformSupport.setCurrentLoop(previous)
        }
    }

    fun dispatchCallback(block: () -> Unit) {
        callbackDispatcher.dispatch(EmptyCoroutineContext, Runnable {
            if (isRunning) {
                withCurrent {
                    runSafely(block)
                }
            } else {
                withCurrent {
                    runSafely(block)
                    if (!isRunning) {
                        drainNextTickAndMicrotasks()
                    }
                }
            }
        })
    }

    fun nextTick(callback: () -> Unit) {
        lock.withLock {
            nextTickQueue.addLast(callback)
        }
        signalWakeUp()
    }

    fun enqueueMicrotask(callback: () -> Unit) {
        lock.withLock {
            microtaskQueue.addLast(callback)
        }
        signalWakeUp()
    }

    fun setTimeout(delayMs: Long = 0L, callback: () -> Unit): KNodeTimerHandle {
        val cleanDelay = delayMs.coerceAtLeast(0L)
        val deadline = hook.monotonicNanos() + cleanDelay * 1_000_000L
        val entry = lock.withLock {
            val created = TimerEntry(
                id = nextHandleId++,
                delayMs = cleanDelay,
                isInterval = false,
                deadlineNanos = deadline,
                sequence = nextTimerSeq++,
                callback = callback,
                loop = this
            )
            timers.add(created)
            created
        }
        signalWakeUp()
        return entry
    }

    fun setInterval(intervalMs: Long, callback: () -> Unit): KNodeTimerHandle {
        val cleanInterval = intervalMs.coerceAtLeast(1L)
        val deadline = hook.monotonicNanos() + cleanInterval * 1_000_000L
        val entry = lock.withLock {
            val created = TimerEntry(
                id = nextHandleId++,
                delayMs = cleanInterval,
                isInterval = true,
                deadlineNanos = deadline,
                sequence = nextTimerSeq++,
                callback = callback,
                loop = this
            )
            timers.add(created)
            created
        }
        signalWakeUp()
        return entry
    }

    fun setImmediate(callback: () -> Unit): KNodeImmediateHandle {
        val entry = lock.withLock {
            val created = ImmediateEntry(
                id = nextHandleId++,
                callback = callback,
                loop = this
            )
            immediateQueue.addLast(created)
            created
        }
        signalWakeUp()
        return entry
    }

    fun enqueuePendingCallback(callback: () -> Unit) {
        lock.withLock {
            pendingCallbacks.addLast(callback)
        }
        signalWakeUp()
    }

    fun enqueueIdlePrepare(callback: () -> Unit) {
        lock.withLock {
            idlePrepareCallbacks.addLast(callback)
        }
        signalWakeUp()
    }

    fun enqueuePollCallback(callback: () -> Unit) {
        lock.withLock {
            pollCallbacks.addLast(callback)
        }
        signalWakeUp()
    }

    fun addPollWatcher(watcher: () -> Boolean): KNodeDisposable = lock.withLock {
        val entry = PollWatcherEntry(nextHandleId++, watcher, this)
        pollWatchers.add(entry)
        entry
    }

    fun enqueueCloseCallback(callback: () -> Unit) {
        lock.withLock {
            closeCallbacks.addLast(callback)
        }
        signalWakeUp()
    }

    fun addRef(): Int {
        val count = lock.withLock { ++activeExternalRefs }
        signalWakeUp()
        return count
    }

    fun removeRef(): Int {
        val count = lock.withLock {
            if (activeExternalRefs > 0) activeExternalRefs--
            activeExternalRefs
        }
        signalWakeUp()
        return count
    }

    fun onBeforeExit(listener: (exitCode: Int) -> Unit): KNodeDisposable = lock.withLock {
        beforeExitListeners.add(listener)
        ListenerHandle(beforeExitListeners, listener, lock)
    }

    fun onExit(listener: (exitCode: Int) -> Unit): KNodeDisposable = lock.withLock {
        exitListeners.add(listener)
        ListenerHandle(exitListeners, listener, lock)
    }

    fun stop(exitCode: Int = 0) {
        lock.withLock {
            this.exitCode = exitCode
            stopRequested = true
        }
        signalWakeUp()
    }

    fun drainMicrotasks() {
        withCurrent {
            drainNextTickAndMicrotasks()
        }
    }

    fun nextTimerDelayMs(): Long? {
        val now = hook.monotonicNanos()
        return lock.withLock {
            var earliest: Long? = null
            for (timer in timers) {
                if (timer.active && !timer.isCancelled && timer.isRef) {
                    val current = earliest
                    if (current == null || timer.deadlineNanos < current) {
                        earliest = timer.deadlineNanos
                    }
                }
            }
            if (earliest == null) return@withLock null
            val deltaNanos = earliest - now
            if (deltaNanos <= 0L) 0L else ((deltaNanos + 999_999L) / 1_000_000L)
        }
    }

    fun runOnce(): Boolean = withCurrent {
        executeSingleTick()
        lock.withLock { hasKeepAliveWorkLocked() }
    }

    fun run(): Int {
        lock.withLock {
            runningFlag = true
            stopRequested = false
        }
        return try {
            withCurrent {
                while (true) {
                    if (lock.withLock { stopRequested }) break
                    executeSingleTick()
                    if (lock.withLock { stopRequested }) break
                    if (!lock.withLock { hasKeepAliveWorkLocked() }) {
                        emitBeforeExit()
                        if (lock.withLock { stopRequested || !hasKeepAliveWorkLocked() }) {
                            break
                        }
                    }
                    val waitMs = computePollWaitMs()
                    if (waitMs != 0L) {
                        waitSignal.awaitMillis(waitMs)
                    }
                }
                emitExit()
                lock.withLock { exitCode }
            }
        } finally {
            lock.withLock {
                runningFlag = false
                currentPhase = null
            }
        }
    }

    suspend fun runAsync(): Int {
        lock.withLock {
            runningFlag = true
            stopRequested = false
        }
        return try {
            while (true) {
                if (lock.withLock { stopRequested }) break
                withCurrent {
                    executeSingleTick()
                }
                if (lock.withLock { stopRequested }) break
                val shouldBreak = withCurrent {
                    if (!lock.withLock { hasKeepAliveWorkLocked() }) {
                        emitBeforeExit()
                        lock.withLock { stopRequested || !hasKeepAliveWorkLocked() }
                    } else {
                        false
                    }
                }
                if (shouldBreak) break
                val waitMs = computePollWaitMs()
                if (waitMs < 0L) {
                    asyncWakeChannel.receive()
                } else if (waitMs > 0L) {
                    withTimeoutOrNull(waitMs) {
                        asyncWakeChannel.receive()
                    }
                }
            }
            withCurrent {
                emitExit()
            }
            lock.withLock { exitCode }
        } finally {
            lock.withLock {
                runningFlag = false
                currentPhase = null
            }
        }
    }

    private fun executeSingleTick() {
        drainNextTickAndMicrotasks()

        // Phase 1: TIMERS
        currentPhase = KNodeEventLoopPhase.TIMERS
        runTimersPhase()

        // Phase 2: PENDING_CALLBACKS
        currentPhase = KNodeEventLoopPhase.PENDING_CALLBACKS
        runQueuePhase(pendingCallbacks)

        // Phase 3: IDLE_PREPARE
        currentPhase = KNodeEventLoopPhase.IDLE_PREPARE
        runQueuePhase(idlePrepareCallbacks)

        // Phase 4: POLL
        currentPhase = KNodeEventLoopPhase.POLL
        runPollPhase()

        // Phase 5: CHECK (setImmediate)
        currentPhase = KNodeEventLoopPhase.CHECK
        runCheckPhase()

        // Phase 6: CLOSE_CALLBACKS
        currentPhase = KNodeEventLoopPhase.CLOSE_CALLBACKS
        runQueuePhase(closeCallbacks)

        currentPhase = null
    }

    private fun drainNextTickAndMicrotasks() {
        while (true) {
            val nextTickFn = lock.withLock {
                if (nextTickQueue.isNotEmpty()) nextTickQueue.removeFirst() else null
            }
            if (nextTickFn != null) {
                runSafely(nextTickFn)
                continue
            }
            val microtaskFn = lock.withLock {
                if (microtaskQueue.isNotEmpty()) microtaskQueue.removeFirst() else null
            }
            if (microtaskFn != null) {
                runSafely(microtaskFn)
                continue
            }
            break
        }
    }

    private fun runTimersPhase() {
        val nowNanos = hook.monotonicNanos()
        val due = lock.withLock {
            val ready = mutableListOf<TimerEntry>()
            val iter = timers.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                if (entry.isCancelled) {
                    iter.remove()
                    continue
                }
                if (entry.active && entry.deadlineNanos <= nowNanos) {
                    ready.add(entry)
                    if (entry.isInterval) {
                        entry.deadlineNanos = nowNanos + entry.delayMs * 1_000_000L
                    } else {
                        entry.active = false
                    }
                }
            }
            ready.sortWith { a, b ->
                val cmp = a.deadlineNanos.compareTo(b.deadlineNanos)
                if (cmp != 0) cmp else a.sequence.compareTo(b.sequence)
            }
            ready
        }
        for (entry in due) {
            val shouldRun = lock.withLock { !entry.isCancelled }
            if (shouldRun) {
                runSafely(entry.callback)
                drainNextTickAndMicrotasks()
            }
        }
    }

    private fun runQueuePhase(queue: ArrayDeque<() -> Unit>) {
        val batch = lock.withLock {
            if (queue.isEmpty()) emptyList()
            else List(queue.size) { queue.removeFirst() }
        }
        for (cb in batch) {
            runSafely(cb)
            drainNextTickAndMicrotasks()
        }
    }

    private fun runPollPhase() {
        runQueuePhase(pollCallbacks)
        val watchers = lock.withLock {
            pollWatchers.filter { !it.isDisposed }
        }
        val toRemove = mutableListOf<PollWatcherEntry>()
        for (entry in watchers) {
            if (entry.isDisposed) continue
            val keep = runWatcherSafely(entry.watcher)
            if (!keep) {
                toRemove.add(entry)
            }
            drainNextTickAndMicrotasks()
        }
        if (toRemove.isNotEmpty()) {
            lock.withLock {
                for (entry in toRemove) {
                    entry.isDisposed = true
                    pollWatchers.remove(entry)
                }
            }
        }
    }

    private fun runCheckPhase() {
        val batch = lock.withLock {
            if (immediateQueue.isEmpty()) emptyList()
            else List(immediateQueue.size) { immediateQueue.removeFirst() }
        }
        for (entry in batch) {
            val shouldRun = lock.withLock {
                if (entry.isCancelled || entry.executed) false
                else {
                    entry.executed = true
                    true
                }
            }
            if (shouldRun) {
                runSafely(entry.callback)
                drainNextTickAndMicrotasks()
            }
        }
    }

    private fun emitBeforeExit() {
        val listeners = lock.withLock { beforeExitListeners.toList() }
        val code = lock.withLock { exitCode }
        for (listener in listeners) {
            runSafely { listener(code) }
        }
    }

    private fun emitExit() {
        val listeners = lock.withLock { exitListeners.toList() }
        val code = lock.withLock { exitCode }
        for (listener in listeners) {
            runSafely { listener(code) }
        }
    }

    private fun computePollWaitMs(): Long {
        val now = hook.monotonicNanos()
        return lock.withLock {
            if (stopRequested) return@withLock 0L
            if (nextTickQueue.isNotEmpty() ||
                microtaskQueue.isNotEmpty() ||
                pendingCallbacks.isNotEmpty() ||
                idlePrepareCallbacks.isNotEmpty() ||
                pollCallbacks.isNotEmpty() ||
                immediateQueue.any { !it.isCancelled } ||
                closeCallbacks.isNotEmpty()
            ) {
                return@withLock 0L
            }
            var earliest: Long? = null
            for (timer in timers) {
                if (timer.active && !timer.isCancelled) {
                    if (timer.deadlineNanos <= now) {
                        return@withLock 0L
                    }
                    val current = earliest
                    if (current == null || timer.deadlineNanos < current) {
                        earliest = timer.deadlineNanos
                    }
                }
            }
            if (earliest != null) {
                val deltaNanos = earliest - now
                return@withLock maxOf(1L, (deltaNanos + 999_999L) / 1_000_000L)
            }
            if (activeExternalRefs > 0 || pollWatchers.any { !it.isDisposed }) {
                return@withLock -1L
            }
            0L
        }
    }

    private fun hasKeepAliveWorkLocked(): Boolean {
        if (nextTickQueue.isNotEmpty() ||
            microtaskQueue.isNotEmpty() ||
            pendingCallbacks.isNotEmpty() ||
            idlePrepareCallbacks.isNotEmpty() ||
            pollCallbacks.isNotEmpty() ||
            closeCallbacks.isNotEmpty() ||
            activeExternalRefs > 0 ||
            pollWatchers.any { !it.isDisposed }
        ) {
            return true
        }
        if (timers.any { it.active && !it.isCancelled && it.isRef }) return true
        if (immediateQueue.any { !it.isCancelled && it.isRef }) return true
        return false
    }

    private fun updateTimerRef(entry: TimerEntry, ref: Boolean): KNodeTimerHandle {
        lock.withLock {
            entry.isRef = ref
        }
        signalWakeUp()
        return entry
    }

    private fun refreshTimer(entry: TimerEntry): KNodeTimerHandle {
        val now = hook.monotonicNanos()
        lock.withLock {
            if (!entry.isCancelled) {
                entry.deadlineNanos = now + entry.delayMs * 1_000_000L
                entry.sequence = nextTimerSeq++
                entry.active = true
                if (!timers.contains(entry)) {
                    timers.add(entry)
                }
            }
        }
        signalWakeUp()
        return entry
    }

    private fun cancelTimer(entry: TimerEntry) {
        lock.withLock {
            entry.isCancelled = true
            entry.active = false
            timers.remove(entry)
        }
        signalWakeUp()
    }

    private fun updateImmediateRef(entry: ImmediateEntry, ref: Boolean): KNodeImmediateHandle {
        lock.withLock {
            entry.isRef = ref
        }
        signalWakeUp()
        return entry
    }

    private fun cancelImmediate(entry: ImmediateEntry) {
        lock.withLock {
            entry.isCancelled = true
            immediateQueue.remove(entry)
        }
        signalWakeUp()
    }

    private fun removePollWatcher(entry: PollWatcherEntry) {
        lock.withLock {
            entry.isDisposed = true
            pollWatchers.remove(entry)
        }
        signalWakeUp()
    }

    private fun signalWakeUp() {
        waitSignal.signal()
        asyncWakeChannel.trySend(Unit)
        hook.wakeUp()
    }

    private fun runSafely(block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            val handler = uncaughtExceptionHandler
            if (handler != null) {
                handler(t)
            } else {
                throw t
            }
        }
    }

    private fun runWatcherSafely(watcher: () -> Boolean): Boolean = try {
        watcher()
    } catch (t: Throwable) {
        val handler = uncaughtExceptionHandler
        if (handler != null) {
            handler(t)
            false
        } else {
            throw t
        }
    }

    companion object {
        val default: KNodeEventLoop by lazy { KNodeEventLoop() }

        fun currentOrNull(): KNodeEventLoop? = KNodeLoopPlatformSupport.currentLoop()

        fun current(): KNodeEventLoop = currentOrNull() ?: default

        fun setCurrent(loop: KNodeEventLoop?): KNodeEventLoop? {
            val previous = KNodeLoopPlatformSupport.currentLoop()
            KNodeLoopPlatformSupport.setCurrentLoop(loop)
            return previous
        }
    }
}
