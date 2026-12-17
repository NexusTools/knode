package com.nexustools.knode.jvm

import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.runtime.KNodeSignalSupport
import java.lang.management.ManagementFactory
import java.util.Locale

internal actual object KNodeJvmPlatformRuntime {
    actual fun currentPid(): Int = ProcessHandle.current().pid().toInt()

    actual fun currentPpid(): Int {
        val parent = ProcessHandle.current().parent()
        return if (parent.isPresent) parent.get().pid().toInt() else 0
    }

    actual fun currentCommandArgs(): List<String> {
        val info = ProcessHandle.current().info()
        val argsOpt = info.arguments()
        val cmdOpt = info.command()
        val out = ArrayList<String>()
        if (cmdOpt.isPresent) {
            out.add(cmdOpt.get())
        }
        if (argsOpt.isPresent) {
            for (arg in argsOpt.get()) {
                out.add(arg)
            }
        }
        return out
    }

    actual fun currentExecPath(): String {
        val cmdOpt = ProcessHandle.current().info().command()
        if (cmdOpt.isPresent) return cmdOpt.get()
        val home = System.getProperty("java.home").orEmpty()
        return if (home.isEmpty()) "" else "$home/bin/java"
    }

    actual fun currentExecArgv(): List<String> =
        ManagementFactory.getRuntimeMXBean().inputArguments.toList()

    actual fun killProcess(pid: Int, signal: String): Boolean {
        val sigNum = KNodeSignalSupport.parsePosixSignalNumber(signal)
        if (pid <= 0) {
            throw KNodeSystemException(
                code = "ESRCH",
                errno = -3,
                syscall = "kill",
                message = "ESRCH: kill($pid, $signal) invalid process id"
            )
        }
        val opt = ProcessHandle.of(pid.toLong())
        if (!opt.isPresent) {
            throw KNodeSystemException(
                code = "ESRCH",
                errno = -3,
                syscall = "kill",
                message = "ESRCH: No such process $pid"
            )
        }
        val handle = opt.get()
        return when (sigNum) {
            0 -> handle.isAlive
            9 -> handle.destroyForcibly()
            1, 2, 15 -> handle.destroy()
            else -> throw KNodeUnsupportedCapabilityException(
                capability = "process.kill($pid, $signal)",
                message = "Signal '$signal' (POSIX $sigNum) is not supported by JVM ProcessHandle"
            )
        }
    }

    actual fun normalizedOsPlatform(): String {
        val os = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT)
        return when {
            os.contains("win") -> "win32"
            os.contains("mac") || os.contains("darwin") -> "darwin"
            os.contains("linux") -> "linux"
            os.contains("freebsd") -> "freebsd"
            os.contains("openbsd") -> "openbsd"
            os.contains("sunos") || os.contains("solaris") -> "sunos"
            os.contains("aix") -> "aix"
            else -> os.ifEmpty { "unknown" }
        }
    }

    actual fun normalizedCpuArch(): String {
        val arch = System.getProperty("os.arch").orEmpty().lowercase(Locale.ROOT)
        return when (arch) {
            "amd64", "x86_64", "x64" -> "x64"
            "aarch64", "arm64" -> "arm64"
            "x86", "i386", "i486", "i586", "i686" -> "ia32"
            "arm", "armv7", "armv7l" -> "arm"
            "ppc64le", "ppc64" -> "ppc64"
            "s390x" -> "s390x"
            "riscv64" -> "riscv64"
            else -> arch.ifEmpty { "unknown" }
        }
    }
}
