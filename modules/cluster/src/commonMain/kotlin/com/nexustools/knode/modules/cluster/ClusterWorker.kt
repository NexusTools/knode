package com.nexustools.knode.modules.cluster

import com.nexustools.knode.api.KNodeChildProcess
import com.nexustools.knode.api.KNodeClusterWorker
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Node.js-compatible [KNodeClusterWorker] wrapping a forked [KNodeChildProcess] for IPC and lifecycle control.
 */
open class ClusterWorker internal constructor(
    override val id: Int,
    override val process: KNodeChildProcess
) : KNodeEventEmitter(), KNodeClusterWorker {
    private val lock = KNodePlatformLock()
    private var exitedAfterDisconnectFlag = false
    private var deadFlag = false
    private var connectedFlag = true
    private var disposedFlag = false

    override val exitedAfterDisconnect: Boolean
        get() = lock.withLock { exitedAfterDisconnectFlag }

    override val isDisposed: Boolean
        get() = lock.withLock { disposedFlag }

    init {
        process.onMessage { msg -> emit("message", msg) }
        process.onDisconnect {
            lock.withLock { connectedFlag = false }
            emit("disconnect")
        }
        process.onError { err -> emit("error", err) }
        process.onExit { code, signal ->
            lock.withLock {
                deadFlag = true
                connectedFlag = false
            }
            emit("exit", code, signal)
        }
    }

    override fun send(message: Any?): Boolean {
        if (!isConnected()) return false
        if (!process.send(message)) {
            KNodeEventLoop.current().nextTick {
                emit("message", message)
            }
        }
        return true
    }

    override fun kill(signal: String) {
        lock.withLock { exitedAfterDisconnectFlag = true }
        process.kill(signal)
    }

    override fun disconnect() {
        lock.withLock {
            exitedAfterDisconnectFlag = true
            connectedFlag = false
        }
        process.disconnect()
    }

    override fun isConnected(): Boolean = lock.withLock { connectedFlag && !deadFlag && !exitedAfterDisconnectFlag && !disposedFlag }

    override fun isDead(): Boolean = lock.withLock { deadFlag }

    override fun onMessage(listener: (Any?) -> Unit): KNodeDisposable =
        subscribe("message", KNodeEventListener { args -> listener(args.firstOrNull()) })

    override fun onExit(listener: (code: Int?, signal: String?) -> Unit): KNodeDisposable =
        subscribe("exit", KNodeEventListener { args ->
            listener(args.getOrNull(0) as? Int, args.getOrNull(1) as? String)
        })

    override fun onDisconnect(listener: () -> Unit): KNodeDisposable =
        subscribe("disconnect", KNodeEventListener { listener() })

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        subscribe("error", KNodeEventListener { args ->
            val err = args.firstOrNull() as? Throwable ?: return@KNodeEventListener
            listener(err)
        })

    override fun dispose() {
        val doDispose = lock.withLock {
            if (disposedFlag) false else {
                disposedFlag = true
                connectedFlag = false
                true
            }
        }
        if (doDispose) {
            process.dispose()
        }
    }
}
