@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeExecOptions
import com.nexustools.knode.model.KNodeSpawnOptions
import com.nexustools.knode.modules.childprocess.posixspawn.knode_fork_exec_child
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.KNodeProcess
import kotlinx.cinterop.AutofreeScope
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.cstr
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.set
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.posix.AF_UNIX
import platform.posix.EINTR
import platform.posix.EPIPE
import platform.posix.FD_CLOEXEC
import platform.posix.F_DUPFD
import platform.posix.F_SETFD
import platform.posix.SIGABRT
import platform.posix.SIGHUP
import platform.posix.SIGINT
import platform.posix.SIGKILL
import platform.posix.SIGQUIT
import platform.posix.SIGTERM
import platform.posix.SIGUSR1
import platform.posix.SIGUSR2
import platform.posix.SOCK_STREAM
import platform.posix.X_OK
import platform.posix.access
import platform.posix.close
import platform.posix.fcntl
import platform.posix.getenv
import platform.posix.kill
import platform.posix.pipe
import platform.posix.posix_errno
import platform.posix.read
import platform.posix.socketpair
import platform.posix.strerror
import platform.posix.waitpid
import platform.posix.write

internal actual object PlatformChildProcess {
    actual val isWindows: Boolean = false

    actual fun buildExecShellCommand(command: String, options: KNodeExecOptions): Pair<String, List<String>> {
        val shell = options.shell ?: "/bin/sh"
        return shell to listOf("-c", command)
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

    actual fun openInheritedIpcChannel(): ChildProcessIpcTransport? =
        PosixChildProcessIpcTransport.openInherited { syscall, err ->
            posixError(syscall, err)
        }

    private fun spawnProcessInternal(
        command: String,
        args: List<String>,
        options: KNodeSpawnOptions,
        ipcEnabled: Boolean
    ): ChildProcessBackendHandle = memScoped {
        val stdinPipe = allocArray<IntVar>(2)
        val stdoutPipe = allocArray<IntVar>(2)
        val stderrPipe = allocArray<IntVar>(2)
        val errPipe = allocArray<IntVar>(2)
        val ipcPair = if (ipcEnabled) allocArray<IntVar>(2) else null

        if (pipe(stdinPipe) != 0) throw posixError("pipe", posix_errno(), command)
        if (pipe(stdoutPipe) != 0) {
            closePair(stdinPipe)
            throw posixError("pipe", posix_errno(), command)
        }
        if (pipe(stderrPipe) != 0) {
            closePair(stdinPipe)
            closePair(stdoutPipe)
            throw posixError("pipe", posix_errno(), command)
        }
        if (pipe(errPipe) != 0) {
            closePair(stdinPipe)
            closePair(stdoutPipe)
            closePair(stderrPipe)
            throw posixError("pipe", posix_errno(), command)
        }
        if (ipcPair != null && socketpair(AF_UNIX, SOCK_STREAM, 0, ipcPair) != 0) {
            val err = posix_errno()
            closePair(stdinPipe)
            closePair(stdoutPipe)
            closePair(stderrPipe)
            closePair(errPipe)
            throw posixError("socketpair", err, command)
        }

        fcntl(stdinPipe[0], F_SETFD, FD_CLOEXEC)
        fcntl(stdinPipe[1], F_SETFD, FD_CLOEXEC)
        fcntl(stdoutPipe[0], F_SETFD, FD_CLOEXEC)
        fcntl(stdoutPipe[1], F_SETFD, FD_CLOEXEC)
        fcntl(stderrPipe[0], F_SETFD, FD_CLOEXEC)
        fcntl(stderrPipe[1], F_SETFD, FD_CLOEXEC)
        fcntl(errPipe[0], F_SETFD, FD_CLOEXEC)
        fcntl(errPipe[1], F_SETFD, FD_CLOEXEC)
        if (ipcPair != null) {
            fcntl(ipcPair[0], F_SETFD, FD_CLOEXEC)
            fcntl(ipcPair[1], F_SETFD, FD_CLOEXEC)
        }

        var errWriteFd = errPipe[1]
        val minErrWriteFd = if (ipcEnabled) 4 else 3
        if (errWriteFd < minErrWriteFd) {
            val moved = fcntl(errWriteFd, F_DUPFD, minErrWriteFd)
            if (moved >= minErrWriteFd) {
                fcntl(moved, F_SETFD, FD_CLOEXEC)
                close(errWriteFd)
                errWriteFd = moved
            }
        }

        val effectiveEnv = if (ipcEnabled) {
            LinkedHashMap<String, String>(options.env ?: KNodeProcess.env).apply {
                put("NODE_CHANNEL_FD", "3")
            }
        } else {
            options.env
        }
        val resolvedCmd = if (effectiveEnv != null) {
            resolveInPath(command, effectiveEnv["PATH"] ?: getenv("PATH")?.toKString())
        } else {
            command
        }
        val argvStrings = ArrayList<String>(1 + args.size)
        argvStrings.add(options.argv0 ?: command)
        argvStrings.addAll(args)
        val argv = argvStrings.toNullTerminatedCStringArray(this)
        val envp = effectiveEnv?.let { map ->
            map.entries.map { "${it.key}=${it.value}" }.toNullTerminatedCStringArray(this)
        }
        val execPathPtr = resolvedCmd.cstr.getPointer(this)
        val cwdPtr = options.cwd?.cstr?.getPointer(this)
        val outErrno = alloc<IntVar>()

        val childPid = knode_fork_exec_child(
            exec_path = execPathPtr,
            argv = argv,
            envp = envp,
            use_envp = if (envp != null) 1 else 0,
            cwd = cwdPtr,
            detached = if (options.detached) 1 else 0,
            stdin_read_fd = stdinPipe[0],
            stdin_write_fd = stdinPipe[1],
            stdout_read_fd = stdoutPipe[0],
            stdout_write_fd = stdoutPipe[1],
            stderr_read_fd = stderrPipe[0],
            stderr_write_fd = stderrPipe[1],
            ipc_parent_fd = ipcPair?.get(0) ?: -1,
            ipc_child_fd = ipcPair?.get(1) ?: -1,
            has_ipc = if (ipcPair != null) 1 else 0,
            err_read_fd = errPipe[0],
            err_write_fd = errWriteFd,
            out_errno = outErrno.ptr
        )
        if (childPid == -1) {
            closePair(stdinPipe)
            closePair(stdoutPipe)
            closePair(stderrPipe)
            close(errPipe[0])
            close(errWriteFd)
            if (ipcPair != null) closePair(ipcPair)
            throw posixError("fork", outErrno.value, command)
        }
        if (childPid == -2) {
            close(stdinPipe[1])
            close(stdoutPipe[0])
            close(stderrPipe[0])
            if (ipcPair != null) close(ipcPair[0])
            throw posixError("spawn", outErrno.value, command)
        }

        val ipcTransport = ipcPair?.let { pair ->
            PosixChildProcessIpcTransport(pair[0]) { syscall, err ->
                posixError(syscall, err)
            }
        }
        MacosProcessHandle(
            pid = childPid,
            stdinFd = stdinPipe[1],
            stdoutFd = stdoutPipe[0],
            stderrFd = stderrPipe[0],
            ipcTransport = ipcTransport
        )
    }

    private fun closePair(fds: kotlinx.cinterop.CPointer<IntVar>) {
        close(fds[0])
        close(fds[1])
    }

    private fun List<String>.toNullTerminatedCStringArray(
        scope: AutofreeScope
    ): CPointer<CPointerVar<ByteVar>> {
        val arr = scope.allocArray<CPointerVar<ByteVar>>(size + 1)
        for (i in indices) {
            arr[i] = this[i].cstr.getPointer(scope)
        }
        arr[size] = null
        return arr
    }

    private fun resolveInPath(cmd: String, pathEnv: String?): String {
        if ('/' in cmd || pathEnv.isNullOrEmpty()) return cmd
        for (dir in pathEnv.split(':')) {
            if (dir.isEmpty()) continue
            val candidate = "${dir.trimEnd('/')}/$cmd"
            if (access(candidate, X_OK) == 0) return candidate
        }
        return cmd
    }

    private class MacosProcessHandle(
        override val pid: Int,
        private val stdinFd: Int,
        private val stdoutFd: Int,
        private val stderrFd: Int,
        override val ipcTransport: ChildProcessIpcTransport?
    ) : ChildProcessBackendHandle {
        private val lock = KNodePlatformLock()
        private var closed = false
        private var stdinClosed = false
        private var stdoutClosed = false
        private var stderrClosed = false

        override fun writeStdin(data: ByteArray) {
            if (data.isEmpty() || lock.withLock { stdinClosed || closed }) return
            var off = 0
            data.usePinned { pin ->
                while (off < data.size) {
                    val n = write(stdinFd, pin.addressOf(off), (data.size - off).convert()).toInt()
                    if (n < 0) {
                        val err = posix_errno()
                        if (err == EINTR) continue
                        throw posixError("write", err)
                    }
                    if (n == 0) throw posixError("write", EPIPE)
                    off += n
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
            if (closeNow) close(stdinFd)
        }

        override fun readStdoutChunk(maxBytes: Int): ByteArray? {
            val out = readFd(stdoutFd, maxBytes)
            if (out == null) {
                val closeNow = lock.withLock {
                    if (stdoutClosed) false else {
                        stdoutClosed = true
                        true
                    }
                }
                if (closeNow) close(stdoutFd)
            }
            return out
        }

        override fun readStderrChunk(maxBytes: Int): ByteArray? {
            val out = readFd(stderrFd, maxBytes)
            if (out == null) {
                val closeNow = lock.withLock {
                    if (stderrClosed) false else {
                        stderrClosed = true
                        true
                    }
                }
                if (closeNow) close(stderrFd)
            }
            return out
        }

        override fun waitForExit(): Pair<Int?, String?> = memScoped {
            val statusVar = alloc<IntVar>()
            while (true) {
                val w = waitpid(pid, statusVar.ptr, 0)
                if (w < 0) {
                    if (posix_errno() == EINTR) continue
                    return@memScoped null to null
                }
                val st = statusVar.value
                val termSig = st and 0x7F
                return@memScoped if (termSig == 0) {
                    ((st ushr 8) and 0xFF) to null
                } else if (termSig != 0x7F) {
                    null to signalNumberToName(termSig)
                } else {
                    null to null
                }
            }
            @Suppress("UNREACHABLE_CODE")
            null to null
        }

        override fun kill(signal: String): Boolean {
            if (lock.withLock { closed }) return false
            val sigNum = when (signal.uppercase()) {
                "SIGTERM", "15" -> SIGTERM
                "SIGKILL", "9" -> SIGKILL
                "SIGINT", "2" -> SIGINT
                "SIGHUP", "1" -> SIGHUP
                "SIGQUIT", "3" -> SIGQUIT
                "SIGABRT", "6" -> SIGABRT
                "SIGUSR1" -> SIGUSR1
                "SIGUSR2" -> SIGUSR2
                else -> signal.toIntOrNull() ?: SIGTERM
            }
            return kill(pid, sigNum) == 0
        }

        override fun close() {
            val (cIn, cOut, cErr) = lock.withLock {
                if (closed) Triple(false, false, false)
                else {
                    closed = true
                    val rIn = !stdinClosed
                    val rOut = !stdoutClosed
                    val rErr = !stderrClosed
                    stdinClosed = true
                    stdoutClosed = true
                    stderrClosed = true
                    Triple(rIn, rOut, rErr)
                }
            }
            if (cIn) close(stdinFd)
            if (cOut) close(stdoutFd)
            if (cErr) close(stderrFd)
            ipcTransport?.close()
        }

        private fun readFd(fd: Int, maxBytes: Int): ByteArray? {
            if (lock.withLock { closed }) return null
            val buf = ByteArray(maxBytes.coerceAtLeast(1024))
            while (true) {
                val n = buf.usePinned { pin ->
                    read(fd, pin.addressOf(0), buf.size.convert())
                }.toInt()
                if (n == 0) return null
                if (n < 0) {
                    val err = posix_errno()
                    if (err == EINTR) continue
                    if (lock.withLock { closed }) return null
                    throw posixError("read", err)
                }
                return buf.copyOf(n)
            }
        }

        private fun signalNumberToName(sig: Int): String = when (sig) {
            SIGHUP -> "SIGHUP"
            SIGINT -> "SIGINT"
            SIGQUIT -> "SIGQUIT"
            SIGABRT -> "SIGABRT"
            SIGKILL -> "SIGKILL"
            SIGTERM -> "SIGTERM"
            SIGUSR1 -> "SIGUSR1"
            SIGUSR2 -> "SIGUSR2"
            else -> "SIG_$sig"
        }
    }

    private fun posixError(syscall: String, err: Int, path: String? = null): KNodeSystemException {
        val msg = strerror(err)?.toKString() ?: "POSIX errno $err"
        val code = when (err) {
            1 -> "EPERM"
            2 -> "ENOENT"
            13 -> "EACCES"
            32 -> "EPIPE"
            else -> "POSIX_$err"
        }
        return KNodeSystemException(
            code = code,
            errno = -err,
            syscall = syscall,
            path = path,
            message = "$code: $msg, $syscall${if (path != null) ", '$path'" else ""}"
        )
    }
}
