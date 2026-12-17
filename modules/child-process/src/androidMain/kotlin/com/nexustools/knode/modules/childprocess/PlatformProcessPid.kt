package com.nexustools.knode.modules.childprocess

internal actual fun readJavaProcessPid(process: Process): Int? {
    val byMethod = try {
        (Process::class.java.getMethod("pid").invoke(process) as? Number)?.toInt()
    } catch (_: ReflectiveOperationException) {
        null
    } catch (_: LinkageError) {
        null
    }
    if (byMethod != null && byMethod > 0) return byMethod
    return try {
        val field = process.javaClass.getDeclaredField("pid")
        field.isAccessible = true
        (field.get(process) as? Number)?.toInt()?.takeIf { it > 0 }
    } catch (_: ReflectiveOperationException) {
        null
    } catch (_: SecurityException) {
        null
    }
}
