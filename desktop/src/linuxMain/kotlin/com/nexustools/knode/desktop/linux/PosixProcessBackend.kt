@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.desktop.linux

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.runtime.KNodeMemoryUsage
import com.nexustools.knode.runtime.KNodeProcessBackend
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.posix.CLOCK_MONOTONIC
import platform.posix.EINTR
import platform.posix.ENOENT as posixENOENT
import platform.posix.ERANGE as posixERANGE
import platform.posix.O_RDONLY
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
import platform.posix._SC_PAGESIZE
import platform.posix.__environ
import platform.posix.abort as posixAbort
import platform.posix.chdir as posixChdir
import platform.posix.clock_gettime
import platform.posix.close as posixClose
import platform.posix.getcwd
import platform.posix.getenv
import platform.posix.getpid
import platform.posix.getppid
import platform.posix.kill as posixKill
import platform.posix.open as posixOpen
import platform.posix.posix_errno
import platform.posix.read as posixRead
import platform.posix.readlink
import platform.posix.setenv
import platform.posix.sysconf
import platform.posix.timespec
import platform.posix.unsetenv
import kotlin.native.CpuArchitecture
import kotlin.native.Platform
import kotlin.system.exitProcess

/**
 * Linux POSIX implementation of [KNodeProcessBackend] backed by `getpid`, `getppid`,
 * `getcwd`, `chdir`, `__environ`, `clock_gettime`, `/proc/self/statm`, `/proc/self/cmdline`,
 * and `/proc/self/exe`.
 */
open class PosixProcessBackend : KNodeProcessBackend {
    override val pid: Int
        get() = getpid()

    override val ppid: Int
        get() = getppid()

    override val platform: String = "linux"

    override val arch: String
        get() = when (Platform.cpuArchitecture) {
            CpuArchitecture.X64 -> "x64"
            CpuArchitecture.ARM64 -> "arm64"
            CpuArchitecture.ARM32 -> "arm"
            CpuArchitecture.X86 -> "ia32"
            else -> "x64"
        }

    override val argv: List<String> by lazy { readProcCmdline() }

    override val execPath: String
        get() = readProcExePath()

    override val execArgv: List<String> = emptyList()

    override val stdin: KNodeReadable = PosixFdReadable(STDIN_FILENO)
    override val stdout: KNodeWritable = PosixFdWritable(STDOUT_FILENO)
    override val stderr: KNodeWritable = PosixFdWritable(STDERR_FILENO)

    override fun cwd(): String {
        var capacity = 4096
        while (capacity <= 65536) {
            val buf = ByteArray(capacity)
            val ptr = buf.usePinned { pinned ->
                getcwd(pinned.addressOf(0), buf.size.convert())
            }
            if (ptr != null) {
                return ptr.toKString()
            }
            val err = posix_errno()
            if (err == posixERANGE) {
                capacity *= 2
                continue
            }
            throw PosixErrnoTranslator.toSystemException("getcwd", err)
        }
        throw PosixErrnoTranslator.toSystemException("getcwd", posixERANGE)
    }

    override fun chdir(directory: String) {
        if (directory.isBlank()) {
            throw PosixErrnoTranslator.toSystemException("chdir", posixENOENT, path = directory)
        }
        if (posixChdir(directory) != 0) {
            throw PosixErrnoTranslator.toSystemException("chdir", path = directory)
        }
    }

    override fun envSnapshot(): Map<String, String> {
        val envPtr = __environ ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        var idx = 0
        while (true) {
            val entry = envPtr[idx++] ?: break
            val text = entry.toKString()
            val eq = text.indexOf('=')
            if (eq > 0) {
                out[text.substring(0, eq)] = text.substring(eq + 1)
            }
        }
        return out
    }

    override fun getEnv(name: String): String? = getenv(name)?.toKString()

    override fun setEnv(name: String, value: String) {
        if (setenv(name, value, 1) != 0) {
            throw PosixErrnoTranslator.toSystemException("setenv")
        }
    }

    override fun unsetEnv(name: String) {
        if (unsetenv(name) != 0) {
            throw PosixErrnoTranslator.toSystemException("unsetenv")
        }
    }

    override fun memoryUsage(): KNodeMemoryUsage {
        val pageSize = sysconf(_SC_PAGESIZE).let { if (it > 0L) it else 4096L }
        val statmText = readProcText("/proc/self/statm")?.trim().orEmpty()
        if (statmText.isEmpty()) {
            return KNodeMemoryUsage(rss = 0L, heapTotal = 0L, heapUsed = 0L)
        }
        val fields = statmText.split(' ').filter { it.isNotEmpty() }
        val totalPages = fields.getOrNull(0)?.toLongOrNull() ?: 0L
        val residentPages = fields.getOrNull(1)?.toLongOrNull() ?: 0L
        val dataPages = fields.getOrNull(5)?.toLongOrNull() ?: 0L
        val rssBytes = residentPages * pageSize
        val totalBytes = totalPages * pageSize
        val dataBytes = dataPages * pageSize
        return KNodeMemoryUsage(
            rss = rssBytes,
            heapTotal = maxOf(dataBytes, rssBytes, totalBytes),
            heapUsed = if (dataBytes > 0L) dataBytes else rssBytes,
            external = 0L,
            arrayBuffers = 0L
        )
    }

    override fun hrtimeNanos(): Long {
        return memScoped {
            val ts = alloc<timespec>()
            if (clock_gettime(CLOCK_MONOTONIC, ts.ptr) != 0) {
                throw PosixErrnoTranslator.toSystemException("clock_gettime")
            }
            ts.tv_sec * 1_000_000_000L + ts.tv_nsec
        }
    }

    override fun exit(code: Int): Nothing {
        exitProcess(code)
    }

    override fun abort(): Nothing {
        posixAbort()
        throw KNodeException("Process aborted", code = "ERR_PROCESS_ABORTED")
    }

    override fun kill(pid: Int, signal: String): Boolean {
        val sigNum = parseSignal(signal)
        if (posixKill(pid, sigNum) != 0) {
            throw PosixErrnoTranslator.toSystemException("kill")
        }
        return true
    }

    private fun parseSignal(signal: String): Int {
        val norm = signal.trim().uppercase()
        return when (norm) {
            "", "0" -> 0
            "SIGHUP", "1" -> SIGHUP
            "SIGINT", "2" -> SIGINT
            "SIGQUIT", "3" -> SIGQUIT
            "SIGABRT", "6" -> SIGABRT
            "SIGKILL", "9" -> SIGKILL
            "SIGTERM", "15" -> SIGTERM
            "SIGUSR1", "10" -> SIGUSR1
            "SIGUSR2", "12" -> SIGUSR2
            else -> norm.toIntOrNull()
                ?: throw KNodeException("Unknown POSIX signal: '$signal'", code = "ERR_UNKNOWN_SIGNAL")
        }
    }

    private fun readProcExePath(): String {
        val buf = ByteArray(4096)
        val n = buf.usePinned { pinned ->
            readlink("/proc/self/exe", pinned.addressOf(0), (buf.size - 1).convert()).toInt()
        }
        return if (n > 0) buf.decodeToString(0, n) else ""
    }

    private fun readProcCmdline(): List<String> {
        val bytes = readProcBytes("/proc/self/cmdline") ?: return emptyList()
        if (bytes.isEmpty()) return emptyList()
        val args = ArrayList<String>()
        var start = 0
        for (i in bytes.indices) {
            if (bytes[i] == 0.toByte()) {
                if (i > start) {
                    args.add(bytes.decodeToString(start, i))
                }
                start = i + 1
            }
        }
        if (start < bytes.size) {
            args.add(bytes.decodeToString(start, bytes.size))
        }
        return args
    }

    private fun readProcText(path: String): String? =
        readProcBytes(path)?.decodeToString()

    private fun readProcBytes(path: String): ByteArray? {
        val fd = posixOpen(path, O_RDONLY)
        if (fd < 0) return null
        return try {
            val out = ArrayList<ByteArray>()
            var total = 0
            val chunk = ByteArray(4096)
            while (true) {
                val n = chunk.usePinned { pinned ->
                    posixRead(fd, pinned.addressOf(0), chunk.size.convert()).toInt()
                }
                if (n > 0) {
                    out.add(if (n == chunk.size) chunk.copyOf() else chunk.copyOf(n))
                    total += n
                } else if (n == 0) {
                    break
                } else {
                    if (posix_errno() == EINTR) continue
                    return null
                }
            }
            val combined = ByteArray(total)
            var off = 0
            for (part in out) {
                part.copyInto(combined, destinationOffset = off)
                off += part.size
            }
            combined
        } finally {
            posixClose(fd)
        }
    }
}
