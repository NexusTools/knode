@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.desktop.windows

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.runtime.KNodeMemoryUsage
import com.nexustools.knode.runtime.KNodeProcessBackend
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.posix.abort as posixAbort
import platform.windows.CloseHandle
import platform.windows.ExitProcess
import platform.windows.FreeEnvironmentStringsW
import platform.windows.GetCommandLineW
import platform.windows.GetCurrentDirectoryW
import platform.windows.GetCurrentProcess
import platform.windows.GetCurrentProcessId
import platform.windows.GetEnvironmentStringsW
import platform.windows.GetEnvironmentVariableW
import platform.windows.GetLastError
import platform.windows.GetModuleFileNameW
import platform.windows.GetModuleHandleW
import platform.windows.GetProcAddress
import platform.windows.LARGE_INTEGER
import platform.windows.LoadLibraryW
import platform.windows.OpenProcess
import platform.windows.PROCESS_QUERY_LIMITED_INFORMATION
import platform.windows.PROCESS_TERMINATE
import platform.windows.QueryPerformanceCounter
import platform.windows.QueryPerformanceFrequency
import platform.windows.STD_ERROR_HANDLE
import platform.windows.STD_INPUT_HANDLE
import platform.windows.STD_OUTPUT_HANDLE
import platform.windows.SetCurrentDirectoryW
import platform.windows.SetEnvironmentVariableW
import platform.windows.TerminateProcess
import kotlin.native.CpuArchitecture
import kotlin.native.Platform
import kotlin.system.exitProcess

/**
 * Windows Win32 implementation of [KNodeProcessBackend] backed by `GetCurrentProcessId`,
 * `GetEnvironmentStringsW`, `GetCurrentDirectoryW`, `SetCurrentDirectoryW`,
 * `QueryPerformanceCounter`, and `GetProcessMemoryInfo` (`psapi.dll` / `kernel32.dll`).
 */
open class Win32ProcessBackend : KNodeProcessBackend {
    private val qpcFrequency: Long = memScoped {
        val freq = alloc<LARGE_INTEGER>()
        if (QueryPerformanceFrequency(freq.ptr) != 0 && freq.QuadPart > 0L) {
            freq.QuadPart
        } else {
            10_000_000L
        }
    }

    private val getProcessMemoryInfoFn: CPointer<CFunction<(COpaquePointer?, CPointer<ULongVar>, UInt) -> Int>>? by lazy {
        val kernel32 = GetModuleHandleW("kernel32.dll")
        val k32Sym = kernel32?.let { GetProcAddress(it, "K32GetProcessMemoryInfo") }
        val sym = k32Sym ?: run {
            val psapi = GetModuleHandleW("psapi.dll") ?: LoadLibraryW("psapi.dll")
            psapi?.let { GetProcAddress(it, "GetProcessMemoryInfo") }
        }
        sym?.reinterpret()
    }

    private val ntQueryInformationProcessFn: CPointer<CFunction<(COpaquePointer?, Int, CPointer<ULongVar>, UInt, CPointer<UIntVar>?) -> Int>>? by lazy {
        val ntdll = GetModuleHandleW("ntdll.dll") ?: LoadLibraryW("ntdll.dll")
        ntdll?.let { GetProcAddress(it, "NtQueryInformationProcess") }?.reinterpret()
    }

    override val pid: Int
        get() = GetCurrentProcessId().toInt()

    override val ppid: Int
        get() = queryParentPid()

    override val platform: String = "win32"

    override val arch: String
        get() = when (Platform.cpuArchitecture) {
            CpuArchitecture.X64 -> "x64"
            CpuArchitecture.ARM64 -> "arm64"
            CpuArchitecture.X86 -> "ia32"
            else -> "x64"
        }

    override val argv: List<String> by lazy {
        val raw = GetCommandLineW()?.toKString().orEmpty()
        parseWindowsCommandLine(raw)
    }

    override val execPath: String
        get() = memScoped {
            var cap = 1024
            while (cap <= 32768) {
                val buf = allocArray<UShortVar>(cap)
                val len = GetModuleFileNameW(null, buf, cap.toUInt()).toInt()
                if (len == 0) return@memScoped ""
                if (len < cap - 1) {
                    return@memScoped buf.toKString()
                }
                cap *= 2
            }
            ""
        }

    override val execArgv: List<String> = emptyList()

    override val stdin: KNodeReadable = Win32StdReadable(STD_INPUT_HANDLE)
    override val stdout: KNodeWritable = Win32StdWritable(STD_OUTPUT_HANDLE)
    override val stderr: KNodeWritable = Win32StdWritable(STD_ERROR_HANDLE)

    override fun cwd(): String = memScoped {
        val needed = GetCurrentDirectoryW(0u, null)
        if (needed == 0u) {
            throw Win32ErrorTranslator.toSystemException("cwd")
        }
        val buf = allocArray<UShortVar>(needed.toInt())
        val written = GetCurrentDirectoryW(needed, buf)
        if (written == 0u) {
            throw Win32ErrorTranslator.toSystemException("cwd")
        }
        buf.toKString()
    }

    override fun chdir(directory: String) {
        if (directory.isBlank()) {
            throw Win32ErrorTranslator.toSystemException("chdir", 2u, path = directory)
        }
        if (SetCurrentDirectoryW(directory) == 0) {
            throw Win32ErrorTranslator.toSystemException("chdir", path = directory)
        }
    }

    override fun envSnapshot(): Map<String, String> {
        val block = GetEnvironmentStringsW() ?: return emptyMap()
        return try {
            val out = LinkedHashMap<String, String>()
            var cursor = block
            while (true) {
                if (cursor[0].toInt() == 0) break
                var codeUnits = 0
                while (cursor[codeUnits].toInt() != 0) {
                    codeUnits++
                }
                val entry = cursor.toKString()
                val eq = entry.indexOf('=')
                if (eq > 0) {
                    out[entry.substring(0, eq)] = entry.substring(eq + 1)
                }
                cursor = (cursor + (codeUnits + 1))!!
            }
            out
        } finally {
            FreeEnvironmentStringsW(block)
        }
    }

    override fun getEnv(name: String): String? = memScoped {
        val probe = allocArray<UShortVar>(1)
        val needed = GetEnvironmentVariableW(name, probe, 1u)
        if (needed == 0u) {
            val err = GetLastError()
            if (err == 203u) return@memScoped null
            return@memScoped ""
        }
        val cap = needed.toInt() + 1
        val buf = allocArray<UShortVar>(cap)
        val actual = GetEnvironmentVariableW(name, buf, cap.toUInt())
        if (actual == 0u) null else buf.toKString()
    }

    override fun setEnv(name: String, value: String) {
        if (SetEnvironmentVariableW(name, value) == 0) {
            throw Win32ErrorTranslator.toSystemException("setenv")
        }
    }

    override fun unsetEnv(name: String) {
        if (SetEnvironmentVariableW(name, null) == 0) {
            val err = GetLastError()
            if (err != 203u) {
                throw Win32ErrorTranslator.toSystemException("unsetenv", err)
            }
        }
    }

    override fun memoryUsage(): KNodeMemoryUsage {
        val fn = getProcessMemoryInfoFn
            ?: throw Win32ErrorTranslator.toSystemException("GetProcessMemoryInfo")
        return memScoped {
            // PROCESS_MEMORY_COUNTERS_EX on x64 is 80 bytes (10 x 64-bit slots):
            // [0] cb+PageFaultCount, [2] WorkingSetSize, [7] PagefileUsage, [9] PrivateUsage
            val counters = allocArray<ULongVar>(10)
            for (i in 0 until 10) counters[i] = 0uL
            counters[0] = 80uL
            val ok = fn(GetCurrentProcess(), counters, 80u)
            if (ok == 0) {
                throw Win32ErrorTranslator.toSystemException("GetProcessMemoryInfo")
            }
            val rss = counters[2].toLong()
            val pagefile = counters[7].toLong()
            val privateUsage = counters[9].toLong()
            val heapEstimate = if (privateUsage > 0L) privateUsage else pagefile
            KNodeMemoryUsage(
                rss = rss,
                heapTotal = maxOf(heapEstimate, rss),
                heapUsed = heapEstimate,
                external = 0L,
                arrayBuffers = 0L
            )
        }
    }

    override fun hrtimeNanos(): Long = memScoped {
        val counter = alloc<LARGE_INTEGER>()
        if (QueryPerformanceCounter(counter.ptr) == 0) {
            throw Win32ErrorTranslator.toSystemException("QueryPerformanceCounter")
        }
        val ticks = counter.QuadPart
        (ticks / qpcFrequency) * 1_000_000_000L + ((ticks % qpcFrequency) * 1_000_000_000L) / qpcFrequency
    }

    override fun exit(code: Int): Nothing {
        ExitProcess(code.toUInt())
        exitProcess(code)
    }

    override fun abort(): Nothing {
        posixAbort()
        throw KNodeException("Process aborted", code = "ERR_PROCESS_ABORTED")
    }

    override fun kill(pid: Int, signal: String): Boolean {
        if (pid <= 0) {
            throw Win32ErrorTranslator.toSystemException("kill", 87u)
        }
        val norm = signal.trim().uppercase()
        if (norm == "" || norm == "0") {
            val hProc = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION.toUInt(), 0, pid.toUInt())
            if (hProc == null) {
                val err = GetLastError()
                if (err == 87u) return false
                throw Win32ErrorTranslator.toSystemException("kill", err)
            }
            CloseHandle(hProc)
            return true
        }
        val hProc = OpenProcess(PROCESS_TERMINATE.toUInt(), 0, pid.toUInt())
            ?: throw Win32ErrorTranslator.toSystemException("kill")
        return try {
            if (TerminateProcess(hProc, 1u) == 0) {
                throw Win32ErrorTranslator.toSystemException("kill")
            }
            true
        } finally {
            CloseHandle(hProc)
        }
    }

    private fun queryParentPid(): Int {
        val fn = ntQueryInformationProcessFn ?: return 0
        return memScoped {
            // PROCESS_BASIC_INFORMATION on 64-bit Windows is 48 bytes (6 x 64-bit slots):
            // slot 5 (offset 40) = InheritedFromUniqueProcessId
            val pbi = allocArray<ULongVar>(6)
            for (i in 0 until 6) pbi[i] = 0uL
            val retLen = alloc<UIntVar>()
            val status = fn(GetCurrentProcess(), 0, pbi, 48u, retLen.ptr)
            if (status >= 0) pbi[5].toInt() else 0
        }
    }

    private fun parseWindowsCommandLine(cmdLine: String): List<String> {
        if (cmdLine.isBlank()) return emptyList()
        val tokens = ArrayList<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < cmdLine.length) {
            val ch = cmdLine[i]
            when {
                ch == '"' -> inQuotes = !inQuotes
                (ch == ' ' || ch == '\t') && !inQuotes -> {
                    if (current.isNotEmpty()) {
                        tokens.add(current.toString())
                        current.clear()
                    }
                }
                else -> current.append(ch)
            }
            i++
        }
        if (current.isNotEmpty()) {
            tokens.add(current.toString())
        }
        return tokens
    }
}
