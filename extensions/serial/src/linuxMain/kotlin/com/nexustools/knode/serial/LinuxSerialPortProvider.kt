@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.serial

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.system.io.KNodeIoDispatcher
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.set
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import platform.posix.B0
import platform.posix.B115200
import platform.posix.B1200
import platform.posix.B19200
import platform.posix.B230400
import platform.posix.B2400
import platform.posix.B300
import platform.posix.B38400
import platform.posix.B4800
import platform.posix.B57600
import platform.posix.B9600
import platform.posix.CLOCAL
import platform.posix.CREAD
import platform.posix.CRTSCTS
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
import platform.posix.TCSANOW
import platform.posix.VMIN
import platform.posix.VTIME
import platform.posix.cfsetispeed
import platform.posix.cfsetospeed
import platform.posix.close
import platform.posix.closedir
import platform.posix.errno
import platform.posix.fclose
import platform.posix.fcntl
import platform.posix.fgets
import platform.posix.fopen
import platform.posix.ioctl
import platform.posix.lstat
import platform.posix.open
import platform.posix.opendir
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.read
import platform.posix.readdir
import platform.posix.stat
import platform.posix.tcflush
import platform.posix.TCIOFLUSH
import platform.posix.tcgetattr
import platform.posix.tcsetattr
import platform.posix.termios
import platform.posix.write

/**
 * Linux (`linuxX64` & `linuxArm64`) [SerialPortProvider] enumerating `/sys/class/tty` and
 * `/dev/ttyUSB*` / `/dev/ttyACM*` / `/dev/ttyS*` and driving POSIX `termios` + `ioctl` DTR/RTS.
 */
internal class LinuxSerialPortProvider : SerialPortProvider {
    override val backendId: String = "linux-termios"
    override val isSupported: Boolean = true

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override suspend fun listPorts(): List<SerialPortInfo> = KNodeIoDispatcher.shared.run {
        val out = ArrayList<SerialPortInfo>()
        val seen = HashSet<String>()
        val sysDir = opendir("/sys/class/tty")
        if (sysDir != null) {
            try {
                while (true) {
                    val entry = readdir(sysDir) ?: break
                    val name = entry.pointed.d_name.toKString()
                    if (name == "." || name == "..") continue
                    if (!name.startsWith("ttyUSB") && !name.startsWith("ttyACM") &&
                        !name.startsWith("ttyAMA") && !name.startsWith("ttyS")
                    ) {
                        continue
                    }
                    val devLink = "/sys/class/tty/$name/device"
                    if (!pathExists(devLink)) continue
                    val devPath = "/dev/$name"
                    if (!pathExists(devPath) || !seen.add(devPath)) continue

                    val usbParent = "/sys/class/tty/$name/device/../.."
                    val vid = readHexFile("$usbParent/idVendor")
                    val pid = readHexFile("$usbParent/idProduct")
                    val mfg = readTrimmedFile("$usbParent/manufacturer")
                    val prod = readTrimmedFile("$usbParent/product")
                    val serial = readTrimmedFile("$usbParent/serial")
                    out.add(
                        SerialPortInfo(
                            path = devPath,
                            id = name,
                            displayName = prod ?: name,
                            manufacturer = mfg,
                            serialNumber = serial,
                            vendorId = vid,
                            productId = pid
                        )
                    )
                }
            } finally {
                closedir(sysDir)
            }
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
                    val baudConst = mapBaudRate(config.baudRate)
                        ?: throw SerialException(SerialException.TYPE_ERROR, "Unsupported Linux baudRate: ${config.baudRate}.")
                    cfsetispeed(tio.ptr, baudConst.convert())
                    cfsetospeed(tio.ptr, baudConst.convert())

                    tio.c_iflag = tio.c_iflag and (IGNBRK or INLCR or ICRNL or ISTRIP or IXON or IXOFF or IXANY).inv().toUInt()
                    tio.c_oflag = tio.c_oflag and OPOST.inv().toUInt()
                    tio.c_lflag = tio.c_lflag and (ECHO or ICANON or ISIG or IEXTEN).inv().toUInt()

                    var cflag = tio.c_cflag
                    cflag = cflag and CSIZE.inv().toUInt()
                    cflag = cflag or when (config.dataBits) {
                        5 -> CS5.toUInt()
                        6 -> CS6.toUInt()
                        7 -> CS7.toUInt()
                        else -> CS8.toUInt()
                    }
                    cflag = cflag and (PARENB or PARODD or CMSPAR or CSTOPB or CRTSCTS).inv().toUInt()
                    cflag = cflag or when (config.parity) {
                        SerialParity.NONE -> 0u
                        SerialParity.ODD -> (PARENB or PARODD).toUInt()
                        SerialParity.EVEN -> PARENB.toUInt()
                        SerialParity.MARK -> PARENB.toUInt() or PARODD.toUInt() or CMSPAR
                        SerialParity.SPACE -> PARENB.toUInt() or CMSPAR
                    }
                    if (config.stopBits == 2) {
                        cflag = cflag or CSTOPB.toUInt()
                    }
                    cflag = cflag or (CLOCAL or CREAD).toUInt()
                    tio.c_cflag = cflag
                    tio.c_cc[VMIN] = 0u
                    tio.c_cc[VTIME] = 1u

                    if (tcsetattr(fd, TCSANOW, tio.ptr) != 0) {
                        throw SerialException(SerialException.NETWORK_ERROR, "tcsetattr failed on '$devPath' (errno=$errno).")
                    }
                    tcflush(fd, TCIOFLUSH)
                }
            } catch (e: Throwable) {
                close(fd)
                throw e
            }

            LinuxSerialPortHandle(devPath, config, fd, ioScope)
        }
    }

    private class LinuxSerialPortHandle(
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
                        val pollRc = poll(pfd.ptr, 1u, 50)
                        if (pollRc <= 0) return@run ByteArray(0)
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
            return KNodePromise.async(scope, loop) {
                setModemBit(TIOCM_DTR, enabled)
            }
        }

        override fun setRts(enabled: Boolean): KNodePromise<Unit> {
            val loop = KNodeEventLoop.currentOrNull()
            return KNodePromise.async(scope, loop) {
                setModemBit(TIOCM_RTS, enabled)
            }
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
                    KNodeIoDispatcher.shared.run {
                        close(fd)
                    }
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
                    if (ioctl(activeFd, req.convert(), bitVar.ptr) != 0) {
                        throw SerialException(SerialException.NETWORK_ERROR, "ioctl modem bit failed (errno=$errno).")
                    }
                }
            }
        }

        private fun requireOpenFd(): Int = lock.withLock {
            if (closed) {
                throw SerialException(SerialException.INVALID_STATE_ERROR, "Serial port '$portId' is closed.")
            }
            fd
        }
    }

    private companion object {
        const val CMSPAR: UInt = 0x40000000u
        const val TIOCMBIS: Int = 0x5416
        const val TIOCMBIC: Int = 0x5417
        const val TIOCM_DTR: Int = 0x002
        const val TIOCM_RTS: Int = 0x004

        fun mapBaudRate(baud: Int): Int? = when (baud) {
            0 -> B0
            300 -> B300
            1200 -> B1200
            2400 -> B2400
            4800 -> B4800
            9600 -> B9600
            19200 -> B19200
            38400 -> B38400
            57600 -> B57600
            115200 -> B115200
            230400 -> B230400
            460800 -> 4096 + 4 // B460800 (0010004 octal)
            500000 -> 4096 + 5
            576000 -> 4096 + 6
            921600 -> 4096 + 7
            1000000 -> 4096 + 8
            1500000 -> 4096 + 11
            2000000 -> 4096 + 12
            3000000 -> 4096 + 14
            4000000 -> 4096 + 16
            else -> null
        }

        fun pathExists(path: String): Boolean = memScoped {
            val st = alloc<stat>()
            lstat(path, st.ptr) == 0
        }

        fun readTrimmedFile(path: String): String? = memScoped {
            val fp = fopen(path, "r") ?: return@memScoped null
            try {
                val buf = allocArray<ByteVar>(512)
                val line = fgets(buf, 512, fp)?.toKString()?.trim()
                line?.ifEmpty { null }
            } finally {
                fclose(fp)
            }
        }

        fun readHexFile(path: String): Int? =
            readTrimmedFile(path)?.removePrefix("0x")?.toIntOrNull(16)
    }
}

internal actual fun createPlatformSerialPortProvider(): SerialPortProvider = LinuxSerialPortProvider()
