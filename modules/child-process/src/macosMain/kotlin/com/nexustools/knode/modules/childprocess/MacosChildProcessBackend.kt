@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeExecOptions
import com.nexustools.knode.model.KNodeSpawnOptions
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toCStringArray
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.posix.EINTR
import platform.posix.EPIPE
import platform.posix.FD_CLOEXEC
import platform.posix.F_SETFD
import platform.posix.SIGABRT
import platform.posix.SIGHUP
import platform.posix.SIGINT
import platform.posix.SIGKILL
import platform.posix.SIGQUIT
import platform.posix.SIGTERM
import platform.posix.SIGUSR1
import platform.posix.SIGUSR2
import platform.posix.STDERR_FILENO
import platform.posix.STDIN_FILENO
import platform.posix.STDOUT_FILENO
import platform.posix.X_OK
import platform.posix._exit
import platform.posix.access
import platform.posix.chdir
import platform.posix.close
import platform.posix.dup2
import platform.posix.execve
import platform.posix.execvp
import platform.posix.fcntl
import platform.posix.fork
import platform.posix.getenv
import platform.posix.kill
import platform.posix.pipe
import platform.posix.posix_errno
import platform.posix.read
import platform.posix.setsid
import platform.posix.strerror
import platform.posix.waitpid
import platform.posix.write

internal class MacosChildProcessBackend : ChildProcessPlatformBackend {
    override val isWindows: Boolean = false

    override fun buildExecShellCommand(command: String, options: KNodeExecOptions): Pair<String, List<String>> {
        val shell = options.shell ?: "/bin/sh"
        return shell to listOf("-c", command)
    }

    override fun spawnProcess(
        command: String,
        args: List<String>,
        options: KNodeSpawnOptions
    ): ChildProcessBackendHandle = memScoped {
        val stdinPipe = allocArray<IntVar>(2)
        val stdoutPipe = allocArray<IntVar>(2)
        val stderrPipe = allocArray<IntVar>(2)
        val errPipe = allocArray<IntVar>(2)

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

        fcntl(stdinPipe[0], F_SETFD, FD_CLOEXEC)
        fcntl(stdinPipe[1], F_SETFD, FD_CLOEXEC)
        fcntl(stdoutPipe[0], F_SETFD, FD_CLOEXEC)
        fcntl(stdoutPipe[1], F_SETFD, FD_CLOEXEC)
        fcntl(stderrPipe[0], F_SETFD, FD_CLOEXEC)
        fcntl(stderrPipe[1], F_SETFD, FD_CLOEXEC)
        fcntl(errPipe[0], F_SETFD, FD_CLOEXEC)
        fcntl(errPipe[1], F_SETFD, FD_CLOEXEC)

        val resolvedCmd = if (options.env != null) {
            resolveInPath(command, options.env?.get("PATH") ?: getenv("PATH")?.toKString())
        } else {
            command
        }
        val argvStrings = ArrayList<String>(1 + args.size)
        argvStrings.add(options.argv0 ?: command)
        argvStrings.addAll(args)
        val argv = argvStrings.toCStringArray(this)
        val envp = options.env?.let { map ->
            map.entries.map { "${it.key}=${it.value}" }.toCStringArray(this)
        }

        val childPid = fork()
        if (childPid < 0) {
            val err = posix_errno()
            closePair(stdinPipe)
            closePair(stdoutPipe)
            closePair(stderrPipe)
            closePair(errPipe)
            throw posixError("fork", err, command)
        }

        if (childPid == 0) {
            close(stdinPipe[1])
            close(stdoutPipe[0])
            close(stderrPipe[0])
            close(errPipe[0])
            dup2(stdinPipe[0], STDIN_FILENO)
            dup2(stdoutPipe[1], STDOUT_FILENO)
            dup2(stderrPipe[1], STDERR_FILENO)
            close(stdinPipe[0])
            close(stdoutPipe[1])
            close(stderrPipe[1])

            if (options.detached) {
                setsid()
            }
            val cwdDir = options.cwd
            if (cwdDir != null && chdir(cwdDir) != 0) {
                val e = alloc<IntVar>()
                e.value = posix_errno()
                write(errPipe[1], e.ptr, 4u)
                _exit(127)
            }
            if (envp != null) {
                execve(resolvedCmd, argv, envp)
            } else {
                execvp(command, argv)
            }
            val e = alloc<IntVar>()
            e.value = posix_errno()
            write(errPipe[1], e.ptr, 4u)
            _exit(127)
        }

        close(stdinPipe[0])
        close(stdoutPipe[1])
        close(stderrPipe[1])
        close(errPipe[1])

        val childErrVar = alloc<IntVar>()
        val nErr = read(errPipe[0], childErrVar.ptr, 4u).toInt()
        close(errPipe[0])
        if (nErr == 4) {
            val statusVar = alloc<IntVar>()
            waitpid(childPid, statusVar.ptr, 0)
            close(stdinPipe[1])
            close(stdoutPipe[0])
            close(stderrPipe[0])
            throw posixError("spawn", childErrVar.value, command)
        }

        MacosProcessHandle(
            pid = childPid,
            stdinFd = stdinPipe[1],
            stdoutFd = stdoutPipe[0],
            stderrFd = stderrPipe[0]
        )
    }

    private fun closePair(fds: kotlinx.cinterop.CPointer<IntVar>) {
        close(fds[0])
        close(fds[1])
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
        private val stderrFd: Int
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

    private companion object {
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
}
