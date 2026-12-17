@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package com.nexustools.knode.apple

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.runtime.KNodeMemoryUsage
import com.nexustools.knode.runtime.KNodeProcessBackend
import com.nexustools.knode.runtime.KNodeSignalSupport
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.Foundation.NSBundle
import platform.Foundation.NSFileManager
import platform.Foundation.NSProcessInfo
import platform.darwin.KERN_SUCCESS
import platform.darwin.MACH_TASK_BASIC_INFO
import platform.darwin.MACH_TASK_BASIC_INFO_COUNT
import platform.darwin.mach_task_basic_info
import platform.darwin.mach_task_self_
import platform.darwin.task_info
import platform.posix.EACCES
import platform.posix.EAGAIN
import platform.posix.EBADF
import platform.posix.EBUSY
import platform.posix.ECONNREFUSED
import platform.posix.EEXIST
import platform.posix.EINVAL
import platform.posix.EISDIR
import platform.posix.EMFILE
import platform.posix.ENOENT
import platform.posix.ENOMEM
import platform.posix.ENOTDIR
import platform.posix.ENOTEMPTY
import platform.posix.EPERM
import platform.posix.ESRCH
import platform.posix.SIGABRT
import platform.posix.SIGHUP
import platform.posix.SIGINT
import platform.posix.SIGKILL
import platform.posix.SIGQUIT
import platform.posix.SIGTERM
import platform.posix.SIGUSR1
import platform.posix.SIGUSR2
import platform.posix.RTLD_DEFAULT
import platform.posix.STDERR_FILENO
import platform.posix.STDIN_FILENO
import platform.posix.STDOUT_FILENO
import platform.posix.abort as posixAbort
import platform.posix.dlsym
import platform.posix.getenv
import platform.posix.getpid
import platform.posix.getppid
import platform.posix.kill as posixKill
import platform.posix.posix_errno
import platform.posix.setenv
import platform.posix.strerror
import platform.posix.unsetenv
import kotlin.native.CpuArchitecture
import kotlin.native.OsFamily
import kotlin.native.Platform
import kotlin.system.exitProcess

/**
 * Darwin Foundation / POSIX / Mach implementation of [KNodeProcessBackend] shared across macOS and iOS.
 */
open class AppleProcessBackend(
    private val eventLoopHook: AppleEventLoopHook = AppleEventLoopHook()
) : KNodeProcessBackend {
    override val pid: Int
        get() = getpid()

    override val ppid: Int
        get() = getppid()

    override val platform: String
        get() = when (Platform.osFamily) {
            OsFamily.MACOSX -> "darwin"
            OsFamily.IOS -> "ios"
            else -> "darwin"
        }

    override val arch: String
        get() = when (Platform.cpuArchitecture) {
            CpuArchitecture.ARM64 -> "arm64"
            CpuArchitecture.X64 -> "x64"
            CpuArchitecture.ARM32 -> "arm"
            CpuArchitecture.X86 -> "ia32"
            else -> "arm64"
        }

    override val argv: List<String>
        get() = NSProcessInfo.processInfo.arguments.mapNotNull { it?.toString() }

    private val nsGetExecutablePathFn: CPointer<CFunction<(CPointer<ByteVar>?, CPointer<UIntVar>?) -> Int>>? =
        dlsym(RTLD_DEFAULT, "_NSGetExecutablePath")?.reinterpret()

    override val execPath: String
        get() = resolveAppleExecutablePath() ?: NSBundle.mainBundle.executablePath ?: argv.firstOrNull().orEmpty()

    override val execArgv: List<String> = emptyList()

    override val stdin: KNodeReadable = AppleFdReadable(STDIN_FILENO)
    override val stdout: KNodeWritable = AppleFdWritable(STDOUT_FILENO)
    override val stderr: KNodeWritable = AppleFdWritable(STDERR_FILENO)

    override fun cwd(): String = NSFileManager.defaultManager.currentDirectoryPath

    override fun chdir(directory: String) {
        if (directory.isBlank()) {
            throw KNodeSystemException("ENOENT", ENOENT, "chdir", path = directory)
        }
        if (!NSFileManager.defaultManager.changeCurrentDirectoryPath(directory)) {
            val err = posix_errno()
            throw KNodeSystemException(
                code = posixErrnoToCode(err),
                errno = err,
                syscall = "chdir",
                path = directory,
                message = "${posixErrnoToCode(err)}: chdir '$directory' failed (${strerror(err)?.toKString() ?: err})"
            )
        }
    }

    override fun envSnapshot(): Map<String, String> {
        val raw = NSProcessInfo.processInfo.environment
        val out = LinkedHashMap<String, String>(raw.size)
        for ((k, v) in raw) {
            val key = k?.toString() ?: continue
            val value = v?.toString() ?: ""
            out[key] = value
        }
        return out
    }

    override fun getEnv(name: String): String? = getenv(name)?.toKString()

    override fun setEnv(name: String, value: String) {
        if (setenv(name, value, 1) != 0) {
            val err = posix_errno()
            throw KNodeSystemException(posixErrnoToCode(err), err, "setenv")
        }
    }

    override fun unsetEnv(name: String) {
        if (unsetenv(name) != 0) {
            val err = posix_errno()
            throw KNodeSystemException(posixErrnoToCode(err), err, "unsetenv")
        }
    }

    override fun memoryUsage(): KNodeMemoryUsage {
        return memScoped {
            val info = alloc<mach_task_basic_info>()
            val count = alloc<UIntVar>()
            count.value = MACH_TASK_BASIC_INFO_COUNT.toUInt()
            val kr = task_info(
                mach_task_self_,
                MACH_TASK_BASIC_INFO.toUInt(),
                info.ptr.reinterpret(),
                count.ptr
            )
            if (kr == KERN_SUCCESS) {
                val rss = info.resident_size.toLong()
                val vsize = info.virtual_size.toLong()
                KNodeMemoryUsage(
                    rss = rss,
                    heapTotal = vsize,
                    heapUsed = rss,
                    external = 0L,
                    arrayBuffers = 0L
                )
            } else {
                throw KNodeSystemException(
                    code = "ENOMEM",
                    errno = -ENOMEM,
                    syscall = "task_info",
                    message = "task_info(MACH_TASK_BASIC_INFO) failed with kern_return_t=$kr"
                )
            }
        }
    }

    override fun hrtimeNanos(): Long = eventLoopHook.monotonicNanos()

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
            val err = posix_errno()
            throw KNodeSystemException(
                code = posixErrnoToCode(err),
                errno = err,
                syscall = "kill",
                message = "${posixErrnoToCode(err)}: kill($pid, $signal) failed (${strerror(err)?.toKString() ?: err})"
            )
        }
        return true
    }

    private fun parseSignal(signal: String): Int =
        KNodeSignalSupport.parsePosixSignalNumber(signal, darwin = true)

    private fun resolveAppleExecutablePath(): String? {
        val fn = nsGetExecutablePathFn ?: return null
        return memScoped {
            val sizeVar = alloc<UIntVar>()
            sizeVar.value = 1024u
            var buf = ByteArray(1024)
            var rc = buf.usePinned { pinned ->
                fn(pinned.addressOf(0), sizeVar.ptr)
            }
            if (rc != 0) {
                val needed = sizeVar.value.toInt()
                if (needed <= 0) return@memScoped null
                buf = ByteArray(needed + 1)
                rc = buf.usePinned { pinned ->
                    fn(pinned.addressOf(0), sizeVar.ptr)
                }
                if (rc != 0) return@memScoped null
            }
            buf.usePinned { pinned ->
                pinned.addressOf(0).toKString()
            }.takeIf { it.isNotEmpty() }
        }
    }

    companion object {
        internal fun posixErrnoToCode(err: Int): String = when (err) {
            EPERM -> "EPERM"
            ENOENT -> "ENOENT"
            ESRCH -> "ESRCH"
            EAGAIN -> "EAGAIN"
            ENOMEM -> "ENOMEM"
            EACCES -> "EACCES"
            EBUSY -> "EBUSY"
            EEXIST -> "EEXIST"
            ENOTDIR -> "ENOTDIR"
            EISDIR -> "EISDIR"
            EINVAL -> "EINVAL"
            EMFILE -> "EMFILE"
            EBADF -> "EBADF"
            ENOTEMPTY -> "ENOTEMPTY"
            ECONNREFUSED -> "ECONNREFUSED"
            else -> "EUNKNOWN_$err"
        }
    }
}
