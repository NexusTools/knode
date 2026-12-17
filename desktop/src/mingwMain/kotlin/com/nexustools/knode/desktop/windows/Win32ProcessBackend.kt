@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.desktop.windows

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.runtime.KNodeMemoryUsage
import com.nexustools.knode.runtime.KNodeProcessBackend
import com.nexustools.knode.runtime.KNodeSignalSupport
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UIntVar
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
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.posix.abort as posixAbort
import platform.windows.CloseHandle
import platform.windows.ERROR_ENVVAR_NOT_FOUND
import platform.windows.ERROR_FILE_NOT_FOUND
import platform.windows.ERROR_INVALID_PARAMETER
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
import platform.windows.LPWSTRVar
import platform.windows.LoadLibraryW
import platform.windows.LocalFree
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

    private val getProcessMemoryInfoFn: CPointer<CFunction<(COpaquePointer?, CPointer<ByteVar>, UInt) -> Int>>? by lazy {
        val kernel32 = GetModuleHandleW("kernel32.dll")
        val k32Sym = kernel32?.let { GetProcAddress(it, "K32GetProcessMemoryInfo") }
        val sym = k32Sym ?: run {
            val psapi = GetModuleHandleW("psapi.dll") ?: LoadLibraryW("psapi.dll")
            psapi?.let { GetProcAddress(it, "GetProcessMemoryInfo") }
        }
        sym?.reinterpret()
    }

    private val ntQueryInformationProcessFn: CPointer<CFunction<(COpaquePointer?, Int, CPointer<ByteVar>, UInt, CPointer<UIntVar>?) -> Int>>? by lazy {
        val ntdll = GetModuleHandleW("ntdll.dll") ?: LoadLibraryW("ntdll.dll")
        ntdll?.let { GetProcAddress(it, "NtQueryInformationProcess") }?.reinterpret()
    }

    private val commandLineToArgvWFn: CPointer<CFunction<(CPointer<UShortVar>?, CPointer<IntVar>?) -> CPointer<LPWSTRVar>?>>? by lazy {
        val shell32 = GetModuleHandleW("shell32.dll") ?: LoadLibraryW("shell32.dll")
        shell32?.let { GetProcAddress(it, "CommandLineToArgvW") }?.reinterpret()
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
        val cmdLinePtr = GetCommandLineW() ?: return@lazy emptyList()
        val toArgvFn = commandLineToArgvWFn ?: return@lazy emptyList()
        memScoped {
            val argc = alloc<IntVar>()
            val argvPtr = toArgvFn(cmdLinePtr, argc.ptr) ?: return@memScoped emptyList()
            try {
                List(argc.value.coerceAtLeast(0)) { i -> argvPtr[i]?.toKString().orEmpty() }
            } finally {
                LocalFree(argvPtr)
            }
        }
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
            throw Win32ErrorTranslator.toSystemException("chdir", ERROR_FILE_NOT_FOUND.toUInt(), path = directory)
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
            if (err == ERROR_ENVVAR_NOT_FOUND.toUInt()) return@memScoped null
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
            if (err != ERROR_ENVVAR_NOT_FOUND.toUInt()) {
                throw Win32ErrorTranslator.toSystemException("unsetenv", err)
            }
        }
    }

    override fun memoryUsage(): KNodeMemoryUsage {
        val fn = getProcessMemoryInfoFn
            ?: throw Win32ErrorTranslator.toSystemException("GetProcessMemoryInfo")
        return memScoped {
            // PROCESS_MEMORY_COUNTERS_EX: DWORD cb (4), DWORD PageFaultCount (4), then 8 SIZE_T fields
            val ptrBytes = sizeOf<COpaquePointerVar>().toInt()
            val structSize = 8 + 8 * ptrBytes
            val raw = allocArray<ByteVar>(structSize)
            for (i in 0 until structSize) raw[i] = 0
            raw.reinterpret<UIntVar>()[0] = structSize.toUInt()
            val ok = fn(GetCurrentProcess(), raw, structSize.toUInt())
            if (ok == 0) {
                throw Win32ErrorTranslator.toSystemException("GetProcessMemoryInfo")
            }
            fun readSizeT(fieldIndex: Int): Long {
                val byteOffset = 8 + fieldIndex * ptrBytes
                return if (ptrBytes == 8) {
                    (raw + byteOffset)!!.reinterpret<kotlinx.cinterop.ULongVar>()[0].toLong()
                } else {
                    (raw + byteOffset)!!.reinterpret<UIntVar>()[0].toLong()
                }
            }
            val rss = readSizeT(1) // WorkingSetSize
            val pagefile = readSizeT(6) // PagefileUsage
            val privateUsage = readSizeT(7) // PrivateUsage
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
        val sigNum = KNodeSignalSupport.parsePosixSignalNumber(signal)
        if (pid <= 0) {
            throw Win32ErrorTranslator.toSystemException("kill", ERROR_INVALID_PARAMETER.toUInt())
        }
        if (sigNum == 0) {
            val hProc = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION.toUInt(), 0, pid.toUInt())
            if (hProc == null) {
                val err = GetLastError()
                if (err == ERROR_INVALID_PARAMETER.toUInt()) return false
                throw Win32ErrorTranslator.toSystemException("kill", err)
            }
            CloseHandle(hProc)
            return true
        }
        if (sigNum !in setOf(1, 2, 3, 6, 9, 15)) {
            throw KNodeUnsupportedCapabilityException(
                capability = "process.kill($pid, $signal)",
                message = "POSIX signal '$signal' ($sigNum) is not supported on Win32"
            )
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
            // PROCESS_BASIC_INFORMATION: 6 pointer-sized fields; slot 5 is InheritedFromUniqueProcessId
            val ptrBytes = sizeOf<COpaquePointerVar>().toInt()
            val pbiSize = 6 * ptrBytes
            val raw = allocArray<ByteVar>(pbiSize)
            for (i in 0 until pbiSize) raw[i] = 0
            val retLen = alloc<UIntVar>()
            val status = fn(GetCurrentProcess(), 0, raw, pbiSize.toUInt(), retLen.ptr)
            if (status < 0) {
                0
            } else if (ptrBytes == 8) {
                (raw + 5 * ptrBytes)!!.reinterpret<kotlinx.cinterop.ULongVar>()[0].toInt()
            } else {
                (raw + 5 * ptrBytes)!!.reinterpret<UIntVar>()[0].toInt()
            }
        }
    }
}
