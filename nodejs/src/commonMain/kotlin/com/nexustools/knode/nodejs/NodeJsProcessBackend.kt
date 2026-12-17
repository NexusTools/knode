@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.runtime.KNodeMemoryUsage
import com.nexustools.knode.runtime.KNodeProcessBackend
import kotlin.js.ExperimentalWasmJsInterop

/**
 * [KNodeProcessBackend] delegating 1:1 to Node.js `globalThis.process` without eagerly requiring built-in modules.
 */
class NodeJsProcessBackend : KNodeProcessBackend {
    private inline fun proc(): NodeProcessExternal = jsGlobalProcess()

    private var cachedStdin: KNodeReadable? = null
    private var stdinResolved: Boolean = false
    private var cachedStdout: KNodeWritable? = null
    private var stdoutResolved: Boolean = false
    private var cachedStderr: KNodeWritable? = null
    private var stderrResolved: Boolean = false

    override val pid: Int
        get() = proc().pid

    override val ppid: Int
        get() = proc().ppid

    override val platform: String
        get() = jsCurrentPlatform()

    override val arch: String
        get() = jsCurrentArch()

    override val argv: List<String>
        get() = NodeJsHelpers.toKotlinStringList(proc().argv)

    override val execPath: String
        get() = proc().execPath ?: ""

    override val execArgv: List<String>
        get() = NodeJsHelpers.toKotlinStringList(proc().execArgv)

    override val stdin: KNodeReadable?
        get() {
            if (!stdinResolved) {
                stdinResolved = true
                cachedStdin = proc().stdin?.let { NodeJsReadableAdapter(it) }
            }
            return cachedStdin
        }

    override val stdout: KNodeWritable?
        get() {
            if (!stdoutResolved) {
                stdoutResolved = true
                cachedStdout = proc().stdout?.let { NodeJsWritableAdapter(it) }
            }
            return cachedStdout
        }

    override val stderr: KNodeWritable?
        get() {
            if (!stderrResolved) {
                stderrResolved = true
                cachedStderr = proc().stderr?.let { NodeJsWritableAdapter(it) }
            }
            return cachedStderr
        }

    override fun cwd(): String = proc().cwd()

    override fun chdir(directory: String) {
        mapNodeError { proc().chdir(directory) }
    }

    override fun envSnapshot(): Map<String, String> =
        NodeJsHelpers.toKotlinStringMap(proc().env)

    override fun getEnv(name: String): String? {
        val env = proc().env ?: return null
        return jsAsString(jsGetProp(env, name))
    }

    override fun setEnv(name: String, value: String) {
        val env = proc().env ?: return
        jsSetProp(env, name, jsFromString(value))
    }

    override fun unsetEnv(name: String) {
        val env = proc().env ?: return
        jsDeleteProp(env, name)
    }

    override fun memoryUsage(): KNodeMemoryUsage {
        val raw = proc().memoryUsage() ?: return KNodeMemoryUsage(0L, 0L, 0L)
        return KNodeMemoryUsage(
            rss = raw.rss.toLong(),
            heapTotal = raw.heapTotal.toLong(),
            heapUsed = raw.heapUsed.toLong(),
            external = raw.externalBytes.toLong(),
            arrayBuffers = raw.arrayBuffers.toLong()
        )
    }

    override fun hrtimeNanos(): Long = jsHrtimeNanos().toLong()

    override fun exit(code: Int): Nothing {
        proc().exit(code)
        throw KNodeException(
            message = "process.exit($code) returned unexpectedly",
            code = "ERR_PROCESS_EXIT"
        )
    }

    override fun abort(): Nothing {
        proc().abort()
        throw KNodeException(
            message = "process.abort() returned unexpectedly",
            code = "ERR_PROCESS_ABORT"
        )
    }

    override fun kill(pid: Int, signal: String): Boolean =
        mapNodeError { proc().kill(pid, signal) }
}
