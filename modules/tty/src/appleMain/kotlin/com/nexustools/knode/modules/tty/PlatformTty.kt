@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlin.concurrent.atomics.ExperimentalAtomicApi::class
)

package com.nexustools.knode.modules.tty

import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.modules.tty.posixtty.knode_tty_sigwinch_install
import com.nexustools.knode.modules.tty.posixtty.knode_tty_sigwinch_uninstall
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.KNodeProcess
import com.nexustools.knode.runtime.knodeBlockingIoDispatcher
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import platform.posix.EAGAIN
import platform.posix.EBADF
import platform.posix.ECHO
import platform.posix.EINTR
import platform.posix.EIO
import platform.posix.ENOTTY
import platform.posix.EWOULDBLOCK
import platform.posix.FD_CLOEXEC
import platform.posix.F_GETFD
import platform.posix.F_GETFL
import platform.posix.F_SETFD
import platform.posix.F_SETFL
import platform.posix.ICANON
import platform.posix.ICRNL
import platform.posix.ISIG
import platform.posix.IXON
import platform.posix.OPOST
import platform.posix.O_NONBLOCK
import platform.posix.POLLERR
import platform.posix.POLLHUP
import platform.posix.POLLIN
import platform.posix.POLLNVAL
import platform.posix.TCSANOW
import platform.posix.TIOCGWINSZ
import platform.posix.close
import platform.posix.fcntl
import platform.posix.ioctl
import platform.posix.pipe
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.posix_errno
import platform.posix.read
import platform.posix.strerror
import platform.posix.tcgetattr
import platform.posix.tcsetattr
import platform.posix.termios
import platform.posix.winsize
import platform.posix.write
import kotlin.concurrent.atomics.AtomicBoolean

internal actual object PlatformTty {
    actual fun isatty(fd: Int): Boolean =
        fd >= 0 && platform.posix.isatty(fd) != 0

    actual fun getWindowSize(fd: Int): Pair<Int, Int> {
        memScoped {
            val ws = alloc<winsize>()
            if (ioctl(fd, TIOCGWINSZ.convert(), ws.ptr) == 0 && ws.ws_col.toInt() > 0 && ws.ws_row.toInt() > 0) {
                return ws.ws_col.toInt() to ws.ws_row.toInt()
            }
        }
        val cols = KNodeProcess.env["COLUMNS"]?.toIntOrNull()?.takeIf { it > 0 } ?: 80
        val rows = KNodeProcess.env["LINES"]?.toIntOrNull()?.takeIf { it > 0 } ?: 24
        return cols to rows
    }

    actual fun setRawMode(fd: Int, mode: Boolean) {
        if (!isatty(fd)) {
            throw KNodeSystemException(code = "ENOTTY", errno = -ENOTTY, syscall = "tcgetattr", message = "ENOTTY: not a tty fd=$fd")
        }
        memScoped {
            val tio = alloc<termios>()
            if (tcgetattr(fd, tio.ptr) != 0) {
                throw systemException("tcgetattr")
            }
            if (mode) {
                tio.c_iflag = tio.c_iflag and (IXON or ICRNL).inv().toULong()
                tio.c_oflag = tio.c_oflag and OPOST.inv().toULong()
                tio.c_lflag = tio.c_lflag and (ECHO or ICANON or ISIG).inv().toULong()
            } else {
                tio.c_iflag = tio.c_iflag or (IXON or ICRNL).toULong()
                tio.c_oflag = tio.c_oflag or OPOST.toULong()
                tio.c_lflag = tio.c_lflag or (ECHO or ICANON or ISIG).toULong()
            }
            if (tcsetattr(fd, TCSANOW, tio.ptr) != 0) {
                throw systemException("tcsetattr")
            }
        }
    }

    actual fun writeToFd(fd: Int, data: ByteArray) {
        if (data.isEmpty()) return
        var off = 0
        data.usePinned { pinned ->
            while (off < data.size) {
                val n = write(fd, pinned.addressOf(off), (data.size - off).convert()).toInt()
                if (n < 0) {
                    if (posix_errno() == EINTR) continue
                    throw systemException("write")
                }
                if (n == 0) {
                    throw KNodeSystemException(code = "EIO", errno = -EIO, syscall = "write", message = "write returned 0 bytes")
                }
                off += n
            }
        }
    }

    actual fun startReadFd(fd: Int, onChunk: (ByteArray?) -> Unit): KNodeDisposable? {
        if (fd < 0) return null
        val (wakeReadFd, wakeWriteFd) = createNonBlockingPipe()
        val cancelled = AtomicBoolean(false)
        val pipeLock = KNodePlatformLock()
        var loopFinished = false
        var pipesClosed = false

        ttyScope.launch {
            val buf = ByteArray(4096)
            try {
                memScoped {
                    val pfds = allocArray<pollfd>(2)
                    while (!cancelled.load()) {
                        pfds[0].fd = fd
                        pfds[0].events = POLLIN.toShort()
                        pfds[0].revents = 0
                        pfds[1].fd = wakeReadFd
                        pfds[1].events = POLLIN.toShort()
                        pfds[1].revents = 0

                        val rc = poll(pfds, 2u, -1)
                        if (rc < 0) {
                            if (posix_errno() == EINTR) continue
                            onChunk(null)
                            break
                        }
                        if (cancelled.load() || (pfds[1].revents.toInt() and (POLLIN or POLLHUP or POLLERR)) != 0) {
                            break
                        }
                        val rev = pfds[0].revents.toInt()
                        if ((rev and POLLIN) != 0) {
                            val n = buf.usePinned { pinned ->
                                read(fd, pinned.addressOf(0), buf.size.convert()).toInt()
                            }
                            if (n < 0) {
                                val err = posix_errno()
                                if (err == EINTR || err == EAGAIN || err == EWOULDBLOCK) continue
                                onChunk(null)
                                break
                            }
                            if (n == 0) {
                                onChunk(null)
                                break
                            }
                            onChunk(buf.copyOf(n))
                        } else if ((rev and (POLLHUP or POLLERR or POLLNVAL)) != 0) {
                            onChunk(null)
                            break
                        }
                    }
                }
            } finally {
                pipeLock.withLock {
                    loopFinished = true
                    if (!pipesClosed) {
                        pipesClosed = true
                        close(wakeReadFd)
                        close(wakeWriteFd)
                    }
                }
            }
        }

        return object : KNodeDisposable {
            override val isDisposed: Boolean
                get() = cancelled.load()

            override fun dispose() {
                if (!cancelled.compareAndSet(expectedValue = false, newValue = true)) return
                pipeLock.withLock {
                    if (!pipesClosed && !loopFinished) {
                        signalWakePipe(wakeWriteFd)
                    }
                }
            }
        }
    }

    actual fun startWatchResize(fd: Int, onResize: () -> Unit): KNodeDisposable? =
        AppleSigwinchMonitor.register(onResize)

    private val ttyScope by lazy { CoroutineScope(SupervisorJob() + knodeBlockingIoDispatcher) }

    private fun createNonBlockingPipe(): Pair<Int, Int> = memScoped {
            val fds = allocArray<IntVar>(2)
            if (pipe(fds) != 0) {
                throw systemException("pipe")
            }
            val readFd = fds[0]
            val writeFd = fds[1]
            configurePipeEnd(readFd)
            configurePipeEnd(writeFd)
            readFd to writeFd
        }

        private fun configurePipeEnd(fd: Int) {
            val fdFlags = fcntl(fd, F_GETFD, 0)
            if (fdFlags >= 0) {
                fcntl(fd, F_SETFD, fdFlags or FD_CLOEXEC)
            }
            val flFlags = fcntl(fd, F_GETFL, 0)
            if (flFlags >= 0) {
                fcntl(fd, F_SETFL, flFlags or O_NONBLOCK)
            }
        }

        private fun signalWakePipe(writeFd: Int) {
            memScoped {
                val b = alloc<ByteVar>()
                b.value = 1
                write(writeFd, b.ptr, 1u)
            }
        }

        private fun systemException(syscall: String): KNodeSystemException {
            val err = posix_errno()
            val code = when (err) {
                EBADF -> "EBADF"
                ENOTTY -> "ENOTTY"
                EAGAIN -> "EAGAIN"
                EIO -> "EIO"
                else -> "ERRNO_$err"
            }
            return KNodeSystemException(
                code = code,
                errno = -err,
                syscall = syscall,
                message = "$code: $syscall (${strerror(err)?.toKString() ?: err})"
            )
        }

        private object AppleSigwinchMonitor {
            private val lock = KNodePlatformLock()
            private val listeners = mutableListOf<() -> Unit>()
            private var sigReadFd = -1
            private var sigWriteFd = -1
            private var wakeReadFd = -1
            private var wakeWriteFd = -1
            private var running = false
            private var generation = 0L
            private var pipesClosed = true

            fun register(onResize: () -> Unit): KNodeDisposable {
                val disposed = AtomicBoolean(false)
                lock.withLock {
                    listeners.add(onResize)
                    if (!running) {
                        startLocked()
                    }
                }
                return object : KNodeDisposable {
                    override val isDisposed: Boolean
                        get() = disposed.load()

                    override fun dispose() {
                        if (!disposed.compareAndSet(expectedValue = false, newValue = true)) return
                        lock.withLock {
                            listeners.remove(onResize)
                            if (listeners.isEmpty() && running) {
                                stopLocked()
                            }
                        }
                    }
                }
            }

            private fun startLocked() {
                val (sRead, sWrite) = createNonBlockingPipe()
                val (wRead, wWrite) = createNonBlockingPipe()
                if (knode_tty_sigwinch_install(sWrite) != 0) {
                    close(sRead)
                    close(sWrite)
                    close(wRead)
                    close(wWrite)
                    return
                }
                sigReadFd = sRead
                sigWriteFd = sWrite
                wakeReadFd = wRead
                wakeWriteFd = wWrite
                pipesClosed = false
                running = true
                val myGen = ++generation

                ttyScope.launch {
                    val drainBuf = ByteArray(64)
                    try {
                        memScoped {
                            val pfds = allocArray<pollfd>(2)
                            while (lock.withLock { running && generation == myGen }) {
                                pfds[0].fd = sRead
                                pfds[0].events = POLLIN.toShort()
                                pfds[0].revents = 0
                                pfds[1].fd = wRead
                                pfds[1].events = POLLIN.toShort()
                                pfds[1].revents = 0

                                val rc = poll(pfds, 2u, -1)
                                if (rc < 0) {
                                    if (posix_errno() == EINTR) continue
                                    break
                                }
                                if ((pfds[1].revents.toInt() and (POLLIN or POLLHUP or POLLERR)) != 0) {
                                    break
                                }
                                if ((pfds[0].revents.toInt() and POLLIN) != 0) {
                                    drainFd(sRead, drainBuf)
                                    val snapshot = lock.withLock {
                                        if (running && generation == myGen) listeners.toList() else emptyList()
                                    }
                                    for (cb in snapshot) cb()
                                }
                            }
                        }
                    } finally {
                        lock.withLock {
                            if (generation == myGen) {
                                running = false
                                knode_tty_sigwinch_uninstall()
                                sigReadFd = -1
                                sigWriteFd = -1
                                wakeReadFd = -1
                                wakeWriteFd = -1
                                pipesClosed = true
                            }
                            close(sRead)
                            close(sWrite)
                            close(wRead)
                            close(wWrite)
                        }
                    }
                }
            }

            private fun stopLocked() {
                running = false
                knode_tty_sigwinch_uninstall()
                if (!pipesClosed && wakeWriteFd >= 0) {
                    signalWakePipe(wakeWriteFd)
                }
            }

            private fun drainFd(fd: Int, buf: ByteArray) {
                buf.usePinned { pinned ->
                    while (true) {
                        val n = read(fd, pinned.addressOf(0), buf.size.convert()).toInt()
                        if (n <= 0) {
                            if (n < 0 && posix_errno() == EINTR) continue
                            break
                        }
                    }
                }
            }
        }
}
