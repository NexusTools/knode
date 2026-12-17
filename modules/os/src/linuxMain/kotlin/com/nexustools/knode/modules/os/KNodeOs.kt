@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.os

import com.nexustools.knode.api.KNodeOsModule
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.desktop.linux.PosixErrnoTranslator
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.model.KNodeCpuInfo
import com.nexustools.knode.model.KNodeCpuTimes
import com.nexustools.knode.model.KNodeNetworkInterfaceInfo
import com.nexustools.knode.model.KNodeUserInfo
import com.nexustools.knode.modules.os.linuxos.knode_linux_freeifaddrs
import com.nexustools.knode.modules.os.linuxos.knode_linux_getifaddrs
import com.nexustools.knode.modules.os.linuxos.knode_linux_getpriority
import com.nexustools.knode.modules.os.linuxos.knode_linux_ifaddrs_addr_kind
import com.nexustools.knode.modules.os.linuxos.knode_linux_ifaddrs_copy_ipv4
import com.nexustools.knode.modules.os.linuxos.knode_linux_ifaddrs_copy_ipv6
import com.nexustools.knode.modules.os.linuxos.knode_linux_ifaddrs_copy_mac
import com.nexustools.knode.modules.os.linuxos.knode_linux_ifaddrs_is_loopback
import com.nexustools.knode.modules.os.linuxos.knode_linux_ifaddrs_name
import com.nexustools.knode.modules.os.linuxos.knode_linux_ifaddrs_next
import com.nexustools.knode.modules.os.linuxos.knode_linux_setpriority
import com.nexustools.knode.runtime.KNodeProcess
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.posix.ERANGE
import platform.posix._SC_CLK_TCK
import platform.posix._SC_GETPW_R_SIZE_MAX
import platform.posix._SC_NPROCESSORS_ONLN
import platform.posix.fclose
import platform.posix.fgets
import platform.posix.fopen
import platform.posix.getgid
import platform.posix.gethostname
import platform.posix.getpwuid_r
import platform.posix.getuid
import platform.posix.passwd
import platform.posix.sysconf
import platform.posix.uname
import platform.posix.utsname

actual object KNodeOs : KNodeOsModule {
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
        val envHome = KNodeProcess.env["HOME"]?.takeIf { it.isNotEmpty() }
        if (envHome != null) return envHome
        val pwDir = readPasswdInfo(getuid())?.second?.takeIf { it.isNotEmpty() }
        return pwDir ?: "/"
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

    override fun networkInterfaces(): Map<String, List<KNodeNetworkInterfaceInfo>> = memScoped {
        val headVar = alloc<COpaquePointerVar>()
        val errVar = alloc<IntVar>()
        if (knode_linux_getifaddrs(headVar.ptr, errVar.ptr) != 0) {
            throw PosixErrnoTranslator.toSystemException("getifaddrs", errVar.value)
        }
        val head = headVar.value ?: return@memScoped emptyMap()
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
                val name = knode_linux_ifaddrs_name(cur)?.toKString() ?: "if$guard"
                val isLoopback = knode_linux_ifaddrs_is_loopback(cur) != 0
                when (knode_linux_ifaddrs_addr_kind(cur)) {
                    1 -> {
                        val halen = knode_linux_ifaddrs_copy_mac(cur, macBuf, 8)
                        if (halen > 0) {
                            val macBytes = ByteArray(halen) { i -> macBuf[i].toByte() }
                            macs[name] = OsNetworkAddressFormatting.formatMac(macBytes, halen)
                        }
                    }
                    2 -> {
                        if (knode_linux_ifaddrs_copy_ipv4(cur, addrBuf, maskBuf, hasMaskVar.ptr) != 0) {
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
                        if (knode_linux_ifaddrs_copy_ipv6(cur, addrBuf, maskBuf, hasMaskVar.ptr, scopeIdVar.ptr) != 0) {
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
                cur = knode_linux_ifaddrs_next(cur)
            }
            val resolved = linkedMapOf<String, List<KNodeNetworkInterfaceInfo>>()
            for ((ifName, entries) in rawEntries) {
                val mac = macs[ifName] ?: "00:00:00:00:00:00"
                resolved[ifName] = entries.map { it.copy(mac = mac) }
            }
            resolved
        } finally {
            knode_linux_freeifaddrs(head)
        }
    }

    override fun userInfo(): KNodeUserInfo {
        val uid = getuid().toInt()
        val gid = getgid().toInt()
        val pwInfo = readPasswdInfo(uid.toUInt())
        val username = pwInfo?.first
            ?: KNodeProcess.env["USER"]
            ?: ""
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
            throw PosixErrnoTranslator.toSystemException("getpriority", 3)
        }
        return memScoped {
            val prioVar = alloc<IntVar>()
            val errVar = alloc<IntVar>()
            if (knode_linux_getpriority(pid, prioVar.ptr, errVar.ptr) != 0) {
                throw PosixErrnoTranslator.toSystemException("getpriority", errVar.value)
            }
            prioVar.value
        }
    }

    override fun setPriority(pid: Int, priority: Int) {
        if (priority < -20 || priority > 19) {
            throw KNodeException("Priority $priority out of range [-20, 19]", code = "ERR_OUT_OF_RANGE")
        }
        if (pid < 0) {
            throw PosixErrnoTranslator.toSystemException("setpriority", 3)
        }
        memScoped {
            val errVar = alloc<IntVar>()
            if (knode_linux_setpriority(pid, priority, errVar.ptr) != 0) {
                throw PosixErrnoTranslator.toSystemException("setpriority", errVar.value)
            }
        }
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
        val clkTck = sysconf(_SC_CLK_TCK).let { if (it > 0L) it else 100L }
        val result = mutableListOf<KNodeCpuTimes>()
        for (line in statText.lineSequence()) {
            if (!line.startsWith("cpu")) continue
            val rest = line.substring(3)
            if (rest.isEmpty() || !rest[0].isDigit()) continue
            val parts = line.trim().split(' ').filter { it.isNotEmpty() }
            val user = ((parts.getOrNull(1)?.toLongOrNull() ?: 0L) * 1000L) / clkTck
            val nice = ((parts.getOrNull(2)?.toLongOrNull() ?: 0L) * 1000L) / clkTck
            val sys = ((parts.getOrNull(3)?.toLongOrNull() ?: 0L) * 1000L) / clkTck
            val idle = ((parts.getOrNull(4)?.toLongOrNull() ?: 0L) * 1000L) / clkTck
            val irq = ((parts.getOrNull(6)?.toLongOrNull() ?: 0L) * 1000L) / clkTck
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
}
