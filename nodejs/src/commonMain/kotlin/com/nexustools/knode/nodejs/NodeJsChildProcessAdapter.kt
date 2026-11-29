@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeChildProcess
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

internal class NodeJsChildProcessAdapter(
    private val raw: JsAny
) : KNodeChildProcess {
    private var disposedFlag = false

    override val pid: Int?
        get() = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(raw, "pid"))

    override val stdin: KNodeWritable? by lazy {
        NodeJsModuleBridge.getProp(raw, "stdin")?.let { NodeJsWritableAdapter(it) }
    }

    override val stdout: KNodeReadable? by lazy {
        NodeJsModuleBridge.getProp(raw, "stdout")?.let { NodeJsReadableAdapter(it) }
    }

    override val stderr: KNodeReadable? by lazy {
        NodeJsModuleBridge.getProp(raw, "stderr")?.let { NodeJsReadableAdapter(it) }
    }

    override val killed: Boolean
        get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(raw, "killed")) ?: false

    override val exitCode: Int?
        get() = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(raw, "exitCode"))

    override val signalCode: String?
        get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "signalCode"))

    override val connected: Boolean
        get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(raw, "connected")) ?: false

    override val isDisposed: Boolean
        get() = disposedFlag

    override fun kill(signal: String): Boolean =
        NodeJsModuleBridge.asBoolean(
            NodeJsModuleBridge.call1(raw, "kill", NodeJsModuleBridge.fromString(signal))
        ) ?: false

    override fun send(message: Any?): Boolean =
        NodeJsModuleBridge.asBoolean(
            NodeJsModuleBridge.call1(raw, "send", NodeJsHelpers.toJsValue(message))
        ) ?: false

    override fun disconnect() {
        NodeJsModuleBridge.call0(raw, "disconnect")
    }

    override fun ref(): KNodeChildProcess {
        NodeJsModuleBridge.call0(raw, "ref")
        return this
    }

    override fun unref(): KNodeChildProcess {
        NodeJsModuleBridge.call0(raw, "unref")
        return this
    }

    override fun onSpawn(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(raw, "spawn", NodeJsModuleBridge.fn0(listener))

    override fun onExit(listener: (code: Int?, signal: String?) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(
            raw,
            "exit",
            NodeJsModuleBridge.fn2 { code, sig ->
                listener(NodeJsModuleBridge.asInt(code), NodeJsModuleBridge.asString(sig))
            }
        )

    override fun onClose(listener: (code: Int?, signal: String?) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(
            raw,
            "close",
            NodeJsModuleBridge.fn2 { code, sig ->
                listener(NodeJsModuleBridge.asInt(code), NodeJsModuleBridge.asString(sig))
            }
        )

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(
            raw,
            "error",
            NodeJsModuleBridge.fn1 { err -> listener(NodeJsModuleBridge.mapJsFailure(err)) }
        )

    override fun onMessage(listener: (Any?) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(
            raw,
            "message",
            NodeJsModuleBridge.fn1 { msg -> listener(unwrapMessage(msg)) }
        )

    override fun onDisconnect(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(raw, "disconnect", NodeJsModuleBridge.fn0(listener))

    override fun dispose() {
        if (!disposedFlag) {
            disposedFlag = true
            kill("SIGTERM")
        }
    }

    private fun unwrapMessage(raw: JsAny?): Any? = NodeJsHelpers.fromJsValue(raw)
}
