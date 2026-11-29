@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeChildProcess
import com.nexustools.knode.api.KNodeClusterModule
import com.nexustools.knode.api.KNodeClusterWorker
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeClusterSettings
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:cluster`.
 */
class NodeJsClusterModule : KNodeClusterModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:cluster")
    }

    override val isPrimary: Boolean
        get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(rawModule, "isPrimary")) ?: true

    override val isWorker: Boolean
        get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(rawModule, "isWorker")) ?: false

    override val worker: KNodeClusterWorker?
        get() = NodeJsModuleBridge.getProp(rawModule, "worker")?.let { NativeClusterWorker(it) }

    override val workers: Map<Int, KNodeClusterWorker>
        get() {
            val mapObj = NodeJsModuleBridge.getProp(rawModule, "workers") ?: return emptyMap()
            val out = linkedMapOf<Int, KNodeClusterWorker>()
            for (k in NodeJsModuleBridge.objectKeys(mapObj)) {
                val id = k.toIntOrNull() ?: continue
                val w = NodeJsModuleBridge.getProp(mapObj, k) ?: continue
                out[id] = NativeClusterWorker(w)
            }
            return out
        }

    override val settings: KNodeClusterSettings
        get() {
            val s = NodeJsModuleBridge.getProp(rawModule, "settings") ?: return KNodeClusterSettings()
            return KNodeClusterSettings(
                exec = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(s, "exec")),
                args = NodeJsHelpers.toKotlinStringList(NodeJsModuleBridge.getProp(s, "args")),
                silent = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(s, "silent")) ?: false,
                execArgv = NodeJsHelpers.toKotlinStringList(NodeJsModuleBridge.getProp(s, "execArgv")),
                cwd = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(s, "cwd"))
            )
        }

    override fun setupPrimary(settings: KNodeClusterSettings) {
        val opts = NodeJsModuleBridge.newObject()
        settings.exec?.let { NodeJsModuleBridge.setProp(opts, "exec", NodeJsModuleBridge.fromString(it)) }
        if (settings.args.isNotEmpty()) {
            NodeJsModuleBridge.setProp(opts, "args", NodeJsHelpers.toJsStringArray(settings.args))
        }
        NodeJsModuleBridge.setProp(opts, "silent", NodeJsModuleBridge.fromBoolean(settings.silent))
        if (settings.execArgv.isNotEmpty()) {
            NodeJsModuleBridge.setProp(opts, "execArgv", NodeJsHelpers.toJsStringArray(settings.execArgv))
        }
        settings.cwd?.let { NodeJsModuleBridge.setProp(opts, "cwd", NodeJsModuleBridge.fromString(it)) }
        NodeJsModuleBridge.call1(rawModule, "setupPrimary", opts)
    }

    override fun fork(env: Map<String, String>): KNodeClusterWorker {
        val w = if (env.isNotEmpty()) {
            NodeJsModuleBridge.call1(rawModule, "fork", NodeJsHelpers.toJsStringMap(env))!!
        } else {
            NodeJsModuleBridge.call0(rawModule, "fork")!!
        }
        return NativeClusterWorker(w)
    }

    override fun disconnect(callback: (() -> Unit)?) {
        if (callback != null) {
            NodeJsModuleBridge.call1(rawModule, "disconnect", NodeJsModuleBridge.fn0(callback))
        } else {
            NodeJsModuleBridge.call0(rawModule, "disconnect")
        }
    }

    override fun onFork(listener: (KNodeClusterWorker) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(
            rawModule,
            "fork",
            NodeJsModuleBridge.fn1 { w -> listener(NativeClusterWorker(w!!)) }
        )

    override fun onExit(listener: (KNodeClusterWorker, code: Int?, signal: String?) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(
            rawModule,
            "exit",
            NodeJsModuleBridge.fn3 { w, code, sig ->
                listener(
                    NativeClusterWorker(w!!),
                    NodeJsModuleBridge.asInt(code),
                    NodeJsModuleBridge.asString(sig)
                )
            }
        )

    private class NativeClusterWorker(private val raw: JsAny) : KNodeClusterWorker {
        private var disposedFlag = false

        override val id: Int
            get() = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(raw, "id")) ?: 0

        override val process: KNodeChildProcess by lazy {
            NodeJsChildProcessAdapter(NodeJsModuleBridge.getProp(raw, "process")!!)
        }

        override val exitedAfterDisconnect: Boolean
            get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(raw, "exitedAfterDisconnect")) ?: false

        override val isDisposed: Boolean
            get() = disposedFlag

        override fun send(message: Any?): Boolean =
            NodeJsModuleBridge.asBoolean(
                NodeJsModuleBridge.call1(raw, "send", NodeJsHelpers.toJsValue(message))
            ) ?: false

        override fun kill(signal: String) {
            disposedFlag = true
            NodeJsModuleBridge.call1(raw, "kill", NodeJsModuleBridge.fromString(signal))
        }

        override fun disconnect() {
            NodeJsModuleBridge.call0(raw, "disconnect")
        }

        override fun isConnected(): Boolean =
            NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.call0(raw, "isConnected")) ?: false

        override fun isDead(): Boolean =
            NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.call0(raw, "isDead")) ?: false

        override fun onMessage(listener: (Any?) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                raw,
                "message",
                NodeJsModuleBridge.fn1 { msg -> listener(msg) }
            )

        override fun onExit(listener: (code: Int?, signal: String?) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                raw,
                "exit",
                NodeJsModuleBridge.fn2 { code, sig ->
                    listener(NodeJsModuleBridge.asInt(code), NodeJsModuleBridge.asString(sig))
                }
            )

        override fun onDisconnect(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "disconnect", NodeJsModuleBridge.fn0(listener))

        override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                raw,
                "error",
                NodeJsModuleBridge.fn1 { err -> listener(NodeJsModuleBridge.mapJsFailure(err)) }
            )

        override fun dispose() {
            if (!disposedFlag) {
                kill("SIGTERM")
            }
        }
    }
}
