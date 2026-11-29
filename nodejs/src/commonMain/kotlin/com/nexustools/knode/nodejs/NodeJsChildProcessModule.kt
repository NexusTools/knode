@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeChildProcess
import com.nexustools.knode.api.KNodeChildProcessModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeExecOptions
import com.nexustools.knode.model.KNodeExecResult
import com.nexustools.knode.model.KNodeSpawnOptions
import com.nexustools.knode.model.KNodeSpawnSyncResult
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:child_process`.
 */
class NodeJsChildProcessModule : KNodeChildProcessModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:child_process")
    }

    override fun spawn(command: String, args: List<String>, options: KNodeSpawnOptions): KNodeChildProcess {
        val opts = buildSpawnOptions(options)
        val raw = NodeJsModuleBridge.call3(
            rawModule,
            "spawn",
            NodeJsModuleBridge.fromString(command),
            NodeJsHelpers.toJsStringArray(args),
            opts
        )!!
        return NodeJsChildProcessAdapter(raw)
    }

    override fun exec(command: String, options: KNodeExecOptions): KNodePromise<KNodeExecResult> {
        val opts = buildExecOptions(options)
        NodeJsModuleBridge.setProp(opts, "encoding", NodeJsModuleBridge.fromString("buffer"))
        val resolvers = KNodePromise.withResolvers<KNodeExecResult>(NodeJsHelpers.activeEventLoop())
        val cb = NodeJsModuleBridge.fn3 { err, stdout, stderr ->
            if (!NodeJsModuleBridge.isNullOrUndefined(err)) {
                resolvers.reject(NodeJsModuleBridge.mapJsFailure(err))
            } else {
                resolvers.resolve(
                    KNodeExecResult(
                        stdout = NodeJsHelpers.toKNodeBufferAny(stdout),
                        stderr = NodeJsHelpers.toKNodeBufferAny(stderr)
                    )
                )
            }
        }
        NodeJsModuleBridge.call3(rawModule, "exec", NodeJsModuleBridge.fromString(command), opts, cb)
        return resolvers.promise
    }

    override fun execFile(file: String, args: List<String>, options: KNodeExecOptions): KNodePromise<KNodeExecResult> {
        val opts = buildExecOptions(options)
        NodeJsModuleBridge.setProp(opts, "encoding", NodeJsModuleBridge.fromString("buffer"))
        val resolvers = KNodePromise.withResolvers<KNodeExecResult>(NodeJsHelpers.activeEventLoop())
        val cb = NodeJsModuleBridge.fn3 { err, stdout, stderr ->
            if (!NodeJsModuleBridge.isNullOrUndefined(err)) {
                resolvers.reject(NodeJsModuleBridge.mapJsFailure(err))
            } else {
                resolvers.resolve(
                    KNodeExecResult(
                        stdout = NodeJsHelpers.toKNodeBufferAny(stdout),
                        stderr = NodeJsHelpers.toKNodeBufferAny(stderr)
                    )
                )
            }
        }
        NodeJsModuleBridge.call4(
            rawModule,
            "execFile",
            NodeJsModuleBridge.fromString(file),
            NodeJsHelpers.toJsStringArray(args),
            opts,
            cb
        )
        return resolvers.promise
    }

    override fun spawnSync(command: String, args: List<String>, options: KNodeSpawnOptions): KNodeSpawnSyncResult {
        val opts = buildSpawnOptions(options)
        val raw = NodeJsModuleBridge.call3(
            rawModule,
            "spawnSync",
            NodeJsModuleBridge.fromString(command),
            NodeJsHelpers.toJsStringArray(args),
            opts
        )!!
        val errProp = NodeJsModuleBridge.getProp(raw, "error")
        return KNodeSpawnSyncResult(
            pid = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(raw, "pid")) ?: 0,
            stdout = NodeJsHelpers.toKNodeBufferAny(NodeJsModuleBridge.getProp(raw, "stdout")),
            stderr = NodeJsHelpers.toKNodeBufferAny(NodeJsModuleBridge.getProp(raw, "stderr")),
            status = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(raw, "status")),
            signal = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "signal")),
            error = if (errProp != null && !NodeJsModuleBridge.isNullOrUndefined(errProp)) {
                NodeJsModuleBridge.mapJsFailure(errProp)
            } else {
                null
            }
        )
    }

    override fun execSync(command: String, options: KNodeExecOptions): KNodeBuffer {
        val opts = buildExecOptions(options)
        val raw = NodeJsModuleBridge.call2(rawModule, "execSync", NodeJsModuleBridge.fromString(command), opts)
        return NodeJsHelpers.toKNodeBufferAny(raw)
    }

    override fun execFileSync(file: String, args: List<String>, options: KNodeExecOptions): KNodeBuffer {
        val opts = buildExecOptions(options)
        val raw = NodeJsModuleBridge.call3(
            rawModule,
            "execFileSync",
            NodeJsModuleBridge.fromString(file),
            NodeJsHelpers.toJsStringArray(args),
            opts
        )
        return NodeJsHelpers.toKNodeBufferAny(raw)
    }

    override fun fork(modulePath: String, args: List<String>, options: KNodeSpawnOptions): KNodeChildProcess {
        val opts = buildSpawnOptions(options)
        val raw = NodeJsModuleBridge.call3(
            rawModule,
            "fork",
            NodeJsModuleBridge.fromString(modulePath),
            NodeJsHelpers.toJsStringArray(args),
            opts
        )!!
        return NodeJsChildProcessAdapter(raw)
    }

    private fun buildSpawnOptions(options: KNodeSpawnOptions): JsAny {
        val opts = NodeJsModuleBridge.newObject()
        options.cwd?.let { NodeJsModuleBridge.setProp(opts, "cwd", NodeJsModuleBridge.fromString(it)) }
        options.env?.let { NodeJsModuleBridge.setProp(opts, "env", NodeJsHelpers.toJsStringMap(it)) }
        options.argv0?.let { NodeJsModuleBridge.setProp(opts, "argv0", NodeJsModuleBridge.fromString(it)) }
        if (options.shellPath != null) {
            NodeJsModuleBridge.setProp(opts, "shell", NodeJsModuleBridge.fromString(options.shellPath!!))
        } else {
            NodeJsModuleBridge.setProp(opts, "shell", NodeJsModuleBridge.fromBoolean(options.shell))
        }
        NodeJsModuleBridge.setProp(opts, "detached", NodeJsModuleBridge.fromBoolean(options.detached))
        NodeJsModuleBridge.setProp(opts, "windowsHide", NodeJsModuleBridge.fromBoolean(options.windowsHide))
        options.timeoutMs?.let { NodeJsModuleBridge.setProp(opts, "timeout", NodeJsModuleBridge.fromDouble(it.toDouble())) }
        NodeJsModuleBridge.setProp(opts, "killSignal", NodeJsModuleBridge.fromString(options.killSignal))
        val (jsSig, _) = NodeJsHelpers.attachAbortSignal(options.signal) {}
        if (jsSig != null) NodeJsModuleBridge.setProp(opts, "signal", jsSig)
        return opts
    }

    private fun buildExecOptions(options: KNodeExecOptions): JsAny {
        val opts = NodeJsModuleBridge.newObject()
        options.cwd?.let { NodeJsModuleBridge.setProp(opts, "cwd", NodeJsModuleBridge.fromString(it)) }
        options.env?.let { NodeJsModuleBridge.setProp(opts, "env", NodeJsHelpers.toJsStringMap(it)) }
        options.shell?.let { NodeJsModuleBridge.setProp(opts, "shell", NodeJsModuleBridge.fromString(it)) }
        if (options.timeoutMs > 0L) {
            NodeJsModuleBridge.setProp(opts, "timeout", NodeJsModuleBridge.fromDouble(options.timeoutMs.toDouble()))
        }
        NodeJsModuleBridge.setProp(opts, "maxBuffer", NodeJsModuleBridge.fromInt(options.maxBuffer))
        NodeJsModuleBridge.setProp(opts, "killSignal", NodeJsModuleBridge.fromString(options.killSignal))
        NodeJsModuleBridge.setProp(opts, "windowsHide", NodeJsModuleBridge.fromBoolean(options.windowsHide))
        val (jsSig, _) = NodeJsHelpers.attachAbortSignal(options.signal) {}
        if (jsSig != null) NodeJsModuleBridge.setProp(opts, "signal", jsSig)
        return opts
    }
}
