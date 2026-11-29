package com.nexustools.knode.jvm

import com.nexustools.knode.exception.KNodeSystemException
import java.io.File
import java.util.Locale

internal actual object KNodeJvmPlatformRuntime {
    actual fun currentPid(): Int {
        return try {
            android.os.Process.myPid()
        } catch (err: RuntimeException) {
            if (err.message?.contains("not mocked") != true) {
                throw err
            }
            hostFallbackPid()
        }
    }

    private fun hostFallbackPid(): Int {
        val processHandleClass = Class.forName("java.lang.ProcessHandle")
        val current = processHandleClass.getMethod("current").invoke(null)
        val pid = processHandleClass.getMethod("pid").invoke(current) as Long
        return pid.toInt()
    }

    actual fun currentPpid(): Int {
        val statFile = File("/proc/self/stat")
        if (!statFile.isFile || !statFile.canRead()) return 0
        val text = statFile.readText()
        val rparen = text.lastIndexOf(')')
        if (rparen < 0 || rparen + 2 >= text.length) return 0
        val tailParts = text.substring(rparen + 2).trim().split(' ')
        // After ") ", field 0 = state, field 1 = ppid
        return tailParts.getOrNull(1)?.toIntOrNull() ?: 0
    }

    actual fun currentCommandArgs(): List<String> = listOf(currentExecPath())

    actual fun currentExecPath(): String {
        val exeLink = File("/proc/self/exe")
        if (exeLink.exists()) {
            return exeLink.canonicalPath
        }
        return "/system/bin/app_process"
    }

    actual fun currentExecArgv(): List<String> = emptyList()

    actual fun killProcess(pid: Int, signal: String): Boolean {
        if (pid <= 0) {
            throw KNodeSystemException(
                code = "ESRCH",
                errno = -3,
                syscall = "kill",
                message = "ESRCH: kill($pid, $signal) invalid process id"
            )
        }
        val procDir = File("/proc/$pid")
        if (!procDir.exists() && pid != currentPid()) {
            throw KNodeSystemException(
                code = "ESRCH",
                errno = -3,
                syscall = "kill",
                message = "ESRCH: No such process $pid"
            )
        }
        val normalizedSignal = signal.trim().uppercase(Locale.ROOT)
        if (normalizedSignal == "" || normalizedSignal == "0") {
            return pid == currentPid() || procDir.exists()
        }
        val sigNum = when (normalizedSignal) {
            "SIGHUP", "1" -> 1
            "SIGINT", "2" -> 2
            "SIGQUIT", "3" -> 3
            "SIGKILL", "9" -> 9
            "SIGTERM", "15" -> 15
            "SIGUSR1", "10" -> 10
            "SIGUSR2", "12" -> 12
            else -> normalizedSignal.toIntOrNull() ?: 15
        }
        if (pid == currentPid() && sigNum == 9) {
            android.os.Process.killProcess(pid)
            return true
        }
        android.os.Process.sendSignal(pid, sigNum)
        return true
    }

    actual fun normalizedOsPlatform(): String = "android"

    actual fun normalizedCpuArch(): String {
        val arch = System.getProperty("os.arch").orEmpty().lowercase(Locale.ROOT)
        return when (arch) {
            "aarch64", "arm64", "arm64-v8a" -> "arm64"
            "amd64", "x86_64", "x64" -> "x64"
            "x86", "i386", "i686" -> "ia32"
            "arm", "armv7l", "armeabi-v7a" -> "arm"
            else -> arch.ifEmpty { "unknown" }
        }
    }
}
