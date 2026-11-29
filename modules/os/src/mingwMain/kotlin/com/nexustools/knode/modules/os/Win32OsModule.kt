@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.os

import com.nexustools.knode.api.KNodeOsModule
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.desktop.windows.Win32DynamicLibraryLoader
import com.nexustools.knode.desktop.windows.Win32ErrorTranslator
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
import platform.windows.COMPUTER_NAME_FORMAT
import platform.windows.CloseHandle
import platform.windows.GetComputerNameExW
import platform.windows.GetCurrentProcess
import platform.windows.GetCurrentProcessId
import platform.windows.GetLastError
import platform.windows.GetPriorityClass
import platform.windows.GetSystemInfo
import platform.windows.GetTempPathW
import platform.windows.GetTickCount64
import platform.windows.GlobalMemoryStatusEx
import platform.windows.HKEY
import platform.windows.HKEYVar
import platform.windows.HKEY_LOCAL_MACHINE
import platform.windows.KEY_READ
import platform.windows.MEMORYSTATUSEX
import platform.windows.OpenProcess
import platform.windows.PROCESS_QUERY_LIMITED_INFORMATION
import platform.windows.PROCESS_SET_INFORMATION
import platform.windows.REG_DWORD
import platform.windows.REG_SZ
import platform.windows.RegCloseKey
import platform.windows.RegOpenKeyExW
import platform.windows.RegQueryValueExW
import platform.windows.SYSTEM_INFO
import platform.windows.SetPriorityClass

internal class Win32OsModule : KNodeOsModule {
    override val eol: String = "\r\n"
    override val devNull: String = "\\\\.\\nul"

    override fun arch(): String = memScoped {
        val sysInfo = alloc<SYSTEM_INFO>()
        GetSystemInfo(sysInfo.ptr)
        when (sysInfo.wProcessorArchitecture.toInt()) {
            9 -> "x64"
            12 -> "arm64"
            0 -> "ia32"
            5 -> "arm"
            else -> "x64"
        }
    }

    override fun platform(): String = "win32"

    override fun type(): String = "Windows_NT"

    override fun release(): String {
        val info = queryRtlVersion() ?: return "10.0.0"
        return "${info.major}.${info.minor}.${info.build}"
    }

    override fun version(): String {
        val info = queryRtlVersion() ?: return "Windows"
        return "Windows ${info.major}.${info.minor} Build ${info.build}"
    }

    override fun machine(): String = when (arch()) {
        "x64" -> "x86_64"
        "arm64" -> "arm64"
        "ia32" -> "i686"
        else -> "x86_64"
    }

    override fun endianness(): KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN

    override fun hostname(): String = memScoped {
        val sizeVar = alloc<UIntVar>()
        sizeVar.value = 0u
        GetComputerNameExW(COMPUTER_NAME_FORMAT.ComputerNameDnsHostname, null, sizeVar.ptr)
        val count = maxOf(256, sizeVar.value.toInt() + 1)
        val buf = allocArray<UShortVar>(count)
        sizeVar.value = count.toUInt()
        if (GetComputerNameExW(COMPUTER_NAME_FORMAT.ComputerNameDnsHostname, buf, sizeVar.ptr) != 0) {
            buf.toKString()
        } else {
            KNodeProcess.env["COMPUTERNAME"] ?: "localhost"
        }
    }

    override fun homedir(): String =
        KNodeProcess.env["USERPROFILE"]
            ?: run {
                val drive = KNodeProcess.env["HOMEDRIVE"].orEmpty()
                val homePath = KNodeProcess.env["HOMEPATH"].orEmpty()
                (drive + homePath).ifEmpty { "C:\\" }
            }

    override fun tmpdir(): String = memScoped {
        val buf = allocArray<UShortVar>(512)
        val len = GetTempPathW(512u, buf)
        if (len > 0u) {
            val raw = buf.toKString()
            if (raw.length > 3 && (raw.endsWith("\\") || raw.endsWith("/"))) {
                raw.dropLast(1)
            } else {
                raw
            }
        } else {
            KNodeProcess.env["TEMP"] ?: KNodeProcess.env["TMP"] ?: "C:\\Windows\\Temp"
        }
    }

    override fun freemem(): Long = memScoped {
        val status = alloc<MEMORYSTATUSEX>()
        status.dwLength = sizeOf<MEMORYSTATUSEX>().toUInt()
        if (GlobalMemoryStatusEx(status.ptr) == 0) {
            throw Win32ErrorTranslator.toSystemException("GlobalMemoryStatusEx", GetLastError())
        }
        status.ullAvailPhys.toLong()
    }

    override fun totalmem(): Long = memScoped {
        val status = alloc<MEMORYSTATUSEX>()
        status.dwLength = sizeOf<MEMORYSTATUSEX>().toUInt()
        if (GlobalMemoryStatusEx(status.ptr) == 0) {
            throw Win32ErrorTranslator.toSystemException("GlobalMemoryStatusEx", GetLastError())
        }
        status.ullTotalPhys.toLong()
    }

    override fun uptime(): Double = GetTickCount64().toDouble() / 1000.0

    override fun loadavg(): List<Double> = listOf(0.0, 0.0, 0.0)

    override fun cpus(): List<KNodeCpuInfo> = memScoped {
        val sysInfo = alloc<SYSTEM_INFO>()
        GetSystemInfo(sysInfo.ptr)
        val count = maxOf(1, sysInfo.dwNumberOfProcessors.toInt())
        val (model, speed) = readCpuRegistryInfo()
        val timesList = queryNtProcessorPerformanceTimes(count)
        List(count) { idx ->
            KNodeCpuInfo(
                model = model,
                speed = speed,
                times = timesList.getOrElse(idx) { KNodeCpuTimes(0L, 0L, 0L, 0L, 0L) }
            )
        }
    }

    override fun networkInterfaces(): Map<String, List<KNodeNetworkInterfaceInfo>> {
        val fn = fnGetAdaptersAddresses ?: return emptyMap()
        return memScoped {
            val sizeVar = alloc<UIntVar>()
            sizeVar.value = 32_768u
            var buf = ByteArray(sizeVar.value.toInt())
            var rc = buf.usePinned { pinned ->
                fn(0u, 0x0010u, null, pinned.addressOf(0), sizeVar.ptr)
            }
            if (rc == 111u) { // ERROR_BUFFER_OVERFLOW
                val needed = sizeVar.value.toInt().coerceIn(4096, 8 * 1024 * 1024)
                buf = ByteArray(needed)
                rc = buf.usePinned { pinned ->
                    fn(0u, 0x0010u, null, pinned.addressOf(0), sizeVar.ptr)
                }
            }
            if (rc == 232u) return@memScoped emptyMap() // ERROR_NO_DATA
            if (rc != 0u) {
                throw Win32ErrorTranslator.toSystemException("GetAdaptersAddresses", rc)
            }

            val result = linkedMapOf<String, List<KNodeNetworkInterfaceInfo>>()
            buf.usePinned { pinned ->
                var adapterPtr: CPointer<ByteVar>? = pinned.addressOf(0)
                var guard = 0
                while (adapterPtr != null && guard < 1024) {
                    guard++
                    val operStatus = (adapterPtr + 104)!!.reinterpret<UIntVar>().pointed.value.toInt()
                    val ifType = (adapterPtr + 100)!!.reinterpret<UIntVar>().pointed.value.toInt()
                    val isLoopback = ifType == 24
                    if (operStatus == 1) { // IfOperStatusUp
                        val friendlyPtr = (adapterPtr + 72)!!.reinterpret<COpaquePointerVar>().pointed.value
                            ?.reinterpret<UShortVar>()
                        val name = friendlyPtr?.toKString()?.takeIf { it.isNotEmpty() } ?: "if$guard"

                        val macLen = (adapterPtr + 88)!!.reinterpret<UIntVar>().pointed.value.toInt().coerceIn(0, 8)
                        val macBytes = ByteArray(macLen) { idx ->
                            (adapterPtr + 80 + idx)!!.pointed.value
                        }
                        val mac = OsNetworkAddressFormatting.formatMac(macBytes, macLen)

                        val entries = mutableListOf<KNodeNetworkInterfaceInfo>()
                        var unicastPtr: CPointer<ByteVar>? =
                            (adapterPtr + 24)!!.reinterpret<COpaquePointerVar>().pointed.value?.reinterpret()
                        var uGuard = 0
                        while (unicastPtr != null && uGuard < 256) {
                            uGuard++
                            val sockaddrPtr = (unicastPtr + 16)!!.reinterpret<COpaquePointerVar>().pointed.value
                                ?.reinterpret<ByteVar>()
                            val prefixLen = (unicastPtr + 56)!!.reinterpret<UByteVar>().pointed.value.toInt()
                            if (sockaddrPtr != null) {
                                val family = sockaddrPtr.reinterpret<UShortVar>().pointed.value.toInt()
                                when (family) {
                                    2 -> { // AF_INET
                                        val addrBytes = ByteArray(4) { i -> (sockaddrPtr + 4 + i)!!.pointed.value }
                                        val addrStr = OsNetworkAddressFormatting.formatIpv4Bytes(addrBytes)
                                        val validPrefix = prefixLen.coerceIn(0, 32)
                                        entries.add(
                                            KNodeNetworkInterfaceInfo(
                                                address = addrStr,
                                                netmask = OsNetworkAddressFormatting.ipv4PrefixToNetmask(validPrefix),
                                                family = "IPv4",
                                                mac = mac,
                                                internal = isLoopback,
                                                cidr = "$addrStr/$validPrefix",
                                                scopeid = null
                                            )
                                        )
                                    }
                                    23 -> { // AF_INET6
                                        val addrBytes = ByteArray(16) { i -> (sockaddrPtr + 8 + i)!!.pointed.value }
                                        val addrStr = OsNetworkAddressFormatting.formatIpv6Bytes(addrBytes)
                                        val scopeId = (sockaddrPtr + 24)!!.reinterpret<UIntVar>().pointed.value.toInt()
                                        val validPrefix = prefixLen.coerceIn(0, 128)
                                        entries.add(
                                            KNodeNetworkInterfaceInfo(
                                                address = addrStr,
                                                netmask = OsNetworkAddressFormatting.ipv6PrefixToNetmask(validPrefix),
                                                family = "IPv6",
                                                mac = mac,
                                                internal = isLoopback,
                                                cidr = "$addrStr/$validPrefix",
                                                scopeid = scopeId
                                            )
                                        )
                                    }
                                }
                            }
                            unicastPtr = (unicastPtr + 8)!!.reinterpret<COpaquePointerVar>().pointed.value?.reinterpret()
                        }
                        if (entries.isNotEmpty()) {
                            result[name] = entries
                        }
                    }
                    adapterPtr = (adapterPtr + 8)!!.reinterpret<COpaquePointerVar>().pointed.value?.reinterpret()
                }
            }
            result
        }
    }

    override fun userInfo(): KNodeUserInfo {
        val username = readWin32UserName() ?: KNodeProcess.env["USERNAME"].orEmpty()
        return KNodeUserInfo(
            uid = -1,
            gid = -1,
            username = username,
            homedir = homedir(),
            shell = null
        )
    }

    override fun getPriority(pid: Int): Int {
        val targetPid = if (pid == 0) GetCurrentProcessId().toInt() else pid
        if (targetPid < 0) {
            throw KNodeSystemException(code = "ESRCH", errno = -3, syscall = "getPriority", message = "ESRCH: Invalid pid $pid")
        }
        val handle = if (targetPid == GetCurrentProcessId().toInt()) {
            GetCurrentProcess()
        } else {
            OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION.toUInt(), 0, targetPid.toUInt())
                ?: throw Win32ErrorTranslator.toSystemException("OpenProcess", GetLastError())
        }
        val shouldClose = targetPid != GetCurrentProcessId().toInt()
        return try {
            val prioClass = GetPriorityClass(handle)
            if (prioClass == 0u) {
                throw Win32ErrorTranslator.toSystemException("GetPriorityClass", GetLastError())
            }
            win32PriorityClassToNice(prioClass.toInt())
        } finally {
            if (shouldClose) CloseHandle(handle)
        }
    }

    override fun setPriority(pid: Int, priority: Int) {
        if (priority < -20 || priority > 19) {
            throw KNodeException("Priority $priority out of range [-20, 19]", code = "ERR_OUT_OF_RANGE")
        }
        val targetPid = if (pid == 0) GetCurrentProcessId().toInt() else pid
        if (targetPid < 0) {
            throw KNodeSystemException(code = "ESRCH", errno = -3, syscall = "setPriority", message = "ESRCH: Invalid pid $pid")
        }
        val handle = if (targetPid == GetCurrentProcessId().toInt()) {
            GetCurrentProcess()
        } else {
            OpenProcess(PROCESS_SET_INFORMATION.toUInt(), 0, targetPid.toUInt())
                ?: throw Win32ErrorTranslator.toSystemException("OpenProcess", GetLastError())
        }
        val shouldClose = targetPid != GetCurrentProcessId().toInt()
        try {
            val ok = SetPriorityClass(handle, niceToWin32PriorityClass(priority).toUInt())
            if (ok == 0) {
                throw Win32ErrorTranslator.toSystemException("SetPriorityClass", GetLastError())
            }
        } finally {
            if (shouldClose) CloseHandle(handle)
        }
    }

    private data class RtlVersion(val major: Int, val minor: Int, val build: Int)

    private fun queryRtlVersion(): RtlVersion? {
        val fn = fnRtlGetVersion ?: return null
        val buf = ByteArray(284)
        // dwOSVersionInfoSize = 284 (LE)
        buf[0] = (284 and 0xFF).toByte()
        buf[1] = ((284 ushr 8) and 0xFF).toByte()
        val status = buf.usePinned { pinned ->
            fn(pinned.addressOf(0))
        }
        if (status != 0) return null
        val major = readInt32LE(buf, 4)
        val minor = readInt32LE(buf, 8)
        val build = readInt32LE(buf, 12)
        return RtlVersion(major, minor, build)
    }

    private fun readCpuRegistryInfo(): Pair<String, Int> = memScoped {
        val keyVar = alloc<HKEYVar>()
        val rc = RegOpenKeyExW(
            hKey = HKEY_LOCAL_MACHINE,
            lpSubKey = "HARDWARE\\DESCRIPTION\\System\\CentralProcessor\\0",
            ulOptions = 0u,
            samDesired = KEY_READ.toUInt(),
            phkResult = keyVar.ptr
        )
        if (rc != 0) return@memScoped (KNodeProcess.env["PROCESSOR_IDENTIFIER"] ?: "x64") to 0
        val hKey: HKEY? = keyVar.value
        try {
            val typeVar = alloc<UIntVar>()
            val sizeVar = alloc<UIntVar>()
            sizeVar.value = 512u
            val nameBuf = allocArray<UShortVar>(256)
            val nameRc = RegQueryValueExW(
                hKey,
                "ProcessorNameString",
                null,
                typeVar.ptr,
                nameBuf.reinterpret(),
                sizeVar.ptr
            )
            val model = if (nameRc == 0 && typeVar.value.toInt() == REG_SZ) {
                nameBuf.toKString().trim().ifEmpty { "x64" }
            } else {
                KNodeProcess.env["PROCESSOR_IDENTIFIER"] ?: "x64"
            }

            val mhzVar = alloc<UIntVar>()
            sizeVar.value = 4u
            val mhzRc = RegQueryValueExW(
                hKey,
                "~MHz",
                null,
                typeVar.ptr,
                mhzVar.ptr.reinterpret<UByteVar>(),
                sizeVar.ptr
            )
            val speed = if (mhzRc == 0 && typeVar.value.toInt() == REG_DWORD) {
                mhzVar.value.toInt()
            } else {
                0
            }
            model to speed
        } finally {
            RegCloseKey(hKey)
        }
    }

    private fun queryNtProcessorPerformanceTimes(cpuCount: Int): List<KNodeCpuTimes> {
        val fn = fnNtQuerySystemInformation ?: return emptyList()
        val structSize = 48
        val buf = ByteArray(cpuCount * structSize)
        return memScoped {
            val retLen = alloc<UIntVar>()
            val status = buf.usePinned { pinned ->
                fn(8, pinned.addressOf(0), buf.size.toUInt(), retLen.ptr)
            }
            if (status != 0) return@memScoped emptyList()
            val actualCount = minOf(cpuCount, retLen.value.toInt() / structSize)
            List(actualCount) { idx ->
                val base = idx * structSize
                val idle100ns = readInt64LE(buf, base)
                val kernel100ns = readInt64LE(buf, base + 8)
                val user100ns = readInt64LE(buf, base + 16)
                val interrupt100ns = readInt64LE(buf, base + 32)
                val idleMs = idle100ns / 10_000L
                val sysMs = ((kernel100ns - idle100ns).coerceAtLeast(0L)) / 10_000L
                val userMs = user100ns / 10_000L
                val irqMs = interrupt100ns / 10_000L
                KNodeCpuTimes(
                    user = userMs,
                    nice = 0L,
                    sys = sysMs,
                    idle = idleMs,
                    irq = irqMs
                )
            }
        }
    }

    private fun readWin32UserName(): String? {
        val fn = fnGetUserNameW ?: return null
        return memScoped {
            val sizeVar = alloc<UIntVar>()
            sizeVar.value = 256u
            val buf = allocArray<UShortVar>(256)
            if (fn(buf.reinterpret(), sizeVar.ptr) != 0) {
                buf.toKString()
            } else {
                null
            }
        }
    }

    private fun readInt32LE(buf: ByteArray, offset: Int): Int =
        (buf[offset].toInt() and 0xFF) or
            ((buf[offset + 1].toInt() and 0xFF) shl 8) or
            ((buf[offset + 2].toInt() and 0xFF) shl 16) or
            ((buf[offset + 3].toInt() and 0xFF) shl 24)

    private fun readInt64LE(buf: ByteArray, offset: Int): Long {
        var acc = 0L
        for (i in 0 until 8) {
            acc = acc or ((buf[offset + i].toLong() and 0xFFL) shl (i * 8))
        }
        return acc
    }

    private fun win32PriorityClassToNice(prioClass: Int): Int = when (prioClass) {
        0x00000040 -> 19
        0x00004000 -> 10
        0x00000020 -> 0
        0x00008000 -> -7
        0x00000080 -> -14
        0x00000100 -> -20
        else -> 0
    }

    private fun niceToWin32PriorityClass(priority: Int): Int = when {
        priority < -14 -> 0x00000100
        priority < -7 -> 0x00000080
        priority < 0 -> 0x00008000
        priority == 0 -> 0x00000020
        priority <= 10 -> 0x00004000
        else -> 0x00000040
    }

    private companion object {
        private val ntdllModule by lazy { Win32DynamicLibraryLoader.openLibraryOrNull("ntdll") }
        private val iphlpapiModule by lazy { Win32DynamicLibraryLoader.openLibraryOrNull("iphlpapi") }
        private val advapi32Module by lazy { Win32DynamicLibraryLoader.openLibraryOrNull("advapi32") }

        private val fnRtlGetVersion: CPointer<CFunction<(COpaquePointer) -> Int>>? by lazy {
            ntdllModule?.let { Win32DynamicLibraryLoader.getProcAddress(it, "RtlGetVersion")?.reinterpret() }
        }

        private val fnNtQuerySystemInformation: CPointer<
            CFunction<(Int, COpaquePointer, UInt, CPointer<UIntVar>) -> Int>
        >? by lazy {
            ntdllModule?.let { Win32DynamicLibraryLoader.getProcAddress(it, "NtQuerySystemInformation")?.reinterpret() }
        }

        private val fnGetAdaptersAddresses: CPointer<
            CFunction<(UInt, UInt, COpaquePointer?, COpaquePointer?, CPointer<UIntVar>) -> UInt>
        >? by lazy {
            iphlpapiModule?.let { Win32DynamicLibraryLoader.getProcAddress(it, "GetAdaptersAddresses")?.reinterpret() }
        }

        private val fnGetUserNameW: CPointer<
            CFunction<(COpaquePointer, CPointer<UIntVar>) -> Int>
        >? by lazy {
            advapi32Module?.let { Win32DynamicLibraryLoader.getProcAddress(it, "GetUserNameW")?.reinterpret() }
        }
    }
}
