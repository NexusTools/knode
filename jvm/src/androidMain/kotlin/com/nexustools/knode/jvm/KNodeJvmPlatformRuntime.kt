package com.nexustools.knode.jvm

import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.runtime.KNodeSignalSupport
import java.io.File
import java.util.Locale

internal actual object KNodeJvmPlatformRuntime {
    private fun isAndroidRuntime(): Boolean {
        val vmName = System.getProperty("java.vm.name").orEmpty()
        val runtimeName = System.getProperty("java.runtime.name").orEmpty()
        return vmName.contains("Dalvik", ignoreCase = true) ||
            runtimeName.contains("Android", ignoreCase = true)
    }

    actual fun currentPid(): Int {
        return if (isAndroidRuntime()) {
            android.os.Process.myPid()
        } else {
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
        if (isAndroidRuntime()) {
            return "/system/bin/app_process"
        }
        val home = System.getProperty("java.home").orEmpty()
        return if (home.isEmpty()) "" else "$home/bin/java"
    }

    actual fun currentExecArgv(): List<String> = emptyList()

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
        if (!isAndroidRuntime()) {
            return hostKillProcess(pid, signal, sigNum)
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
        if (sigNum == 0) {
            return pid == currentPid() || procDir.exists()
        }
        if (pid == currentPid() && sigNum == 9) {
            android.os.Process.killProcess(pid)
            return true
        }
        android.os.Process.sendSignal(pid, sigNum)
        return true
    }

    private fun hostKillProcess(pid: Int, signal: String, sigNum: Int): Boolean {
        val processHandleClass = Class.forName("java.lang.ProcessHandle")
        val opt = processHandleClass.getMethod("of", Long::class.javaPrimitiveType).invoke(null, pid.toLong())
        val isPresent = opt.javaClass.getMethod("isPresent").invoke(opt) as Boolean
        if (!isPresent) {
            throw KNodeSystemException(
                code = "ESRCH",
                errno = -3,
                syscall = "kill",
                message = "ESRCH: No such process $pid"
            )
        }
        val handle = opt.javaClass.getMethod("get").invoke(opt)
        return when (sigNum) {
            0 -> processHandleClass.getMethod("isAlive").invoke(handle) as Boolean
            9 -> processHandleClass.getMethod("destroyForcibly").invoke(handle) as Boolean
            1, 2, 15 -> processHandleClass.getMethod("destroy").invoke(handle) as Boolean
            else -> throw KNodeUnsupportedCapabilityException(
                capability = "process.kill($pid, $signal)",
                message = "Signal '$signal' (POSIX $sigNum) is not supported by JVM ProcessHandle"
            )
        }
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
