@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package com.nexustools.knode.loop

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Six-phase libuv-aligned event loop supporting `nextTick`, Promise microtasks,
 * ref/unref/refresh timers (indexed binary min-heap), pending callbacks, idle/prepare,
 * poll, `setImmediate`, close callbacks, `beforeExit`/`exit` lifecycle events,
 * pluggable callback dispatch, and optional coroutine auto-pumping.
 */
class KNodeEventLoop(
    val hook: KNodeEventLoopHook = KNodeLoopPlatformSupport.createDefaultHook(),
    callbackDispatcher: CoroutineDispatcher? = null,
    autoPump: Boolean = false
) {
    private enum class RunnerState {
        IDLE,
        FOREGROUND,
        AUTO_PUMPING,
        HANDOFF_TO_FOREGROUND
    }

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
        var heapIndex: Int = -1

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

    private val useDirectMonotonicClock: Boolean = hook === KNodeLoopPlatformSupport.createDefaultHook()
    private val lock = KNodePlatformLock()
    private val waitSignal = KNodePlatformWaitSignal()
    private val sleeping = AtomicBoolean(false)
    private val asyncWakeChannel = Channel<Unit>(Channel.CONFLATED)
    private val handoffSignal = KNodePlatformWaitSignal()
    private val handoffChannel = Channel<Unit>(Channel.CONFLATED)

    private val nextTickQueue = ArrayDeque<() -> Unit>()
    private val microtaskQueue = ArrayDeque<() -> Unit>()
    private val timerHeap = ArrayList<TimerEntry>()
    private val pendingCallbacks = ArrayDeque<() -> Unit>()
    private val idlePrepareCallbacks = ArrayDeque<() -> Unit>()
    private val pollCallbacks = ArrayDeque<() -> Unit>()
    private val pollWatchers = mutableListOf<PollWatcherEntry>()
    private val immediateQueue = ArrayDeque<ImmediateEntry>()
    private val closeCallbacks = ArrayDeque<() -> Unit>()
    private val beforeExitListeners = mutableListOf<(Int) -> Unit>()
    private val exitListeners = mutableListOf<(Int) -> Unit>()

    @Volatile
    private var pendingTicksOrMicrotasks: Boolean = false

    private var nextHandleId: Long = 1L
    private var nextTimerSeq: Long = 1L
    private var activeRefTimersCount: Int = 0
    private var activeExternalRefs: Int = 0
    private var runnerState: RunnerState = RunnerState.IDLE
    private var autoPumpEnabled: Boolean = autoPump
    private var userWithCurrentDepth: Int = 0
    private var activePumpGeneration: Long = 0L
    private var inFlightPumpGeneration: Long = 0L
    private var stopRequested: Boolean = false
    private var exitCode: Int = 0

    @Volatile
    var callbackDispatcher: CoroutineDispatcher = callbackDispatcher ?: hook.defaultDispatcher
        set(value) {
            var shouldLaunch = false
            var generation = 0L
            lock.withLock {
                field = value
                if (prepareAutoPumpLocked()) {
                    shouldLaunch = true
                    generation = activePumpGeneration
                }
            }
            signalWakeUp()
            if (shouldLaunch) {
                launchAutoPump(generation, value)
            }
        }

    @Volatile
    var uncaughtExceptionHandler: ((Throwable) -> Unit)? = null

    @Volatile
    var currentPhase: KNodeEventLoopPhase? = null
        private set

    val isRunning: Boolean
        get() = lock.withLock { runnerState != RunnerState.IDLE }

    val isAutoPumpEnabled: Boolean
        get() = lock.withLock { autoPumpEnabled }

    val isAutoPumping: Boolean
        get() = lock.withLock { runnerState == RunnerState.AUTO_PUMPING }

    val isAlive: Boolean
        get() = lock.withLock { hasKeepAliveWorkLocked() }

    private fun monotonicNanos(): Long =
        if (useDirectMonotonicClock) knodeMonotonicNanos() else hook.monotonicNanos()

    fun setAutoPumpEnabled(enabled: Boolean) {
        var shouldLaunch = false
        var generation = 0L
        var dispatcher: CoroutineDispatcher? = null
        var shouldWake = false
        lock.withLock {
            if (autoPumpEnabled == enabled) {
                if (enabled && prepareAutoPumpLocked()) {
                    shouldLaunch = true
                    generation = activePumpGeneration
                    dispatcher = callbackDispatcher
                }
            } else {
                autoPumpEnabled = enabled
                if (enabled) {
                    if (prepareAutoPumpLocked()) {
                        shouldLaunch = true
                        generation = activePumpGeneration
                        dispatcher = callbackDispatcher
                    }
                } else if (runnerState == RunnerState.AUTO_PUMPING) {
                    activePumpGeneration++
                    runnerState = RunnerState.IDLE
                    stopRequested = false
                    shouldWake = true
                }
            }
        }
        if (shouldWake) {
            signalWakeUp()
        }
        if (shouldLaunch) {
            launchAutoPump(generation, dispatcher!!)
        }
    }

    fun <T> withCurrent(block: () -> T): T {
        val previous = KNodeLoopPlatformSupport.currentLoop()
        val isUserFrame = KNodeLoopPlatformSupport.internalFrameDepth() == 0
        if (isUserFrame) {
            lock.withLock {
                userWithCurrentDepth++
            }
        }
        KNodeLoopPlatformSupport.setCurrentLoop(this)
        try {
            return block()
        } finally {
            KNodeLoopPlatformSupport.setCurrentLoop(previous)
            if (isUserFrame) {
                var shouldLaunch = false
                var generation = 0L
                var dispatcher: CoroutineDispatcher? = null
                lock.withLock {
                    if (userWithCurrentDepth > 0) {
                        userWithCurrentDepth--
                    }
                    if (userWithCurrentDepth == 0 && prepareAutoPumpLocked()) {
                        shouldLaunch = true
                        generation = activePumpGeneration
                        dispatcher = callbackDispatcher
                    }
                }
                if (shouldLaunch) {
                    launchAutoPump(generation, dispatcher!!)
                }
            }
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
        enqueueAndWake {
            nextTickQueue.addLast(callback)
            pendingTicksOrMicrotasks = true
        }
    }

    fun enqueueMicrotask(callback: () -> Unit) {
        enqueueAndWake {
            microtaskQueue.addLast(callback)
            pendingTicksOrMicrotasks = true
        }
    }

    fun setTimeout(delayMs: Long = 0L, callback: () -> Unit): KNodeTimerHandle {
        val cleanDelay = delayMs.coerceAtLeast(0L)
        val deadline = monotonicNanos() + cleanDelay * 1_000_000L
        return enqueueAndWakeResult {
            val created = TimerEntry(
                id = nextHandleId++,
                delayMs = cleanDelay,
                isInterval = false,
                deadlineNanos = deadline,
                sequence = nextTimerSeq++,
                callback = callback,
                loop = this
            )
            heapPush(created)
            activeRefTimersCount++
            created
        }
    }

    fun setInterval(intervalMs: Long, callback: () -> Unit): KNodeTimerHandle {
        val cleanInterval = intervalMs.coerceAtLeast(1L)
        val deadline = monotonicNanos() + cleanInterval * 1_000_000L
        return enqueueAndWakeResult {
            val created = TimerEntry(
                id = nextHandleId++,
                delayMs = cleanInterval,
                isInterval = true,
                deadlineNanos = deadline,
                sequence = nextTimerSeq++,
                callback = callback,
                loop = this
            )
            heapPush(created)
            activeRefTimersCount++
            created
        }
    }

    fun setImmediate(callback: () -> Unit): KNodeImmediateHandle = enqueueAndWakeResult {
        val created = ImmediateEntry(
            id = nextHandleId++,
            callback = callback,
            loop = this
        )
        immediateQueue.addLast(created)
        created
    }

    fun enqueuePendingCallback(callback: () -> Unit) {
        enqueueAndWake {
            pendingCallbacks.addLast(callback)
        }
    }

    fun enqueueIdlePrepare(callback: () -> Unit) {
        enqueueAndWake {
            idlePrepareCallbacks.addLast(callback)
        }
    }

    fun enqueuePollCallback(callback: () -> Unit) {
        enqueueAndWake {
            pollCallbacks.addLast(callback)
        }
    }

    fun addPollWatcher(watcher: () -> Boolean): KNodeDisposable = enqueueAndWakeResult {
        val entry = PollWatcherEntry(nextHandleId++, watcher, this)
        pollWatchers.add(entry)
        entry
    }

    fun enqueueCloseCallback(callback: () -> Unit) {
        enqueueAndWake {
            closeCallbacks.addLast(callback)
        }
    }

    fun addRef(): Int = enqueueAndWakeResult {
        ++activeExternalRefs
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
            if (runnerState != RunnerState.IDLE) {
                stopRequested = true
            }
        }
        signalWakeUp()
    }

    fun drainMicrotasks() {
        withCurrentInternal {
            drainNextTickAndMicrotasks()
        }
    }

    fun nextTimerDelayMs(): Long? {
        val now = monotonicNanos()
        return lock.withLock {
            if (activeRefTimersCount == 0) return@withLock null
            val top = timerHeap.firstOrNull() ?: return@withLock null
            val earliest = if (top.isRef) {
                top.deadlineNanos
            } else {
                var minDeadline = Long.MAX_VALUE
                for (i in 0 until timerHeap.size) {
                    val timer = timerHeap[i]
                    if (timer.isRef && timer.deadlineNanos < minDeadline) {
                        minDeadline = timer.deadlineNanos
                    }
                }
                minDeadline
            }
            val deltaNanos = earliest - now
            if (deltaNanos <= 0L) 0L else ((deltaNanos + 999_999L) / 1_000_000L)
        }
    }

    fun runOnce(): Boolean {
        val isReentrant = KNodeLoopPlatformSupport.currentLoop() === this &&
            KNodeLoopPlatformSupport.internalFrameDepth() > 0
        if (isReentrant) {
            executeSingleTick()
            return lock.withLock { hasKeepAliveWorkLocked() }
        }
        acquireForegroundBlocking(clearStop = false)
        return try {
            withCurrentInternal {
                executeSingleTick()
                lock.withLock { hasKeepAliveWorkLocked() }
            }
        } finally {
            val shouldRestart = lock.withLock { !stopRequested }
            releaseForeground(restartAutoPumpIfNeeded = shouldRestart, clearStop = false)
        }
    }

    fun run(): Int {
        acquireForegroundBlocking(clearStop = true)
        return try {
            withCurrentInternal {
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
                    sleeping.store(true)
                    val waitMs = computePollWaitMs()
                    if (waitMs != 0L) {
                        waitSignal.awaitMillis(waitMs)
                    }
                    sleeping.store(false)
                }
                emitExit()
                lock.withLock { exitCode }
            }
        } finally {
            sleeping.store(false)
            releaseForeground(restartAutoPumpIfNeeded = false, clearStop = true)
        }
    }

    private fun runUntilLoop(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val hasTimeout = timeoutMs >= 0L
        val deadlineNanos = if (hasTimeout) monotonicNanos() + timeoutMs * 1_000_000L else 0L
        while (true) {
            if (condition()) return true
            if (lock.withLock { stopRequested }) return false
            executeSingleTick()
            if (condition()) return true
            if (lock.withLock { stopRequested }) return false
            val remainingMs = if (hasTimeout) {
                val remainingNs = deadlineNanos - monotonicNanos()
                if (remainingNs <= 0L) return false
                (remainingNs + 999_999L) / 1_000_000L
            } else {
                -1L
            }
            sleeping.store(true)
            if (condition()) {
                sleeping.store(false)
                return true
            }
            val pollWaitMs = lock.withLock { computePollWaitMsLocked(parkWhenIdle = true) }
            val waitMs = when {
                pollWaitMs == 0L -> 0L
                !hasTimeout -> pollWaitMs
                pollWaitMs < 0L -> remainingMs
                else -> minOf(pollWaitMs, remainingMs)
            }
            if (waitMs != 0L) {
                waitSignal.awaitMillis(waitMs)
            }
            sleeping.store(false)
        }
    }

    fun runUntil(timeoutMs: Long = -1L, condition: () -> Boolean): Boolean {
        if (condition()) return true
        val isReentrant = KNodeLoopPlatformSupport.currentLoop() === this &&
            KNodeLoopPlatformSupport.internalFrameDepth() > 0
        if (isReentrant) {
            val prevPhase = currentPhase
            val prevSleeping = sleeping.load()
            sleeping.store(false)
            return try {
                withCurrentInternal {
                    runUntilLoop(timeoutMs, condition)
                }
            } finally {
                sleeping.store(prevSleeping)
                currentPhase = prevPhase
            }
        }
        acquireForegroundBlocking(clearStop = true)
        var wasStopped = false
        return try {
            withCurrentInternal {
                val matched = runUntilLoop(timeoutMs, condition)
                wasStopped = lock.withLock { stopRequested }
                matched || condition()
            }
        } finally {
            sleeping.store(false)
            releaseForeground(restartAutoPumpIfNeeded = !wasStopped, clearStop = true)
        }
    }

    suspend fun runAsync(): Int {
        var holdingForeground = false
        acquireForegroundSuspending(clearStop = true)
        holdingForeground = true
        return try {
            while (true) {
                if (lock.withLock { stopRequested }) break
                withCurrentInternal {
                    executeSingleTick()
                }
                if (lock.withLock { stopRequested }) break
                val shouldBreak = withCurrentInternal {
                    if (!lock.withLock { hasKeepAliveWorkLocked() }) {
                        emitBeforeExit()
                        lock.withLock { stopRequested || !hasKeepAliveWorkLocked() }
                    } else {
                        false
                    }
                }
                if (shouldBreak) break
                val waitMs = lock.withLock {
                    drainAsyncWakeChannelLocked()
                    val computed = computePollWaitMsLocked(parkWhenIdle = false)
                    if (computed != 0L) {
                        currentPhase = null
                        if (runnerState == RunnerState.FOREGROUND) {
                            runnerState = RunnerState.IDLE
                        }
                        holdingForeground = false
                    }
                    computed
                }
                if (waitMs != 0L) {
                    notifyForegroundHandoffWaiters()
                    if (waitMs < 0L) {
                        asyncWakeChannel.receive()
                    } else {
                        withTimeoutOrNull(waitMs) {
                            asyncWakeChannel.receive()
                        }
                    }
                    acquireForegroundSuspending(clearStop = false)
                    holdingForeground = true
                }
            }
            withCurrentInternal {
                emitExit()
            }
            lock.withLock { exitCode }
        } finally {
            if (holdingForeground) {
                releaseForeground(restartAutoPumpIfNeeded = false, clearStop = true)
            } else {
                lock.withLock {
                    stopRequested = false
                }
                notifyForegroundHandoffWaiters()
            }
        }
    }

    private inline fun <T> withCurrentInternal(block: () -> T): T {
        val previous = KNodeLoopPlatformSupport.currentLoop()
        val prevDepth = KNodeLoopPlatformSupport.internalFrameDepth()
        KNodeLoopPlatformSupport.setCurrentLoop(this)
        KNodeLoopPlatformSupport.setInternalFrameDepth(prevDepth + 1)
        try {
            return block()
        } finally {
            KNodeLoopPlatformSupport.setInternalFrameDepth(prevDepth)
            KNodeLoopPlatformSupport.setCurrentLoop(previous)
        }
    }

    private inline fun enqueueAndWake(crossinline mutate: () -> Unit) {
        var shouldLaunch = false
        var generation = 0L
        var dispatcher: CoroutineDispatcher? = null
        lock.withLock {
            mutate()
            if (prepareAutoPumpLocked()) {
                shouldLaunch = true
                generation = activePumpGeneration
                dispatcher = callbackDispatcher
            }
        }
        signalWakeUp()
        if (shouldLaunch) {
            launchAutoPump(generation, dispatcher!!)
        }
    }

    private inline fun <R> enqueueAndWakeResult(crossinline mutate: () -> R): R {
        var shouldLaunch = false
        var generation = 0L
        var dispatcher: CoroutineDispatcher? = null
        val result = lock.withLock {
            val produced = mutate()
            if (prepareAutoPumpLocked()) {
                shouldLaunch = true
                generation = activePumpGeneration
                dispatcher = callbackDispatcher
            }
            produced
        }
        signalWakeUp()
        if (shouldLaunch) {
            launchAutoPump(generation, dispatcher!!)
        }
        return result
    }

    private fun prepareAutoPumpLocked(): Boolean {
        if (!autoPumpEnabled) return false
        if (userWithCurrentDepth > 0) return false
        if (runnerState != RunnerState.IDLE) return false
        if (inFlightPumpGeneration != 0L) return false
        if (!hasKeepAliveWorkLocked()) return false
        runnerState = RunnerState.AUTO_PUMPING
        stopRequested = false
        activePumpGeneration++
        return true
    }

    private fun launchAutoPump(generation: Long, dispatcher: CoroutineDispatcher) {
        val coroutineErrorHandler = CoroutineExceptionHandler { _, t ->
            val handler = uncaughtExceptionHandler
            if (handler != null) {
                handler(t)
            } else {
                t.printStackTrace()
            }
        }
        try {
            CoroutineScope(SupervisorJob() + dispatcher + coroutineErrorHandler).launch {
                runAutoPumpLoop(generation, dispatcher)
            }
        } catch (t: Throwable) {
            val handler = lock.withLock {
                if (runnerState == RunnerState.AUTO_PUMPING && activePumpGeneration == generation) {
                    runnerState = RunnerState.IDLE
                }
                handoffSignal.signal()
                handoffChannel.trySend(Unit)
                uncaughtExceptionHandler
            }
            if (handler != null) {
                handler(t)
            } else {
                throw t
            }
        }
    }

    private suspend fun runAutoPumpLoop(
        initialGeneration: Long,
        initialDispatcher: CoroutineDispatcher
    ) {
        val boundDispatcher = initialDispatcher
        while (true) {
            val currentDispatcher = callbackDispatcher
            if (currentDispatcher !== boundDispatcher) {
                val shouldHandOff = lock.withLock {
                    runnerState == RunnerState.AUTO_PUMPING && activePumpGeneration == initialGeneration
                }
                if (shouldHandOff) {
                    launchAutoPump(initialGeneration, currentDispatcher)
                }
                return
            }

            val canRunTick = lock.withLock {
                if (runnerState != RunnerState.AUTO_PUMPING || activePumpGeneration != initialGeneration) {
                    false
                } else if (stopRequested || !autoPumpEnabled || !hasKeepAliveWorkLocked()) {
                    runnerState = RunnerState.IDLE
                    stopRequested = false
                    false
                } else {
                    inFlightPumpGeneration = initialGeneration
                    true
                }
            }
            if (!canRunTick) {
                handoffSignal.signal()
                handoffChannel.trySend(Unit)
                return
            }

            var tickThrew = false
            try {
                withCurrentInternal {
                    executeSingleTick()
                }
            } catch (t: Throwable) {
                tickThrew = true
                throw t
            } finally {
                var shouldRestart = false
                var nextGen = 0L
                var nextDisp: CoroutineDispatcher? = null
                lock.withLock {
                    if (inFlightPumpGeneration == initialGeneration) {
                        inFlightPumpGeneration = 0L
                    }
                    if (tickThrew && runnerState == RunnerState.AUTO_PUMPING && activePumpGeneration == initialGeneration) {
                        runnerState = RunnerState.IDLE
                    }
                    if (runnerState == RunnerState.IDLE && prepareAutoPumpLocked()) {
                        shouldRestart = true
                        nextGen = activePumpGeneration
                        nextDisp = callbackDispatcher
                    }
                }
                handoffSignal.signal()
                handoffChannel.trySend(Unit)
                if (shouldRestart) {
                    launchAutoPump(nextGen, nextDisp!!)
                }
            }

            val waitMs = lock.withLock {
                if (runnerState != RunnerState.AUTO_PUMPING || activePumpGeneration != initialGeneration) {
                    return@withLock Long.MIN_VALUE
                }
                if (stopRequested || !autoPumpEnabled || !hasKeepAliveWorkLocked()) {
                    runnerState = RunnerState.IDLE
                    stopRequested = false
                    return@withLock Long.MIN_VALUE
                }
                drainAsyncWakeChannelLocked()
                computePollWaitMsLocked(parkWhenIdle = false)
            }
            if (waitMs == Long.MIN_VALUE) {
                handoffSignal.signal()
                handoffChannel.trySend(Unit)
                return
            }
            if (waitMs < 0L) {
                asyncWakeChannel.receive()
            } else if (waitMs > 0L) {
                withTimeoutOrNull(waitMs) {
                    asyncWakeChannel.receive()
                }
            }
        }
    }

    private fun acquireForegroundBlocking(clearStop: Boolean) {
        while (true) {
            var wakePump = false
            val acquired = lock.withLock {
                when (runnerState) {
                    RunnerState.IDLE,
                    RunnerState.HANDOFF_TO_FOREGROUND -> {
                        if (inFlightPumpGeneration == 0L) {
                            runnerState = RunnerState.FOREGROUND
                            if (clearStop) stopRequested = false
                            true
                        } else {
                            false
                        }
                    }
                    RunnerState.AUTO_PUMPING -> {
                        runnerState = RunnerState.HANDOFF_TO_FOREGROUND
                        activePumpGeneration++
                        wakePump = true
                        if (inFlightPumpGeneration == 0L) {
                            runnerState = RunnerState.FOREGROUND
                            if (clearStop) stopRequested = false
                            true
                        } else {
                            false
                        }
                    }
                    RunnerState.FOREGROUND -> false
                }
            }
            if (wakePump) {
                signalWakeUp()
            }
            if (acquired) return
            handoffSignal.awaitMillis(-1L)
        }
    }

    private suspend fun acquireForegroundSuspending(clearStop: Boolean) {
        var initiatedHandoff = false
        try {
            while (true) {
                var wakePump = false
                val acquired = lock.withLock {
                    when (runnerState) {
                        RunnerState.IDLE,
                        RunnerState.HANDOFF_TO_FOREGROUND -> {
                            if (inFlightPumpGeneration == 0L) {
                                runnerState = RunnerState.FOREGROUND
                                if (clearStop) stopRequested = false
                                true
                            } else {
                                false
                            }
                        }
                        RunnerState.AUTO_PUMPING -> {
                            runnerState = RunnerState.HANDOFF_TO_FOREGROUND
                            activePumpGeneration++
                            initiatedHandoff = true
                            wakePump = true
                            if (inFlightPumpGeneration == 0L) {
                                runnerState = RunnerState.FOREGROUND
                                if (clearStop) stopRequested = false
                                true
                            } else {
                                false
                            }
                        }
                        RunnerState.FOREGROUND -> false
                    }
                }
                if (wakePump) {
                    signalWakeUp()
                }
                if (acquired) return
                handoffChannel.receive()
            }
        } catch (t: Throwable) {
            if (initiatedHandoff) {
                var shouldLaunch = false
                var gen = 0L
                var disp: CoroutineDispatcher? = null
                lock.withLock {
                    if (runnerState == RunnerState.HANDOFF_TO_FOREGROUND) {
                        runnerState = RunnerState.IDLE
                        if (prepareAutoPumpLocked()) {
                            shouldLaunch = true
                            gen = activePumpGeneration
                            disp = callbackDispatcher
                        }
                    }
                }
                handoffSignal.signal()
                handoffChannel.trySend(Unit)
                if (shouldLaunch) {
                    launchAutoPump(gen, disp!!)
                }
            }
            throw t
        }
    }

    private fun notifyForegroundHandoffWaiters() {
        handoffSignal.signal()
        handoffChannel.trySend(Unit)
    }

    private fun releaseForeground(restartAutoPumpIfNeeded: Boolean, clearStop: Boolean) {
        var shouldLaunch = false
        var generation = 0L
        var dispatcher: CoroutineDispatcher? = null
        lock.withLock {
            currentPhase = null
            if (clearStop) {
                stopRequested = false
            }
            if (runnerState == RunnerState.FOREGROUND) {
                runnerState = RunnerState.IDLE
            }
            if (restartAutoPumpIfNeeded && prepareAutoPumpLocked()) {
                shouldLaunch = true
                generation = activePumpGeneration
                dispatcher = callbackDispatcher
            }
        }
        notifyForegroundHandoffWaiters()
        if (shouldLaunch) {
            launchAutoPump(generation, dispatcher!!)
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
        if (!pendingTicksOrMicrotasks) return
        val nextBatch = ArrayList<() -> Unit>()
        val microBatch = ArrayList<() -> Unit>()
        while (true) {
            lock.withLock {
                while (nextTickQueue.isNotEmpty()) {
                    nextBatch.add(nextTickQueue.removeFirst())
                }
                if (nextBatch.isEmpty()) {
                    while (microtaskQueue.isNotEmpty()) {
                        microBatch.add(microtaskQueue.removeFirst())
                    }
                }
                if (nextTickQueue.isEmpty() && microtaskQueue.isEmpty()) {
                    pendingTicksOrMicrotasks = false
                }
            }
            if (nextBatch.isNotEmpty()) {
                for (i in 0 until nextBatch.size) {
                    runSafely(nextBatch[i])
                }
                nextBatch.clear()
                continue
            }
            if (microBatch.isNotEmpty()) {
                for (i in 0 until microBatch.size) {
                    runSafely(microBatch[i])
                }
                microBatch.clear()
                continue
            }
            break
        }
    }

    private fun runTimersPhase() {
        val nowNanos = monotonicNanos()
        val due = lock.withLock {
            if (timerHeap.isEmpty()) return@withLock emptyList<TimerEntry>()
            val ready = ArrayList<TimerEntry>()
            val repush = ArrayList<TimerEntry>()
            while (timerHeap.isNotEmpty() && timerHeap[0].deadlineNanos <= nowNanos) {
                val entry = heapPop()
                ready.add(entry)
                if (entry.isInterval) {
                    entry.deadlineNanos = nowNanos + entry.delayMs * 1_000_000L
                    entry.sequence = nextTimerSeq++
                    repush.add(entry)
                } else {
                    entry.active = false
                    if (entry.isRef) {
                        activeRefTimersCount--
                    }
                }
            }
            for (i in 0 until repush.size) {
                heapPush(repush[i])
            }
            ready
        }
        for (i in 0 until due.size) {
            val entry = due[i]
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

    private fun computePollWaitMs(): Long = lock.withLock {
        computePollWaitMsLocked(parkWhenIdle = false)
    }

    private fun drainAsyncWakeChannelLocked() {
        while (asyncWakeChannel.tryReceive().isSuccess) {
            // Drain stale wake signals inside lock so subsequent state mutations are not missed.
        }
    }

    private fun computePollWaitMsLocked(parkWhenIdle: Boolean): Long {
        if (stopRequested) return 0L
        if (nextTickQueue.isNotEmpty() ||
            microtaskQueue.isNotEmpty() ||
            pendingCallbacks.isNotEmpty() ||
            idlePrepareCallbacks.isNotEmpty() ||
            pollCallbacks.isNotEmpty() ||
            immediateQueue.any { !it.isCancelled } ||
            closeCallbacks.isNotEmpty()
        ) {
            return 0L
        }
        val top = timerHeap.firstOrNull()
        if (top != null) {
            val now = monotonicNanos()
            val deltaNanos = top.deadlineNanos - now
            if (deltaNanos <= 0L) return 0L
            return maxOf(1L, (deltaNanos + 999_999L) / 1_000_000L)
        }
        if (parkWhenIdle || activeExternalRefs > 0 || pollWatchers.any { !it.isDisposed }) {
            return -1L
        }
        return 0L
    }

    private fun hasKeepAliveWorkLocked(): Boolean {
        if (nextTickQueue.isNotEmpty() ||
            microtaskQueue.isNotEmpty() ||
            pendingCallbacks.isNotEmpty() ||
            idlePrepareCallbacks.isNotEmpty() ||
            pollCallbacks.isNotEmpty() ||
            closeCallbacks.isNotEmpty() ||
            activeExternalRefs > 0 ||
            activeRefTimersCount > 0 ||
            pollWatchers.any { !it.isDisposed }
        ) {
            return true
        }
        if (immediateQueue.any { !it.isCancelled && it.isRef }) return true
        return false
    }

    private fun isRefKeepAlive(entry: TimerEntry): Boolean =
        entry.heapIndex >= 0 && entry.active && !entry.isCancelled && entry.isRef

    private fun timerLessThan(a: TimerEntry, b: TimerEntry): Boolean =
        a.deadlineNanos < b.deadlineNanos ||
            (a.deadlineNanos == b.deadlineNanos && a.sequence < b.sequence)

    private fun heapPush(entry: TimerEntry) {
        val idx = timerHeap.size
        timerHeap.add(entry)
        entry.heapIndex = idx
        heapSiftUp(idx)
    }

    private fun heapPop(): TimerEntry {
        val top = timerHeap[0]
        val last = timerHeap.removeAt(timerHeap.size - 1)
        top.heapIndex = -1
        if (timerHeap.isNotEmpty()) {
            timerHeap[0] = last
            last.heapIndex = 0
            heapSiftDown(0)
        }
        return top
    }

    private fun heapRemove(entry: TimerEntry) {
        val idx = entry.heapIndex
        if (idx < 0) return
        val lastIdx = timerHeap.size - 1
        val last = timerHeap.removeAt(lastIdx)
        entry.heapIndex = -1
        if (idx < lastIdx) {
            timerHeap[idx] = last
            last.heapIndex = idx
            heapSiftUp(idx)
            heapSiftDown(last.heapIndex)
        }
    }

    private fun heapUpdate(entry: TimerEntry) {
        val idx = entry.heapIndex
        if (idx < 0) {
            heapPush(entry)
        } else {
            heapSiftUp(idx)
            heapSiftDown(entry.heapIndex)
        }
    }

    private fun heapSiftUp(startIdx: Int) {
        var idx = startIdx
        val item = timerHeap[idx]
        while (idx > 0) {
            val parentIdx = (idx - 1) ushr 1
            val parent = timerHeap[parentIdx]
            if (!timerLessThan(item, parent)) break
            timerHeap[idx] = parent
            parent.heapIndex = idx
            idx = parentIdx
        }
        timerHeap[idx] = item
        item.heapIndex = idx
    }

    private fun heapSiftDown(startIdx: Int) {
        var idx = startIdx
        val size = timerHeap.size
        val item = timerHeap[idx]
        val half = size ushr 1
        while (idx < half) {
            var childIdx = (idx shl 1) + 1
            var child = timerHeap[childIdx]
            val rightIdx = childIdx + 1
            if (rightIdx < size && timerLessThan(timerHeap[rightIdx], child)) {
                childIdx = rightIdx
                child = timerHeap[rightIdx]
            }
            if (!timerLessThan(child, item)) break
            timerHeap[idx] = child
            child.heapIndex = idx
            idx = childIdx
        }
        timerHeap[idx] = item
        item.heapIndex = idx
    }

    private fun updateTimerRef(entry: TimerEntry, ref: Boolean): KNodeTimerHandle {
        if (ref) {
            enqueueAndWake {
                val wasCounted = isRefKeepAlive(entry)
                entry.isRef = true
                val isCounted = isRefKeepAlive(entry)
                if (wasCounted != isCounted) {
                    activeRefTimersCount++
                }
            }
        } else {
            lock.withLock {
                val wasCounted = isRefKeepAlive(entry)
                entry.isRef = false
                val isCounted = isRefKeepAlive(entry)
                if (wasCounted != isCounted) {
                    activeRefTimersCount--
                }
            }
            signalWakeUp()
        }
        return entry
    }

    private fun refreshTimer(entry: TimerEntry): KNodeTimerHandle {
        val now = monotonicNanos()
        enqueueAndWake {
            if (!entry.isCancelled) {
                val wasCounted = isRefKeepAlive(entry)
                entry.deadlineNanos = now + entry.delayMs * 1_000_000L
                entry.sequence = nextTimerSeq++
                entry.active = true
                heapUpdate(entry)
                val isCounted = isRefKeepAlive(entry)
                if (wasCounted != isCounted) {
                    activeRefTimersCount++
                }
            }
        }
        return entry
    }

    private fun cancelTimer(entry: TimerEntry) {
        lock.withLock {
            val wasCounted = isRefKeepAlive(entry)
            entry.isCancelled = true
            entry.active = false
            heapRemove(entry)
            if (wasCounted) {
                activeRefTimersCount--
            }
        }
        signalWakeUp()
    }

    private fun updateImmediateRef(entry: ImmediateEntry, ref: Boolean): KNodeImmediateHandle {
        if (ref) {
            enqueueAndWake {
                entry.isRef = true
            }
        } else {
            lock.withLock {
                entry.isRef = false
            }
            signalWakeUp()
        }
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
        if (sleeping.compareAndSet(true, false)) {
            waitSignal.signal()
        }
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
        val default: KNodeEventLoop = KNodeEventLoop(autoPump = true)

        fun currentOrNull(): KNodeEventLoop? = KNodeLoopPlatformSupport.currentLoop()

        fun current(): KNodeEventLoop = currentOrNull() ?: default

        fun setCurrent(loop: KNodeEventLoop?): KNodeEventLoop? {
            val previous = KNodeLoopPlatformSupport.currentLoop()
            KNodeLoopPlatformSupport.setCurrentLoop(loop)
            return previous
        }

        fun createDefaultHook(): KNodeEventLoopHook = KNodeLoopPlatformSupport.createDefaultHook()
    }
}
