@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.runtime.KNodeMemoryUsage
import com.nexustools.knode.runtime.KNodeProcessBackend
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * [KNodeProcessBackend] delegating 1:1 to Node.js `globalThis.process` without eagerly requiring built-in modules.
 */
class NodeJsProcessBackend : KNodeProcessBackend {
    private val rawProcess: JsAny
        get() = NodeJsModuleBridge.globalProcessObject()

    override val pid: Int
        get() = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(rawProcess, "pid")) ?: 0

    override val ppid: Int
        get() = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(rawProcess, "ppid")) ?: 0

    override val platform: String
        get() = NodeJsModuleBridge.currentPlatform()

    override val arch: String
        get() = NodeJsModuleBridge.currentArch()

    override val argv: List<String>
        get() = NodeJsHelpers.toKotlinStringList(NodeJsModuleBridge.getProp(rawProcess, "argv"))

    override val execPath: String
        get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(rawProcess, "execPath")) ?: ""

    override val execArgv: List<String>
        get() = NodeJsHelpers.toKotlinStringList(NodeJsModuleBridge.getProp(rawProcess, "execArgv"))

    override val stdin: KNodeReadable? by lazy {
        NodeJsModuleBridge.getProp(rawProcess, "stdin")?.let { NodeJsReadableAdapter(it) }
    }

    override val stdout: KNodeWritable? by lazy {
        NodeJsModuleBridge.getProp(rawProcess, "stdout")?.let { NodeJsWritableAdapter(it) }
    }

    override val stderr: KNodeWritable? by lazy {
        NodeJsModuleBridge.getProp(rawProcess, "stderr")?.let { NodeJsWritableAdapter(it) }
    }

    override fun cwd(): String =
        NodeJsModuleBridge.asString(NodeJsModuleBridge.call0(rawProcess, "cwd")) ?: "/"

    override fun chdir(directory: String) {
        NodeJsModuleBridge.call1(rawProcess, "chdir", NodeJsModuleBridge.fromString(directory))
    }

    override fun envSnapshot(): Map<String, String> =
        NodeJsHelpers.toKotlinStringMap(NodeJsModuleBridge.getProp(rawProcess, "env"))

    override fun getEnv(name: String): String? {
        val env = NodeJsModuleBridge.getProp(rawProcess, "env") ?: return null
        return NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(env, name))
    }

    override fun setEnv(name: String, value: String) {
        val env = NodeJsModuleBridge.getProp(rawProcess, "env") ?: return
        NodeJsModuleBridge.setProp(env, name, NodeJsModuleBridge.fromString(value))
    }

    override fun unsetEnv(name: String) {
        val env = NodeJsModuleBridge.getProp(rawProcess, "env") ?: return
        NodeJsModuleBridge.deleteProp(env, name)
    }

    override fun memoryUsage(): KNodeMemoryUsage {
        val raw = NodeJsModuleBridge.call0(rawProcess, "memoryUsage") ?: return KNodeMemoryUsage(0L, 0L, 0L)
        return KNodeMemoryUsage(
            rss = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "rss"))?.toLong() ?: 0L,
            heapTotal = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "heapTotal"))?.toLong() ?: 0L,
            heapUsed = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "heapUsed"))?.toLong() ?: 0L,
            external = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "external"))?.toLong() ?: 0L,
            arrayBuffers = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "arrayBuffers"))?.toLong() ?: 0L
        )
    }

    override fun hrtimeNanos(): Long = NodeJsModuleBridge.hrtimeNanos().toLong()

    override fun exit(code: Int): Nothing {
        NodeJsModuleBridge.call1(rawProcess, "exit", NodeJsModuleBridge.fromInt(code))
        throw IllegalStateException("process.exit($code) returned unexpectedly")
    }

    override fun abort(): Nothing {
        NodeJsModuleBridge.call0(rawProcess, "abort")
        throw IllegalStateException("process.abort() returned unexpectedly")
    }

    override fun kill(pid: Int, signal: String): Boolean =
        NodeJsModuleBridge.asBoolean(
            NodeJsModuleBridge.call2(
                rawProcess,
                "kill",
                NodeJsModuleBridge.fromInt(pid),
                NodeJsModuleBridge.fromString(signal)
            )
        ) ?: false
}
