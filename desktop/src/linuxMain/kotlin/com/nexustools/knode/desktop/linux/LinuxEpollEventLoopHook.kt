@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.desktop.linux

import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.system.loop.KNodeSystemEventLoopDriver
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import platform.linux.EFD_CLOEXEC
import platform.linux.EFD_NONBLOCK
import platform.linux.EPOLLIN
import platform.linux.EPOLL_CLOEXEC
import platform.linux.EPOLL_CTL_ADD
import platform.linux.EPOLL_CTL_DEL
import platform.linux.TFD_CLOEXEC
import platform.linux.TFD_NONBLOCK
import platform.linux.epoll_create1
import platform.linux.epoll_ctl
import platform.linux.epoll_event
import platform.linux.epoll_wait
import platform.linux.eventfd
import platform.linux.eventfd_read
import platform.linux.eventfd_write
import platform.linux.timerfd_create
import platform.linux.timerfd_settime
import platform.posix.CLOCK_MONOTONIC
import platform.posix.CLOCK_REALTIME
import platform.posix.EAGAIN
import platform.posix.EINTR
import platform.posix.EWOULDBLOCK
import platform.posix.clock_gettime
import platform.posix.close as posixClose
import platform.posix.itimerspec
import platform.posix.posix_errno
import platform.posix.read as posixRead
import platform.posix.timespec

/**
 * Linux `epoll_create1` + `eventfd` + `timerfd` implementation of
 * [com.nexustools.knode.loop.KNodeEventLoopHook].
 */
open class LinuxEpollEventLoopHook(
    override val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default
) : KNodeSystemEventLoopDriver(defaultDispatcher = defaultDispatcher) {
    private val fdLock = KNodePlatformLock()
    private val registeredHandlers = LinkedHashMap<Int, (UInt) -> Unit>()
    private var closedFlag: Boolean = false

    val epollFd: Int = epoll_create1(EPOLL_CLOEXEC).also { fd ->
        if (fd < 0) throw PosixErrnoTranslator.toSystemException("epoll_create1")
    }

    val wakeEventFd: Int = eventfd(0.convert(), EFD_NONBLOCK or EFD_CLOEXEC).also { fd ->
        if (fd < 0) {
            posixClose(epollFd)
            throw PosixErrnoTranslator.toSystemException("eventfd")
        }
    }

    val timerFd: Int = timerfd_create(CLOCK_MONOTONIC, TFD_NONBLOCK or TFD_CLOEXEC).also { fd ->
        if (fd < 0) {
            posixClose(wakeEventFd)
            posixClose(epollFd)
            throw PosixErrnoTranslator.toSystemException("timerfd_create")
        }
    }

    init {
        addFdInternal(wakeEventFd, EPOLLIN) {
            drainEventFd()
        }
        addFdInternal(timerFd, EPOLLIN) {
            drainTimerFd()
        }
    }

    val isClosed: Boolean
        get() = fdLock.withLock { closedFlag }

    override fun currentTimeMillis(): Long {
        return memScoped {
            val ts = alloc<timespec>()
            if (clock_gettime(CLOCK_REALTIME, ts.ptr) != 0) {
                throw PosixErrnoTranslator.toSystemException("clock_gettime")
            }
            ts.tv_sec * 1000L + ts.tv_nsec / 1_000_000L
        }
    }

    override fun monotonicNanos(): Long {
        return memScoped {
            val ts = alloc<timespec>()
            if (clock_gettime(CLOCK_MONOTONIC, ts.ptr) != 0) {
                throw PosixErrnoTranslator.toSystemException("clock_gettime")
            }
            ts.tv_sec * 1_000_000_000L + ts.tv_nsec
        }
    }

    override fun wakeUp() {
        val activeWakeFd = fdLock.withLock { if (closedFlag) -1 else wakeEventFd }
        if (activeWakeFd >= 0) {
            eventfd_write(activeWakeFd, 1uL)
        }
        super.wakeUp()
    }

    fun armTimer(delayMs: Long, intervalMs: Long = 0L) {
        if (fdLock.withLock { closedFlag }) return
        val cleanDelay = delayMs.coerceAtLeast(0L)
        val effectiveDelayMs = if (cleanDelay == 0L) 1L else cleanDelay
        memScoped {
            val spec = alloc<itimerspec>()
            spec.it_value.tv_sec = effectiveDelayMs / 1000L
            spec.it_value.tv_nsec = (effectiveDelayMs % 1000L) * 1_000_000L
            if (intervalMs > 0L) {
                spec.it_interval.tv_sec = intervalMs / 1000L
                spec.it_interval.tv_nsec = (intervalMs % 1000L) * 1_000_000L
            } else {
                spec.it_interval.tv_sec = 0L
                spec.it_interval.tv_nsec = 0L
            }
            if (timerfd_settime(timerFd, 0, spec.ptr, null) != 0) {
                throw PosixErrnoTranslator.toSystemException("timerfd_settime")
            }
        }
    }

    fun disarmTimer() {
        if (fdLock.withLock { closedFlag }) return
        memScoped {
            val spec = alloc<itimerspec>()
            spec.it_value.tv_sec = 0L
            spec.it_value.tv_nsec = 0L
            spec.it_interval.tv_sec = 0L
            spec.it_interval.tv_nsec = 0L
            if (timerfd_settime(timerFd, 0, spec.ptr, null) != 0) {
                throw PosixErrnoTranslator.toSystemException("timerfd_settime")
            }
        }
    }

    fun registerFd(fd: Int, events: UInt = EPOLLIN, onReady: (UInt) -> Unit) {
        if (fd < 0) {
            throw PosixErrnoTranslator.toSystemException("epoll_ctl", platform.posix.EBADF)
        }
        addFdInternal(fd, events, onReady)
    }

    fun unregisterFd(fd: Int) {
        val existed = fdLock.withLock {
            registeredHandlers.remove(fd) != null
        }
        if (existed && !isClosed) {
            epoll_ctl(epollFd, EPOLL_CTL_DEL, fd, null)
        }
    }

    fun pollOnce(timeoutMs: Int = 0, maxEvents: Int = 64): Int {
        if (isClosed) return 0
        val count = maxEvents.coerceIn(1, 512)
        return memScoped {
            val events = allocArray<epoll_event>(count)
            val ready = epoll_wait(epollFd, events, count, timeoutMs)
            if (ready < 0) {
                val err = posix_errno()
                if (err == EINTR) return@memScoped 0
                throw PosixErrnoTranslator.toSystemException("epoll_wait", err)
            }
            for (i in 0 until ready) {
                val ev = events[i]
                val fd = ev.data.fd
                val mask = ev.events
                val handler = fdLock.withLock { registeredHandlers[fd] }
                handler?.invoke(mask)
            }
            ready
        }
    }

    fun close() {
        val shouldClose = fdLock.withLock {
            if (closedFlag) false
            else {
                closedFlag = true
                registeredHandlers.clear()
                true
            }
        }
        if (shouldClose) {
            posixClose(timerFd)
            posixClose(wakeEventFd)
            posixClose(epollFd)
        }
    }

    private fun addFdInternal(fd: Int, events: UInt, onReady: (UInt) -> Unit) {
        fdLock.withLock {
            if (closedFlag) {
                throw PosixErrnoTranslator.toSystemException("epoll_ctl", platform.posix.EBADF)
            }
            memScoped {
                val ev = alloc<epoll_event>()
                ev.events = events
                ev.data.fd = fd
                if (epoll_ctl(epollFd, EPOLL_CTL_ADD, fd, ev.ptr) != 0) {
                    throw PosixErrnoTranslator.toSystemException("epoll_ctl")
                }
            }
            registeredHandlers[fd] = onReady
        }
    }

    private fun drainEventFd() {
        memScoped {
            val valueVar = alloc<ULongVar>()
            while (true) {
                val rc = eventfd_read(wakeEventFd, valueVar.ptr)
                if (rc == 0) continue
                val err = posix_errno()
                if (err == EAGAIN || err == EWOULDBLOCK) break
                if (err == EINTR) continue
                break
            }
        }
    }

    private fun drainTimerFd() {
        memScoped {
            val expirations = alloc<ULongVar>()
            while (true) {
                val n = posixRead(timerFd, expirations.ptr, 8uL)
                if (n > 0) continue
                val err = posix_errno()
                if (err == EAGAIN || err == EWOULDBLOCK) break
                if (err == EINTR) continue
                break
            }
        }
    }
}
