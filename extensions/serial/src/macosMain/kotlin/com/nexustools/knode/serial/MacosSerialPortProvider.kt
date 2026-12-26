@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.serial

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.system.io.KNodeIoDispatcher
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.set
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import platform.posix.B9600
import platform.posix.CLOCAL
import platform.posix.CREAD
import platform.posix.CS5
import platform.posix.CS6
import platform.posix.CS7
import platform.posix.CS8
import platform.posix.CSIZE
import platform.posix.CSTOPB
import platform.posix.EACCES
import platform.posix.EAGAIN
import platform.posix.ECHO
import platform.posix.EINTR
import platform.posix.ENOENT
import platform.posix.EPERM
import platform.posix.F_SETFL
import platform.posix.ICANON
import platform.posix.ICRNL
import platform.posix.IEXTEN
import platform.posix.IGNBRK
import platform.posix.INLCR
import platform.posix.ISIG
import platform.posix.ISTRIP
import platform.posix.IXANY
import platform.posix.IXOFF
import platform.posix.IXON
import platform.posix.OPOST
import platform.posix.O_NOCTTY
import platform.posix.O_NONBLOCK
import platform.posix.O_RDWR
import platform.posix.PARENB
import platform.posix.PARODD
import platform.posix.POLLIN
import platform.posix.TCIOFLUSH
import platform.posix.TCSANOW
import platform.posix.VMIN
import platform.posix.VTIME
import platform.posix.cfsetispeed
import platform.posix.cfsetospeed
import platform.posix.close
import platform.posix.closedir
import platform.posix.errno
import platform.posix.fcntl
import platform.posix.ioctl
import platform.posix.open
import platform.posix.opendir
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.read
import platform.posix.readdir
import platform.posix.tcflush
import platform.posix.tcgetattr
import platform.posix.tcsetattr
import platform.posix.termios
import platform.posix.write

/**
 * macOS (`macosArm64` / `macosX64`) [SerialPortProvider] enumerating `/dev/cu.*` callout devices
 * and driving POSIX `termios` + Darwin `IOSSIOSPEED` / `TIOCMBIS` / `TIOCMBIC`.
 */
internal class MacosSerialPortProvider : SerialPortProvider {
    override val backendId: String = "macos-termios"
    override val isSupported: Boolean = true

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override suspend fun listPorts(): List<SerialPortInfo> = KNodeIoDispatcher.shared.run {
        val out = ArrayList<SerialPortInfo>()
        val dir = opendir("/dev") ?: return@run out
        try {
            while (true) {
                val entry = readdir(dir) ?: break
                val name = entry.pointed.d_name.toKString()
                if (!name.startsWith("cu.")) continue
                val path = "/dev/$name"
                out.add(SerialPortInfo(path = path, id = name, displayName = name.removePrefix("cu.")))
            }
        } finally {
            closedir(dir)
        }
        out.sortedBy { it.path }
    }

    override suspend fun open(pathOrId: String, config: SerialConfig): SerialPortHandle {
        config.validate()
        val devPath = if (pathOrId.startsWith("/")) pathOrId else "/dev/$pathOrId"
        return KNodeIoDispatcher.shared.run {
            val fd = open(devPath, O_RDWR or O_NOCTTY or O_NONBLOCK)
            if (fd < 0) {
                val err = errno
                val code = when (err) {
                    ENOENT -> SerialException.NOT_FOUND_ERROR
                    EACCES, EPERM -> SerialException.SECURITY_ERROR
                    else -> SerialException.NETWORK_ERROR
                }
                throw SerialException(code, "Failed to open serial port '$devPath' (errno=$err).")
            }

            try {
                fcntl(fd, F_SETFL, O_NONBLOCK)
                memScoped {
                    val tio = alloc<termios>()
                    if (tcgetattr(fd, tio.ptr) != 0) {
                        throw SerialException(SerialException.NETWORK_ERROR, "tcgetattr failed on '$devPath' (errno=$errno).")
                    }
                    val baseSpeed = if (config.baudRate <= 230400) config.baudRate.toULong() else B9600.toULong()
                    cfsetispeed(tio.ptr, baseSpeed)
                    cfsetospeed(tio.ptr, baseSpeed)

                    tio.c_iflag = tio.c_iflag and (IGNBRK or INLCR or ICRNL or ISTRIP or IXON or IXOFF or IXANY).inv().toULong()
                    tio.c_oflag = tio.c_oflag and OPOST.inv().toULong()
                    tio.c_lflag = tio.c_lflag and (ECHO or ICANON or ISIG or IEXTEN).inv().toULong()

                    var cflag = tio.c_cflag
                    cflag = cflag and CSIZE.inv().toULong()
                    cflag = cflag or when (config.dataBits) {
                        5 -> CS5.toULong()
                        6 -> CS6.toULong()
                        7 -> CS7.toULong()
                        else -> CS8.toULong()
                    }
                    cflag = cflag and (PARENB or PARODD or CSTOPB).inv().toULong()
                    cflag = cflag or when (config.parity) {
                        SerialParity.NONE -> 0uL
                        SerialParity.ODD -> (PARENB or PARODD).toULong()
                        SerialParity.EVEN -> PARENB.toULong()
                        SerialParity.MARK, SerialParity.SPACE ->
                            throw SerialException(SerialException.NOT_SUPPORTED_ERROR, "Parity ${config.parity} is not supported by macOS termios.")
                    }
                    if (config.stopBits == 2) {
                        cflag = cflag or CSTOPB.toULong()
                    }
                    cflag = cflag or (CLOCAL or CREAD).toULong()
                    tio.c_cflag = cflag
                    tio.c_cc[VMIN] = 0u
                    tio.c_cc[VTIME] = 1u

                    if (tcsetattr(fd, TCSANOW, tio.ptr) != 0) {
                        throw SerialException(SerialException.NETWORK_ERROR, "tcsetattr failed on '$devPath' (errno=$errno).")
                    }
                    if (config.baudRate > 230400) {
                        val speedVar = alloc<IntVar>()
                        speedVar.value = config.baudRate
                        if (ioctl(fd, IOSSIOSPEED, speedVar.ptr) != 0) {
                            throw SerialException(SerialException.TYPE_ERROR, "IOSSIOSPEED(${config.baudRate}) failed (errno=$errno).")
                        }
                    }
                    tcflush(fd, TCIOFLUSH)
                }
            } catch (e: Throwable) {
                close(fd)
                throw e
            }

            MacosSerialPortHandle(devPath, config, fd, ioScope)
        }
    }

    private class MacosSerialPortHandle(
        override val portId: String,
        override val config: SerialConfig,
        private val fd: Int,
        private val scope: CoroutineScope
    ) : SerialPortHandle {
        private val lock = KNodePlatformLock()
        private var closed: Boolean = false

        override val isOpen: Boolean
            get() = lock.withLock { !closed }

        override fun read(maxBytes: Int): KNodePromise<ByteArray> {
            val loop = KNodeEventLoop.currentOrNull()
            if (maxBytes <= 0) {
                return KNodePromise.reject(SerialException(SerialException.TYPE_ERROR, "maxBytes must be > 0."), loop)
            }
            return KNodePromise.async(scope, loop) {
                KNodeIoDispatcher.shared.run {
                    val activeFd = requireOpenFd()
                    memScoped {
                        val pfd = alloc<pollfd>()
                        pfd.fd = activeFd
                        pfd.events = POLLIN.convert()
                        pfd.revents = 0
                        if (poll(pfd.ptr, 1u, 50) <= 0) return@run ByteArray(0)
                        val buf = ByteArray(maxBytes)
                        val n = buf.usePinned { pinned ->
                            read(activeFd, pinned.addressOf(0), maxBytes.convert()).toInt()
                        }
                        if (n < 0) {
                            val err = errno
                            if (err == EAGAIN || err == EINTR) ByteArray(0)
                            else throw SerialException(SerialException.NETWORK_ERROR, "Serial read failed (errno=$err).")
                        } else {
                            buf.copyOf(n)
                        }
                    }
                }
            }
        }

        override fun write(data: ByteArray): KNodePromise<Int> {
            val loop = KNodeEventLoop.currentOrNull()
            return KNodePromise.async(scope, loop) {
                if (data.isEmpty()) return@async 0
                KNodeIoDispatcher.shared.run {
                    val activeFd = requireOpenFd()
                    var offset = 0
                    data.usePinned { pinned ->
                        while (offset < data.size) {
                            val n = write(activeFd, pinned.addressOf(offset), (data.size - offset).convert()).toInt()
                            if (n < 0) {
                                val err = errno
                                if (err == EINTR || err == EAGAIN) continue
                                throw SerialException(SerialException.NETWORK_ERROR, "Serial write failed (errno=$err).")
                            }
                            offset += n
                        }
                    }
                    offset
                }
            }
        }

        override fun setDtr(enabled: Boolean): KNodePromise<Unit> {
            val loop = KNodeEventLoop.currentOrNull()
            return KNodePromise.async(scope, loop) { setModemBit(TIOCM_DTR, enabled) }
        }

        override fun setRts(enabled: Boolean): KNodePromise<Unit> {
            val loop = KNodeEventLoop.currentOrNull()
            return KNodePromise.async(scope, loop) { setModemBit(TIOCM_RTS, enabled) }
        }

        override fun close(): KNodePromise<Unit> {
            val loop = KNodeEventLoop.currentOrNull()
            return KNodePromise.async(scope, loop) {
                val shouldClose = lock.withLock {
                    if (closed) false else {
                        closed = true
                        true
                    }
                }
                if (shouldClose) {
                    KNodeIoDispatcher.shared.run { close(fd) }
                }
            }
        }

        private suspend fun setModemBit(bit: Int, enabled: Boolean) {
            KNodeIoDispatcher.shared.run {
                val activeFd = requireOpenFd()
                memScoped {
                    val bitVar = alloc<IntVar>()
                    bitVar.value = bit
                    val req = if (enabled) TIOCMBIS else TIOCMBIC
                    if (ioctl(activeFd, req, bitVar.ptr) != 0) {
                        throw SerialException(SerialException.NETWORK_ERROR, "ioctl modem bit failed (errno=$errno).")
                    }
                }
            }
        }

        private fun requireOpenFd(): Int = lock.withLock {
            if (closed) throw SerialException(SerialException.INVALID_STATE_ERROR, "Serial port '$portId' is closed.")
            fd
        }
    }

    private companion object {
        const val IOSSIOSPEED: ULong = 0x80045402uL
        const val TIOCMBIS: ULong = 0x8004746CuL
        const val TIOCMBIC: ULong = 0x8004746BuL
        const val TIOCM_DTR: Int = 0x0002
        const val TIOCM_RTS: Int = 0x0004
    }
}

internal actual fun createPlatformSerialPortProvider(): SerialPortProvider = MacosSerialPortProvider()
