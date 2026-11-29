package com.nexustools.knode.modules.os

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.system.Os
import com.nexustools.knode.api.KNodeOsModule
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.mobile.android.KNodeAndroidRuntime
import com.nexustools.knode.model.KNodeCpuInfo
import com.nexustools.knode.model.KNodeCpuTimes
import com.nexustools.knode.model.KNodeNetworkInterfaceInfo
import com.nexustools.knode.model.KNodeUserInfo
import com.nexustools.knode.runtime.KNodeProcess
import java.io.File

internal class AndroidOsModule : KNodeOsModule {
    override val eol: String = "\n"
    override val devNull: String = "/dev/null"

    override fun arch(): String = JvmCommonOsSupport.normalizedArch()

    override fun platform(): String = "android"

    override fun type(): String = try {
        Os.uname().sysname.ifEmpty { "Linux" }
    } catch (_: Throwable) {
        "Linux"
    }

    override fun release(): String = try {
        Os.uname().release
    } catch (_: Throwable) {
        System.getProperty("os.version").orEmpty()
    }

    override fun version(): String = try {
        Os.uname().version
    } catch (_: Throwable) {
        Build.VERSION.RELEASE ?: ""
    }

    override fun machine(): String = try {
        Os.uname().machine.ifEmpty { JvmCommonOsSupport.normalizedMachine() }
    } catch (_: Throwable) {
        JvmCommonOsSupport.normalizedMachine()
    }

    override fun endianness(): KNodeByteOrder = JvmCommonOsSupport.endianness()

    override fun hostname(): String = JvmCommonOsSupport.hostname()

    override fun homedir(): String {
        val ctx = KNodeAndroidRuntime.applicationContextOrNull()
        val files = ctx?.filesDir?.absolutePath
        if (!files.isNullOrEmpty()) return files
        return JvmCommonOsSupport.homedir()
    }

    override fun tmpdir(): String {
        val ctx = KNodeAndroidRuntime.applicationContextOrNull()
        val cache = ctx?.cacheDir?.absolutePath
        if (!cache.isNullOrEmpty()) return cache.trimEnd('/')
        return JvmCommonOsSupport.tmpdir()
    }

    override fun freemem(): Long {
        readActivityManagerMemoryInfo()?.let { return it.availMem }
        JvmCommonOsSupport.readProcMemInfo()?.let { return it.first }
        return Runtime.getRuntime().freeMemory()
    }

    override fun totalmem(): Long {
        readActivityManagerMemoryInfo()?.let { return it.totalMem }
        JvmCommonOsSupport.readProcMemInfo()?.let { return it.second }
        return Runtime.getRuntime().totalMemory()
    }

    override fun uptime(): Double {
        JvmCommonOsSupport.readProcUptime()?.let { return it }
        return try {
            SystemClock.elapsedRealtime().toDouble() / 1000.0
        } catch (_: Throwable) {
            0.0
        }
    }

    override fun loadavg(): List<Double> =
        JvmCommonOsSupport.readProcLoadAvg() ?: listOf(0.0, 0.0, 0.0)

    override fun cpus(): List<KNodeCpuInfo> {
        JvmCommonOsSupport.readProcCpus()?.let { return it }
        val count = maxOf(1, Runtime.getRuntime().availableProcessors())
        val model = try {
            Build.HARDWARE?.takeIf { it.isNotBlank() } ?: arch()
        } catch (_: Throwable) {
            arch()
        }
        return List(count) {
            KNodeCpuInfo(
                model = model,
                speed = 0,
                times = KNodeCpuTimes(0L, 0L, 0L, 0L, 0L)
            )
        }
    }

    override fun networkInterfaces(): Map<String, List<KNodeNetworkInterfaceInfo>> =
        JvmCommonOsSupport.networkInterfaces()

    override fun userInfo(): KNodeUserInfo {
        val uid = try {
            Os.getuid()
        } catch (_: Throwable) {
            JvmCommonOsSupport.readSelfUidGid()?.first ?: -1
        }
        val gid = try {
            Os.getgid()
        } catch (_: Throwable) {
            JvmCommonOsSupport.readSelfUidGid()?.second ?: -1
        }
        val username = System.getProperty("user.name").orEmpty().ifEmpty { "u0_a${uid.coerceAtLeast(0)}" }
        return KNodeUserInfo(
            uid = uid,
            gid = gid,
            username = username,
            homedir = homedir(),
            shell = KNodeProcess.env["SHELL"] ?: "/system/bin/sh"
        )
    }

    override fun getPriority(pid: Int): Int {
        val selfPid = try {
            Process.myPid()
        } catch (_: Throwable) {
            0
        }
        val targetPid = if (pid == 0) selfPid else pid
        if (targetPid > 0) {
            val statFile = File("/proc/$targetPid/stat")
            if (statFile.canRead()) {
                val text = statFile.readText()
                val closeParen = text.lastIndexOf(')')
                if (closeParen > 0) {
                    val fields = text.substring(closeParen + 1).trim().split(Regex("\\s+"))
                    fields.getOrNull(16)?.toIntOrNull()?.let { return it }
                }
            }
        }
        return try {
            Process.getThreadPriority(Process.myTid())
        } catch (_: Throwable) {
            if (pid != 0 && pid != selfPid) {
                throw KNodeSystemException(code = "ESRCH", errno = -3, syscall = "getPriority", message = "ESRCH: No such process $pid")
            }
            0
        }
    }

    override fun setPriority(pid: Int, priority: Int) {
        if (priority < -20 || priority > 19) {
            throw KNodeException("Priority $priority out of range [-20, 19]", code = "ERR_OUT_OF_RANGE")
        }
        try {
            if (pid == 0 || pid == Process.myPid()) {
                Process.setThreadPriority(priority)
                return
            }
        } catch (_: Throwable) {
            // Host unit tests lack Android binder runtime
        }
        throw KNodeSystemException(
            code = "EPERM",
            errno = -1,
            syscall = "setPriority",
            message = "EPERM: Cannot change priority for pid $pid"
        )
    }

    private fun readActivityManagerMemoryInfo(): ActivityManager.MemoryInfo? {
        val ctx = KNodeAndroidRuntime.applicationContextOrNull() ?: return null
        return try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return null
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            info
        } catch (_: Throwable) {
            null
        }
    }
}
