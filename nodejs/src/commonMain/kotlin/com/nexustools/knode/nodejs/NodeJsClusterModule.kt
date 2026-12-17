@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeChildProcess
import com.nexustools.knode.api.KNodeClusterModule
import com.nexustools.knode.api.KNodeClusterWorker
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeClusterSettings
import kotlin.js.ExperimentalWasmJsInterop

/**
 * 1:1 lazy wrapper over Node.js `node:cluster`.
 */
class NodeJsClusterModule : KNodeClusterModule {
    private var cached: NodeClusterExternal? = null

    private inline fun raw(): NodeClusterExternal =
        cached ?: loadNodeBuiltin<NodeClusterExternal>("node:cluster").also { cached = it }

    override val isPrimary: Boolean
        get() = jsAsBoolean(raw().isPrimary) ?: true

    override val isWorker: Boolean
        get() = raw().isWorker

    override val worker: KNodeClusterWorker?
        get() = raw().worker?.let { NativeClusterWorker(it) }

    override val workers: Map<Int, KNodeClusterWorker>
        get() {
            val mapObj = raw().workers ?: return emptyMap()
            val out = linkedMapOf<Int, KNodeClusterWorker>()
            for (k in jsObjectKeys(mapObj)) {
                val id = k.toIntOrNull() ?: continue
                val w = jsGetProp(mapObj, k) ?: continue
                out[id] = NativeClusterWorker(castJsAny(w))
            }
            return out
        }

    override val settings: KNodeClusterSettings
        get() {
            val s = raw().settings ?: return KNodeClusterSettings()
            return KNodeClusterSettings(
                exec = s.exec,
                args = NodeJsHelpers.toKotlinStringList(s.args),
                silent = s.silent,
                execArgv = NodeJsHelpers.toKotlinStringList(s.execArgv),
                cwd = s.cwd
            )
        }

    override fun setupPrimary(settings: KNodeClusterSettings) {
        val opts = newJsObjectAs<NodeClusterSettingsExternal>()
        settings.exec?.let { opts.exec = it }
        if (settings.args.isNotEmpty()) {
            opts.args = NodeJsHelpers.toJsStringArray(settings.args)
        }
        opts.silent = settings.silent
        if (settings.execArgv.isNotEmpty()) {
            opts.execArgv = NodeJsHelpers.toJsStringArray(settings.execArgv)
        }
        settings.cwd?.let { opts.cwd = it }
        mapNodeError { raw().setupPrimary(opts) }
    }

    override fun fork(env: Map<String, String>): KNodeClusterWorker = NativeClusterWorker(
        mapNodeError {
            if (env.isNotEmpty()) raw().fork(NodeJsHelpers.toJsStringMap(env)) else raw().fork()
        }
    )

    override fun disconnect(callback: (() -> Unit)?) {
        if (callback != null) {
            raw().disconnect(jsFn0(callback))
        } else {
            raw().disconnect()
        }
    }

    override fun onFork(listener: (KNodeClusterWorker) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(
            raw(),
            "fork",
            jsFn1 { w -> listener(NativeClusterWorker(castJsAny(w!!))) }
        )

    override fun onExit(listener: (KNodeClusterWorker, code: Int?, signal: String?) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(
            raw(),
            "exit",
            jsFn3 { w, code, sig ->
                listener(
                    NativeClusterWorker(castJsAny(w!!)),
                    jsAsInt(code),
                    jsAsString(sig)
                )
            }
        )

    private class NativeClusterWorker(private val raw: NodeClusterWorkerExternal) : KNodeClusterWorker {
        private var disposedFlag = false
        private var cachedProcess: KNodeChildProcess? = null

        override val id: Int
            get() = jsAsInt(raw.id) ?: 0

        override val process: KNodeChildProcess
            get() = cachedProcess ?: NodeJsChildProcessAdapter(raw.process).also { cachedProcess = it }

        override val exitedAfterDisconnect: Boolean
            get() = raw.exitedAfterDisconnect

        override val isDisposed: Boolean
            get() = disposedFlag

        override fun send(message: Any?): Boolean =
            mapNodeError { raw.send(NodeJsHelpers.toJsValue(message)) }

        override fun kill(signal: String) {
            disposedFlag = true
            raw.kill(signal)
        }

        override fun disconnect() {
            raw.disconnect()
        }

        override fun isConnected(): Boolean = raw.isConnected()

        override fun isDead(): Boolean = raw.isDead()

        override fun onMessage(listener: (Any?) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                raw,
                "message",
                jsFn1 { msg -> listener(msg) }
            )

        override fun onExit(listener: (code: Int?, signal: String?) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                raw,
                "exit",
                jsFn2 { code, sig -> listener(jsAsInt(code), jsAsString(sig)) }
            )

        override fun onDisconnect(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "disconnect", jsFn0(listener))

        override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                raw,
                "error",
                jsFn1 { err -> listener(mapJsFailure(err)) }
            )

        override fun dispose() {
            if (!disposedFlag) {
                kill("SIGTERM")
            }
        }
    }
}
