@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.os

import com.nexustools.knode.api.KNodeOsModule
import com.nexustools.knode.apple.AppleDynamicLibraryLoader
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeCpuInfo
import com.nexustools.knode.model.KNodeCpuTimes
import com.nexustools.knode.model.KNodeNetworkInterfaceInfo
import com.nexustools.knode.model.KNodeUserInfo
import com.nexustools.knode.runtime.KNodeProcess
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.DoubleVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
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
import platform.darwin.mach_host_self
import platform.darwin.sysctlbyname
import platform.darwin.vm_statistics64
import platform.posix.AF_INET
import platform.posix.AF_INET6
import platform.posix.PRIO_PROCESS
import platform.posix._SC_NPROCESSORS_ONLN
import platform.posix._SC_PAGESIZE
import platform.posix.getgid
import platform.posix.gethostname
import platform.posix.getloadavg
import platform.posix.getpriority
import platform.posix.timeval
import platform.posix.getpwuid
import platform.posix.getuid
import platform.posix.posix_errno
import platform.posix.set_posix_errno
import platform.posix.setpriority
import platform.posix.strerror
import platform.posix.sysconf
import platform.posix.uname
import platform.posix.utsname

internal class AppleOsModule : KNodeOsModule {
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
        val kr = host_statistics64(mach_host_self(), HOST_VM_INFO64, vmStat.ptr.reinterpret(), countVar.ptr)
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
        val count = maxOf(1, sysconf(_SC_NPROCESSORS_ONLN).toInt())
        val brand = readSysctlString("machdep.cpu.brand_string") ?: machine()
        val freqHz = readSysctlLong("hw.cpufrequency") ?: 2_400_000_000L
        val speedMhz = (freqHz / 1_000_000L).toInt()
        return List(count) {
            KNodeCpuInfo(
                model = brand,
                speed = speedMhz,
                times = KNodeCpuTimes(0L, 0L, 0L, 0L, 0L)
            )
        }
    }

    override fun networkInterfaces(): Map<String, List<KNodeNetworkInterfaceInfo>> {
        val getFn = fnGetIfAddrs ?: return emptyMap()
        val freeFn = fnFreeIfAddrs ?: return emptyMap()
        return memScoped {
            val headVar = alloc<COpaquePointerVar>()
            if (getFn(headVar.ptr) != 0) {
                throw posixError("getifaddrs")
            }
            val head = headVar.value ?: return@memScoped emptyMap()
            try {
                val macs = linkedMapOf<String, String>()
                val rawEntries = linkedMapOf<String, MutableList<KNodeNetworkInterfaceInfo>>()
                var cur: CPointer<ByteVar>? = head.reinterpret()
                var guard = 0
                while (cur != null && guard < 2048) {
                    guard++
                    // Darwin struct ifaddrs (64-bit):
                    // 0: ifa_next (8)
                    // 8: ifa_name (8)
                    // 16: ifa_flags (4) + 4 pad
                    // 24: ifa_addr (8)
                    // 32: ifa_netmask (8)
                    val namePtr = (cur + 8)!!.reinterpret<COpaquePointerVar>().pointed.value?.reinterpret<ByteVar>()
                    val name = namePtr?.toKString() ?: "if$guard"
                    val flags = (cur + 16)!!.reinterpret<UIntVar>().pointed.value.toInt()
                    val isLoopback = (flags and 0x8) != 0
                    val addrPtr = (cur + 24)!!.reinterpret<COpaquePointerVar>().pointed.value?.reinterpret<ByteVar>()
                    val maskPtr = (cur + 32)!!.reinterpret<COpaquePointerVar>().pointed.value?.reinterpret<ByteVar>()
                    if (addrPtr != null) {
                        // Darwin sockaddr: 0=sa_len, 1=sa_family
                        val family = (addrPtr + 1)!!.reinterpret<UByteVar>().pointed.value.toInt()
                        if (family == 18) { // AF_LINK
                            val nlen = (addrPtr + 5)!!.reinterpret<UByteVar>().pointed.value.toInt()
                            val alen = (addrPtr + 6)!!.reinterpret<UByteVar>().pointed.value.toInt().coerceIn(0, 8)
                            if (alen > 0) {
                                val macBytes = ByteArray(alen) { i -> (addrPtr + 8 + nlen + i)!!.pointed.value }
                                macs[name] = OsNetworkAddressFormatting.formatMac(macBytes, alen)
                            }
                        } else if (family == AF_INET) {
                            val addrBytes = ByteArray(4) { i -> (addrPtr + 4 + i)!!.pointed.value }
                            val addrStr = OsNetworkAddressFormatting.formatIpv4Bytes(addrBytes)
                            val maskBytes = if (maskPtr != null) {
                                ByteArray(4) { i -> (maskPtr + 4 + i)!!.pointed.value }
                            } else {
                                byteArrayOf(-1, -1, -1, 0)
                            }
                            val netmaskStr = OsNetworkAddressFormatting.formatIpv4Bytes(maskBytes)
                            val prefix = OsNetworkAddressFormatting.ipv4NetmaskToPrefix(maskBytes)
                            val list = rawEntries.getOrPut(name) { mutableListOf() }
                            list.add(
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
                        } else if (family == AF_INET6) {
                            val addrBytes = ByteArray(16) { i -> (addrPtr + 8 + i)!!.pointed.value }
                            val addrStr = OsNetworkAddressFormatting.formatIpv6Bytes(addrBytes)
                            val scopeId = (addrPtr + 24)!!.reinterpret<UIntVar>().pointed.value.toInt()
                            val prefix = if (maskPtr != null) {
                                val maskBytes = ByteArray(16) { i -> (maskPtr + 8 + i)!!.pointed.value }
                                countPrefixBits(maskBytes)
                            } else {
                                128
                            }
                            val list = rawEntries.getOrPut(name) { mutableListOf() }
                            list.add(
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
                    cur = (cur)!!.reinterpret<COpaquePointerVar>().pointed.value?.reinterpret()
                }
                val resolved = linkedMapOf<String, List<KNodeNetworkInterfaceInfo>>()
                for ((ifName, entries) in rawEntries) {
                    val mac = macs[ifName] ?: "00:00:00:00:00:00"
                    resolved[ifName] = entries.map { it.copy(mac = mac) }
                }
                resolved
            } finally {
                freeFn(head)
            }
        }
    }

    override fun userInfo(): KNodeUserInfo {
        val uid = getuid().toInt()
        val gid = getgid().toInt()
        val pw = getpwuid(uid.toUInt())
        val username = pw?.pointed?.pw_name?.toKString()
            ?: KNodeProcess.env["USER"]
            ?: "mobile"
        val dir = pw?.pointed?.pw_dir?.toKString()?.takeIf { it.isNotEmpty() } ?: homedir()
        val shell = pw?.pointed?.pw_shell?.toKString() ?: KNodeProcess.env["SHELL"]
        return KNodeUserInfo(
            uid = uid,
            gid = gid,
            username = username,
            homedir = dir,
            shell = shell
        )
    }

    override fun getPriority(pid: Int): Int {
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
        if (setpriority(PRIO_PROCESS, pid.toUInt(), priority) != 0) {
            throw posixError("setpriority")
        }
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
        val msg = strerror(err)?.toKString() ?: "errno=$err"
        return KNodeSystemException(
            code = "ERRNO_$err",
            errno = -err,
            syscall = syscall,
            message = "ERRNO_$err: $msg, $syscall"
        )
    }

    private companion object {
        private val libSystemHandle: COpaquePointer? by lazy {
            AppleDynamicLibraryLoader.openLibraryOrNull("/usr/lib/libSystem.B.dylib")
        }

        private val fnGetIfAddrs: CPointer<CFunction<(CPointer<COpaquePointerVar>) -> Int>>? by lazy {
            libSystemHandle?.let { AppleDynamicLibraryLoader.findSymbol(it, "getifaddrs")?.reinterpret() }
        }

        private val fnFreeIfAddrs: CPointer<CFunction<(COpaquePointer) -> Unit>>? by lazy {
            libSystemHandle?.let { AppleDynamicLibraryLoader.findSymbol(it, "freeifaddrs")?.reinterpret() }
        }
    }
}
