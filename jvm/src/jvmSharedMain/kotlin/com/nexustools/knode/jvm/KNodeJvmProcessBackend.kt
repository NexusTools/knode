package com.nexustools.knode.jvm

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.runtime.KNodeMemoryUsage
import com.nexustools.knode.runtime.KNodeProcessBackend
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.system.exitProcess

/**
 * Headless JVM and Android (`minSdk >= 24`) implementation of [KNodeProcessBackend] with
 * zero AWT or Swing dependencies.
 */
open class KNodeJvmProcessBackend(
    initialArgs: List<String> = emptyList(),
    override val platform: String = KNodeJvmPlatformRuntime.normalizedOsPlatform(),
    override val arch: String = KNodeJvmPlatformRuntime.normalizedCpuArch(),
    override val stdin: KNodeReadable = KNodeJvmConsoleReadable(System.`in`),
    override val stdout: KNodeWritable = KNodeJvmConsoleWritable(System.out),
    override val stderr: KNodeWritable = KNodeJvmConsoleWritable(System.err)
) : KNodeProcessBackend {
    private val envMap = ConcurrentHashMap<String, String>(System.getenv())

    @Volatile
    private var currentDirectory: String = normalizeInitialCwd()

    override val pid: Int
        get() = KNodeJvmPlatformRuntime.currentPid()

    override val ppid: Int
        get() = KNodeJvmPlatformRuntime.currentPpid()

    override val argv: List<String> = if (initialArgs.isNotEmpty()) {
        initialArgs.toList()
    } else {
        KNodeJvmPlatformRuntime.currentCommandArgs()
    }

    override val execPath: String
        get() = KNodeJvmPlatformRuntime.currentExecPath()

    override val execArgv: List<String>
        get() = KNodeJvmPlatformRuntime.currentExecArgv()

    override fun cwd(): String = currentDirectory

    override fun chdir(directory: String) {
        if (directory.isBlank()) {
            throw KNodeSystemException("ENOENT", -2, "chdir", path = directory)
        }
        val base = File(currentDirectory)
        val rawTarget = File(directory)
        val resolved = if (rawTarget.isAbsolute) rawTarget else File(base, directory)
        if (!resolved.exists()) {
            throw KNodeSystemException("ENOENT", -2, "chdir", path = directory)
        }
        if (!resolved.isDirectory) {
            throw KNodeSystemException("ENOTDIR", -20, "chdir", path = directory)
        }
        val canonical = resolved.canonicalPath
        currentDirectory = canonical
        System.setProperty("user.dir", canonical)
    }

    override fun envSnapshot(): Map<String, String> = HashMap(envMap)

    override fun getEnv(name: String): String? = envMap[name]

    override fun setEnv(name: String, value: String) {
        envMap[name] = value
    }

    override fun unsetEnv(name: String) {
        envMap.remove(name)
    }

    override fun memoryUsage(): KNodeMemoryUsage {
        val rt = Runtime.getRuntime()
        val heapTotal = rt.totalMemory()
        val heapUsed = (heapTotal - rt.freeMemory()).coerceAtLeast(0L)
        val osRss = readProcSelfRssBytes() ?: heapTotal
        return KNodeMemoryUsage(
            rss = maxOf(osRss, heapTotal),
            heapTotal = heapTotal,
            heapUsed = heapUsed,
            external = 0L,
            arrayBuffers = 0L
        )
    }

    override fun hrtimeNanos(): Long = System.nanoTime()

    override fun exit(code: Int): Nothing {
        exitProcess(code)
    }

    override fun abort(): Nothing {
        Runtime.getRuntime().halt(134)
        throw KNodeException("Process aborted", code = "ERR_PROCESS_ABORTED")
    }

    override fun kill(pid: Int, signal: String): Boolean =
        KNodeJvmPlatformRuntime.killProcess(pid, signal)

    private fun normalizeInitialCwd(): String {
        val raw = System.getProperty("user.dir").orEmpty()
        if (raw.isEmpty()) return "/"
        val file = File(raw)
        return if (file.exists()) file.canonicalPath else raw
    }

    private fun readProcSelfRssBytes(): Long? {
        val statusFile = File("/proc/self/status")
        if (!statusFile.isFile || !statusFile.canRead()) return null
        val lines = statusFile.readLines()
        for (line in lines) {
            if (line.startsWith("VmRSS:")) {
                val kbToken = line.removePrefix("VmRSS:").trim().substringBefore(' ')
                val kb = kbToken.toLongOrNull() ?: return null
                return kb * 1024L
            }
        }
        return null
    }
}
