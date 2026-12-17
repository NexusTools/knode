@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.knodeBlockingIoDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.concurrent.atomics.AtomicBoolean

internal class ChildProcessIpcEndpoint(
    private val transport: ChildProcessIpcTransport,
    private val loop: KNodeEventLoop = KNodeEventLoop.current(),
    private val manageLoopRef: Boolean = true,
    private val onReaderFinished: (() -> Unit)? = null
) : KNodeEventEmitter(), KNodeIpcChannel {
    private val lock = KNodePlatformLock()
    private val ioScope = CoroutineScope(SupervisorJob() + knodeBlockingIoDispatcher)
    private val connectedFlag = AtomicBoolean(true)
    private val disposedFlag = AtomicBoolean(false)
    private val disconnectEmitted = AtomicBoolean(false)
    private val refHeld = AtomicBoolean(false)

    override val connected: Boolean
        get() = connectedFlag.load() && !disposedFlag.load()

    override val isDisposed: Boolean
        get() = disposedFlag.load()

    internal fun start(): ChildProcessIpcEndpoint {
        if (manageLoopRef && refHeld.compareAndSet(false, true)) {
            loop.addRef()
        }
        ioScope.launch {
            var accumulator = ByteArray(0)
            try {
                while (connected) {
                    val chunk = transport.readChunk(16384) ?: break
                    if (chunk.isEmpty()) continue
                    accumulator = concatBytes(accumulator, chunk)
                    var start = 0
                    for (i in accumulator.indices) {
                        if (accumulator[i] == '\n'.code.toByte()) {
                            var end = i
                            if (end > start && accumulator[end - 1] == '\r'.code.toByte()) {
                                end--
                            }
                            if (end > start) {
                                val line = accumulator.decodeToString(start, end)
                                dispatchDecodedLine(line)
                            }
                            start = i + 1
                        }
                    }
                    if (start > 0) {
                        accumulator = if (start < accumulator.size) {
                            accumulator.copyOfRange(start, accumulator.size)
                        } else {
                            ByteArray(0)
                        }
                    }
                }
            } catch (err: CancellationException) {
                throw err
            } catch (err: Throwable) {
                if (connectedFlag.load() && !disposedFlag.load()) {
                    loop.enqueuePendingCallback { emit("error", err) }
                    loop.hook.wakeUp()
                }
            } finally {
                val shouldEmitDisconnect = connectedFlag.exchange(false)
                transport.close()
                if (shouldEmitDisconnect && disconnectEmitted.compareAndSet(false, true)) {
                    loop.enqueuePendingCallback {
                        emit("disconnect")
                        onReaderFinished?.invoke()
                    }
                } else {
                    loop.enqueuePendingCallback {
                        onReaderFinished?.invoke()
                    }
                }
                releaseRef()
                loop.hook.wakeUp()
            }
        }
        return this
    }

    private fun dispatchDecodedLine(line: String) {
        val decoded = try {
            ChildProcessIpcCodec.decodeLine(line)
        } catch (err: KNodeException) {
            loop.enqueuePendingCallback { emit("error", err) }
            loop.hook.wakeUp()
            return
        }
        loop.enqueuePendingCallback {
            emit("message", decoded)
        }
        loop.hook.wakeUp()
    }

    override fun send(message: Any?): Boolean {
        if (!connected) {
            throw KNodeException("IPC channel is closed", code = "ERR_IPC_CHANNEL_CLOSED")
        }
        val frame = ChildProcessIpcCodec.encodeLine(message)
        val ok = lock.withLock {
            if (!connected) false else transport.writeAll(frame)
        }
        if (!ok) {
            disconnect()
            throw KNodeException("IPC channel is closed", code = "ERR_IPC_CHANNEL_CLOSED")
        }
        return true
    }

    override fun disconnect() {
        val wasConnected = connectedFlag.exchange(false)
        transport.close()
        if (wasConnected && disconnectEmitted.compareAndSet(false, true)) {
            loop.enqueuePendingCallback {
                emit("disconnect")
            }
            loop.hook.wakeUp()
        }
        releaseRef()
    }

    override fun onMessage(listener: (Any?) -> Unit): KNodeDisposable =
        subscribe("message", KNodeEventListener { args -> listener(args.firstOrNull()) })

    override fun onDisconnect(listener: () -> Unit): KNodeDisposable =
        subscribe("disconnect", KNodeEventListener { listener() })

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        subscribe("error", KNodeEventListener { args ->
            val err = args.firstOrNull() as? Throwable ?: return@KNodeEventListener
            listener(err)
        })

    override fun dispose() {
        if (!disposedFlag.compareAndSet(false, true)) return
        connectedFlag.store(false)
        transport.close()
        releaseRef()
        ioScope.cancel()
    }

    private fun releaseRef() {
        if (refHeld.compareAndSet(true, false)) {
            loop.removeRef()
        }
    }

    private fun concatBytes(a: ByteArray, b: ByteArray): ByteArray {
        if (a.isEmpty()) return b
        val out = ByteArray(a.size + b.size)
        a.copyInto(out, 0)
        b.copyInto(out, a.size)
        return out
    }
}
