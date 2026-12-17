@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.apple

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.system.loop.KNodeSystemEventLoopDriver
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import platform.Foundation.NSDate
import platform.Foundation.timeIntervalSince1970
import platform.darwin.DISPATCH_SOURCE_TYPE_TIMER
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.NSEC_PER_MSEC
import platform.darwin.dispatch_queue_create
import platform.darwin.dispatch_queue_t
import platform.darwin.dispatch_resume
import platform.darwin.dispatch_source_cancel
import platform.darwin.dispatch_source_create
import platform.darwin.dispatch_source_set_event_handler
import platform.darwin.dispatch_source_set_timer
import platform.darwin.dispatch_source_t
import platform.darwin.dispatch_time
import platform.posix.RTLD_DEFAULT
import platform.posix._CLOCK_UPTIME_RAW
import platform.posix.clock_gettime_nsec_np
import platform.posix.dlsym

/**
 * Darwin GCD `dispatch_source` + `mach_absolute_time` implementation of [com.nexustools.knode.loop.KNodeEventLoopHook].
 */
open class AppleEventLoopHook(
    override val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    queueLabel: String = "com.nexustools.knode.apple.eventloop"
) : KNodeSystemEventLoopDriver(defaultDispatcher = defaultDispatcher) {
    private val gcdLock = KNodePlatformLock()
    private val dispatchQueue: dispatch_queue_t = dispatch_queue_create(queueLabel, null)
    private val activeTimers = LinkedHashSet<dispatch_source_t>()
    private var closedFlag: Boolean = false

    private val machAbsoluteTimeFn: CPointer<CFunction<() -> ULong>>? =
        dlsym(RTLD_DEFAULT, "mach_absolute_time")?.reinterpret()

    private val timebaseNumer: ULong
    private val timebaseDenom: ULong

    init {
        var numer = 1uL
        var denom = 1uL
        val timebaseFn = dlsym(RTLD_DEFAULT, "mach_timebase_info")
            ?.reinterpret<CFunction<(CPointer<UIntVar>) -> Int>>()
        if (timebaseFn != null) {
            memScoped {
                val info = allocArray<UIntVar>(2)
                info[0] = 0u
                info[1] = 0u
                if (timebaseFn(info) == 0 && info[1] != 0u) {
                    numer = info[0].toULong()
                    denom = info[1].toULong()
                }
            }
        }
        timebaseNumer = numer
        timebaseDenom = denom
    }

    override fun currentTimeMillis(): Long =
        (NSDate().timeIntervalSince1970 * 1000.0).toLong()

    override fun monotonicNanos(): Long {
        val machFn = machAbsoluteTimeFn
        if (machFn != null) {
            val ticks = machFn.invoke()
            val nanos = if (timebaseNumer == timebaseDenom) {
                ticks
            } else {
                (ticks / timebaseDenom) * timebaseNumer + ((ticks % timebaseDenom) * timebaseNumer) / timebaseDenom
            }
            return nanos.toLong()
        }
        return clock_gettime_nsec_np(_CLOCK_UPTIME_RAW).toLong()
    }

    override fun wakeUp() {
        super.wakeUp()
    }

    fun scheduleTimer(delayMs: Long, action: () -> Unit): KNodeDisposable? {
        val timer = scheduleDispatchTimer(delayMs, action) ?: return null
        return object : KNodeDisposable {
            private var disposed = false
            override val isDisposed: Boolean
                get() = gcdLock.withLock { disposed }

            override fun dispose() {
                val shouldCancel = gcdLock.withLock {
                    if (disposed) false
                    else {
                        disposed = true
                        true
                    }
                }
                if (shouldCancel) {
                    cancelDispatchTimer(timer)
                }
            }
        }
    }

    private fun scheduleDispatchTimer(delayMs: Long, action: () -> Unit): dispatch_source_t {
        if (gcdLock.withLock { closedFlag }) return null
        val timer = dispatch_source_create(DISPATCH_SOURCE_TYPE_TIMER, 0uL, 0uL, dispatchQueue)
            ?: return null
        val cancelledWhileCreating = gcdLock.withLock {
            if (closedFlag) {
                dispatch_source_set_event_handler(timer) {}
                dispatch_resume(timer)
                dispatch_source_cancel(timer)
                true
            } else {
                activeTimers.add(timer)
                false
            }
        }
        if (cancelledWhileCreating) return null
        val cleanDelayNs = delayMs.coerceAtLeast(0L) * NSEC_PER_MSEC.toLong()
        dispatch_source_set_timer(
            source = timer,
            start = dispatch_time(DISPATCH_TIME_NOW, cleanDelayNs),
            interval = ULong.MAX_VALUE,
            leeway = NSEC_PER_MSEC
        )
        dispatch_source_set_event_handler(timer) {
            val shouldRun = gcdLock.withLock {
                if (closedFlag) false else activeTimers.remove(timer)
            }
            dispatch_source_cancel(timer)
            if (shouldRun) {
                action()
                wakeUp()
            }
        }
        dispatch_resume(timer)
        return timer
    }

    private fun cancelDispatchTimer(timer: dispatch_source_t) {
        if (timer == null) return
        gcdLock.withLock { activeTimers.remove(timer) }
        dispatch_source_cancel(timer)
    }

    fun close() {
        val timers = gcdLock.withLock {
            if (closedFlag) {
                null
            } else {
                closedFlag = true
                val copy = activeTimers.toList()
                activeTimers.clear()
                copy
            }
        } ?: return
        for (timer in timers) {
            dispatch_source_cancel(timer)
        }
    }
}
