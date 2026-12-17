@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package com.nexustools.knode.modules.cluster

import com.nexustools.knode.api.KNodeChildProcess
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.modules.childprocess.KNodeIpcChannel
import com.nexustools.knode.runtime.KNodeProcess
import kotlin.concurrent.atomics.AtomicBoolean

internal class WorkerSelfChildProcess(
    private val ipcChannel: KNodeIpcChannel?
) : KNodeEventEmitter(), KNodeChildProcess {
    private val disposedFlag = AtomicBoolean(false)

    init {
        ipcChannel?.onMessage { msg -> emit("message", msg) }
        ipcChannel?.onDisconnect { emit("disconnect") }
        ipcChannel?.onError { err -> emit("error", err) }
    }

    override val pid: Int?
        get() = KNodeProcess.pid

    override val stdin: KNodeWritable? = null
    override val stdout: KNodeReadable? = null
    override val stderr: KNodeReadable? = null
    override val killed: Boolean = false
    override val exitCode: Int? = null
    override val signalCode: String? = null

    override val connected: Boolean
        get() = ipcChannel?.connected == true && !disposedFlag.load()

    override val isDisposed: Boolean
        get() = disposedFlag.load()

    override fun kill(signal: String): Boolean {
        ipcChannel?.disconnect()
        return KNodeProcess.kill(KNodeProcess.pid, signal)
    }

    override fun send(message: Any?): Boolean {
        val channel = ipcChannel
        if (channel == null || disposedFlag.load()) {
            throw KNodeException("IPC channel is closed", code = "ERR_IPC_CHANNEL_CLOSED")
        }
        return channel.send(message)
    }

    override fun disconnect() {
        ipcChannel?.disconnect()
    }

    override fun ref(): KNodeChildProcess = this

    override fun unref(): KNodeChildProcess = this

    override fun onSpawn(listener: () -> Unit): KNodeDisposable =
        subscribe("spawn", KNodeEventListener { listener() })

    override fun onExit(listener: (Int?, String?) -> Unit): KNodeDisposable =
        subscribe("exit", KNodeEventListener { args ->
            listener(args.getOrNull(0) as? Int, args.getOrNull(1) as? String)
        })

    override fun onClose(listener: (Int?, String?) -> Unit): KNodeDisposable =
        subscribe("close", KNodeEventListener { args ->
            listener(args.getOrNull(0) as? Int, args.getOrNull(1) as? String)
        })

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        subscribe("error", KNodeEventListener { args ->
            val err = args.firstOrNull() as? Throwable ?: return@KNodeEventListener
            listener(err)
        })

    override fun onMessage(listener: (Any?) -> Unit): KNodeDisposable =
        subscribe("message", KNodeEventListener { args ->
            listener(args.firstOrNull())
        })

    override fun onDisconnect(listener: () -> Unit): KNodeDisposable =
        subscribe("disconnect", KNodeEventListener { listener() })

    override fun dispose() {
        if (!disposedFlag.compareAndSet(false, true)) return
        ipcChannel?.dispose()
    }
}
