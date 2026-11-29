@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.os

import com.nexustools.knode.api.KNodeOsModule
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.desktop.linux.PosixDynamicLibraryLoader
import com.nexustools.knode.desktop.linux.PosixErrnoTranslator
import com.nexustools.knode.exception.KNodeException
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
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.posix.AF_INET
import platform.posix.AF_INET6
import platform.posix._SC_NPROCESSORS_ONLN
import platform.posix.fclose
import platform.posix.fgets
import platform.posix.fopen
import platform.posix.getgid
import platform.posix.gethostname
import platform.posix.getpwuid
import platform.posix.getuid
import platform.posix.posix_errno
import platform.posix.set_posix_errno
import platform.posix.sysconf
import platform.posix.uname
import platform.posix.utsname

internal class LinuxOsModule : KNodeOsModule {
    override val eol: String = "\n"
    override val devNull: String = "/dev/null"

    override fun arch(): String = when (machine()) {
        "x86_64", "amd64" -> "x64"
        "aarch64", "arm64" -> "arm64"
        "i386", "i486", "i586", "i686" -> "ia32"
        else -> machine()
    }

    override fun platform(): String = "linux"

    override fun type(): String = readUnameField { it.sysname.toKString() }.ifEmpty { "Linux" }

    override fun release(): String = readUnameField { it.release.toKString() }

    override fun version(): String = readUnameField { it.version.toKString() }

    override fun machine(): String = readUnameField { it.machine.toKString() }.ifEmpty { "x86_64" }

    override fun endianness(): KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN

    override fun hostname(): String = memScoped {
        val buf = allocArray<ByteVar>(256)
        if (gethostname(buf, 256u) == 0) {
            buf.toKString()
        } else {
            KNodeProcess.env["HOSTNAME"] ?: "localhost"
        }
    }

    override fun homedir(): String {
        val uid = getuid()
        val pw = getpwuid(uid)
        val pwDir = pw?.pointed?.pw_dir?.toKString()
        return KNodeProcess.env["HOME"]?.takeIf { it.isNotEmpty() }
            ?: pwDir?.takeIf { it.isNotEmpty() }
            ?: "/"
    }

    override fun tmpdir(): String =
        (KNodeProcess.env["TMPDIR"] ?: KNodeProcess.env["TMP"] ?: KNodeProcess.env["TEMP"] ?: "/tmp")
            .trimEnd('/')
            .ifEmpty { "/tmp" }

    override fun freemem(): Long = readMemInfo().first

    override fun totalmem(): Long = readMemInfo().second

    override fun uptime(): Double {
        val text = readSmallTextFile("/proc/uptime") ?: return 0.0
        val token = text.trim().split(' ').firstOrNull() ?: return 0.0
        return token.toDoubleOrNull() ?: 0.0
    }

    override fun loadavg(): List<Double> {
        val text = readSmallTextFile("/proc/loadavg") ?: return listOf(0.0, 0.0, 0.0)
        val tokens = text.trim().split(' ').filter { it.isNotEmpty() }
        if (tokens.size < 3) return listOf(0.0, 0.0, 0.0)
        return listOf(
            tokens[0].toDoubleOrNull() ?: 0.0,
            tokens[1].toDoubleOrNull() ?: 0.0,
            tokens[2].toDoubleOrNull() ?: 0.0
        )
    }

    override fun cpus(): List<KNodeCpuInfo> {
        val infoText = readSmallTextFile("/proc/cpuinfo").orEmpty()
        val statText = readSmallTextFile("/proc/stat").orEmpty()
        val models = mutableListOf<String>()
        val speeds = mutableListOf<Int>()
        var currentModel: String? = null
        var currentSpeed = 0
        for (rawLine in infoText.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) {
                if (currentModel != null || currentSpeed > 0) {
                    models.add(currentModel ?: "unknown")
                    speeds.add(currentSpeed)
                    currentModel = null
                    currentSpeed = 0
                }
                continue
            }
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val key = line.substring(0, colon).trim()
            val value = line.substring(colon + 1).trim()
            when (key) {
                "model name", "Processor", "Hardware" -> if (currentModel == null) currentModel = value
                "cpu MHz" -> currentSpeed = value.toDoubleOrNull()?.toInt() ?: currentSpeed
            }
        }
        if (currentModel != null || currentSpeed > 0) {
            models.add(currentModel ?: "unknown")
            speeds.add(currentSpeed)
        }
        val count = maxOf(models.size, maxOf(1, sysconf(_SC_NPROCESSORS_ONLN).toInt()))
        val statTimes = parseProcStatTimes(statText)
        return List(count) { idx ->
            KNodeCpuInfo(
                model = models.getOrElse(idx) { "unknown" },
                speed = speeds.getOrElse(idx) { 0 },
                times = statTimes.getOrElse(idx) { KNodeCpuTimes(0L, 0L, 0L, 0L, 0L) }
            )
        }
    }

    override fun networkInterfaces(): Map<String, List<KNodeNetworkInterfaceInfo>> {
        val getFn = fnGetIfAddrs ?: return emptyMap()
        val freeFn = fnFreeIfAddrs ?: return emptyMap()
        return memScoped {
            val headVar = alloc<COpaquePointerVar>()
            if (getFn(headVar.ptr) != 0) {
                throw PosixErrnoTranslator.toSystemException("getifaddrs")
            }
            val head = headVar.value ?: return@memScoped emptyMap()
            try {
                // First pass: collect MAC addresses from AF_PACKET (17)
                val macs = linkedMapOf<String, String>()
                val rawEntries = linkedMapOf<String, MutableList<KNodeNetworkInterfaceInfo>>()
                var cur: CPointer<ByteVar>? = head.reinterpret()
                var guard = 0
                while (cur != null && guard < 2048) {
                    guard++
                    // struct ifaddrs (64-bit Linux):
                    // 0: ifa_next (8)
                    // 8: ifa_name (8)
                    // 16: ifa_flags (4) + 4 pad
                    // 24: ifa_addr (8)
                    // 32: ifa_netmask (8)
                    val namePtr = (cur + 8)!!.reinterpret<COpaquePointerVar>().pointed.value?.reinterpret<ByteVar>()
                    val name = namePtr?.toKString() ?: "if$guard"
                    val flags = (cur + 16)!!.reinterpret<UIntVar>().pointed.value.toInt()
                    val isLoopback = (flags and IFF_LOOPBACK) != 0
                    val addrPtr = (cur + 24)!!.reinterpret<COpaquePointerVar>().pointed.value?.reinterpret<ByteVar>()
                    val maskPtr = (cur + 32)!!.reinterpret<COpaquePointerVar>().pointed.value?.reinterpret<ByteVar>()
                    if (addrPtr != null) {
                        val family = addrPtr.reinterpret<UShortVar>().pointed.value.toInt()
                        if (family == AF_PACKET_VALUE) {
                            // sockaddr_ll: sll_halen at offset 11 (1 byte), sll_addr at offset 12
                            val halen = (addrPtr + 11)!!.reinterpret<UByteVar>().pointed.value.toInt().coerceIn(0, 8)
                            if (halen > 0) {
                                val macBytes = ByteArray(halen) { i -> (addrPtr + 12 + i)!!.pointed.value }
                                macs[name] = OsNetworkAddressFormatting.formatMac(macBytes, halen)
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
                            val netmaskStr = OsNetworkAddressFormatting.ipv6PrefixToNetmask(prefix)
                            val list = rawEntries.getOrPut(name) { mutableListOf() }
                            list.add(
                                KNodeNetworkInterfaceInfo(
                                    address = addrStr,
                                    netmask = netmaskStr,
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
            ?: ""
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
        val fn = fnGetPriority ?: throw KNodeException("getpriority symbol unavailable in libc", code = "ENOSYS")
        set_posix_errno(0)
        val prio = fn(PRIO_PROCESS_VALUE, pid.toUInt())
        val err = posix_errno()
        if (prio == -1 && err != 0) {
            throw PosixErrnoTranslator.toSystemException("getpriority", err)
        }
        return prio
    }

    override fun setPriority(pid: Int, priority: Int) {
        if (priority < -20 || priority > 19) {
            throw KNodeException("Priority $priority out of range [-20, 19]", code = "ERR_OUT_OF_RANGE")
        }
        val fn = fnSetPriority ?: throw KNodeException("setpriority symbol unavailable in libc", code = "ENOSYS")
        val rc = fn(PRIO_PROCESS_VALUE, pid.toUInt(), priority)
        if (rc != 0) {
            throw PosixErrnoTranslator.toSystemException("setpriority")
        }
    }

    private inline fun readUnameField(selector: (utsname) -> String): String = memScoped {
        val info = alloc<utsname>()
        if (uname(info.ptr) == 0) selector(info) else ""
    }

    private fun readMemInfo(): Pair<Long, Long> {
        val text = readSmallTextFile("/proc/meminfo") ?: return 0L to 0L
        var totalKb = 0L
        var availableKb = -1L
        var freeKb = 0L
        for (line in text.lineSequence()) {
            when {
                line.startsWith("MemTotal:") -> totalKb = parseKbLine(line)
                line.startsWith("MemAvailable:") -> availableKb = parseKbLine(line)
                line.startsWith("MemFree:") -> freeKb = parseKbLine(line)
            }
        }
        val chosenFree = if (availableKb >= 0L) availableKb else freeKb
        return (chosenFree * 1024L) to (totalKb * 1024L)
    }

    private fun parseKbLine(line: String): Long {
        val parts = line.trim().split(' ').filter { it.isNotEmpty() }
        return if (parts.size >= 2) parts[1].toLongOrNull() ?: 0L else 0L
    }

    private fun parseProcStatTimes(statText: String): List<KNodeCpuTimes> {
        val result = mutableListOf<KNodeCpuTimes>()
        for (line in statText.lineSequence()) {
            if (!line.startsWith("cpu")) continue
            val rest = line.substring(3)
            if (rest.isEmpty() || !rest[0].isDigit()) continue
            val parts = line.trim().split(' ').filter { it.isNotEmpty() }
            val user = (parts.getOrNull(1)?.toLongOrNull() ?: 0L) * 10L
            val nice = (parts.getOrNull(2)?.toLongOrNull() ?: 0L) * 10L
            val sys = (parts.getOrNull(3)?.toLongOrNull() ?: 0L) * 10L
            val idle = (parts.getOrNull(4)?.toLongOrNull() ?: 0L) * 10L
            val irq = (parts.getOrNull(6)?.toLongOrNull() ?: 0L) * 10L
            result.add(KNodeCpuTimes(user = user, nice = nice, sys = sys, idle = idle, irq = irq))
        }
        return result
    }

    private fun readSmallTextFile(path: String): String? = memScoped {
        val file = fopen(path, "r") ?: return@memScoped null
        try {
            val sb = StringBuilder()
            val lineBuf = allocArray<ByteVar>(4096)
            while (fgets(lineBuf, 4096, file) != null) {
                sb.append(lineBuf.toKString())
            }
            sb.toString()
        } finally {
            fclose(file)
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

    private companion object {
        const val IFF_LOOPBACK = 0x8
        const val AF_PACKET_VALUE = 17
        const val PRIO_PROCESS_VALUE = 0

        private val libcHandle: COpaquePointer? by lazy {
            PosixDynamicLibraryLoader.openLibraryOrNull("libc.so.6")
        }

        private val fnGetPriority: CPointer<CFunction<(Int, UInt) -> Int>>? by lazy {
            libcHandle?.let { PosixDynamicLibraryLoader.findSymbol(it, "getpriority")?.reinterpret() }
        }

        private val fnSetPriority: CPointer<CFunction<(Int, UInt, Int) -> Int>>? by lazy {
            libcHandle?.let { PosixDynamicLibraryLoader.findSymbol(it, "setpriority")?.reinterpret() }
        }

        private val fnGetIfAddrs: CPointer<CFunction<(CPointer<COpaquePointerVar>) -> Int>>? by lazy {
            libcHandle?.let { PosixDynamicLibraryLoader.findSymbol(it, "getifaddrs")?.reinterpret() }
        }

        private val fnFreeIfAddrs: CPointer<CFunction<(COpaquePointer) -> Unit>>? by lazy {
            libcHandle?.let { PosixDynamicLibraryLoader.findSymbol(it, "freeifaddrs")?.reinterpret() }
        }
    }
}
