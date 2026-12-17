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

/**
 * 1:1 lazy wrapper over Node.js `node:child_process`.
 */
class NodeJsChildProcessModule : KNodeChildProcessModule {
    private var cached: NodeChildProcessModuleExternal? = null

    private inline fun raw(): NodeChildProcessModuleExternal =
        cached ?: loadNodeBuiltin<NodeChildProcessModuleExternal>("node:child_process").also { cached = it }

    override fun spawn(command: String, args: List<String>, options: KNodeSpawnOptions): KNodeChildProcess =
        NodeJsChildProcessAdapter(
            mapNodeError {
                raw().spawn(command, NodeJsHelpers.toJsStringArray(args), buildSpawnOptions(options))
            },
            KNodeEventLoop.currentOrNull()
        )

    override fun exec(command: String, options: KNodeExecOptions): KNodePromise<KNodeExecResult> {
        val opts = buildExecOptions(options).apply { encoding = "buffer" }
        val loop = KNodeEventLoop.currentOrNull()
        val resolvers = KNodePromise.withResolvers<KNodeExecResult>(loop ?: NodeJsHelpers.activeEventLoop())
        var refHeld = false
        if (loop != null) {
            loop.addRef()
            refHeld = true
        }
        fun releaseRef() {
            if (refHeld) {
                refHeld = false
                loop?.removeRef()
            }
        }
        val cb = jsFn3 { err, stdout, stderr ->
            try {
                if (!jsIsNullOrUndefined(err)) {
                    resolvers.reject(mapJsFailure(err))
                } else {
                    resolvers.resolve(
                        KNodeExecResult(
                            stdout = NodeJsHelpers.toKNodeBufferAny(stdout),
                            stderr = NodeJsHelpers.toKNodeBufferAny(stderr)
                        )
                    )
                }
            } finally {
                releaseRef()
            }
        }
        try {
            mapNodeError { raw().exec(command, opts, cb) }
        } catch (t: Throwable) {
            releaseRef()
            throw t
        }
        return resolvers.promise
    }

    override fun execFile(file: String, args: List<String>, options: KNodeExecOptions): KNodePromise<KNodeExecResult> {
        val opts = buildExecOptions(options).apply { encoding = "buffer" }
        val loop = KNodeEventLoop.currentOrNull()
        val resolvers = KNodePromise.withResolvers<KNodeExecResult>(loop ?: NodeJsHelpers.activeEventLoop())
        var refHeld = false
        if (loop != null) {
            loop.addRef()
            refHeld = true
        }
        fun releaseRef() {
            if (refHeld) {
                refHeld = false
                loop?.removeRef()
            }
        }
        val cb = jsFn3 { err, stdout, stderr ->
            try {
                if (!jsIsNullOrUndefined(err)) {
                    resolvers.reject(mapJsFailure(err))
                } else {
                    resolvers.resolve(
                        KNodeExecResult(
                            stdout = NodeJsHelpers.toKNodeBufferAny(stdout),
                            stderr = NodeJsHelpers.toKNodeBufferAny(stderr)
                        )
                    )
                }
            } finally {
                releaseRef()
            }
        }
        try {
            mapNodeError { raw().execFile(file, NodeJsHelpers.toJsStringArray(args), opts, cb) }
        } catch (t: Throwable) {
            releaseRef()
            throw t
        }
        return resolvers.promise
    }

    override fun spawnSync(command: String, args: List<String>, options: KNodeSpawnOptions): KNodeSpawnSyncResult {
        val res = mapNodeError {
            raw().spawnSync(command, NodeJsHelpers.toJsStringArray(args), buildSpawnOptions(options))
        }
        val errProp = res.error
        return KNodeSpawnSyncResult(
            pid = jsAsInt(res.pid) ?: 0,
            stdout = NodeJsHelpers.toKNodeBufferAny(res.stdout),
            stderr = NodeJsHelpers.toKNodeBufferAny(res.stderr),
            status = jsAsInt(res.status),
            signal = res.signal,
            error = if (errProp != null && !jsIsNullOrUndefined(errProp)) {
                mapJsFailure(errProp)
            } else {
                null
            }
        )
    }

    override fun execSync(command: String, options: KNodeExecOptions): KNodeBuffer =
        NodeJsHelpers.toKNodeBufferAny(mapNodeError { raw().execSync(command, buildExecOptions(options)) })

    override fun execFileSync(file: String, args: List<String>, options: KNodeExecOptions): KNodeBuffer =
        NodeJsHelpers.toKNodeBufferAny(
            mapNodeError { raw().execFileSync(file, NodeJsHelpers.toJsStringArray(args), buildExecOptions(options)) }
        )

    override fun fork(modulePath: String, args: List<String>, options: KNodeSpawnOptions): KNodeChildProcess =
        NodeJsChildProcessAdapter(
            mapNodeError {
                raw().fork(modulePath, NodeJsHelpers.toJsStringArray(args), buildSpawnOptions(options))
            },
            KNodeEventLoop.currentOrNull()
        )

    private fun buildSpawnOptions(options: KNodeSpawnOptions): NodeSpawnOptionsExternal {
        val opts = newJsObjectAs<NodeSpawnOptionsExternal>()
        options.cwd?.let { opts.cwd = it }
        options.env?.let { opts.env = NodeJsHelpers.toJsStringMap(it) }
        options.argv0?.let { opts.argv0 = it }
        opts.shell = if (options.shellPath != null) {
            jsFromString(options.shellPath!!)
        } else {
            jsFromBoolean(options.shell)
        }
        opts.detached = options.detached
        opts.windowsHide = options.windowsHide
        options.timeoutMs?.let { opts.timeout = it.toDouble() }
        opts.killSignal = options.killSignal
        val (jsSig, _) = NodeJsHelpers.attachAbortSignal(options.signal) {}
        if (jsSig != null) opts.signal = jsSig
        return opts
    }

    private fun buildExecOptions(options: KNodeExecOptions): NodeExecOptionsExternal {
        val opts = newJsObjectAs<NodeExecOptionsExternal>()
        options.cwd?.let { opts.cwd = it }
        options.env?.let { opts.env = NodeJsHelpers.toJsStringMap(it) }
        options.shell?.let { opts.shell = it }
        if (options.timeoutMs > 0L) {
            opts.timeout = options.timeoutMs.toDouble()
        }
        opts.maxBuffer = options.maxBuffer
        opts.killSignal = options.killSignal
        opts.windowsHide = options.windowsHide
        val (jsSig, _) = NodeJsHelpers.attachAbortSignal(options.signal) {}
        if (jsSig != null) opts.signal = jsSig
        return opts
    }
}
