package com.nexustools.knode.modules.http2

import com.nexustools.knode.api.KNodeHttp2Session
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeHttp2Settings
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Shared RFC 9113 HTTP/2 multiplexed session state machine over [KNodeNetSocket].
 */
open class Http2Session internal constructor(
    private val wireCodec: Http2WireCodecHandle,
    private val isServer: Boolean,
    initialSettings: KNodeHttp2Settings,
    private val onServerStream: ((Http2ServerStream, Map<String, String>) -> Unit)? = null
) : KNodeEventEmitter(), KNodeHttp2Session {
    private val lock = KNodePlatformLock()
    private val loop = KNodeEventLoop.current()
    private var transport: KNodeNetSocket? = null
    private val streams = LinkedHashMap<Int, Http2Stream>()
    private val pendingOutgoing = ArrayDeque<ByteArray>()
    private val pendingPings = ArrayDeque<Pair<Long, KNodePromiseResolvers<Long>>>()
    private var nextLocalStreamId = if (isServer) 2 else 1
    private var lastRemoteStreamId = 0
    private var closedFlag = false
    private var destroyedFlag = false
    private var goawaySent = false
    private var prefaceConsumed = !isServer
    private val serverPrefaceStash = ArrayList<Byte>()

    private var currentLocalSettings = initialSettings
    private var pingCounter = 1L

    override val closed: Boolean
        get() = lock.withLock { closedFlag }

    override val destroyed: Boolean
        get() = lock.withLock { destroyedFlag }

    override val remoteSettings: KNodeHttp2Settings
        get() = wireCodec.remoteSettings

    override val localSettings: KNodeHttp2Settings
        get() = lock.withLock { currentLocalSettings }

    override val isDisposed: Boolean
        get() = lock.withLock { destroyedFlag }

    internal fun attachSocket(socket: KNodeNetSocket) {
        val buffered = lock.withLock {
            transport = socket
            val list = pendingOutgoing.toList()
            pendingOutgoing.clear()
            list
        }
        val preface = if (!isServer) wireCodec.clientPrefaceBytes() else ByteArray(0)
        val settingsFrame = wireCodec.encodeSettings(currentLocalSettings)
        val initialBurst = if (preface.isNotEmpty()) preface + settingsFrame else settingsFrame
        socket.write(KNodeBuffer.wrap(initialBurst))
        for (pkt in buffered) {
            socket.write(KNodeBuffer.wrap(pkt))
        }
        socket.onData { buf -> handleIncomingBytes(buf.toByteArray()) }
        socket.onEnd { finishSession(error = null) }
        socket.onError { err -> finishSession(error = err) }
        socket.onClose { finishSession(error = null) }
    }

    override fun settings(settings: KNodeHttp2Settings) {
        lock.withLock { currentLocalSettings = settings }
        sendRawFrame(wireCodec.encodeSettings(settings))
    }

    override fun ping(): KNodePromise<Long> {
        if (lock.withLock { closedFlag || destroyedFlag }) {
            return KNodePromise.reject(KNodeException("HTTP/2 session closed", code = "ERR_HTTP2_SESSION_CLOSED"), loop)
        }
        val res = KNodePromise.withResolvers<Long>(loop)
        val seq = lock.withLock {
            val s = pingCounter++
            pendingPings.addLast(loop.hook.monotonicNanos() to res)
            s
        }
        val payload = ByteArray(8)
        for (i in 0 until 8) {
            payload[7 - i] = ((seq ushr (i * 8)) and 0xFFL).toByte()
        }
        sendRawFrame(wireCodec.encodePing(payload, ack = false))
        return res.promise
    }

    override fun goaway(code: Int, lastStreamId: Int) {
        val targetLast = if (lastStreamId > 0) lastStreamId else lock.withLock { lastRemoteStreamId }
        val sendNow = lock.withLock {
            if (goawaySent || destroyedFlag) false else {
                goawaySent = true
                true
            }
        }
        if (sendNow) {
            sendRawFrame(wireCodec.encodeGoAway(targetLast, code.toLong() and 0xFFFF_FFFFL))
        }
    }

    override fun close(): KNodePromise<Unit> {
        val already = lock.withLock {
            if (closedFlag) true else {
                closedFlag = true
                false
            }
        }
        if (already) return KNodePromise.resolve(Unit, loop)
        goaway(0, lock.withLock { lastRemoteStreamId })
        val sock = lock.withLock { transport }
        if (sock != null) {
            return sock.flush()
                .thenCompose { sock.end() }
                .catchError { /* Ignore teardown race if peer closed transport first */ }
                .then { destroy(null, 0) }
        }
        destroy(null, 0)
        return KNodePromise.resolve(Unit, loop)
    }

    override fun destroy(error: Throwable?, code: Int) {
        val (already, sock, openStreams, pings) = lock.withLock {
            if (destroyedFlag) {
                Quadruple(true, null, emptyList(), emptyList())
            } else {
                closedFlag = true
                destroyedFlag = true
                val s = transport
                transport = null
                val st = streams.values.toList()
                streams.clear()
                val pg = pendingPings.toList()
                pendingPings.clear()
                Quadruple(false, s, st, pg)
            }
        }
        if (already) return
        if (code != 0 && sock != null) {
            try {
                sock.write(KNodeBuffer.wrap(wireCodec.encodeGoAway(lastRemoteStreamId, code.toLong() and 0xFFFF_FFFFL)))
            } catch (_: Throwable) {
                // Socket may already be closed
            }
        }
        val err = error ?: KNodeException("HTTP/2 session destroyed", code = "ERR_HTTP2_SESSION_ERROR")
        for ((_, p) in pings) p.reject(err)
        for (st in openStreams) st.onRemoteRst(code.toLong())
        sock?.destroy(error)
        if (error != null) emit("error", error)
        emit("close")
    }

    override fun dispose() {
        destroy()
    }

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        subscribe("error", KNodeEventListener { args ->
            val err = args.firstOrNull() as? Throwable ?: return@KNodeEventListener
            listener(err)
        })

    override fun onClose(listener: () -> Unit): KNodeDisposable =
        subscribe("close", KNodeEventListener { listener() })

    internal fun allocateNextStreamId(): Int = lock.withLock {
        val id = nextLocalStreamId
        nextLocalStreamId += 2
        id
    }

    internal fun registerStream(stream: Http2Stream) {
        lock.withLock { streams[stream.streamId] = stream }
    }

    internal fun removeStream(streamId: Int) {
        lock.withLock { streams.remove(streamId) }
    }

    internal fun sendHeadersFrame(streamId: Int, headers: List<Http2HeaderEntry>, endStream: Boolean) {
        sendRawFrame(wireCodec.encodeHeaders(streamId, headers, endStream))
    }

    internal fun sendDataFrame(streamId: Int, data: ByteArray, endStream: Boolean) {
        sendRawFrame(wireCodec.encodeData(streamId, data, endStream))
    }

    internal fun sendRstStreamFrame(streamId: Int, errorCode: Long) {
        sendRawFrame(wireCodec.encodeRstStream(streamId, errorCode))
    }

    internal fun createPushStream(associatedStreamId: Int, headers: Map<String, String>): Http2ServerStream {
        val promisedId = allocateNextStreamId()
        val entryList = ArrayList<Http2HeaderEntry>(headers.size)
        for ((k, v) in headers) {
            entryList.add(Http2HeaderEntry(k.lowercase(), v))
        }
        entryList.sortBy { if (it.name.startsWith(":")) 0 else 1 }
        val pushed = Http2ServerStream(promisedId, this)
        registerStream(pushed)
        sendRawFrame(wireCodec.encodePushPromise(associatedStreamId, promisedId, entryList))
        return pushed
    }

    internal fun sendRawFrame(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        val sock = lock.withLock {
            if (destroyedFlag) null else {
                val s = transport
                if (s == null) {
                    pendingOutgoing.addLast(bytes)
                    null
                } else {
                    s
                }
            }
        }
        sock?.write(KNodeBuffer.wrap(bytes))
    }

    private fun handleIncomingBytes(chunk: ByteArray) {
        if (chunk.isEmpty() || lock.withLock { destroyedFlag }) return
        val effectiveBytes: ByteArray = if (!prefaceConsumed) {
            val expected = wireCodec.clientPrefaceBytes()
            for (b in chunk) serverPrefaceStash.add(b)
            if (serverPrefaceStash.size < expected.size) return
            for (i in expected.indices) {
                if (serverPrefaceStash[i] != expected[i]) {
                    destroy(KNodeException("Invalid HTTP/2 client preface", code = "ERR_HTTP2_PROTOCOL_ERROR"), 1)
                    return
                }
            }
            prefaceConsumed = true
            val rem = serverPrefaceStash.size - expected.size
            val tail = ByteArray(rem) { serverPrefaceStash[expected.size + it] }
            serverPrefaceStash.clear()
            if (tail.isEmpty()) return
            tail
        } else {
            chunk
        }

        val signals = try {
            wireCodec.feed(effectiveBytes)
        } catch (err: Throwable) {
            destroy(err, 1)
            return
        }
        for (sig in signals) {
            handleSignal(sig)
        }
    }

    private fun handleSignal(sig: Http2WireSignal) {
        when (sig) {
            is Http2WireSignal.Settings -> {
                if (!sig.ack) {
                    sendRawFrame(wireCodec.encodeSettingsAck())
                    emit("remoteSettings", wireCodec.remoteSettings)
                }
            }
            is Http2WireSignal.Ping -> {
                if (!sig.ack) {
                    sendRawFrame(wireCodec.encodePing(sig.opaqueData, ack = true))
                } else {
                    val pending = lock.withLock { if (pendingPings.isNotEmpty()) pendingPings.removeFirst() else null }
                    if (pending != null) {
                        val elapsedMs = ((loop.hook.monotonicNanos() - pending.first) / 1_000_000L).coerceAtLeast(0L)
                        pending.second.resolve(elapsedMs)
                    }
                }
            }
            is Http2WireSignal.Headers -> {
                val map = LinkedHashMap<String, String>()
                for (h in sig.headers) {
                    val prev = map[h.name]
                    map[h.name] = if (prev == null) h.value else "$prev, ${h.value}"
                }
                val existing = lock.withLock { streams[sig.streamId] }
                if (existing != null) {
                    existing.onInboundHeaders(map, sig.endStream, flags = if (sig.endStream) 1 else 0)
                } else if (isServer) {
                    lock.withLock {
                        if (sig.streamId > lastRemoteStreamId) lastRemoteStreamId = sig.streamId
                    }
                    val stream = Http2ServerStream(sig.streamId, this)
                    registerStream(stream)
                    onServerStream?.invoke(stream, map)
                    emit("stream", stream, map)
                    if (sig.endStream) stream.onInboundEndStream()
                }
            }
            is Http2WireSignal.Data -> {
                if (sig.data.isNotEmpty()) {
                    sendRawFrame(wireCodec.encodeWindowUpdate(0, sig.data.size))
                    sendRawFrame(wireCodec.encodeWindowUpdate(sig.streamId, sig.data.size))
                }
                lock.withLock { streams[sig.streamId] }?.onInboundData(sig.data, sig.endStream)
            }
            is Http2WireSignal.RstStream -> {
                lock.withLock { streams[sig.streamId] }?.onRemoteRst(sig.errorCode)
            }
            is Http2WireSignal.GoAway -> {
                emit("goaway", sig.errorCode.toInt(), sig.lastStreamId, KNodeBuffer.wrap(sig.debugData))
            }
            is Http2WireSignal.WindowUpdate -> Unit
            is Http2WireSignal.PushPromise -> Unit
        }
    }

    private fun finishSession(error: Throwable?) {
        if (!lock.withLock { destroyedFlag }) {
            destroy(error, 0)
        }
    }

    private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
