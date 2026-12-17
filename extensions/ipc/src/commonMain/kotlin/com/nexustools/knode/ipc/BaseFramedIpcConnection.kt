@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package com.nexustools.knode.ipc

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.stream.Duplex
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference

/**
 * Shared base [IpcConnection] implementing length-prefixed binary framing, partial-read protection,
 * `maxPacketBytes` validation, [IpcPacket] BinaryJson serialization, atomic [IpcConnectionState]
 * lifecycle transitions, listener callbacks, and [KNodeDuplex] bridging.
 */
abstract class BaseFramedIpcConnection(
    protected val maxPacketBytes: Int = IpcPacketFramer.MAX_PACKET_BYTES,
    initialState: IpcConnectionState = IpcConnectionState.OPEN
) : IpcConnection {

    private companion object {
        const val FRAME_HEADER_BYTES = 4
        const val MIN_FRAME_COMPLETION_TIMEOUT_MS = 10_000
    }

    private val stateRef = AtomicReference(initialState)
    private val readMutex = KNodePlatformLock()
    private val writeMutex = KNodePlatformLock()
    private val listenerMutex = KNodePlatformLock()
    private val bufferedFrames = ArrayDeque<ByteArray>()
    private val packetListeners = mutableListOf<(IpcPacket) -> Unit>()
    private val closeListeners = mutableListOf<() -> Unit>()
    private val errorListeners = mutableListOf<(Throwable) -> Unit>()
    private val closeNotified = AtomicBoolean(false)

    override val state: IpcConnectionState
        get() = stateRef.load()

    override val isClosed: Boolean
        get() {
            val current = stateRef.load()
            return current == IpcConnectionState.CLOSING || current == IpcConnectionState.CLOSED
        }

    protected fun markOpen() {
        stateRef.compareAndSet(IpcConnectionState.CONNECTING, IpcConnectionState.OPEN)
    }

    override fun sendPacket(packet: IpcPacket): Boolean {
        if (isClosed) return false
        val body = packet.toBinaryJsonBytes()
        return sendBody(body)
    }

    override fun receivePacket(timeoutMs: Int): IpcPacket? {
        val body = readBody(timeoutMs) ?: return null
        val packet = IpcPacketFramer.decodePacket(body, maxPacketBytes)
        if (packet != null) {
            emitPacket(packet)
        }
        return packet
    }

    override fun sendBody(bodyBytes: ByteArray): Boolean =
        sendFramedWithWriter(bodyBytes) { framed -> writeFrameBytes(framed) }

    protected fun sendFramedWithWriter(
        bodyBytes: ByteArray,
        writer: (ByteArray) -> Boolean
    ): Boolean {
        if (isClosed || bodyBytes.isEmpty() || bodyBytes.size > maxPacketBytes) {
            return false
        }
        val framed = IpcPacketFramer.encodeFrame(bodyBytes, maxPacketBytes)
        return writeMutex.withLock {
            if (isClosed) return@withLock false
            writer(framed)
        }
    }

    override fun readBody(timeoutMs: Int): ByteArray? {
        if (isClosed) return null
        return readMutex.withLock {
            if (bufferedFrames.isNotEmpty()) {
                return@withLock bufferedFrames.removeFirst()
            }
            if (isClosed) return@withLock null
            readNextBodyFromWireLocked(timeoutMs)
        }
    }

    override fun requestPacketPromise(
        request: IpcPacket,
        timeoutMs: Int
    ): KNodePromise<IpcPacket?> = IpcAsyncExecutor.submitPromise {
        if (!sendPacket(request)) {
            return@submitPromise null
        }
        if (request.id == 0L) {
            return@submitPromise receivePacket(timeoutMs)
        }
        val skipped = mutableListOf<ByteArray>()
        var matched: IpcPacket? = null
        while (!isClosed) {
            val body = readBody(timeoutMs) ?: break
            val decoded = IpcPacketFramer.decodePacket(body, maxPacketBytes)
            if (decoded != null && (decoded.replyToId == request.id || decoded.replyToId == null && matched == null)) {
                matched = decoded
                emitPacket(decoded)
                break
            } else {
                skipped.add(body)
                if (skipped.size >= 64) break
            }
        }
        if (skipped.isNotEmpty()) {
            readMutex.withLock {
                for (i in skipped.lastIndex downTo 0) {
                    bufferedFrames.addFirst(skipped[i])
                }
            }
        }
        matched
    }

    override fun onPacket(listener: (IpcPacket) -> Unit): KNodeDisposable {
        listenerMutex.withLock { packetListeners.add(listener) }
        return ListenerRegistration {
            listenerMutex.withLock { packetListeners.remove(listener) }
        }
    }

    override fun onClose(listener: () -> Unit): KNodeDisposable {
        var immediate = false
        listenerMutex.withLock {
            if (isClosed) {
                immediate = true
            } else {
                closeListeners.add(listener)
            }
        }
        if (immediate) {
            listener()
            return ListenerRegistration {}
        }
        return ListenerRegistration {
            listenerMutex.withLock { closeListeners.remove(listener) }
        }
    }

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable {
        listenerMutex.withLock { errorListeners.add(listener) }
        return ListenerRegistration {
            listenerMutex.withLock { errorListeners.remove(listener) }
        }
    }

    override fun asDuplexStream(): KNodeDuplex = IpcDuplexAdapter(this)

    final override fun close() {
        while (true) {
            val current = stateRef.load()
            if (current == IpcConnectionState.CLOSING || current == IpcConnectionState.CLOSED) {
                return
            }
            if (stateRef.compareAndSet(current, IpcConnectionState.CLOSING)) {
                break
            }
        }
        try {
            closeTransport()
        } finally {
            stateRef.store(IpcConnectionState.CLOSED)
            emitCloseOnce()
        }
    }

    protected fun enqueueBufferedFrame(bodyBytes: ByteArray) {
        readMutex.withLock {
            bufferedFrames.addLast(bodyBytes)
        }
    }

    protected fun emitPacket(packet: IpcPacket) {
        val snapshot = listenerMutex.withLock { packetListeners.toList() }
        for (listener in snapshot) {
            listener(packet)
        }
    }

    protected fun emitError(error: Throwable) {
        val snapshot = listenerMutex.withLock { errorListeners.toList() }
        for (listener in snapshot) {
            listener(error)
        }
    }

    private fun emitCloseOnce() {
        if (!closeNotified.compareAndSet(expectedValue = false, newValue = true)) {
            return
        }
        val snapshot = listenerMutex.withLock {
            val list = closeListeners.toList()
            closeListeners.clear()
            packetListeners.clear()
            errorListeners.clear()
            list
        }
        for (listener in snapshot) {
            listener()
        }
    }

    private fun readNextBodyFromWireLocked(timeoutMs: Int): ByteArray? {
        val header = readFrameBytes(
            count = FRAME_HEADER_BYTES,
            initialTimeoutMs = timeoutMs,
            isHeader = true
        ) ?: return null
        val length = IpcPacketFramer.readIntBE(header, 0)
        if (length <= 0 || length > maxPacketBytes) {
            close()
            return null
        }
        val bodyTimeoutMs = computeFrameCompletionTimeoutMs(timeoutMs)
        return readFrameBytes(
            count = length,
            initialTimeoutMs = bodyTimeoutMs,
            isHeader = false
        )
    }

    protected fun computeFrameCompletionTimeoutMs(initialTimeoutMs: Int): Int = when {
        initialTimeoutMs > 0 -> maxOf(initialTimeoutMs, MIN_FRAME_COMPLETION_TIMEOUT_MS)
        initialTimeoutMs == 0 -> MIN_FRAME_COMPLETION_TIMEOUT_MS
        else -> -1
    }

    protected abstract fun writeFrameBytes(framedBytes: ByteArray): Boolean

    protected abstract fun readFrameBytes(
        count: Int,
        initialTimeoutMs: Int,
        isHeader: Boolean
    ): ByteArray?

    protected abstract fun closeTransport()

    private class ListenerRegistration(
        private val onDispose: () -> Unit
    ) : KNodeDisposable {
        private val disposedFlag = AtomicBoolean(false)

        override val isDisposed: Boolean
            get() = disposedFlag.load()

        override fun dispose() {
            if (disposedFlag.compareAndSet(expectedValue = false, newValue = true)) {
                onDispose()
            }
        }
    }

    private class IpcDuplexAdapter(
        private val connection: BaseFramedIpcConnection
    ) : Duplex(KNodeStreamOptions(), allowHalfOpen = true) {
        private val readingInFlight = AtomicBoolean(false)

        override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
            val loop = KNodeEventLoop.currentOrNull() ?: KNodeEventLoop.default
            return IpcAsyncExecutor.submitPromise(loop) {
                val ok = connection.sendBody(chunk.toByteArray())
                if (!ok) {
                    throw IpcException("IPC write failed on duplex connection.", code = "EPIPE")
                }
            }
        }

        override fun constructRead(size: Int) {
            if (connection.isClosed) {
                push(null)
                return
            }
            if (!readingInFlight.compareAndSet(expectedValue = false, newValue = true)) {
                return
            }
            val loop = KNodeEventLoop.currentOrNull() ?: KNodeEventLoop.default
            IpcAsyncExecutor.submitPromise(loop) {
                connection.readBody(timeoutMs = -1)
            }.then(
                onFulfilled = { bytes ->
                    readingInFlight.store(false)
                    if (bytes == null) {
                        push(null)
                    } else {
                        push(KNodeBuffer.wrap(bytes))
                    }
                },
                onRejected = { err ->
                    readingInFlight.store(false)
                    connection.emitError(err)
                    push(null)
                }
            )
        }

        override fun finalWrite(): KNodePromise<Unit> {
            connection.close()
            return super.finalWrite()
        }
    }
}
