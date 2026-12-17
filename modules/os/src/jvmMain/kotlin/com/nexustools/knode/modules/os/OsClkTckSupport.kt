package com.nexustools.knode.modules.os

import com.nexustools.knode.jvm.KNodeJvmFfmLookup
import java.util.Locale

internal actual object OsClkTckSupport {
    private val cachedHz: Long by lazy { queryClkTckHz() }

    actual fun clkTckHz(): Long = cachedHz

    private fun queryClkTckHz(): Long {
        val osName = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT)
        if (!osName.contains("linux") || !KNodeJvmFfmLookup.isSupported()) {
            return 100L
        }
        return try {
            val lookup = KNodeJvmFfmLookup.open()
            val vlClass = Class.forName("java.lang.foreign.ValueLayout")
            val jInt = vlClass.getField("JAVA_INT").get(null)!!
            val jLong = vlClass.getField("JAVA_LONG").get(null)!!
            val mlClass = Class.forName("java.lang.foreign.MemoryLayout")
            val fdClass = Class.forName("java.lang.foreign.FunctionDescriptor")
            val ofMethod = fdClass.getMethod("of", mlClass, java.lang.reflect.Array.newInstance(mlClass, 0).javaClass)
            val args = java.lang.reflect.Array.newInstance(mlClass, 1)
            java.lang.reflect.Array.set(args, 0, jInt)
            val sym = lookup.findSymbolInDefaultLookup("sysconf") ?: return 100L
            val mh = lookup.downcallHandle(sym, ofMethod.invoke(null, jLong, args)!!) as java.lang.invoke.MethodHandle
            // _SC_CLK_TCK = 2 on Linux
            val hz = mh.invoke(2) as Long
            if (hz > 0L) hz else 100L
        } catch (_: IllegalCallerException) {
            100L
        }
    }
}
