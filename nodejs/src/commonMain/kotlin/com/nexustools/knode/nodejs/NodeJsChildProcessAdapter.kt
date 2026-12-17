@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeChildProcess
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import kotlin.js.ExperimentalWasmJsInterop

internal class NodeJsChildProcessAdapter(
    private val raw: NodeChildProcessExternal,
    private val loop: KNodeEventLoop? = KNodeEventLoop.currentOrNull()
) : KNodeChildProcess {
    private var disposedFlag = false
    private var reffedFlag = true
    private var activeRefHeld = false
    private var closedFlag = false
    private var closeRefListener: KNodeDisposable? = null
    private var cachedStdin: KNodeWritable? = null
    private var stdinResolved = false
    private var cachedStdout: KNodeReadable? = null
    private var stdoutResolved = false
    private var cachedStderr: KNodeReadable? = null
    private var stderrResolved = false

    init {
        if (loop != null) {
            activeRefHeld = true
            loop.addRef()
            closeRefListener = NodeJsHelpers.emitterListenerDisposable(
                raw,
                "close",
                jsFn2 { _, _ ->
                    closedFlag = true
                    releaseLoopRef()
                }
            )
        }
    }

    private fun releaseLoopRef() {
        closeRefListener?.dispose()
        closeRefListener = null
        if (activeRefHeld) {
            activeRefHeld = false
            loop?.removeRef()
        }
    }

    override val pid: Int?
        get() = jsAsInt(raw.pid)

    override val stdin: KNodeWritable?
        get() {
            if (!stdinResolved) {
                stdinResolved = true
                cachedStdin = raw.stdin?.let { NodeJsWritableAdapter(it) }
            }
            return cachedStdin
        }

    override val stdout: KNodeReadable?
        get() {
            if (!stdoutResolved) {
                stdoutResolved = true
                cachedStdout = raw.stdout?.let { NodeJsReadableAdapter(it) }
            }
            return cachedStdout
        }

    override val stderr: KNodeReadable?
        get() {
            if (!stderrResolved) {
                stderrResolved = true
                cachedStderr = raw.stderr?.let { NodeJsReadableAdapter(it) }
            }
            return cachedStderr
        }

    override val killed: Boolean
        get() = raw.killed

    override val exitCode: Int?
        get() = jsAsInt(raw.exitCode)

    override val signalCode: String?
        get() = raw.signalCode

    override val connected: Boolean
        get() = raw.connected

    override val isDisposed: Boolean
        get() = disposedFlag

    override fun kill(signal: String): Boolean =
        mapNodeError { raw.kill(signal) }

    override fun send(message: Any?): Boolean {
        if (!raw.connected || !jsHasFunction(raw, "send")) {
            throw KNodeException("IPC channel is closed", code = "ERR_IPC_CHANNEL_CLOSED")
        }
        return mapNodeError { raw.send(NodeJsHelpers.toJsValue(message)) }
    }

    override fun disconnect() {
        if (raw.connected && jsHasFunction(raw, "disconnect")) {
            raw.disconnect()
        }
    }

    override fun ref(): KNodeChildProcess {
        raw.ref()
        reffedFlag = true
        if (loop != null && !closedFlag && !disposedFlag && !activeRefHeld) {
            activeRefHeld = true
            loop.addRef()
        }
        return this
    }

    override fun unref(): KNodeChildProcess {
        raw.unref()
        reffedFlag = false
        if (activeRefHeld) {
            activeRefHeld = false
            loop?.removeRef()
        }
        return this
    }

    override fun onSpawn(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(raw, "spawn", jsFn0(listener))

    override fun onExit(listener: (code: Int?, signal: String?) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(
            raw,
            "exit",
            jsFn2 { code, sig -> listener(jsAsInt(code), jsAsString(sig)) }
        )

    override fun onClose(listener: (code: Int?, signal: String?) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(
            raw,
            "close",
            jsFn2 { code, sig -> listener(jsAsInt(code), jsAsString(sig)) }
        )

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(
            raw,
            "error",
            jsFn1 { err -> listener(mapJsFailure(err)) }
        )

    override fun onMessage(listener: (Any?) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(
            raw,
            "message",
            jsFn1 { msg -> listener(NodeJsHelpers.fromJsValue(msg)) }
        )

    override fun onDisconnect(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(raw, "disconnect", jsFn0(listener))

    override fun dispose() {
        if (!disposedFlag) {
            disposedFlag = true
            releaseLoopRef()
            if (!closedFlag) {
                kill("SIGTERM")
            }
        }
    }
}
