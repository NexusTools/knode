package com.nexustools.knode.modules.os

import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.model.KNodeCpuInfo
import com.nexustools.knode.model.KNodeCpuTimes
import com.nexustools.knode.model.KNodeNetworkInterfaceInfo
import com.nexustools.knode.runtime.KNodeProcess
import java.io.File
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketException
import java.net.UnknownHostException
import java.nio.ByteOrder

/**
 * Shared JVM and Android OS helpers relying only on Android-compatible `java.*` and `/proc` APIs.
 */
internal object JvmCommonOsSupport {
    fun endianness(): KNodeByteOrder =
        if (ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN) {
            KNodeByteOrder.LITTLE_ENDIAN
        } else {
            KNodeByteOrder.BIG_ENDIAN
        }

    fun hostname(): String {
        val envHost = KNodeProcess.env["COMPUTERNAME"]
            ?: KNodeProcess.env["HOSTNAME"]
        val resolved = try {
            InetAddress.getLocalHost().hostName
        } catch (_: UnknownHostException) {
            null
        }
        return resolved?.takeIf { it.isNotBlank() && it != "localhost" }
            ?: envHost?.takeIf { it.isNotBlank() }
            ?: resolved?.takeIf { it.isNotBlank() }
            ?: "localhost"
    }

    fun homedir(): String {
        val prop = System.getProperty("user.home").orEmpty()
        if (prop.isNotEmpty()) return prop
        return KNodeProcess.env["HOME"]
            ?: KNodeProcess.env["USERPROFILE"]
            ?: "/"
    }

    fun tmpdir(): String {
        val prop = System.getProperty("java.io.tmpdir").orEmpty()
        val raw = prop.ifEmpty {
            KNodeProcess.env["TMPDIR"]
                ?: KNodeProcess.env["TEMP"]
                ?: KNodeProcess.env["TMP"]
                ?: "/tmp"
        }
        return raw.trimEnd('/', '\\').ifEmpty { raw }
    }

    fun normalizedMachine(): String {
        val arch = System.getProperty("os.arch").orEmpty().lowercase()
        return when (arch) {
            "amd64", "x86_64", "x64" -> "x86_64"
            "aarch64", "arm64" -> "aarch64"
            "x86", "i386", "i486", "i586", "i686" -> "i686"
            "arm", "armv7", "armv7l" -> "armv7l"
            else -> arch.ifEmpty { "unknown" }
        }
    }

    fun normalizedArch(): String {
        val arch = System.getProperty("os.arch").orEmpty().lowercase()
        return when (arch) {
            "amd64", "x86_64", "x64" -> "x64"
            "aarch64", "arm64" -> "arm64"
            "x86", "i386", "i486", "i586", "i686" -> "ia32"
            "arm", "armv7", "armv7l" -> "arm"
            else -> arch.ifEmpty { "unknown" }
        }
    }

    fun networkInterfaces(): Map<String, List<KNodeNetworkInterfaceInfo>> {
        val result = linkedMapOf<String, List<KNodeNetworkInterfaceInfo>>()
        val interfaces = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        } catch (_: SocketException) {
            emptyList()
        }
        for (iface in interfaces) {
            val isLoopback = try {
                iface.isLoopback
            } catch (_: SocketException) {
                false
            }
            val macBytes = try {
                iface.hardwareAddress
            } catch (_: SocketException) {
                null
            }
            val mac = OsNetworkAddressFormatting.formatMac(macBytes)
            val entries = mutableListOf<KNodeNetworkInterfaceInfo>()
            for (ifAddr in iface.interfaceAddresses) {
                val addr = ifAddr.address ?: continue
                val prefixLen = ifAddr.networkPrefixLength.toInt()
                when (addr) {
                    is Inet4Address -> {
                        val hostAddr = addr.hostAddress ?: continue
                        val validPrefix = if (prefixLen in 0..32) prefixLen else 32
                        entries.add(
                            KNodeNetworkInterfaceInfo(
                                address = hostAddr,
                                netmask = OsNetworkAddressFormatting.ipv4PrefixToNetmask(validPrefix),
                                family = "IPv4",
                                mac = mac,
                                internal = isLoopback || addr.isLoopbackAddress,
                                cidr = "$hostAddr/$validPrefix",
                                scopeid = null
                            )
                        )
                    }
                    is Inet6Address -> {
                        val rawHost = addr.hostAddress ?: continue
                        val pctIdx = rawHost.indexOf('%')
                        val hostAddr = if (pctIdx >= 0) rawHost.substring(0, pctIdx) else rawHost
                        val validPrefix = if (prefixLen in 0..128) prefixLen else 128
                        entries.add(
                            KNodeNetworkInterfaceInfo(
                                address = hostAddr,
                                netmask = OsNetworkAddressFormatting.ipv6PrefixToNetmask(validPrefix),
                                family = "IPv6",
                                mac = mac,
                                internal = isLoopback || addr.isLoopbackAddress,
                                cidr = "$hostAddr/$validPrefix",
                                scopeid = addr.scopeId
                            )
                        )
                    }
                    else -> {}
                }
            }
            if (entries.isNotEmpty()) {
                result[iface.name] = entries
            }
        }
        return result
    }

    fun readProcMemInfo(): Pair<Long, Long>? {
        val file = File("/proc/meminfo")
        if (!file.canRead()) return null
        var totalKb = -1L
        var availableKb = -1L
        var freeKb = -1L
        for (line in file.readLines()) {
            when {
                line.startsWith("MemTotal:") -> totalKb = parseKbValue(line)
                line.startsWith("MemAvailable:") -> availableKb = parseKbValue(line)
                line.startsWith("MemFree:") -> freeKb = parseKbValue(line)
            }
        }
        if (totalKb <= 0L) return null
        val chosenFreeKb = when {
            availableKb >= 0L -> availableKb
            freeKb >= 0L -> freeKb
            else -> 0L
        }
        return (chosenFreeKb * 1024L) to (totalKb * 1024L)
    }

    private fun parseKbValue(line: String): Long {
        val parts = line.trim().split(Regex("\\s+"))
        return if (parts.size >= 2) parts[1].toLongOrNull() ?: -1L else -1L
    }

    fun readProcUptime(): Double? {
        val file = File("/proc/uptime")
        if (!file.canRead()) return null
        val firstToken = file.readText().trim().split(Regex("\\s+")).firstOrNull() ?: return null
        return firstToken.toDoubleOrNull()
    }

    fun readProcLoadAvg(): List<Double>? {
        val file = File("/proc/loadavg")
        if (!file.canRead()) return null
        val tokens = file.readText().trim().split(Regex("\\s+"))
        if (tokens.size < 3) return null
        val a = tokens[0].toDoubleOrNull() ?: return null
        val b = tokens[1].toDoubleOrNull() ?: return null
        val c = tokens[2].toDoubleOrNull() ?: return null
        return listOf(a, b, c)
    }

    fun readProcCpus(): List<KNodeCpuInfo>? {
        val cpuinfo = File("/proc/cpuinfo")
        if (!cpuinfo.canRead()) return null
        val models = mutableListOf<String>()
        val speeds = mutableListOf<Int>()
        var currentModel: String? = null
        var currentSpeed = 0
        for (rawLine in cpuinfo.readLines()) {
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
        if (models.isEmpty()) return null

        val timesList = readProcStatPerCpu()
        return List(models.size) { index ->
            val times = timesList.getOrElse(index) { KNodeCpuTimes(0L, 0L, 0L, 0L, 0L) }
            KNodeCpuInfo(
                model = models[index],
                speed = speeds[index],
                times = times
            )
        }
    }

    private fun readProcStatPerCpu(): List<KNodeCpuTimes> {
        val statFile = File("/proc/stat")
        if (!statFile.canRead()) return emptyList()
        val clkTck = OsClkTckSupport.clkTckHz().coerceAtLeast(1L)
        val result = mutableListOf<KNodeCpuTimes>()
        for (line in statFile.readLines()) {
            if (!line.startsWith("cpu")) continue
            val rest = line.substring(3)
            if (rest.isEmpty() || !rest[0].isDigit()) continue
            val parts = line.trim().split(Regex("\\s+"))
            val user = ((parts.getOrNull(1)?.toLongOrNull() ?: 0L) * 1000L) / clkTck
            val nice = ((parts.getOrNull(2)?.toLongOrNull() ?: 0L) * 1000L) / clkTck
            val sys = ((parts.getOrNull(3)?.toLongOrNull() ?: 0L) * 1000L) / clkTck
            val idle = ((parts.getOrNull(4)?.toLongOrNull() ?: 0L) * 1000L) / clkTck
            val irq = ((parts.getOrNull(6)?.toLongOrNull() ?: 0L) * 1000L) / clkTck
            result.add(KNodeCpuTimes(user = user, nice = nice, sys = sys, idle = idle, irq = irq))
        }
        return result
    }

    fun readSelfUidGid(): Pair<Int, Int>? {
        val status = File("/proc/self/status")
        if (!status.canRead()) return null
        var uid = -1
        var gid = -1
        for (line in status.readLines()) {
            if (line.startsWith("Uid:")) {
                uid = line.substring(4).trim().split(Regex("\\s+")).firstOrNull()?.toIntOrNull() ?: -1
            } else if (line.startsWith("Gid:")) {
                gid = line.substring(4).trim().split(Regex("\\s+")).firstOrNull()?.toIntOrNull() ?: -1
            }
        }
        return if (uid >= 0 || gid >= 0) uid to gid else null
    }

    fun readSelfPid(): Int? {
        val status = File("/proc/self/status")
        if (!status.canRead()) return null
        for (line in status.readLines()) {
            if (line.startsWith("Pid:")) {
                return line.substring(4).trim().split(Regex("\\s+")).firstOrNull()?.toIntOrNull()
            }
        }
        return null
    }
}
