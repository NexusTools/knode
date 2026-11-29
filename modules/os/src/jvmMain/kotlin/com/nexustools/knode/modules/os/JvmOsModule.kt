package com.nexustools.knode.modules.os

import com.nexustools.knode.api.KNodeOsModule
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jvm.KNodeJvmFfmLookup
import com.nexustools.knode.model.KNodeCpuInfo
import com.nexustools.knode.model.KNodeCpuTimes
import com.nexustools.knode.model.KNodeNetworkInterfaceInfo
import com.nexustools.knode.model.KNodeUserInfo
import com.nexustools.knode.runtime.KNodeProcess
import java.io.File
import java.lang.management.ManagementFactory
import java.util.Locale

internal class JvmOsModule : KNodeOsModule {
    private val hostPlatform: String = resolveHostPlatform()

    override val eol: String = if (hostPlatform == "win32") "\r\n" else "\n"
    override val devNull: String = if (hostPlatform == "win32") "\\\\.\\nul" else "/dev/null"

    override fun arch(): String = JvmCommonOsSupport.normalizedArch()

    override fun platform(): String = hostPlatform

    override fun type(): String = when (hostPlatform) {
        "win32" -> "Windows_NT"
        "darwin" -> "Darwin"
        "linux" -> "Linux"
        else -> System.getProperty("os.name").orEmpty().ifEmpty { "Unknown" }
    }

    override fun release(): String = System.getProperty("os.version").orEmpty()

    override fun version(): String = System.getProperty("os.name").orEmpty().let { name ->
        val rel = release()
        if (rel.isEmpty()) name else "$name $rel"
    }

    override fun machine(): String = JvmCommonOsSupport.normalizedMachine()

    override fun endianness(): KNodeByteOrder = JvmCommonOsSupport.endianness()

    override fun hostname(): String = JvmCommonOsSupport.hostname()

    override fun homedir(): String = JvmCommonOsSupport.homedir()

    override fun tmpdir(): String = JvmCommonOsSupport.tmpdir()

    override fun freemem(): Long {
        if (hostPlatform == "linux") {
            JvmCommonOsSupport.readProcMemInfo()?.let { return it.first }
        }
        val mxVal = readSunOsBeanLong("getFreeMemorySize") ?: readSunOsBeanLong("getFreePhysicalMemorySize")
        if (mxVal != null && mxVal >= 0L) return mxVal
        return Runtime.getRuntime().freeMemory()
    }

    override fun totalmem(): Long {
        if (hostPlatform == "linux") {
            JvmCommonOsSupport.readProcMemInfo()?.let { return it.second }
        }
        val mxVal = readSunOsBeanLong("getTotalMemorySize") ?: readSunOsBeanLong("getTotalPhysicalMemorySize")
        if (mxVal != null && mxVal > 0L) return mxVal
        return Runtime.getRuntime().totalMemory()
    }

    override fun uptime(): Double {
        if (hostPlatform == "linux") {
            JvmCommonOsSupport.readProcUptime()?.let { return it }
        }
        if (hostPlatform == "win32" && KNodeJvmFfmLookup.isSupported()) {
            queryWin32TickCountSeconds()?.let { return it }
        }
        return ManagementFactory.getRuntimeMXBean().uptime.toDouble() / 1000.0
    }

    override fun loadavg(): List<Double> {
        if (hostPlatform == "win32") {
            return listOf(0.0, 0.0, 0.0)
        }
        if (hostPlatform == "linux") {
            JvmCommonOsSupport.readProcLoadAvg()?.let { return it }
        }
        val avg = ManagementFactory.getOperatingSystemMXBean().systemLoadAverage
        val val1 = if (avg >= 0.0) avg else 0.0
        return listOf(val1, val1, val1)
    }

    override fun cpus(): List<KNodeCpuInfo> {
        if (hostPlatform == "linux") {
            JvmCommonOsSupport.readProcCpus()?.let { return it }
        }
        val count = maxOf(1, Runtime.getRuntime().availableProcessors())
        val cpuIdentifier = KNodeProcess.env["PROCESSOR_IDENTIFIER"]
            ?: System.getProperty("os.arch")
            ?: "unknown"
        val processCpuNs = readSunOsBeanLong("getProcessCpuTime")?.coerceAtLeast(0L) ?: 0L
        val perCpuUserMs = (processCpuNs / 1_000_000L) / count
        return List(count) {
            KNodeCpuInfo(
                model = cpuIdentifier,
                speed = 0,
                times = KNodeCpuTimes(
                    user = perCpuUserMs,
                    nice = 0L,
                    sys = 0L,
                    idle = 0L,
                    irq = 0L
                )
            )
        }
    }

    override fun networkInterfaces(): Map<String, List<KNodeNetworkInterfaceInfo>> =
        JvmCommonOsSupport.networkInterfaces()

    override fun userInfo(): KNodeUserInfo {
        val username = System.getProperty("user.name").orEmpty()
            .ifEmpty { KNodeProcess.env["USERNAME"] ?: KNodeProcess.env["USER"] ?: "" }
        val (uid, gid) = if (hostPlatform == "win32") {
            -1 to -1
        } else {
            JvmCommonOsSupport.readSelfUidGid() ?: (-1 to -1)
        }
        val shell = if (hostPlatform == "win32") null else KNodeProcess.env["SHELL"]
        return KNodeUserInfo(
            uid = uid,
            gid = gid,
            username = username,
            homedir = homedir(),
            shell = shell
        )
    }

    override fun getPriority(pid: Int): Int {
        val targetPid = resolveTargetPid(pid)
        if (hostPlatform == "linux") {
            val statFile = File("/proc/$targetPid/stat")
            if (statFile.canRead()) {
                val text = statFile.readText()
                val closeParen = text.lastIndexOf(')')
                if (closeParen > 0) {
                    val fields = text.substring(closeParen + 1).trim().split(Regex("\\s+"))
                    // Field 19 of /proc/<pid>/stat is nice (0-indexed after comm+1: index 16)
                    fields.getOrNull(16)?.toIntOrNull()?.let { return it }
                }
            }
        }
        if (KNodeJvmFfmLookup.isSupported()) {
            if (hostPlatform == "win32") {
                ffmWin32GetPriority(targetPid)?.let { return it }
            } else {
                ffmPosixGetPriority(targetPid)?.let { return it }
            }
        }
        if (targetPid == ProcessHandle.current().pid().toInt()) {
            return 0
        }
        throw KNodeUnsupportedCapabilityException("os.getPriority($pid) on JVM requires JDK 22+ FFM or /proc")
    }

    override fun setPriority(pid: Int, priority: Int) {
        if (priority < -20 || priority > 19) {
            throw KNodeException("Priority $priority out of range [-20, 19]", code = "ERR_OUT_OF_RANGE")
        }
        val targetPid = resolveTargetPid(pid)
        if (KNodeJvmFfmLookup.isSupported()) {
            if (hostPlatform == "win32") {
                if (ffmWin32SetPriority(targetPid, priority)) return
            } else {
                if (ffmPosixSetPriority(targetPid, priority)) return
            }
        }
        throw KNodeUnsupportedCapabilityException("os.setPriority($pid, $priority) on JVM requires JDK 22+ FFM")
    }

    private fun resolveTargetPid(pid: Int): Int {
        if (pid == 0) return ProcessHandle.current().pid().toInt()
        if (pid < 0) {
            throw KNodeSystemException(code = "ESRCH", errno = -3, syscall = "getPriority", message = "ESRCH: Invalid pid $pid")
        }
        if (!ProcessHandle.of(pid.toLong()).isPresent) {
            throw KNodeSystemException(code = "ESRCH", errno = -3, syscall = "getPriority", message = "ESRCH: No such process $pid")
        }
        return pid
    }

    private fun readSunOsBeanLong(methodName: String): Long? {
        val bean = ManagementFactory.getOperatingSystemMXBean()
        return try {
            val method = bean.javaClass.getMethod(methodName)
            method.isAccessible = true
            (method.invoke(bean) as? Number)?.toLong()
        } catch (_: Throwable) {
            null
        }
    }

    private fun queryWin32TickCountSeconds(): Double? {
        return try {
            val lookup = KNodeJvmFfmLookup.open()
            val valueLayoutClass = Class.forName("java.lang.foreign.ValueLayout")
            val jLongLayout = valueLayoutClass.getField("JAVA_LONG").get(null)!!
            val fdClass = Class.forName("java.lang.foreign.FunctionDescriptor")
            val ofMethod = fdClass.getMethod(
                "of",
                Class.forName("java.lang.foreign.MemoryLayout"),
                java.lang.reflect.Array.newInstance(Class.forName("java.lang.foreign.MemoryLayout"), 0).javaClass
            )
            val arena = lookup.newConfinedArena()
            try {
                val kernel32 = lookup.loadLibraryLookup("kernel32.dll", arena)
                val sym = lookup.findSymbol(kernel32, "GetTickCount64") ?: return null
                val emptyLayouts = java.lang.reflect.Array.newInstance(Class.forName("java.lang.foreign.MemoryLayout"), 0)
                val desc = ofMethod.invoke(null, jLongLayout, emptyLayouts)!!
                val mh = lookup.downcallHandle(sym, desc) as java.lang.invoke.MethodHandle
                val ms = (mh.invoke() as Long)
                ms.toDouble() / 1000.0
            } finally {
                arena.close()
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun ffmWin32GetPriority(pid: Int): Int? {
        return try {
            val lookup = KNodeJvmFfmLookup.open()
            val vlClass = Class.forName("java.lang.foreign.ValueLayout")
            val jInt = vlClass.getField("JAVA_INT").get(null)!!
            val jAddr = vlClass.getField("ADDRESS").get(null)!!
            val mlClass = Class.forName("java.lang.foreign.MemoryLayout")
            val fdClass = Class.forName("java.lang.foreign.FunctionDescriptor")
            val ofMethod = fdClass.getMethod("of", mlClass, java.lang.reflect.Array.newInstance(mlClass, 0).javaClass)

            fun layoutArr(vararg items: Any): Any {
                val arr = java.lang.reflect.Array.newInstance(mlClass, items.size)
                for (i in items.indices) java.lang.reflect.Array.set(arr, i, items[i])
                return arr
            }

            val arena = lookup.newConfinedArena()
            try {
                val k32 = lookup.loadLibraryLookup("kernel32.dll", arena)
                val openSym = lookup.findSymbol(k32, "OpenProcess") ?: return null
                val getPrioSym = lookup.findSymbol(k32, "GetPriorityClass") ?: return null
                val closeSym = lookup.findSymbol(k32, "CloseHandle") ?: return null

                val openMh = lookup.downcallHandle(openSym, ofMethod.invoke(null, jAddr, layoutArr(jInt, jInt, jInt))!!) as java.lang.invoke.MethodHandle
                val getMh = lookup.downcallHandle(getPrioSym, ofMethod.invoke(null, jInt, layoutArr(jAddr))!!) as java.lang.invoke.MethodHandle
                val closeMh = lookup.downcallHandle(closeSym, ofMethod.invoke(null, jInt, layoutArr(jAddr))!!) as java.lang.invoke.MethodHandle

                // PROCESS_QUERY_LIMITED_INFORMATION = 0x1000
                val handle = openMh.invoke(0x1000, 0, pid)
                val addressMethod = handle.javaClass.getMethod("address")
                val rawPtr = addressMethod.invoke(handle) as Long
                if (rawPtr == 0L) return null
                try {
                    val prioClass = getMh.invoke(handle) as Int
                    if (prioClass == 0) return null
                    win32PriorityClassToNice(prioClass)
                } finally {
                    closeMh.invoke(handle)
                }
            } finally {
                arena.close()
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun ffmWin32SetPriority(pid: Int, priority: Int): Boolean {
        return try {
            val lookup = KNodeJvmFfmLookup.open()
            val vlClass = Class.forName("java.lang.foreign.ValueLayout")
            val jInt = vlClass.getField("JAVA_INT").get(null)!!
            val jAddr = vlClass.getField("ADDRESS").get(null)!!
            val mlClass = Class.forName("java.lang.foreign.MemoryLayout")
            val fdClass = Class.forName("java.lang.foreign.FunctionDescriptor")
            val ofMethod = fdClass.getMethod("of", mlClass, java.lang.reflect.Array.newInstance(mlClass, 0).javaClass)

            fun layoutArr(vararg items: Any): Any {
                val arr = java.lang.reflect.Array.newInstance(mlClass, items.size)
                for (i in items.indices) java.lang.reflect.Array.set(arr, i, items[i])
                return arr
            }

            val arena = lookup.newConfinedArena()
            try {
                val k32 = lookup.loadLibraryLookup("kernel32.dll", arena)
                val openSym = lookup.findSymbol(k32, "OpenProcess") ?: return false
                val setPrioSym = lookup.findSymbol(k32, "SetPriorityClass") ?: return false
                val closeSym = lookup.findSymbol(k32, "CloseHandle") ?: return false

                val openMh = lookup.downcallHandle(openSym, ofMethod.invoke(null, jAddr, layoutArr(jInt, jInt, jInt))!!) as java.lang.invoke.MethodHandle
                val setMh = lookup.downcallHandle(setPrioSym, ofMethod.invoke(null, jInt, layoutArr(jAddr, jInt))!!) as java.lang.invoke.MethodHandle
                val closeMh = lookup.downcallHandle(closeSym, ofMethod.invoke(null, jInt, layoutArr(jAddr))!!) as java.lang.invoke.MethodHandle

                // PROCESS_SET_INFORMATION = 0x0200
                val handle = openMh.invoke(0x0200, 0, pid)
                val rawPtr = handle.javaClass.getMethod("address").invoke(handle) as Long
                if (rawPtr == 0L) return false
                try {
                    val cls = niceToWin32PriorityClass(priority)
                    (setMh.invoke(handle, cls) as Int) != 0
                } finally {
                    closeMh.invoke(handle)
                }
            } finally {
                arena.close()
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun ffmPosixGetPriority(pid: Int): Int? {
        return try {
            val lookup = KNodeJvmFfmLookup.open()
            val vlClass = Class.forName("java.lang.foreign.ValueLayout")
            val jInt = vlClass.getField("JAVA_INT").get(null)!!
            val mlClass = Class.forName("java.lang.foreign.MemoryLayout")
            val fdClass = Class.forName("java.lang.foreign.FunctionDescriptor")
            val ofMethod = fdClass.getMethod("of", mlClass, java.lang.reflect.Array.newInstance(mlClass, 0).javaClass)
            val arr = java.lang.reflect.Array.newInstance(mlClass, 2)
            java.lang.reflect.Array.set(arr, 0, jInt)
            java.lang.reflect.Array.set(arr, 1, jInt)
            val sym = lookup.findSymbolInDefaultLookup("getpriority") ?: return null
            val mh = lookup.downcallHandle(sym, ofMethod.invoke(null, jInt, arr)!!) as java.lang.invoke.MethodHandle
            mh.invoke(0, pid) as Int
        } catch (_: Throwable) {
            null
        }
    }

    private fun ffmPosixSetPriority(pid: Int, priority: Int): Boolean {
        return try {
            val lookup = KNodeJvmFfmLookup.open()
            val vlClass = Class.forName("java.lang.foreign.ValueLayout")
            val jInt = vlClass.getField("JAVA_INT").get(null)!!
            val mlClass = Class.forName("java.lang.foreign.MemoryLayout")
            val fdClass = Class.forName("java.lang.foreign.FunctionDescriptor")
            val ofMethod = fdClass.getMethod("of", mlClass, java.lang.reflect.Array.newInstance(mlClass, 0).javaClass)
            val arr = java.lang.reflect.Array.newInstance(mlClass, 3)
            java.lang.reflect.Array.set(arr, 0, jInt)
            java.lang.reflect.Array.set(arr, 1, jInt)
            java.lang.reflect.Array.set(arr, 2, jInt)
            val sym = lookup.findSymbolInDefaultLookup("setpriority") ?: return false
            val mh = lookup.downcallHandle(sym, ofMethod.invoke(null, jInt, arr)!!) as java.lang.invoke.MethodHandle
            (mh.invoke(0, pid, priority) as Int) == 0
        } catch (_: Throwable) {
            false
        }
    }

    private fun win32PriorityClassToNice(prioClass: Int): Int = when (prioClass) {
        0x00000040 -> 19  // IDLE_PRIORITY_CLASS
        0x00004000 -> 10  // BELOW_NORMAL_PRIORITY_CLASS
        0x00000020 -> 0   // NORMAL_PRIORITY_CLASS
        0x00008000 -> -7  // ABOVE_NORMAL_PRIORITY_CLASS
        0x00000080 -> -14 // HIGH_PRIORITY_CLASS
        0x00000100 -> -20 // REALTIME_PRIORITY_CLASS
        else -> 0
    }

    private fun niceToWin32PriorityClass(priority: Int): Int = when {
        priority < -14 -> 0x00000100 // REALTIME_PRIORITY_CLASS
        priority < -7 -> 0x00000080  // HIGH_PRIORITY_CLASS
        priority < 0 -> 0x00008000   // ABOVE_NORMAL_PRIORITY_CLASS
        priority == 0 -> 0x00000020  // NORMAL_PRIORITY_CLASS
        priority <= 10 -> 0x00004000 // BELOW_NORMAL_PRIORITY_CLASS
        else -> 0x00000040           // IDLE_PRIORITY_CLASS
    }

    private fun resolveHostPlatform(): String {
        val os = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT)
        return when {
            os.contains("win") -> "win32"
            os.contains("mac") || os.contains("darwin") -> "darwin"
            os.contains("linux") -> "linux"
            os.contains("freebsd") -> "freebsd"
            os.contains("openbsd") -> "openbsd"
            else -> os.ifEmpty { "unknown" }
        }
    }
}
