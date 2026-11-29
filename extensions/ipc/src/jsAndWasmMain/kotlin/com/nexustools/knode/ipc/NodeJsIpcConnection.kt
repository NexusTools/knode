@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package com.nexustools.knode.ipc

import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.stream.Duplex
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference

/**
 * Non-blocking Node.js [IpcConnection] layered over a [KNodeNetSocket] using length-prefixed
 * `[4-byte BE length][BinaryJson body]` framing.
 */
internal class NodeJsIpcConnection(
    private val socket: KNodeNetSocket,
    private val maxPacketBytes: Int = IpcPacketFramer.MAX_PACKET_BYTES
) : IpcConnection {

    private class PendingReader(
        val resolvers: KNodePromiseResolvers<ByteArray?>,
        var timer: KNodeTimerHandle? = null
    )

    private class PendingRequestMatcher(
        val expectedId: Long,
        val resolvers: KNodePromiseResolvers<IpcPacket?>,
        var timer: KNodeTimerHandle? = null
    )

    private val stateRef = AtomicReference(IpcConnectionState.OPEN)
    private val closeNotified = AtomicBoolean(false)

    private var rxBuffer: ByteArray = ByteArray(0)
    private val queuedFrames = ArrayDeque<ByteArray>()
    private val pendingReaders = ArrayDeque<PendingReader>()
    private val pendingMatchers = mutableListOf<PendingRequestMatcher>()

    private val packetListeners = mutableListOf<(IpcPacket) -> Unit>()
    private val closeListeners = mutableListOf<() -> Unit>()
    private val errorListeners = mutableListOf<(Throwable) -> Unit>()

    private val dataSub: KNodeDisposable
    private val endSub: KNodeDisposable
    private val closeSub: KNodeDisposable
    private val errorSub: KNodeDisposable

    init {
        socket.setNoDelay(true)
        dataSub = socket.onData { chunk -> onSocketData(chunk) }
        endSub = socket.onEnd { close() }
        closeSub = socket.onClose { close() }
        errorSub = socket.onError { err ->
            emitError(err)
            close()
        }
        socket.resume()
    }

    override val state: IpcConnectionState
        get() = stateRef.load()

    override val isClosed: Boolean
        get() {
            val cur = stateRef.load()
            return cur == IpcConnectionState.CLOSING || cur == IpcConnectionState.CLOSED || socket.destroyed
        }

    override fun sendPacket(packet: IpcPacket): Boolean {
        if (isClosed) return false
        return sendBody(packet.toBinaryJsonBytes())
    }

    override fun receivePacket(timeoutMs: Int): IpcPacket? {
        val body = readBody(timeoutMs) ?: return null
        return IpcPacketFramer.decodePacket(body, maxPacketBytes)
    }

    override fun sendBody(bodyBytes: ByteArray): Boolean {
        if (isClosed || bodyBytes.isEmpty() || bodyBytes.size > maxPacketBytes) {
            return false
        }
        val framed = IpcPacketFramer.encodeFrame(bodyBytes, maxPacketBytes)
        return try {
            socket.write(KNodeBuffer.wrap(framed))
            true
        } catch (t: Throwable) {
            emitError(t)
            close()
            false
        }
    }

    override fun readBody(timeoutMs: Int): ByteArray? =
        if (queuedFrames.isNotEmpty()) queuedFrames.removeFirst() else null

    override fun sendPacketPromise(packet: IpcPacket): KNodePromise<Boolean> =
        KNodePromise.resolve(sendPacket(packet))

    override fun sendBodyPromise(bodyBytes: ByteArray): KNodePromise<Boolean> =
        KNodePromise.resolve(sendBody(bodyBytes))

    override fun readBodyPromise(timeoutMs: Int): KNodePromise<ByteArray?> {
        if (queuedFrames.isNotEmpty()) {
            return KNodePromise.resolve(queuedFrames.removeFirst())
        }
        if (isClosed || timeoutMs == 0) {
            return KNodePromise.resolve(null)
        }
        val loop = KNodeEventLoop.currentOrNull() ?: KNodeEventLoop.default
        val resolvers = KNodePromise.withResolvers<ByteArray?>(loop)
        val entry = PendingReader(resolvers)
        if (timeoutMs > 0) {
            entry.timer = loop.setTimeout(timeoutMs.toLong()) {
                if (pendingReaders.remove(entry)) {
                    resolvers.resolve(null)
                }
            }
        }
        pendingReaders.addLast(entry)
        return resolvers.promise
    }

    override fun receivePacketPromise(timeoutMs: Int): KNodePromise<IpcPacket?> =
        readBodyPromise(timeoutMs).then { body ->
            if (body == null) null else IpcPacketFramer.decodePacket(body, maxPacketBytes)
        }

    override fun requestPacketPromise(request: IpcPacket, timeoutMs: Int): KNodePromise<IpcPacket?> {
        if (!sendPacket(request)) {
            return KNodePromise.resolve(null)
        }
        if (request.id == 0L) {
            return receivePacketPromise(timeoutMs)
        }
        // Check queued frames first.
        val iter = queuedFrames.iterator()
        while (iter.hasNext()) {
            val body = iter.next()
            val pkt = IpcPacketFramer.decodePacket(body, maxPacketBytes)
            if (pkt != null && (pkt.replyToId == request.id || pkt.replyToId == null)) {
                iter.remove()
                return KNodePromise.resolve(pkt)
            }
        }
        if (isClosed || timeoutMs == 0) {
            return KNodePromise.resolve(null)
        }
        val loop = KNodeEventLoop.currentOrNull() ?: KNodeEventLoop.default
        val resolvers = KNodePromise.withResolvers<IpcPacket?>(loop)
        val matcher = PendingRequestMatcher(request.id, resolvers)
        if (timeoutMs > 0) {
            matcher.timer = loop.setTimeout(timeoutMs.toLong()) {
                if (pendingMatchers.remove(matcher)) {
                    resolvers.resolve(null)
                }
            }
        }
        pendingMatchers.add(matcher)
        return resolvers.promise
    }

    override fun closePromise(): KNodePromise<Unit> {
        close()
        return KNodePromise.resolve(Unit)
    }

    override fun onPacket(listener: (IpcPacket) -> Unit): KNodeDisposable {
        packetListeners.add(listener)
        return Handle { packetListeners.remove(listener) }
    }

    override fun onClose(listener: () -> Unit): KNodeDisposable {
        if (isClosed) {
            listener()
            return Handle {}
        }
        closeListeners.add(listener)
        return Handle { closeListeners.remove(listener) }
    }

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable {
        errorListeners.add(listener)
        return Handle { errorListeners.remove(listener) }
    }

    override fun asDuplexStream(): KNodeDuplex = NodeJsDuplexAdapter(this)

    override fun close() {
        while (true) {
            val cur = stateRef.load()
            if (cur == IpcConnectionState.CLOSING || cur == IpcConnectionState.CLOSED) {
                return
            }
            if (stateRef.compareAndSet(cur, IpcConnectionState.CLOSING)) {
                break
            }
        }
        dataSub.dispose()
        endSub.dispose()
        closeSub.dispose()
        errorSub.dispose()
        try {
            socket.destroy(null)
        } finally {
            stateRef.store(IpcConnectionState.CLOSED)
            while (pendingReaders.isNotEmpty()) {
                val r = pendingReaders.removeFirst()
                r.timer?.cancel()
                r.resolvers.resolve(null)
            }
            val matchersCopy = pendingMatchers.toList()
            pendingMatchers.clear()
            for (m in matchersCopy) {
                m.timer?.cancel()
                m.resolvers.resolve(null)
            }
            emitCloseOnce()
        }
    }

    private fun onSocketData(chunk: KNodeBuffer) {
        if (chunk.length <= 0 || isClosed) return
        val incoming = chunk.toByteArray()
        rxBuffer = if (rxBuffer.isEmpty()) {
            incoming
        } else {
            val combined = ByteArray(rxBuffer.size + incoming.size)
            rxBuffer.copyInto(combined, destinationOffset = 0)
            incoming.copyInto(combined, destinationOffset = rxBuffer.size)
            combined
        }
        drainFrames()
    }

    private fun drainFrames() {
        var cursor = 0
        while (rxBuffer.size - cursor >= 4) {
            val frameLen = IpcPacketFramer.readIntBE(rxBuffer, cursor)
            if (frameLen <= 0 || frameLen > maxPacketBytes) {
                emitError(IpcException("Invalid IPC frame length: $frameLen.", code = "EMSGSIZE"))
                close()
                return
            }
            if (rxBuffer.size - cursor < 4 + frameLen) {
                break
            }
            val body = rxBuffer.copyOfRange(cursor + 4, cursor + 4 + frameLen)
            cursor += 4 + frameLen
            dispatchDecodedBody(body)
        }
        rxBuffer = if (cursor >= rxBuffer.size) {
            ByteArray(0)
        } else if (cursor > 0) {
            rxBuffer.copyOfRange(cursor, rxBuffer.size)
        } else {
            rxBuffer
        }
    }

    private fun dispatchDecodedBody(body: ByteArray) {
        val decoded = IpcPacketFramer.decodePacket(body, maxPacketBytes)
        if (decoded != null) {
            val matcherIdx = pendingMatchers.indexOfFirst {
                decoded.replyToId == it.expectedId || decoded.replyToId == null
            }
            if (matcherIdx >= 0) {
                val matcher = pendingMatchers.removeAt(matcherIdx)
                matcher.timer?.cancel()
                emitPacket(decoded)
                matcher.resolvers.resolve(decoded)
                return
            }
        }
        if (pendingReaders.isNotEmpty()) {
            val reader = pendingReaders.removeFirst()
            reader.timer?.cancel()
            if (decoded != null) {
                emitPacket(decoded)
            }
            reader.resolvers.resolve(body)
            return
        }
        queuedFrames.addLast(body)
        if (decoded != null) {
            emitPacket(decoded)
        }
    }

    private fun emitPacket(packet: IpcPacket) {
        for (listener in packetListeners.toList()) {
            listener(packet)
        }
    }

    private fun emitError(error: Throwable) {
        for (listener in errorListeners.toList()) {
            listener(error)
        }
    }

    private fun emitCloseOnce() {
        if (!closeNotified.compareAndSet(expectedValue = false, newValue = true)) return
        val copy = closeListeners.toList()
        closeListeners.clear()
        packetListeners.clear()
        errorListeners.clear()
        for (listener in copy) {
            listener()
        }
    }

    private class Handle(private val onDispose: () -> Unit) : KNodeDisposable {
        private var disposedFlag = false
        override val isDisposed: Boolean get() = disposedFlag
        override fun dispose() {
            if (!disposedFlag) {
                disposedFlag = true
                onDispose()
            }
        }
    }

    private class NodeJsDuplexAdapter(
        private val connection: NodeJsIpcConnection
    ) : Duplex(KNodeStreamOptions(), allowHalfOpen = true) {
        private var reading = false

        override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
            val ok = connection.sendBody(chunk.toByteArray())
            return if (ok) {
                KNodePromise.resolve(Unit)
            } else {
                KNodePromise.reject(IpcException("IPC write failed on Node.js duplex stream.", code = "EPIPE"))
            }
        }

        override fun constructRead(size: Int) {
            if (connection.isClosed) {
                push(null)
                return
            }
            if (reading) return
            reading = true
            connection.readBodyPromise(timeoutMs = -1).then(
                onFulfilled = { bytes ->
                    reading = false
                    if (bytes == null) push(null) else push(KNodeBuffer.wrap(bytes))
                },
                onRejected = { err ->
                    reading = false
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
