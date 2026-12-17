@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlin.concurrent.atomics.ExperimentalAtomicApi::class
)

package com.nexustools.knode.ipc

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.stream.Duplex
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.Foundation.NSCondition
import platform.Foundation.NSDate
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.darwin._xpc_type_dictionary
import platform.darwin._xpc_type_error
import platform.darwin.xpc_connection_cancel
import platform.darwin.xpc_connection_send_message
import platform.darwin.xpc_connection_set_event_handler
import platform.darwin.xpc_connection_t
import platform.darwin.xpc_dictionary_create_empty
import platform.darwin.xpc_dictionary_create_reply
import platform.darwin.xpc_dictionary_get_data
import platform.darwin.xpc_dictionary_get_string
import platform.darwin.xpc_dictionary_set_bool
import platform.darwin.xpc_dictionary_set_data
import platform.darwin.xpc_get_type
import platform.darwin.xpc_object_t
import platform.posix.memcpy
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference

/**
 * macOS libxpc-backed [IpcConnection] wrapping an `xpc_connection_t` with an
 * `NSCondition`-synchronized inbound byte queue and listener support.
 */
internal class MacosXpcConnection(
    private val conn: xpc_connection_t,
    private val maxPacketBytes: Int = IpcPacketFramer.MAX_PACKET_BYTES,
    private val probeToken: String? = null,
    private val onFirstRealMessage: ((MacosXpcConnection) -> Unit)? = null
) : IpcConnection {

    private val condition = NSCondition()
    private val inbox = ArrayDeque<ByteArray>()
    private val stateRef = AtomicReference(
        if (conn == null) IpcConnectionState.CLOSED else IpcConnectionState.OPEN
    )
    private val handlerAttached = AtomicBoolean(false)
    private val announced = AtomicBoolean(false)
    private val closeNotified = AtomicBoolean(false)

    private val listenerMutex = KNodePlatformLock()
    private val packetListeners = mutableListOf<(IpcPacket) -> Unit>()
    private val closeListeners = mutableListOf<() -> Unit>()
    private val errorListeners = mutableListOf<(Throwable) -> Unit>()

    override val state: IpcConnectionState
        get() = stateRef.load()

    override val isClosed: Boolean
        get() {
            val s = stateRef.load()
            return s == IpcConnectionState.CLOSING || s == IpcConnectionState.CLOSED || conn == null
        }

    fun attachHandler() {
        if (!handlerAttached.compareAndSet(expectedValue = false, newValue = true)) {
            return
        }
        val connection = conn ?: return
        xpc_connection_set_event_handler(connection) { event ->
            handleEvent(event)
        }
    }

    override fun sendPacket(packet: IpcPacket): Boolean {
        if (isClosed) return false
        return sendBody(packet.toBinaryJsonBytes())
    }

    override fun receivePacket(timeoutMs: Int): IpcPacket? {
        val body = readBody(timeoutMs) ?: return null
        val packet = IpcPacketFramer.decodePacket(body, maxPacketBytes)
        if (packet != null) {
            emitPacket(packet)
        }
        return packet
    }

    override fun sendBody(bodyBytes: ByteArray): Boolean {
        if (isClosed || bodyBytes.isEmpty() || bodyBytes.size > maxPacketBytes) return false
        val connection = conn ?: return false
        val dict = xpc_dictionary_create_empty() ?: return false
        bodyBytes.usePinned { pinned ->
            xpc_dictionary_set_data(
                dict,
                KEY_BODY,
                pinned.addressOf(0),
                bodyBytes.size.convert()
            )
        }
        xpc_connection_send_message(connection, dict)
        return true
    }

    override fun readBody(timeoutMs: Int): ByteArray? {
        condition.lock()
        try {
            if (inbox.isNotEmpty()) {
                return inbox.removeFirst()
            }
            if (isClosed || timeoutMs == 0) {
                return null
            }
            if (timeoutMs < 0) {
                while (inbox.isEmpty() && !isClosed) {
                    condition.wait()
                }
                return if (inbox.isNotEmpty()) inbox.removeFirst() else null
            }
            val deadline = NSDate.dateWithTimeIntervalSinceNow(timeoutMs.toDouble() / 1000.0)
            while (inbox.isEmpty() && !isClosed) {
                if (!condition.waitUntilDate(deadline)) {
                    break
                }
            }
            return if (inbox.isNotEmpty()) inbox.removeFirst() else null
        } finally {
            condition.unlock()
        }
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
            if (isClosed) immediate = true else closeListeners.add(listener)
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

    override fun asDuplexStream(): KNodeDuplex = XpcDuplexAdapter(this)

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
        condition.lock()
        try {
            condition.broadcast()
        } finally {
            condition.unlock()
        }
        try {
            conn?.let { xpc_connection_cancel(it) }
        } finally {
            stateRef.store(IpcConnectionState.CLOSED)
            emitCloseOnce()
        }
    }

    private fun handleEvent(event: xpc_object_t) {
        if (event == null) return
        when (xpc_get_type(event)) {
            _xpc_type_dictionary.ptr -> {
                if (probeToken != null &&
                    xpc_dictionary_get_string(event, KEY_PROBE_TOKEN)?.toKString() == probeToken
                ) {
                    val reply = xpc_dictionary_create_reply(event)
                    if (reply != null) {
                        xpc_dictionary_set_bool(reply, KEY_PROBE_OK, true)
                        conn?.let { xpc_connection_send_message(it, reply) }
                    }
                    return
                }
                val body = extractBody(event) ?: return
                condition.lock()
                try {
                    if (!isClosed) {
                        inbox.addLast(body)
                        condition.signal()
                    }
                } finally {
                    condition.unlock()
                }
                if (onFirstRealMessage != null &&
                    announced.compareAndSet(expectedValue = false, newValue = true)
                ) {
                    onFirstRealMessage.invoke(this)
                }
            }

            _xpc_type_error.ptr -> {
                close()
            }
        }
    }

    private fun extractBody(dict: xpc_object_t): ByteArray? = memScoped {
        val lenVar = alloc<ULongVar>()
        lenVar.value = 0uL
        val rawPtr = xpc_dictionary_get_data(dict, KEY_BODY, lenVar.ptr) ?: return@memScoped null
        val sizeULong = lenVar.value
        if (sizeULong == 0uL || sizeULong > maxPacketBytes.toULong()) {
            return@memScoped null
        }
        val size = sizeULong.toInt()
        val out = ByteArray(size)
        out.usePinned { pinned ->
            memcpy(pinned.addressOf(0), rawPtr, sizeULong)
        }
        out
    }

    private fun emitPacket(packet: IpcPacket) {
        val snapshot = listenerMutex.withLock { packetListeners.toList() }
        for (listener in snapshot) listener(packet)
    }

    private fun emitError(error: Throwable) {
        val snapshot = listenerMutex.withLock { errorListeners.toList() }
        for (listener in snapshot) listener(error)
    }

    private fun emitCloseOnce() {
        if (!closeNotified.compareAndSet(expectedValue = false, newValue = true)) return
        val snapshot = listenerMutex.withLock {
            val copy = closeListeners.toList()
            closeListeners.clear()
            packetListeners.clear()
            errorListeners.clear()
            copy
        }
        for (listener in snapshot) listener()
    }

    private class ListenerRegistration(
        private val onDispose: () -> Unit
    ) : KNodeDisposable {
        private val disposedFlag = AtomicBoolean(false)
        override val isDisposed: Boolean get() = disposedFlag.load()
        override fun dispose() {
            if (disposedFlag.compareAndSet(expectedValue = false, newValue = true)) onDispose()
        }
    }

    private class XpcDuplexAdapter(
        private val connection: MacosXpcConnection
    ) : Duplex(KNodeStreamOptions(), allowHalfOpen = true) {
        private val readingInFlight = AtomicBoolean(false)

        override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
            val loop = KNodeEventLoop.currentOrNull() ?: KNodeEventLoop.default
            return IpcAsyncExecutor.submitPromise(loop) {
                if (!connection.sendBody(chunk.toByteArray())) {
                    throw IpcException("XPC write failed on duplex connection.", code = "EPIPE")
                }
            }
        }

        override fun constructRead(size: Int) {
            if (connection.isClosed) {
                push(null)
                return
            }
            if (!readingInFlight.compareAndSet(expectedValue = false, newValue = true)) return
            val loop = KNodeEventLoop.currentOrNull() ?: KNodeEventLoop.default
            IpcAsyncExecutor.submitPromise(loop) {
                connection.readBody(timeoutMs = -1)
            }.then(
                onFulfilled = { bytes ->
                    readingInFlight.store(false)
                    if (bytes == null) push(null) else push(KNodeBuffer.wrap(bytes))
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

    internal companion object {
        const val KEY_BODY: String = "body"
        const val KEY_PROBE_TOKEN: String = "probe_token"
        const val KEY_PROBE_OK: String = "probe_ok"
    }
}
