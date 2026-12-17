@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlin.concurrent.atomics.ExperimentalAtomicApi::class
)

package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.posix.EAGAIN
import platform.posix.EBADF
import platform.posix.ECONNRESET
import platform.posix.EINTR
import platform.posix.EPIPE
import platform.posix.EWOULDBLOCK
import platform.posix.FD_CLOEXEC
import platform.posix.F_GETFD
import platform.posix.F_GETFL
import platform.posix.F_SETFD
import platform.posix.F_SETFL
import platform.posix.O_NONBLOCK
import platform.posix.POLLERR
import platform.posix.POLLHUP
import platform.posix.POLLIN
import platform.posix.POLLNVAL
import platform.posix.SHUT_RDWR
import platform.posix.close
import platform.posix.fcntl
import platform.posix.getenv
import platform.posix.pipe
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.posix_errno
import platform.posix.read
import platform.posix.shutdown
import platform.posix.unsetenv
import platform.posix.write
import kotlin.concurrent.atomics.AtomicBoolean

internal class PosixChildProcessIpcTransport(
    private val fd: Int,
    private val onErrno: (String, Int) -> KNodeSystemException
) : ChildProcessIpcTransport {
    private val lock = KNodePlatformLock()
    private val closedFlag = AtomicBoolean(false)
    private var fdsClosed = false
    private var activeReaders = 0
    private val wakeReadFd: Int
    private var wakeWriteFd: Int

    init {
        val wakeFds = memScoped {
            val arr = allocArray<IntVar>(2)
            if (pipe(arr) != 0) {
                throw onErrno("pipe", posix_errno())
            }
            arr[0] to arr[1]
        }
        configureNonBlockingCloexec(wakeFds.first)
        configureNonBlockingCloexec(wakeFds.second)
        wakeReadFd = wakeFds.first
        wakeWriteFd = wakeFds.second
    }

    override fun writeAll(data: ByteArray): Boolean {
        if (data.isEmpty()) return !closedFlag.load()
        if (closedFlag.load()) return false
        var off = 0
        data.usePinned { pin ->
            while (off < data.size) {
                if (closedFlag.load()) return false
                val n = write(fd, pin.addressOf(off), (data.size - off).convert()).toInt()
                if (n < 0) {
                    val err = posix_errno()
                    if (err == EINTR) continue
                    if (err == EPIPE || err == ECONNRESET || err == EBADF || closedFlag.load()) {
                        return false
                    }
                    throw onErrno("write", err)
                }
                if (n == 0) return false
                off += n
            }
        }
        return true
    }

    override fun readChunk(maxBytes: Int): ByteArray? {
        val entered = lock.withLock {
            if (closedFlag.load() || fdsClosed) {
                false
            } else {
                activeReaders++
                true
            }
        }
        if (!entered) return null
        try {
            val buf = ByteArray(maxBytes.coerceAtLeast(1024))
            memScoped {
                val pfds = allocArray<pollfd>(2)
                while (!closedFlag.load()) {
                    pfds[0].fd = fd
                    pfds[0].events = POLLIN.toShort()
                    pfds[0].revents = 0
                    pfds[1].fd = wakeReadFd
                    pfds[1].events = POLLIN.toShort()
                    pfds[1].revents = 0

                    val rc = poll(pfds, 2u, -1)
                    if (rc < 0) {
                        val err = posix_errno()
                        if (err == EINTR) continue
                        if (closedFlag.load()) return null
                        throw onErrno("poll", err)
                    }
                    if ((pfds[1].revents.toInt() and (POLLIN or POLLHUP or POLLERR)) != 0 || closedFlag.load()) {
                        return null
                    }
                    val rev = pfds[0].revents.toInt()
                    if ((rev and POLLIN) != 0) {
                        val n = buf.usePinned { pin ->
                            read(fd, pin.addressOf(0), buf.size.convert()).toInt()
                        }
                        if (n == 0) return null
                        if (n < 0) {
                            val err = posix_errno()
                            if (err == EINTR || err == EAGAIN || err == EWOULDBLOCK) continue
                            if (closedFlag.load() || err == EPIPE || err == ECONNRESET || err == EBADF) return null
                            throw onErrno("read", err)
                        }
                        return buf.copyOf(n)
                    }
                    if ((rev and (POLLHUP or POLLERR or POLLNVAL)) != 0) {
                        return null
                    }
                }
            }
            return null
        } finally {
            lock.withLock {
                activeReaders--
                if (closedFlag.load() && activeReaders == 0 && !fdsClosed) {
                    closeAllLocked()
                }
            }
        }
    }

    override fun close() {
        if (!closedFlag.compareAndSet(false, true)) return
        lock.withLock {
            if (wakeWriteFd >= 0) {
                memScoped {
                    val b = alloc<ByteVar>()
                    b.value = 1
                    write(wakeWriteFd, b.ptr, 1u)
                }
                close(wakeWriteFd)
                wakeWriteFd = -1
            }
            shutdown(fd, SHUT_RDWR)
            if (activeReaders == 0 && !fdsClosed) {
                closeAllLocked()
            }
        }
    }

    private fun closeAllLocked() {
        if (fdsClosed) return
        fdsClosed = true
        close(fd)
        close(wakeReadFd)
        if (wakeWriteFd >= 0) {
            close(wakeWriteFd)
            wakeWriteFd = -1
        }
    }

    private fun configureNonBlockingCloexec(targetFd: Int) {
        fcntl(targetFd, F_SETFD, FD_CLOEXEC)
        val flags = fcntl(targetFd, F_GETFL, 0)
        if (flags >= 0) {
            fcntl(targetFd, F_SETFL, flags or O_NONBLOCK)
        }
    }

    companion object {
        fun openInherited(onErrno: (String, Int) -> KNodeSystemException): ChildProcessIpcTransport? {
            val raw = getenv("NODE_CHANNEL_FD")?.toKString()?.trim() ?: return null
            val fd = raw.toIntOrNull() ?: return null
            if (fd < 0 || fcntl(fd, F_GETFD, 0) == -1) return null
            fcntl(fd, F_SETFD, FD_CLOEXEC)
            unsetenv("NODE_CHANNEL_FD")
            return PosixChildProcessIpcTransport(fd, onErrno)
        }
    }
}
