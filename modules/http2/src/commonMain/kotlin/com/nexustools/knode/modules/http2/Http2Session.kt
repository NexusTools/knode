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
    private val queuedOutboundData = LinkedHashMap<Int, ArrayDeque<QueuedDataFrame>>()
    private val streamOutboundWindows = HashMap<Int, Long>()
    private val pendingPings = ArrayDeque<Pair<Long, KNodePromiseResolvers<Long>>>()
    private var nextLocalStreamId = if (isServer) 2 else 1
    private var lastRemoteStreamId = 0
    private var outboundSessionWindow = 65_535L
    private var remoteInitialWindowSize = wireCodec.remoteSettings.initialWindowSize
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
        flushOutboundDataQueue()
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
        val (already, sock, openStreams, pings, queuedData) = lock.withLock {
            if (destroyedFlag) {
                DestroySnapshot(true, null, emptyList(), emptyList(), emptyList())
            } else {
                closedFlag = true
                destroyedFlag = true
                val s = transport
                transport = null
                val st = streams.values.toList()
                streams.clear()
                streamOutboundWindows.clear()
                val pg = pendingPings.toList()
                pendingPings.clear()
                val qd = queuedOutboundData.values.flatten()
                queuedOutboundData.clear()
                DestroySnapshot(false, s, st, pg, qd)
            }
        }
        if (already) return
        if (code != 0 && sock != null && sock.isWritable) {
            sock.write(KNodeBuffer.wrap(wireCodec.encodeGoAway(lastRemoteStreamId, code.toLong() and 0xFFFF_FFFFL)))
        }
        val err = error ?: KNodeException("HTTP/2 session destroyed", code = "ERR_HTTP2_SESSION_ERROR")
        for ((_, p) in pings) p.reject(err)
        for (q in queuedData) q.resolver.reject(err)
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
        lock.withLock {
            streams[stream.streamId] = stream
            streamOutboundWindows[stream.streamId] = remoteInitialWindowSize.toLong()
        }
    }

    internal fun removeStream(streamId: Int) {
        val dropped = lock.withLock {
            streams.remove(streamId)
            streamOutboundWindows.remove(streamId)
            queuedOutboundData.remove(streamId)?.toList() ?: emptyList()
        }
        if (dropped.isNotEmpty()) {
            val err = KNodeException("HTTP/2 stream $streamId closed", code = "ERR_HTTP2_STREAM_CANCEL")
            for (q in dropped) q.resolver.reject(err)
        }
    }

    internal fun sendHeadersFrame(streamId: Int, headers: List<Http2HeaderEntry>, endStream: Boolean) {
        sendRawFrame(wireCodec.encodeHeaders(streamId, headers, endStream))
    }

    internal fun sendDataFrame(streamId: Int, data: ByteArray, endStream: Boolean): KNodePromise<Unit> {
        val res = KNodePromise.withResolvers<Unit>(loop)
        val accepted = lock.withLock {
            if (destroyedFlag || !streams.containsKey(streamId)) {
                false
            } else {
                val queue = queuedOutboundData.getOrPut(streamId) { ArrayDeque() }
                queue.addLast(QueuedDataFrame(data, endStream, res))
                true
            }
        }
        if (!accepted) {
            res.reject(KNodeException("HTTP/2 stream $streamId closed", code = "ERR_HTTP2_STREAM_CANCEL"))
            return res.promise
        }
        flushOutboundDataQueue()
        return res.promise
    }

    private fun flushOutboundDataQueue() {
        val packets = mutableListOf<ByteArray>()
        val resolved = mutableListOf<KNodePromiseResolvers<Unit>>()
        val sock = lock.withLock {
            if (destroyedFlag) {
                null
            } else {
                val s = transport
                if (s == null) {
                    null
                } else {
                    val maxFrame = wireCodec.remoteSettings.maxFrameSize.coerceIn(16_384, 16_777_215)
                    var madeProgress = true
                    while (madeProgress && !destroyedFlag) {
                        madeProgress = false
                        val iter = queuedOutboundData.entries.iterator()
                        while (iter.hasNext()) {
                            val (sid, queue) = iter.next()
                            if (!streams.containsKey(sid)) {
                                iter.remove()
                                continue
                            }
                            while (queue.isNotEmpty()) {
                                val head = queue.first()
                                if (head.data.isEmpty()) {
                                    queue.removeFirst()
                                    packets.add(wireCodec.encodeData(sid, ByteArray(0), head.endStream))
                                    resolved.add(head.resolver)
                                    madeProgress = true
                                    continue
                                }
                                val streamWin = streamOutboundWindows[sid] ?: remoteInitialWindowSize.toLong()
                                val avail = minOf(outboundSessionWindow, streamWin, maxFrame.toLong())
                                if (avail <= 0L) break
                                val sendLen = minOf(avail.toInt(), head.data.size)
                                outboundSessionWindow -= sendLen.toLong()
                                streamOutboundWindows[sid] = streamWin - sendLen.toLong()
                                queue.removeFirst()
                                if (sendLen == head.data.size) {
                                    packets.add(wireCodec.encodeData(sid, head.data, head.endStream))
                                    resolved.add(head.resolver)
                                } else {
                                    val slice = head.data.copyOfRange(0, sendLen)
                                    val rem = head.data.copyOfRange(sendLen, head.data.size)
                                    queue.addFirst(QueuedDataFrame(rem, head.endStream, head.resolver))
                                    packets.add(wireCodec.encodeData(sid, slice, endStream = false))
                                }
                                madeProgress = true
                            }
                            if (queue.isEmpty()) iter.remove()
                        }
                    }
                    s
                }
            }
        }
        if (sock != null) {
            if (sock.isWritable) {
                for (pkt in packets) sock.write(KNodeBuffer.wrap(pkt))
                for (r in resolved) r.resolve(Unit)
            } else {
                val err = KNodeException("HTTP/2 session closed", code = "ERR_HTTP2_SESSION_CLOSED")
                for (r in resolved) r.reject(err)
            }
        }
    }

    internal fun sendRstStreamFrame(streamId: Int, errorCode: Long) {
        sendRawFrame(wireCodec.encodeRstStream(streamId, errorCode))
    }

    internal fun createPushStream(associatedStreamId: Int, headers: Map<String, String>): Http2ServerStream {
        if (!remoteSettings.enablePush) {
            throw KNodeException("Remote peer disabled HTTP/2 server push (SETTINGS_ENABLE_PUSH=0)", code = "ERR_HTTP2_PUSH_DISABLED")
        }
        if (lock.withLock { closedFlag || destroyedFlag }) {
            throw KNodeException("HTTP/2 session closed", code = "ERR_HTTP2_SESSION_CLOSED")
        }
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
        if (sock != null && sock.isWritable) {
            sock.write(KNodeBuffer.wrap(bytes))
        }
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
                    val newInitial = wireCodec.remoteSettings.initialWindowSize
                    var overflowed = false
                    lock.withLock {
                        val delta = newInitial - remoteInitialWindowSize
                        if (delta != 0) {
                            remoteInitialWindowSize = newInitial
                            for (sid in streamOutboundWindows.keys.toList()) {
                                val next = (streamOutboundWindows[sid] ?: 0L) + delta.toLong()
                                if (next > 0x7FFF_FFFFL) {
                                    overflowed = true
                                } else {
                                    streamOutboundWindows[sid] = next
                                }
                            }
                        }
                    }
                    if (overflowed) {
                        destroy(KNodeException("HTTP/2 flow control window overflow", code = "ERR_HTTP2_FLOW_CONTROL_ERROR"), 3)
                        return
                    }
                    sendRawFrame(wireCodec.encodeSettingsAck())
                    emit("remoteSettings", wireCodec.remoteSettings)
                    flushOutboundDataQueue()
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
                val map = headersToMap(sig.headers)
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
                val stream = lock.withLock { streams[sig.streamId] }
                if (sig.data.isNotEmpty()) {
                    sendRawFrame(wireCodec.encodeWindowUpdate(0, sig.data.size))
                    if (!sig.endStream && stream != null) {
                        sendRawFrame(wireCodec.encodeWindowUpdate(sig.streamId, sig.data.size))
                    }
                }
                stream?.onInboundData(sig.data, sig.endStream)
            }
            is Http2WireSignal.RstStream -> {
                lock.withLock { streams[sig.streamId] }?.onRemoteRst(sig.errorCode)
            }
            is Http2WireSignal.GoAway -> {
                emit("goaway", sig.errorCode.toInt(), sig.lastStreamId, KNodeBuffer.wrap(sig.debugData))
            }
            is Http2WireSignal.WindowUpdate -> {
                if (sig.windowSizeIncrement <= 0) {
                    if (sig.streamId == 0) {
                        destroy(KNodeException("Invalid HTTP/2 session WINDOW_UPDATE increment", code = "ERR_HTTP2_PROTOCOL_ERROR"), 1)
                    } else {
                        sendRstStreamFrame(sig.streamId, 1L)
                        lock.withLock { streams[sig.streamId] }?.onRemoteRst(1L)
                    }
                    return
                }
                val overflowed = lock.withLock {
                    if (sig.streamId == 0) {
                        val next = outboundSessionWindow + sig.windowSizeIncrement.toLong()
                        if (next > 0x7FFF_FFFFL) {
                            true
                        } else {
                            outboundSessionWindow = next
                            false
                        }
                    } else {
                        val cur = streamOutboundWindows[sig.streamId]
                        if (cur != null) {
                            val next = cur + sig.windowSizeIncrement.toLong()
                            if (next > 0x7FFF_FFFFL) {
                                true
                            } else {
                                streamOutboundWindows[sig.streamId] = next
                                false
                            }
                        } else {
                            false
                        }
                    }
                }
                if (overflowed) {
                    if (sig.streamId == 0) {
                        destroy(KNodeException("HTTP/2 session flow control overflow", code = "ERR_HTTP2_FLOW_CONTROL_ERROR"), 3)
                    } else {
                        sendRstStreamFrame(sig.streamId, 3L)
                        lock.withLock { streams[sig.streamId] }?.onRemoteRst(3L)
                    }
                    return
                }
                flushOutboundDataQueue()
            }
            is Http2WireSignal.PushPromise -> {
                if (isServer || !lock.withLock { currentLocalSettings.enablePush }) {
                    destroy(
                        KNodeException("Unexpected PUSH_PROMISE frame (enablePush=false or server)", code = "ERR_HTTP2_PROTOCOL_ERROR"),
                        1
                    )
                    return
                }
                val map = headersToMap(sig.headers)
                val pushedStream = Http2Stream(sig.promisedStreamId, this, initialOutboundEnded = true)
                registerStream(pushedStream)
                lock.withLock {
                    if (sig.promisedStreamId > lastRemoteStreamId) lastRemoteStreamId = sig.promisedStreamId
                }
                emit("push", pushedStream, map)
            }
        }
    }

    private fun headersToMap(entries: List<Http2HeaderEntry>): LinkedHashMap<String, String> {
        val map = LinkedHashMap<String, String>()
        for (h in entries) {
            val prev = map[h.name]
            map[h.name] = if (prev == null) h.value else "$prev, ${h.value}"
        }
        return map
    }

    private fun finishSession(error: Throwable?) {
        if (!lock.withLock { destroyedFlag }) {
            destroy(error, 0)
        }
    }

    private class QueuedDataFrame(
        val data: ByteArray,
        val endStream: Boolean,
        val resolver: KNodePromiseResolvers<Unit>
    )

    private data class DestroySnapshot(
        val alreadyDestroyed: Boolean,
        val socket: KNodeNetSocket?,
        val streams: List<Http2Stream>,
        val pings: List<Pair<Long, KNodePromiseResolvers<Long>>>,
        val queuedData: List<QueuedDataFrame>
    )
}
