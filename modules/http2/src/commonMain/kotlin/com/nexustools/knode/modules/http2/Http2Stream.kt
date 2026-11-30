package com.nexustools.knode.modules.http2

import com.nexustools.knode.api.KNodeHttp2Stream
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.stream.Duplex
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Multiplexed HTTP/2 [KNodeHttp2Stream] backed by [Duplex] over an owning [Http2Session].
 */
open class Http2Stream internal constructor(
    override val streamId: Int,
    internal val session: Http2Session,
    initialOutboundEnded: Boolean = false
) : Duplex(KNodeStreamOptions(autoDestroy = false, emitClose = false), allowHalfOpen = true), KNodeHttp2Stream {
    private val streamLock = KNodePlatformLock()
    private var closedFlag = false
    private var destroyedFlag = false
    private var closeEmittedFlag = false
    private var outboundEnded = initialOutboundEnded
    private var inboundHeadersSeen = false

    override val closed: Boolean
        get() = streamLock.withLock { closedFlag }

    override val destroyed: Boolean
        get() = streamLock.withLock { destroyedFlag }

    override fun sendTrailers(headers: Map<String, String>) {
        val alreadyEnded = streamLock.withLock { outboundEnded || closedFlag || destroyedFlag }
        if (alreadyEnded) return
        streamLock.withLock { outboundEnded = true }
        val list = headers.entries.map { Http2HeaderEntry(it.key.lowercase(), it.value) }
        session.sendHeadersFrame(streamId, list, endStream = true)
    }

    override fun closeStream(code: Int): KNodePromise<Unit> {
        val didClose = streamLock.withLock {
            if (closedFlag) false else {
                closedFlag = true
                destroyedFlag = true
                outboundEnded = true
                true
            }
        }
        if (didClose) {
            if (code != 0) {
                session.sendRstStreamFrame(streamId, code.toLong() and 0xFFFF_FFFFL)
            }
            session.removeStream(streamId)
            push(null)
            emitCloseOnce(null)
            super.dispose()
        }
        return KNodePromise.resolve(Unit, KNodeEventLoop.current())
    }

    override fun onResponseHeaders(listener: (headers: Map<String, String>, flags: Int) -> Unit): KNodeDisposable =
        subscribe("response", KNodeEventListener { args ->
            @Suppress("UNCHECKED_CAST")
            val hdrs = args.getOrNull(0) as? Map<String, String> ?: emptyMap()
            val flags = args.getOrNull(1) as? Int ?: 0
            listener(hdrs, flags)
        })

    override fun onTrailers(listener: (headers: Map<String, String>) -> Unit): KNodeDisposable =
        subscribe("trailers", KNodeEventListener { args ->
            @Suppress("UNCHECKED_CAST")
            val hdrs = args.getOrNull(0) as? Map<String, String> ?: emptyMap()
            listener(hdrs)
        })

    override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
        if (streamLock.withLock { closedFlag || destroyedFlag || outboundEnded }) {
            return KNodePromise.resolve(Unit, KNodeEventLoop.current())
        }
        session.sendDataFrame(streamId, chunk.toByteArray(), endStream = false)
        return KNodePromise.resolve(Unit, KNodeEventLoop.current())
    }

    override fun finalWrite(): KNodePromise<Unit> {
        val shouldSendEnd = streamLock.withLock {
            if (outboundEnded || closedFlag || destroyedFlag) false else {
                outboundEnded = true
                true
            }
        }
        if (shouldSendEnd) {
            session.sendDataFrame(streamId, ByteArray(0), endStream = true)
        }
        return KNodePromise.resolve(Unit, KNodeEventLoop.current())
    }

    internal fun onInboundHeaders(headers: Map<String, String>, endStream: Boolean, flags: Int) {
        val isFirst = streamLock.withLock {
            val prev = inboundHeadersSeen
            inboundHeadersSeen = true
            !prev
        }
        if (isFirst) {
            emit("response", headers, flags)
        } else {
            emit("trailers", headers)
        }
        if (endStream) {
            onInboundEndStream()
        }
    }

    internal fun onInboundData(data: ByteArray, endStream: Boolean) {
        if (data.isNotEmpty()) {
            push(KNodeBuffer.from(data))
        }
        if (endStream) {
            onInboundEndStream()
        }
    }

    internal fun onInboundEndStream() {
        push(null)
    }

    internal fun onRemoteRst(errorCode: Long) {
        streamLock.withLock {
            closedFlag = true
            destroyedFlag = true
            outboundEnded = true
        }
        session.removeStream(streamId)
        push(null)
        emitCloseOnce(errorCode)
        super.dispose()
    }

    override fun dispose() {
        super.dispose()
        emitCloseOnce(null)
    }

    private fun emitCloseOnce(errorCode: Long?) {
        val emitNow = streamLock.withLock {
            if (closeEmittedFlag) false else {
                closeEmittedFlag = true
                true
            }
        }
        if (emitNow) {
            if (errorCode != null) {
                emit("close", errorCode)
            } else {
                emit("close")
            }
        }
    }

    internal fun markOutboundEnded() {
        streamLock.withLock { outboundEnded = true }
    }
}
