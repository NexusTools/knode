@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlin.concurrent.atomics.ExperimentalAtomicApi::class
)

package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.desktop.windows.Win32ErrorTranslator
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeExecOptions
import com.nexustools.knode.model.KNodeSpawnOptions
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.KNodeProcess
import kotlinx.cinterop.COpaque
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toCPointer
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.windows.CancelIoEx
import platform.windows.CancelSynchronousIo
import platform.windows.CloseHandle
import platform.windows.CreatePipe
import platform.windows.CreateProcessW
import platform.windows.DUPLICATE_SAME_ACCESS
import platform.windows.DuplicateHandle
import platform.windows.ERROR_BROKEN_PIPE
import platform.windows.ERROR_HANDLE_EOF
import platform.windows.ERROR_OPERATION_ABORTED
import platform.windows.FALSE
import platform.windows.GetCurrentProcess
import platform.windows.GetCurrentThread
import platform.windows.GetExitCodeProcess
import platform.windows.GetLastError
import platform.windows.HANDLE
import platform.windows.HANDLEVar
import platform.windows.HANDLE_FLAG_INHERIT
import platform.windows.INFINITE
import platform.windows.PROCESS_INFORMATION
import platform.windows.ReadFile
import platform.windows.SECURITY_ATTRIBUTES
import platform.windows.STARTF_USESTDHANDLES
import platform.windows.STARTUPINFOW
import platform.windows.SetEnvironmentVariableW
import platform.windows.SetHandleInformation
import platform.windows.TRUE
import platform.windows.TerminateProcess
import platform.windows.WaitForSingleObject
import platform.windows.WriteFile
import kotlin.concurrent.atomics.AtomicBoolean

internal actual object PlatformChildProcess {
    actual val isWindows: Boolean = true

    actual fun buildExecShellCommand(command: String, options: KNodeExecOptions): Pair<String, List<String>> {
        val shell = options.shell ?: (getWinEnv("ComSpec") ?: "cmd.exe")
        return if (shell.lowercase().endsWith("cmd") || shell.lowercase().endsWith("cmd.exe")) {
            shell to listOf("/d", "/s", "/c", command)
        } else {
            shell to listOf("-c", command)
        }
    }

    actual fun spawnProcess(
        command: String,
        args: List<String>,
        options: KNodeSpawnOptions
    ): ChildProcessBackendHandle = spawnProcessInternal(command, args, options, ipcEnabled = false)

    actual fun spawnProcessWithIpc(
        command: String,
        args: List<String>,
        options: KNodeSpawnOptions
    ): ChildProcessBackendHandle = spawnProcessInternal(command, args, options, ipcEnabled = true)

    actual fun openInheritedIpcChannel(): ChildProcessIpcTransport? {
        val inHandleVal = getWinEnv("KNODE_CHANNEL_IN_HANDLE")?.toLongOrNull() ?: return null
        val outHandleVal = getWinEnv("KNODE_CHANNEL_OUT_HANDLE")?.toLongOrNull() ?: return null
        val inHandle = inHandleVal.toCPointer<COpaque>() ?: return null
        val outHandle = outHandleVal.toCPointer<COpaque>() ?: return null
        SetHandleInformation(inHandle, HANDLE_FLAG_INHERIT.toUInt(), 0u)
        SetHandleInformation(outHandle, HANDLE_FLAG_INHERIT.toUInt(), 0u)
        SetEnvironmentVariableW("KNODE_CHANNEL_IN_HANDLE", null)
        SetEnvironmentVariableW("KNODE_CHANNEL_OUT_HANDLE", null)
        return Win32IpcTransport(inHandle, outHandle)
    }

    private fun spawnProcessInternal(
        command: String,
        args: List<String>,
        options: KNodeSpawnOptions,
        ipcEnabled: Boolean
    ): ChildProcessBackendHandle = memScoped {
        val sa = alloc<SECURITY_ATTRIBUTES>()
        sa.nLength = sizeOf<SECURITY_ATTRIBUTES>().toUInt()
        sa.bInheritHandle = TRUE
        sa.lpSecurityAttributesOrNullFix(sa)

        val stdinRead = alloc<HANDLEVar>()
        val stdinWrite = alloc<HANDLEVar>()
        val stdoutRead = alloc<HANDLEVar>()
        val stdoutWrite = alloc<HANDLEVar>()
        val stderrRead = alloc<HANDLEVar>()
        val stderrWrite = alloc<HANDLEVar>()

        if (CreatePipe(stdinRead.ptr, stdinWrite.ptr, sa.ptr, 0u) == 0) {
            throw Win32ErrorTranslator.toSystemException("CreatePipe", GetLastError())
        }
        if (CreatePipe(stdoutRead.ptr, stdoutWrite.ptr, sa.ptr, 0u) == 0) {
            CloseHandle(stdinRead.value)
            CloseHandle(stdinWrite.value)
            throw Win32ErrorTranslator.toSystemException("CreatePipe", GetLastError())
        }
        if (CreatePipe(stderrRead.ptr, stderrWrite.ptr, sa.ptr, 0u) == 0) {
            CloseHandle(stdinRead.value)
            CloseHandle(stdinWrite.value)
            CloseHandle(stdoutRead.value)
            CloseHandle(stdoutWrite.value)
            throw Win32ErrorTranslator.toSystemException("CreatePipe", GetLastError())
        }

        val ipcInRead = alloc<HANDLEVar>()
        val ipcInWrite = alloc<HANDLEVar>()
        val ipcOutRead = alloc<HANDLEVar>()
        val ipcOutWrite = alloc<HANDLEVar>()
        if (ipcEnabled) {
            if (CreatePipe(ipcInRead.ptr, ipcInWrite.ptr, sa.ptr, 0u) == 0) {
                val err = GetLastError()
                CloseHandle(stdinRead.value); CloseHandle(stdinWrite.value)
                CloseHandle(stdoutRead.value); CloseHandle(stdoutWrite.value)
                CloseHandle(stderrRead.value); CloseHandle(stderrWrite.value)
                throw Win32ErrorTranslator.toSystemException("CreatePipe", err)
            }
            if (CreatePipe(ipcOutRead.ptr, ipcOutWrite.ptr, sa.ptr, 0u) == 0) {
                val err = GetLastError()
                CloseHandle(stdinRead.value); CloseHandle(stdinWrite.value)
                CloseHandle(stdoutRead.value); CloseHandle(stdoutWrite.value)
                CloseHandle(stderrRead.value); CloseHandle(stderrWrite.value)
                CloseHandle(ipcInRead.value); CloseHandle(ipcInWrite.value)
                throw Win32ErrorTranslator.toSystemException("CreatePipe", err)
            }
            SetHandleInformation(ipcInWrite.value, HANDLE_FLAG_INHERIT.toUInt(), 0u)
            SetHandleInformation(ipcOutRead.value, HANDLE_FLAG_INHERIT.toUInt(), 0u)
        }

        // Parent ends must NOT be inherited by child so EOF triggers reliably when closed.
        SetHandleInformation(stdinWrite.value, HANDLE_FLAG_INHERIT.toUInt(), 0u)
        SetHandleInformation(stdoutRead.value, HANDLE_FLAG_INHERIT.toUInt(), 0u)
        SetHandleInformation(stderrRead.value, HANDLE_FLAG_INHERIT.toUInt(), 0u)

        val si = alloc<STARTUPINFOW>()
        si.cb = sizeOf<STARTUPINFOW>().toUInt()
        si.dwFlags = STARTF_USESTDHANDLES.toUInt()
        si.hStdInput = stdinRead.value
        si.hStdOutput = stdoutWrite.value
        si.hStdError = stderrWrite.value

        val pi = alloc<PROCESS_INFORMATION>()
        val cmdLineStr = buildWindowsCommandLine(command, args)
        val cmdBuf = cmdLineStr.toNullTerminatedUtf16(this)

        var flags = CREATE_UNICODE_ENVIRONMENT
        if (options.windowsHide) flags = flags or CREATE_NO_WINDOW
        if (options.detached) flags = flags or CREATE_NEW_PROCESS_GROUP

        val effectiveEnv = if (ipcEnabled) {
            LinkedHashMap<String, String>(options.env ?: KNodeProcess.env).apply {
                put("KNODE_CHANNEL_IN_HANDLE", ipcInRead.value!!.rawValue.toLong().toString())
                put("KNODE_CHANNEL_OUT_HANDLE", ipcOutWrite.value!!.rawValue.toLong().toString())
            }
        } else {
            options.env
        }
        val envPtr = effectiveEnv?.let { encodeEnvBlock(it, this) }
        val ok = CreateProcessW(
            lpApplicationName = null,
            lpCommandLine = cmdBuf,
            lpProcessAttributes = null,
            lpThreadAttributes = null,
            bInheritHandles = TRUE,
            dwCreationFlags = flags,
            lpEnvironment = envPtr,
            lpCurrentDirectory = options.cwd,
            lpStartupInfo = si.ptr,
            lpProcessInformation = pi.ptr
        )

        CloseHandle(stdinRead.value)
        CloseHandle(stdoutWrite.value)
        CloseHandle(stderrWrite.value)
        if (ipcEnabled) {
            CloseHandle(ipcInRead.value)
            CloseHandle(ipcOutWrite.value)
        }

        if (ok == 0) {
            val err = GetLastError()
            CloseHandle(stdinWrite.value)
            CloseHandle(stdoutRead.value)
            CloseHandle(stderrRead.value)
            if (ipcEnabled) {
                CloseHandle(ipcInWrite.value)
                CloseHandle(ipcOutRead.value)
            }
            throw Win32ErrorTranslator.toSystemException("CreateProcessW", err, command)
        }

        CloseHandle(pi.hThread)
        val ipcTransport = if (ipcEnabled) {
            Win32IpcTransport(ipcOutRead.value!!, ipcInWrite.value!!)
        } else {
            null
        }
        Win32ProcessHandle(
            processHandle = pi.hProcess!!,
            pid = pi.dwProcessId.toInt(),
            stdinWrite = stdinWrite.value!!,
            stdoutRead = stdoutRead.value!!,
            stderrRead = stderrRead.value!!,
            ipcTransport = ipcTransport
        )
    }

    private fun SECURITY_ATTRIBUTES.lpSecurityAttributesOrNullFix(sa: SECURITY_ATTRIBUTES) {
        sa.lpSecurityDescriptor = null
    }

    private fun String.toNullTerminatedUtf16(scope: kotlinx.cinterop.MemScope): kotlinx.cinterop.CPointer<UShortVar> {
        val arr = scope.allocArray<UShortVar>(this.length + 1)
        for (i in this.indices) arr[i] = this[i].code.toUShort()
        arr[this.length] = 0u
        return arr
    }

    private fun encodeEnvBlock(env: Map<String, String>, scope: kotlinx.cinterop.MemScope): kotlinx.cinterop.COpaquePointer {
        val sorted = env.entries.sortedWith(Comparator { a, b ->
            a.key.compareTo(b.key, ignoreCase = true)
        })
        val chars = ArrayList<UShort>()
        for ((k, v) in sorted) {
            val entry = "$k=$v"
            for (ch in entry) chars.add(ch.code.toUShort())
            chars.add(0u)
        }
        chars.add(0u)
        val arr = scope.allocArray<UShortVar>(chars.size)
        for (i in chars.indices) arr[i] = chars[i]
        return arr.reinterpret()
    }

    private fun buildWindowsCommandLine(command: String, args: List<String>): String {
        val isCmd = command.lowercase().endsWith("cmd") || command.lowercase().endsWith("cmd.exe")
        if (isCmd && args.size >= 2 && (args[args.size - 2] == "/c" || args[args.size - 2] == "/C")) {
            val prefix = args.dropLast(1).joinToString(" ") { quoteWinArg(it) }
            val rawShellCmd = args.last()
            return "${quoteWinArg(command)} $prefix \"$rawShellCmd\""
        }
        val all = ArrayList<String>(1 + args.size)
        all.add(quoteWinArg(command))
        for (a in args) all.add(quoteWinArg(a))
        return all.joinToString(" ")
    }

    private fun quoteWinArg(arg: String): String {
        if (arg.isNotEmpty() && arg.none { it == ' ' || it == '\t' || it == '"' || it == '\n' }) {
            return arg
        }
        val sb = StringBuilder("\"")
        var backslashes = 0
        for (c in arg) {
            when (c) {
                '\\' -> backslashes++
                '"' -> {
                    repeat(backslashes * 2 + 1) { sb.append('\\') }
                    sb.append('"')
                    backslashes = 0
                }
                else -> {
                    repeat(backslashes) { sb.append('\\') }
                    backslashes = 0
                    sb.append(c)
                }
            }
        }
        repeat(backslashes * 2) { sb.append('\\') }
        sb.append('"')
        return sb.toString()
    }

    private fun getWinEnv(name: String): String? = memScoped {
        var cap = 256u
        while (true) {
            val buf = allocArray<UShortVar>(cap.toInt())
            val len = platform.windows.GetEnvironmentVariableW(name, buf, cap)
            if (len == 0u) return@memScoped null
            if (len < cap) return@memScoped buf.toKString()
            cap = len + 1u
        }
        @Suppress("UNREACHABLE_CODE")
        null
    }

    private class Win32IpcTransport(
        private val readHandle: HANDLE,
        private val writeHandle: HANDLE
    ) : ChildProcessIpcTransport {
        private val lock = KNodePlatformLock()
        private val closedFlag = AtomicBoolean(false)
        private var handlesClosed = false
        private var activeReaders = 0
        private var readerThreadHandle: HANDLE? = null

        override fun writeAll(data: ByteArray): Boolean {
            if (data.isEmpty()) return !closedFlag.load()
            if (closedFlag.load()) return false
            memScoped {
                val written = alloc<UIntVar>()
                var off = 0
                data.usePinned { pin ->
                    while (off < data.size) {
                        if (closedFlag.load()) return@memScoped false
                        written.value = 0u
                        val ok = WriteFile(writeHandle, pin.addressOf(off), (data.size - off).toUInt(), written.ptr, null)
                        if (ok == 0) {
                            val err = GetLastError().toInt()
                            if (err == ERROR_BROKEN_PIPE || err == ERROR_OPERATION_ABORTED || closedFlag.load()) {
                                return@memScoped false
                            }
                            throw Win32ErrorTranslator.toSystemException("WriteFile", err.toUInt())
                        }
                        val step = written.value.toInt()
                        if (step <= 0) return@memScoped false
                        off += step
                    }
                }
            }
            return true
        }

        override fun readChunk(maxBytes: Int): ByteArray? {
            val duplicated = memScoped {
                val out = alloc<HANDLEVar>()
                val ok = DuplicateHandle(
                    GetCurrentProcess(),
                    GetCurrentThread(),
                    GetCurrentProcess(),
                    out.ptr,
                    0u,
                    FALSE,
                    DUPLICATE_SAME_ACCESS.toUInt()
                )
                if (ok != 0) out.value else null
            }
            val entered = lock.withLock {
                if (closedFlag.load() || handlesClosed) {
                    false
                } else {
                    activeReaders++
                    readerThreadHandle = duplicated
                    true
                }
            }
            if (!entered) {
                if (duplicated != null) CloseHandle(duplicated)
                return null
            }
            try {
                return memScoped {
                    val buf = ByteArray(maxBytes.coerceAtLeast(1024))
                    val bytesRead = alloc<UIntVar>()
                    val ok = buf.usePinned { pin ->
                        ReadFile(readHandle, pin.addressOf(0), buf.size.toUInt(), bytesRead.ptr, null)
                    }
                    if (ok == 0) {
                        val err = GetLastError().toInt()
                        if (err == ERROR_BROKEN_PIPE || err == ERROR_HANDLE_EOF || err == ERROR_OPERATION_ABORTED || closedFlag.load()) {
                            return@memScoped null
                        }
                        throw Win32ErrorTranslator.toSystemException("ReadFile", err.toUInt())
                    }
                    val n = bytesRead.value.toInt()
                    if (n <= 0) null else buf.copyOf(n)
                }
            } finally {
                val toCloseThread = lock.withLock {
                    activeReaders--
                    val curThread = readerThreadHandle
                    readerThreadHandle = null
                    if (closedFlag.load() && activeReaders == 0 && !handlesClosed) {
                        handlesClosed = true
                        CloseHandle(readHandle)
                        CloseHandle(writeHandle)
                    }
                    curThread
                }
                if (toCloseThread != null) CloseHandle(toCloseThread)
            }
        }

        override fun close() {
            if (!closedFlag.compareAndSet(false, true)) return
            val threadToCancel = lock.withLock {
                CancelIoEx(readHandle, null)
                val t = readerThreadHandle
                if (activeReaders == 0 && !handlesClosed) {
                    handlesClosed = true
                    CloseHandle(readHandle)
                    CloseHandle(writeHandle)
                }
                t
            }
            if (threadToCancel != null) {
                CancelSynchronousIo(threadToCancel)
            }
        }
    }

    private class Win32ProcessHandle(
        private val processHandle: HANDLE,
        override val pid: Int,
        private val stdinWrite: HANDLE,
        private val stdoutRead: HANDLE,
        private val stderrRead: HANDLE,
        override val ipcTransport: ChildProcessIpcTransport?
    ) : ChildProcessBackendHandle {
        private val lock = KNodePlatformLock()
        private var closed = false
        private var stdinClosed = false
        private var stdoutClosed = false
        private var stderrClosed = false

        override fun writeStdin(data: ByteArray) {
            if (data.isEmpty() || lock.withLock { stdinClosed || closed }) return
            memScoped {
                val written = alloc<UIntVar>()
                var off = 0
                data.usePinned { pin ->
                    while (off < data.size) {
                        val ok = WriteFile(stdinWrite, pin.addressOf(off), (data.size - off).toUInt(), written.ptr, null)
                        if (ok == 0) {
                            throw Win32ErrorTranslator.toSystemException("WriteFile", GetLastError())
                        }
                        val step = written.value.toInt()
                        if (step <= 0) break
                        off += step
                    }
                }
            }
        }

        override fun closeStdin() {
            val closeNow = lock.withLock {
                if (stdinClosed) false else {
                    stdinClosed = true
                    true
                }
            }
            if (closeNow) CloseHandle(stdinWrite)
        }

        override fun readStdoutChunk(maxBytes: Int): ByteArray? {
            val out = readPipe(stdoutRead, maxBytes)
            if (out == null) {
                val closeNow = lock.withLock {
                    if (stdoutClosed) false else {
                        stdoutClosed = true
                        true
                    }
                }
                if (closeNow) CloseHandle(stdoutRead)
            }
            return out
        }

        override fun readStderrChunk(maxBytes: Int): ByteArray? {
            val out = readPipe(stderrRead, maxBytes)
            if (out == null) {
                val closeNow = lock.withLock {
                    if (stderrClosed) false else {
                        stderrClosed = true
                        true
                    }
                }
                if (closeNow) CloseHandle(stderrRead)
            }
            return out
        }

        override fun waitForExit(): Pair<Int?, String?> = memScoped {
            WaitForSingleObject(processHandle, INFINITE)
            val exitVar = alloc<UIntVar>()
            val ok = GetExitCodeProcess(processHandle, exitVar.ptr)
            val code = if (ok != 0) exitVar.value.toInt() else null
            code to null
        }

        override fun kill(signal: String): Boolean {
            if (lock.withLock { closed }) return false
            val code = if (signal == "SIGTERM") 143u else 137u
            return TerminateProcess(processHandle, code) != 0
        }

        override fun close() {
            val (cIn, cOut, cErr, cProc) = lock.withLock {
                if (closed) {
                    listOf(false, false, false, false)
                } else {
                    closed = true
                    val rIn = !stdinClosed
                    val rOut = !stdoutClosed
                    val rErr = !stderrClosed
                    stdinClosed = true
                    stdoutClosed = true
                    stderrClosed = true
                    listOf(rIn, rOut, rErr, true)
                }
            }
            if (cIn) CloseHandle(stdinWrite)
            if (cOut) CloseHandle(stdoutRead)
            if (cErr) CloseHandle(stderrRead)
            if (cProc) CloseHandle(processHandle)
            ipcTransport?.close()
        }

        private fun readPipe(handle: HANDLE, maxBytes: Int): ByteArray? = memScoped {
            if (lock.withLock { closed }) return@memScoped null
            val buf = ByteArray(maxBytes.coerceAtLeast(1024))
            val bytesRead = alloc<UIntVar>()
            val ok = buf.usePinned { pin ->
                ReadFile(handle, pin.addressOf(0), buf.size.toUInt(), bytesRead.ptr, null)
            }
            if (ok == 0) {
                val err = GetLastError().toInt()
                if (err == ERROR_BROKEN_PIPE || err == ERROR_HANDLE_EOF || lock.withLock { closed }) {
                    return@memScoped null
                }
                throw Win32ErrorTranslator.toSystemException("ReadFile", err.toUInt())
            }
            val n = bytesRead.value.toInt()
            if (n <= 0) null else buf.copyOf(n)
        }
    }

    private const val CREATE_NO_WINDOW: UInt = 0x08000000u
    private const val CREATE_NEW_PROCESS_GROUP: UInt = 0x00000200u
    private const val CREATE_UNICODE_ENVIRONMENT: UInt = 0x00000400u
}
