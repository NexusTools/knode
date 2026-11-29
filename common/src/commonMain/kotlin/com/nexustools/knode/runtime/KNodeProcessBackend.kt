package com.nexustools.knode.runtime

import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable

/**
 * Platform backend hook installed into [KNodeProcess] by target runtime modules
 * (`:jvm`, `:desktop`, `:apple`, `:mobile`, `:web`, `:nodejs`).
 */
interface KNodeProcessBackend {
    val pid: Int
    val ppid: Int
    val platform: String
    val arch: String
    val argv: List<String>
    val execPath: String
    val execArgv: List<String>

    val stdin: KNodeReadable?
    val stdout: KNodeWritable?
    val stderr: KNodeWritable?

    fun cwd(): String
    fun chdir(directory: String)
    fun envSnapshot(): Map<String, String>
    fun getEnv(name: String): String?
    fun setEnv(name: String, value: String)
    fun unsetEnv(name: String)
    fun memoryUsage(): KNodeMemoryUsage
    fun hrtimeNanos(): Long
    fun exit(code: Int): Nothing
    fun abort(): Nothing
    fun kill(pid: Int, signal: String = "SIGTERM"): Boolean
}
