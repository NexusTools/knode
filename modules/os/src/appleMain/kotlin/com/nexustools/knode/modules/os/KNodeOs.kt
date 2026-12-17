@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.os

import com.nexustools.knode.api.KNodeOsModule
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeCpuInfo
import com.nexustools.knode.model.KNodeCpuTimes
import com.nexustools.knode.model.KNodeNetworkInterfaceInfo
import com.nexustools.knode.model.KNodeUserInfo
import com.nexustools.knode.modules.os.appleos.knode_apple_freeifaddrs
import com.nexustools.knode.modules.os.appleos.knode_apple_getifaddrs
import com.nexustools.knode.modules.os.appleos.knode_apple_ifaddrs_addr_kind
import com.nexustools.knode.modules.os.appleos.knode_apple_ifaddrs_copy_ipv4
import com.nexustools.knode.modules.os.appleos.knode_apple_ifaddrs_copy_ipv6
import com.nexustools.knode.modules.os.appleos.knode_apple_ifaddrs_copy_mac
import com.nexustools.knode.modules.os.appleos.knode_apple_ifaddrs_is_loopback
import com.nexustools.knode.modules.os.appleos.knode_apple_ifaddrs_name
import com.nexustools.knode.modules.os.appleos.knode_apple_ifaddrs_next
import com.nexustools.knode.modules.os.appleos.knode_apple_read_cpu_ticks
import com.nexustools.knode.runtime.KNodeProcess
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.DoubleVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.Foundation.NSDate
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.timeIntervalSince1970
import platform.darwin.HOST_VM_INFO64
import platform.darwin.HOST_VM_INFO64_COUNT
import platform.darwin.host_statistics64
import platform.darwin.sysctlbyname
import platform.darwin.vm_statistics64
import platform.posix.ERANGE
import platform.posix.PRIO_PROCESS
import platform.posix._SC_CLK_TCK
import platform.posix._SC_GETPW_R_SIZE_MAX
import platform.posix._SC_NPROCESSORS_ONLN
import platform.posix._SC_PAGESIZE
import platform.posix.getgid
import platform.posix.gethostname
import platform.posix.getloadavg
import platform.posix.getpriority
import platform.posix.getpwuid_r
import platform.posix.getuid
import platform.posix.passwd
import platform.posix.posix_errno
import platform.posix.set_posix_errno
import platform.posix.setpriority
import platform.posix.strerror
import platform.posix.sysconf
import platform.posix.timeval
import platform.posix.uname
import platform.posix.utsname

actual object KNodeOs : KNodeOsModule {
    override val eol: String = "\n"
    override val devNull: String = "/dev/null"

    override fun arch(): String = when (machine()) {
        "x86_64" -> "x64"
        "arm64", "arm64e" -> "arm64"
        else -> machine()
    }

    override fun platform(): String = KNodeProcess.platform

    override fun type(): String = readUnameField { it.sysname.toKString() }.ifEmpty { "Darwin" }

    override fun release(): String = readUnameField { it.release.toKString() }

    override fun version(): String = readUnameField { it.version.toKString() }

    override fun machine(): String = readUnameField { it.machine.toKString() }.ifEmpty { "arm64" }

    override fun endianness(): KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN

    override fun hostname(): String = memScoped {
        val buf = allocArray<ByteVar>(256)
        if (gethostname(buf, 256u) == 0) {
            buf.toKString()
        } else {
            NSProcessInfo.processInfo.hostName
        }
    }

    override fun homedir(): String = KNodeProcess.env["HOME"]?.takeIf { it.isNotEmpty() } ?: NSHomeDirectory()

    override fun tmpdir(): String = NSTemporaryDirectory().trimEnd('/').ifEmpty { "/tmp" }

    override fun freemem(): Long = memScoped {
        val pageSize = sysconf(_SC_PAGESIZE).coerceAtLeast(4096L)
        val vmStat = alloc<vm_statistics64>()
        val countVar = alloc<UIntVar>()
        countVar.value = HOST_VM_INFO64_COUNT
        val kr = host_statistics64(platform.darwin.mach_host_self(), HOST_VM_INFO64, vmStat.ptr.reinterpret(), countVar.ptr)
        if (kr == 0) {
            (vmStat.free_count.toLong() + vmStat.inactive_count.toLong()) * pageSize
        } else {
            0L
        }
    }

    override fun totalmem(): Long = NSProcessInfo.processInfo.physicalMemory.toLong()

    override fun uptime(): Double = memScoped {
        val tv = alloc<timeval>()
        val lenVar = alloc<ULongVar>()
        lenVar.value = sizeOf<timeval>().toULong()
        if (sysctlbyname("kern.boottime", tv.ptr, lenVar.ptr, null, 0u) == 0) {
            val nowSec = NSDate().timeIntervalSince1970
            val bootSec = tv.tv_sec.toDouble() + tv.tv_usec.toDouble() / 1_000_000.0
            (nowSec - bootSec).coerceAtLeast(0.0)
        } else {
            NSProcessInfo.processInfo.systemUptime
        }
    }

    override fun loadavg(): List<Double> = memScoped {
        val arr = allocArray<DoubleVar>(3)
        val count = getloadavg(arr, 3)
        if (count <= 0) {
            listOf(0.0, 0.0, 0.0)
        } else {
            listOf(
                if (count >= 1) arr[0] else 0.0,
                if (count >= 2) arr[1] else 0.0,
                if (count >= 3) arr[2] else 0.0
            )
        }
    }

    override fun cpus(): List<KNodeCpuInfo> {
        val fallbackCount = maxOf(1, sysconf(_SC_NPROCESSORS_ONLN).toInt())
        val brand = readSysctlString("machdep.cpu.brand_string") ?: machine()
        val freqHz = readSysctlLong("hw.cpufrequency") ?: 0L
        val speedMhz = (freqHz / 1_000_000L).toInt()
        val cpuTimes = readMachCpuTimes(fallbackCount)
        val count = if (cpuTimes.isNotEmpty()) cpuTimes.size else fallbackCount
        return List(count) { idx ->
            KNodeCpuInfo(
                model = brand,
                speed = speedMhz,
                times = cpuTimes.getOrElse(idx) { KNodeCpuTimes(0L, 0L, 0L, 0L, 0L) }
            )
        }
    }

    override fun networkInterfaces(): Map<String, List<KNodeNetworkInterfaceInfo>> = memScoped {
        val rcVar = alloc<IntVar>()
        val head = knode_apple_getifaddrs(rcVar.ptr)
        if (rcVar.value != 0) {
            throw posixError("getifaddrs")
        }
        head ?: return@memScoped emptyMap()
        try {
            val macs = linkedMapOf<String, String>()
            val rawEntries = linkedMapOf<String, MutableList<KNodeNetworkInterfaceInfo>>()
            val macBuf = allocArray<UByteVar>(8)
            val addrBuf = allocArray<UByteVar>(16)
            val maskBuf = allocArray<UByteVar>(16)
            val hasMaskVar = alloc<IntVar>()
            val scopeIdVar = alloc<UIntVar>()
            var cur: COpaquePointer? = head
            var guard = 0
            while (cur != null && guard < 2048) {
                guard++
                val name = knode_apple_ifaddrs_name(cur)?.toKString() ?: "if$guard"
                val isLoopback = knode_apple_ifaddrs_is_loopback(cur) != 0
                when (knode_apple_ifaddrs_addr_kind(cur)) {
                    1 -> {
                        val alen = knode_apple_ifaddrs_copy_mac(cur, macBuf, 8)
                        if (alen > 0) {
                            val macBytes = ByteArray(alen) { i -> macBuf[i].toByte() }
                            macs[name] = OsNetworkAddressFormatting.formatMac(macBytes, alen)
                        }
                    }
                    2 -> {
                        if (knode_apple_ifaddrs_copy_ipv4(cur, addrBuf, maskBuf, hasMaskVar.ptr) != 0) {
                            val addrBytes = ByteArray(4) { i -> addrBuf[i].toByte() }
                            val addrStr = OsNetworkAddressFormatting.formatIpv4Bytes(addrBytes)
                            val maskBytes = if (hasMaskVar.value != 0) {
                                ByteArray(4) { i -> maskBuf[i].toByte() }
                            } else {
                                byteArrayOf(-1, -1, -1, 0)
                            }
                            val netmaskStr = OsNetworkAddressFormatting.formatIpv4Bytes(maskBytes)
                            val prefix = OsNetworkAddressFormatting.ipv4NetmaskToPrefix(maskBytes)
                            rawEntries.getOrPut(name) { mutableListOf() }.add(
                                KNodeNetworkInterfaceInfo(
                                    address = addrStr,
                                    netmask = netmaskStr,
                                    family = "IPv4",
                                    mac = "00:00:00:00:00:00",
                                    internal = isLoopback,
                                    cidr = "$addrStr/$prefix",
                                    scopeid = null
                                )
                            )
                        }
                    }
                    3 -> {
                        if (knode_apple_ifaddrs_copy_ipv6(cur, addrBuf, maskBuf, hasMaskVar.ptr, scopeIdVar.ptr) != 0) {
                            val addrBytes = ByteArray(16) { i -> addrBuf[i].toByte() }
                            val addrStr = OsNetworkAddressFormatting.formatIpv6Bytes(addrBytes)
                            val scopeId = scopeIdVar.value.toInt()
                            val prefix = if (hasMaskVar.value != 0) {
                                countPrefixBits(ByteArray(16) { i -> maskBuf[i].toByte() })
                            } else {
                                128
                            }
                            rawEntries.getOrPut(name) { mutableListOf() }.add(
                                KNodeNetworkInterfaceInfo(
                                    address = addrStr,
                                    netmask = OsNetworkAddressFormatting.ipv6PrefixToNetmask(prefix),
                                    family = "IPv6",
                                    mac = "00:00:00:00:00:00",
                                    internal = isLoopback,
                                    cidr = "$addrStr/$prefix",
                                    scopeid = scopeId
                                )
                            )
                        }
                    }
                }
                cur = knode_apple_ifaddrs_next(cur)
            }
            val resolved = linkedMapOf<String, List<KNodeNetworkInterfaceInfo>>()
            for ((ifName, entries) in rawEntries) {
                val mac = macs[ifName] ?: "00:00:00:00:00:00"
                resolved[ifName] = entries.map { it.copy(mac = mac) }
            }
            resolved
        } finally {
            knode_apple_freeifaddrs(head)
        }
    }

    override fun userInfo(): KNodeUserInfo {
        val uid = getuid().toInt()
        val gid = getgid().toInt()
        val pwInfo = readPasswdInfo(uid.toUInt())
        val username = pwInfo?.first
            ?: KNodeProcess.env["USER"]
            ?: "mobile"
        val dir = pwInfo?.second?.takeIf { it.isNotEmpty() } ?: homedir()
        val shell = pwInfo?.third ?: KNodeProcess.env["SHELL"]
        return KNodeUserInfo(
            uid = uid,
            gid = gid,
            username = username,
            homedir = dir,
            shell = shell
        )
    }

    override fun getPriority(pid: Int): Int {
        if (pid < 0) {
            throw KNodeSystemException(
                code = "ESRCH",
                errno = -3,
                syscall = "getpriority",
                message = "ESRCH: Invalid pid $pid"
            )
        }
        set_posix_errno(0)
        val prio = getpriority(PRIO_PROCESS, pid.toUInt())
        val err = posix_errno()
        if (prio == -1 && err != 0) {
            throw posixError("getpriority", err)
        }
        return prio
    }

    override fun setPriority(pid: Int, priority: Int) {
        if (priority < -20 || priority > 19) {
            throw KNodeException("Priority $priority out of range [-20, 19]", code = "ERR_OUT_OF_RANGE")
        }
        if (pid < 0) {
            throw KNodeSystemException(
                code = "ESRCH",
                errno = -3,
                syscall = "setpriority",
                message = "ESRCH: Invalid pid $pid"
            )
        }
        if (setpriority(PRIO_PROCESS, pid.toUInt(), priority) != 0) {
            throw posixError("setpriority")
        }
    }

    private fun readMachCpuTimes(fallbackCount: Int): List<KNodeCpuTimes> = memScoped {
        val maxCpus = maxOf(fallbackCount, 256)
        val ticksBuf = allocArray<ULongVar>(maxCpus * 4)
        val countVar = alloc<IntVar>()
        val kr = knode_apple_read_cpu_ticks(ticksBuf, maxCpus, countVar.ptr)
        if (kr != 0) return@memScoped emptyList()
        val cpuCount = countVar.value.coerceIn(0, maxCpus)
        if (cpuCount == 0) return@memScoped emptyList()
        val clkTck = sysconf(_SC_CLK_TCK).let { if (it > 0L) it else 100L }
        val result = ArrayList<KNodeCpuTimes>(cpuCount)
        for (i in 0 until cpuCount) {
            val base = i * 4
            val userTicks = ticksBuf[base].toLong()
            val niceTicks = ticksBuf[base + 1].toLong()
            val sysTicks = ticksBuf[base + 2].toLong()
            val idleTicks = ticksBuf[base + 3].toLong()
            result.add(
                KNodeCpuTimes(
                    user = (userTicks * 1000L) / clkTck,
                    nice = (niceTicks * 1000L) / clkTck,
                    sys = (sysTicks * 1000L) / clkTck,
                    idle = (idleTicks * 1000L) / clkTck,
                    irq = 0L
                )
            )
        }
        result
    }

    private fun readPasswdInfo(uid: UInt): Triple<String?, String?, String?>? = memScoped {
        val pw = alloc<passwd>()
        val resultVar = alloc<CPointerVar<passwd>>()
        val initialSize = sysconf(_SC_GETPW_R_SIZE_MAX).let { if (it in 256L..16_384L) it.toInt() else 1024 }
        var bufSize = initialSize
        while (bufSize <= 65_536) {
            val buf = allocArray<ByteVar>(bufSize)
            val rc = getpwuid_r(uid, pw.ptr, buf, bufSize.convert(), resultVar.ptr)
            if (rc == 0) {
                val entry = resultVar.value?.pointed ?: return@memScoped null
                return@memScoped Triple(
                    entry.pw_name?.toKString(),
                    entry.pw_dir?.toKString(),
                    entry.pw_shell?.toKString()
                )
            }
            if (rc != ERANGE) {
                return@memScoped null
            }
            bufSize *= 2
        }
        null
    }

    private inline fun readUnameField(selector: (utsname) -> String): String = memScoped {
        val info = alloc<utsname>()
        if (uname(info.ptr) == 0) selector(info) else ""
    }

    private fun readSysctlString(name: String): String? = memScoped {
        val sizeVar = alloc<ULongVar>()
        if (sysctlbyname(name, null, sizeVar.ptr, null, 0u) != 0 || sizeVar.value == 0uL) return@memScoped null
        val buf = ByteArray(sizeVar.value.toInt())
        buf.usePinned { pinned ->
            if (sysctlbyname(name, pinned.addressOf(0), sizeVar.ptr, null, 0u) != 0) {
                return@memScoped null
            }
        }
        buf.decodeToString().trimEnd('\u0000').takeIf { it.isNotEmpty() }
    }

    private fun readSysctlLong(name: String): Long? = memScoped {
        val out = alloc<ULongVar>()
        val len = alloc<ULongVar>()
        len.value = sizeOf<ULongVar>().toULong()
        if (sysctlbyname(name, out.ptr, len.ptr, null, 0u) == 0) {
            out.value.toLong()
        } else {
            null
        }
    }

    private fun countPrefixBits(bytes: ByteArray): Int {
        var bits = 0
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            for (bit in 7 downTo 0) {
                if (((v ushr bit) and 1) == 1) bits++ else return bits
            }
        }
        return bits
    }

    private fun posixError(syscall: String, err: Int = posix_errno()): KNodeSystemException {
        val code = when (err) {
            1 -> "EPERM"
            2 -> "ENOENT"
            3 -> "ESRCH"
            4 -> "EINTR"
            5 -> "EIO"
            9 -> "EBADF"
            12 -> "ENOMEM"
            13 -> "EACCES"
            14 -> "EFAULT"
            22 -> "EINVAL"
            34 -> "ERANGE"
            48 -> "EADDRINUSE"
            60 -> "ETIMEDOUT"
            61 -> "ECONNREFUSED"
            else -> "ERRNO_$err"
        }
        val msg = strerror(err)?.toKString() ?: "errno=$err"
        return KNodeSystemException(
            code = code,
            errno = -err,
            syscall = syscall,
            message = "$code: $msg, $syscall"
        )
    }
}
