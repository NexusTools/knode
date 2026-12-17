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
import com.sun.management.OperatingSystemMXBean as SunOperatingSystemMXBean
import java.io.File
import java.lang.management.ManagementFactory
import java.util.Locale

actual object KNodeOs : KNodeOsModule {
    private val hostPlatform: String
        get() = resolveHostPlatform()

    override val eol: String
        get() = if (hostPlatform == "win32") "\r\n" else "\n"
    override val devNull: String
        get() = if (hostPlatform == "win32") "\\\\.\\nul" else "/dev/null"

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

    @Suppress("DEPRECATION")
    override fun freemem(): Long {
        if (hostPlatform == "linux") {
            JvmCommonOsSupport.readProcMemInfo()?.let { return it.first }
        }
        val sunBean = ManagementFactory.getOperatingSystemMXBean() as? SunOperatingSystemMXBean
        val mxVal = sunBean?.freePhysicalMemorySize
        if (mxVal != null && mxVal >= 0L) return mxVal
        return Runtime.getRuntime().freeMemory()
    }

    @Suppress("DEPRECATION")
    override fun totalmem(): Long {
        if (hostPlatform == "linux") {
            JvmCommonOsSupport.readProcMemInfo()?.let { return it.second }
        }
        val sunBean = ManagementFactory.getOperatingSystemMXBean() as? SunOperatingSystemMXBean
        val mxVal = sunBean?.totalPhysicalMemorySize
        if (mxVal != null && mxVal > 0L) return mxVal
        return Runtime.getRuntime().totalMemory()
    }

    override fun uptime(): Double {
        if (hostPlatform == "linux") {
            JvmCommonOsSupport.readProcUptime()?.let { return it }
        }
        if (hostPlatform == "darwin" && KNodeJvmFfmLookup.isSupported()) {
            queryDarwinBootUptimeSeconds()?.let { return it }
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
        if (KNodeJvmFfmLookup.isSupported()) {
            queryPosixLoadAvg()?.let { return it }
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
        val sunBean = ManagementFactory.getOperatingSystemMXBean() as? SunOperatingSystemMXBean
        val processCpuNs = sunBean?.processCpuTime?.coerceAtLeast(0L) ?: 0L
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
        val targetPid = resolveTargetPid(pid, "getPriority")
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
        throw KNodeUnsupportedCapabilityException(
            capability = "os.getPriority",
            message = "os.getPriority($pid) on JVM requires JDK 22+ FFM or /proc"
        )
    }

    override fun setPriority(pid: Int, priority: Int) {
        if (priority < -20 || priority > 19) {
            throw KNodeException("Priority $priority out of range [-20, 19]", code = "ERR_OUT_OF_RANGE")
        }
        val targetPid = resolveTargetPid(pid, "setPriority")
        if (KNodeJvmFfmLookup.isSupported()) {
            if (hostPlatform == "win32") {
                if (ffmWin32SetPriority(targetPid, priority)) return
            } else {
                if (ffmPosixSetPriority(targetPid, priority)) return
            }
        }
        throw KNodeUnsupportedCapabilityException(
            capability = "os.setPriority",
            message = "os.setPriority($pid, $priority) on JVM requires JDK 22+ FFM"
        )
    }

    private fun resolveTargetPid(pid: Int, syscall: String): Int {
        if (pid == 0) return ProcessHandle.current().pid().toInt()
        if (pid < 0) {
            throw KNodeSystemException(code = "ESRCH", errno = -3, syscall = syscall, message = "ESRCH: Invalid pid $pid")
        }
        if (!ProcessHandle.of(pid.toLong()).isPresent) {
            throw KNodeSystemException(code = "ESRCH", errno = -3, syscall = syscall, message = "ESRCH: No such process $pid")
        }
        return pid
    }

    private fun queryDarwinBootUptimeSeconds(): Double? {
        return try {
            val lookup = KNodeJvmFfmLookup.open()
            val vlClass = Class.forName("java.lang.foreign.ValueLayout")
            val jInt = vlClass.getField("JAVA_INT").get(null)!!
            val jLong = vlClass.getField("JAVA_LONG").get(null)!!
            val jAddr = vlClass.getField("ADDRESS").get(null)!!
            val mlClass = Class.forName("java.lang.foreign.MemoryLayout")
            val fdClass = Class.forName("java.lang.foreign.FunctionDescriptor")
            val ofMethod = fdClass.getMethod("of", mlClass, java.lang.reflect.Array.newInstance(mlClass, 0).javaClass)

            fun layoutArr(vararg items: Any): Any {
                val arr = java.lang.reflect.Array.newInstance(mlClass, items.size)
                for (i in items.indices) java.lang.reflect.Array.set(arr, i, items[i])
                return arr
            }

            val sym = lookup.findSymbolInDefaultLookup("sysctlbyname") ?: return null
            val mh = lookup.downcallHandle(
                sym,
                ofMethod.invoke(null, jInt, layoutArr(jAddr, jAddr, jAddr, jAddr, jLong))!!
            ) as java.lang.invoke.MethodHandle

            val arena = lookup.newConfinedArena()
            try {
                val allocClass = Class.forName("java.lang.foreign.SegmentAllocator")
                val allocateFromUtf8 = allocClass.methods.firstOrNull {
                    it.name == "allocateFrom" && it.parameterCount == 1 && it.parameterTypes[0] == String::class.java
                } ?: allocClass.getMethod("allocateUtf8String", String::class.java)
                val allocate = allocClass.getMethod("allocate", Long::class.javaPrimitiveType, Long::class.javaPrimitiveType)
                val segClass = Class.forName("java.lang.foreign.MemorySegment")
                val ofLongClass = Class.forName("java.lang.foreign.ValueLayout\$OfLong")
                val ofIntClass = Class.forName("java.lang.foreign.ValueLayout\$OfInt")
                val setLong = segClass.getMethod("set", ofLongClass, Long::class.javaPrimitiveType, Long::class.javaPrimitiveType)
                val getLong = segClass.getMethod("get", ofLongClass, Long::class.javaPrimitiveType)
                val getInt = segClass.getMethod("get", ofIntClass, Long::class.javaPrimitiveType)
                val nullSeg = segClass.getField("NULL").get(null)!!

                val nameSeg = allocateFromUtf8.invoke(arena, "kern.boottime")!!
                val tvSeg = allocate.invoke(arena, 16L, 8L)!!
                val lenSeg = allocate.invoke(arena, 8L, 8L)!!
                setLong.invoke(lenSeg, jLong, 0L, 16L)

                val rc = mh.invoke(nameSeg, tvSeg, lenSeg, nullSeg, 0L) as Int
                if (rc != 0) return null
                val tvSec = getLong.invoke(tvSeg, jLong, 0L) as Long
                val tvUsec = getInt.invoke(tvSeg, jInt, 8L) as Int
                val nowSec = System.currentTimeMillis().toDouble() / 1000.0
                val bootSec = tvSec.toDouble() + tvUsec.toDouble() / 1_000_000.0
                (nowSec - bootSec).coerceAtLeast(0.0)
            } finally {
                arena.close()
            }
        } catch (_: IllegalCallerException) {
            null
        }
    }

    private fun queryPosixLoadAvg(): List<Double>? {
        return try {
            val lookup = KNodeJvmFfmLookup.open()
            val vlClass = Class.forName("java.lang.foreign.ValueLayout")
            val jInt = vlClass.getField("JAVA_INT").get(null)!!
            val jDouble = vlClass.getField("JAVA_DOUBLE").get(null)!!
            val jAddr = vlClass.getField("ADDRESS").get(null)!!
            val mlClass = Class.forName("java.lang.foreign.MemoryLayout")
            val fdClass = Class.forName("java.lang.foreign.FunctionDescriptor")
            val ofMethod = fdClass.getMethod("of", mlClass, java.lang.reflect.Array.newInstance(mlClass, 0).javaClass)

            val args = java.lang.reflect.Array.newInstance(mlClass, 2)
            java.lang.reflect.Array.set(args, 0, jAddr)
            java.lang.reflect.Array.set(args, 1, jInt)
            val sym = lookup.findSymbolInDefaultLookup("getloadavg") ?: return null
            val mh = lookup.downcallHandle(sym, ofMethod.invoke(null, jInt, args)!!) as java.lang.invoke.MethodHandle

            val arena = lookup.newConfinedArena()
            try {
                val allocClass = Class.forName("java.lang.foreign.SegmentAllocator")
                val allocate = allocClass.getMethod("allocate", Long::class.javaPrimitiveType, Long::class.javaPrimitiveType)
                val segClass = Class.forName("java.lang.foreign.MemorySegment")
                val ofDoubleClass = Class.forName("java.lang.foreign.ValueLayout\$OfDouble")
                val getDouble = segClass.getMethod("get", ofDoubleClass, Long::class.javaPrimitiveType)
                val buf = allocate.invoke(arena, 24L, 8L)!!
                val count = mh.invoke(buf, 3) as Int
                if (count <= 0) return null
                listOf(
                    if (count >= 1) getDouble.invoke(buf, jDouble, 0L) as Double else 0.0,
                    if (count >= 2) getDouble.invoke(buf, jDouble, 8L) as Double else 0.0,
                    if (count >= 3) getDouble.invoke(buf, jDouble, 16L) as Double else 0.0
                )
            } finally {
                arena.close()
            }
        } catch (_: IllegalCallerException) {
            null
        }
    }

    private fun queryWin32TickCountSeconds(): Double? {
        return try {
            val lookup = KNodeJvmFfmLookup.open()
            val valueLayoutClass = Class.forName("java.lang.foreign.ValueLayout")
            val jLongLayout = valueLayoutClass.getField("JAVA_LONG").get(null)!!
            val mlClass = Class.forName("java.lang.foreign.MemoryLayout")
            val fdClass = Class.forName("java.lang.foreign.FunctionDescriptor")
            val ofMethod = fdClass.getMethod("of", mlClass, java.lang.reflect.Array.newInstance(mlClass, 0).javaClass)
            val arena = lookup.newConfinedArena()
            try {
                val kernel32 = loadKernel32OrNull(lookup, arena) ?: return null
                val sym = lookup.findSymbol(kernel32, "GetTickCount64") ?: return null
                val emptyLayouts = java.lang.reflect.Array.newInstance(mlClass, 0)
                val desc = ofMethod.invoke(null, jLongLayout, emptyLayouts)!!
                val mh = lookup.downcallHandle(sym, desc) as java.lang.invoke.MethodHandle
                val ms = mh.invoke() as Long
                ms.toDouble() / 1000.0
            } finally {
                arena.close()
            }
        } catch (_: IllegalCallerException) {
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
            val captureInfo = captureStateHelper("GetLastError")

            fun layoutArr(vararg items: Any): Any {
                val arr = java.lang.reflect.Array.newInstance(mlClass, items.size)
                for (i in items.indices) java.lang.reflect.Array.set(arr, i, items[i])
                return arr
            }

            val arena = lookup.newConfinedArena()
            try {
                val k32 = loadKernel32OrNull(lookup, arena) ?: return null
                val openSym = lookup.findSymbol(k32, "OpenProcess") ?: return null
                val getPrioSym = lookup.findSymbol(k32, "GetPriorityClass") ?: return null
                val closeSym = lookup.findSymbol(k32, "CloseHandle") ?: return null

                val openMh = lookup.downcallHandle(openSym, ofMethod.invoke(null, jAddr, layoutArr(jInt, jInt, jInt))!!, captureInfo.option) as java.lang.invoke.MethodHandle
                val getMh = lookup.downcallHandle(getPrioSym, ofMethod.invoke(null, jInt, layoutArr(jAddr))!!, captureInfo.option) as java.lang.invoke.MethodHandle
                val closeMh = lookup.downcallHandle(closeSym, ofMethod.invoke(null, jInt, layoutArr(jAddr))!!) as java.lang.invoke.MethodHandle
                val stateSeg = allocateCaptureSegment(arena, captureInfo.layout)
                val segClass = Class.forName("java.lang.foreign.MemorySegment")

                // PROCESS_QUERY_LIMITED_INFORMATION = 0x1000
                val handle = openMh.invoke(stateSeg, 0x1000, 0, pid)
                val rawPtr = segClass.getMethod("address").invoke(handle) as Long
                if (rawPtr == 0L) {
                    val lastErr = readCapturedInt(captureInfo.varHandle, stateSeg)
                    throw win32SystemException("OpenProcess", lastErr)
                }
                try {
                    val prioClass = getMh.invoke(stateSeg, handle) as Int
                    if (prioClass == 0) {
                        val lastErr = readCapturedInt(captureInfo.varHandle, stateSeg)
                        throw win32SystemException("GetPriorityClass", lastErr)
                    }
                    win32PriorityClassToNice(prioClass)
                } finally {
                    closeMh.invoke(handle)
                }
            } finally {
                arena.close()
            }
        } catch (_: IllegalCallerException) {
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
            val captureInfo = captureStateHelper("GetLastError")

            fun layoutArr(vararg items: Any): Any {
                val arr = java.lang.reflect.Array.newInstance(mlClass, items.size)
                for (i in items.indices) java.lang.reflect.Array.set(arr, i, items[i])
                return arr
            }

            val arena = lookup.newConfinedArena()
            try {
                val k32 = loadKernel32OrNull(lookup, arena) ?: return false
                val openSym = lookup.findSymbol(k32, "OpenProcess") ?: return false
                val setPrioSym = lookup.findSymbol(k32, "SetPriorityClass") ?: return false
                val closeSym = lookup.findSymbol(k32, "CloseHandle") ?: return false

                val openMh = lookup.downcallHandle(openSym, ofMethod.invoke(null, jAddr, layoutArr(jInt, jInt, jInt))!!, captureInfo.option) as java.lang.invoke.MethodHandle
                val setMh = lookup.downcallHandle(setPrioSym, ofMethod.invoke(null, jInt, layoutArr(jAddr, jInt))!!, captureInfo.option) as java.lang.invoke.MethodHandle
                val closeMh = lookup.downcallHandle(closeSym, ofMethod.invoke(null, jInt, layoutArr(jAddr))!!) as java.lang.invoke.MethodHandle
                val stateSeg = allocateCaptureSegment(arena, captureInfo.layout)
                val segClass = Class.forName("java.lang.foreign.MemorySegment")

                // PROCESS_SET_INFORMATION = 0x0200
                val handle = openMh.invoke(stateSeg, 0x0200, 0, pid)
                val rawPtr = segClass.getMethod("address").invoke(handle) as Long
                if (rawPtr == 0L) {
                    val lastErr = readCapturedInt(captureInfo.varHandle, stateSeg)
                    throw win32SystemException("OpenProcess", lastErr)
                }
                try {
                    val cls = niceToWin32PriorityClass(priority)
                    val ok = setMh.invoke(stateSeg, handle, cls) as Int
                    if (ok == 0) {
                        val lastErr = readCapturedInt(captureInfo.varHandle, stateSeg)
                        throw win32SystemException("SetPriorityClass", lastErr)
                    }
                    true
                } finally {
                    closeMh.invoke(handle)
                }
            } finally {
                arena.close()
            }
        } catch (_: IllegalCallerException) {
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
            val captureInfo = captureStateHelper("errno")

            val arr = java.lang.reflect.Array.newInstance(mlClass, 2)
            java.lang.reflect.Array.set(arr, 0, jInt)
            java.lang.reflect.Array.set(arr, 1, jInt)
            val sym = lookup.findSymbolInDefaultLookup("getpriority") ?: return null
            val mh = lookup.downcallHandle(sym, ofMethod.invoke(null, jInt, arr)!!, captureInfo.option) as java.lang.invoke.MethodHandle

            val arena = lookup.newConfinedArena()
            try {
                val stateSeg = allocateCaptureSegment(arena, captureInfo.layout)
                val prio = mh.invoke(stateSeg, 0, pid) as Int
                if (prio == -1) {
                    val err = readCapturedInt(captureInfo.varHandle, stateSeg)
                    if (err != 0) {
                        throw posixSystemException("getpriority", err)
                    }
                }
                prio
            } finally {
                arena.close()
            }
        } catch (_: IllegalCallerException) {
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
            val captureInfo = captureStateHelper("errno")

            val arr = java.lang.reflect.Array.newInstance(mlClass, 3)
            java.lang.reflect.Array.set(arr, 0, jInt)
            java.lang.reflect.Array.set(arr, 1, jInt)
            java.lang.reflect.Array.set(arr, 2, jInt)
            val sym = lookup.findSymbolInDefaultLookup("setpriority") ?: return false
            val mh = lookup.downcallHandle(sym, ofMethod.invoke(null, jInt, arr)!!, captureInfo.option) as java.lang.invoke.MethodHandle

            val arena = lookup.newConfinedArena()
            try {
                val stateSeg = allocateCaptureSegment(arena, captureInfo.layout)
                val rc = mh.invoke(stateSeg, 0, pid, priority) as Int
                if (rc != 0) {
                    val err = readCapturedInt(captureInfo.varHandle, stateSeg)
                    throw posixSystemException("setpriority", err)
                }
                true
            } finally {
                arena.close()
            }
        } catch (_: IllegalCallerException) {
            false
        }
    }

    private data class CaptureInfo(val option: Any, val layout: Any, val varHandle: java.lang.invoke.VarHandle)

    private fun captureStateHelper(fieldName: String): CaptureInfo {
        val optionClass = Class.forName("java.lang.foreign.Linker\$Option")
        val captureCallState = optionClass.getMethod("captureCallState", Array<String>::class.java)
        val captureStateLayout = optionClass.getMethod("captureStateLayout")
        val option = captureCallState.invoke(null, arrayOf(fieldName))!!
        val layout = captureStateLayout.invoke(null)!!
        val pathElemClass = Class.forName("java.lang.foreign.MemoryLayout\$PathElement")
        val groupElem = pathElemClass.getMethod("groupElement", String::class.java).invoke(null, fieldName)!!
        val pathElemArr = java.lang.reflect.Array.newInstance(pathElemClass, 1)
        java.lang.reflect.Array.set(pathElemArr, 0, groupElem)
        val mlClass = Class.forName("java.lang.foreign.MemoryLayout")
        val varHandle = mlClass.getMethod("varHandle", pathElemArr.javaClass)
            .invoke(layout, pathElemArr) as java.lang.invoke.VarHandle
        return CaptureInfo(option, layout, varHandle)
    }

    private fun loadKernel32OrNull(lookup: KNodeJvmFfmLookup, arena: AutoCloseable): Any? = try {
        lookup.loadLibraryLookup("kernel32.dll", arena)
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun allocateCaptureSegment(arena: AutoCloseable, layout: Any): Any {
        val mlClass = Class.forName("java.lang.foreign.MemoryLayout")
        val allocClass = Class.forName("java.lang.foreign.SegmentAllocator")
        val allocate = allocClass.getMethod("allocate", mlClass)
        return allocate.invoke(arena, layout)!!
    }

    private fun readCapturedInt(varHandle: java.lang.invoke.VarHandle, seg: Any): Int =
        if (varHandle.coordinateTypes().size == 1) {
            varHandle.get(seg) as Int
        } else {
            varHandle.get(seg, 0L) as Int
        }

    private fun posixSystemException(syscall: String, err: Int): KNodeSystemException {
        val code = when (err) {
            1 -> "EPERM"
            3 -> "ESRCH"
            13 -> "EACCES"
            22 -> "EINVAL"
            else -> "ERRNO_$err"
        }
        return KNodeSystemException(code = code, errno = -err, syscall = syscall, message = "$code: $syscall (errno=$err)")
    }

    private fun win32SystemException(syscall: String, lastError: Int): KNodeSystemException {
        val code = when (lastError) {
            5 -> "EACCES"
            87 -> "ESRCH"
            else -> "WINERR_$lastError"
        }
        return KNodeSystemException(code = code, errno = -lastError, syscall = syscall, message = "$code: $syscall (error=$lastError)")
    }

    private fun win32PriorityClassToNice(prioClass: Int): Int = when (prioClass) {
        0x00000040 -> 19
        0x00004000 -> 10
        0x00000020 -> 0
        0x00008000 -> -7
        0x00000080 -> -14
        0x00000100 -> -20
        else -> 0
    }

    private fun niceToWin32PriorityClass(priority: Int): Int = when {
        priority < -14 -> 0x00000100
        priority < -7 -> 0x00000080
        priority < 0 -> 0x00008000
        priority == 0 -> 0x00000020
        priority <= 10 -> 0x00004000
        else -> 0x00000040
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
