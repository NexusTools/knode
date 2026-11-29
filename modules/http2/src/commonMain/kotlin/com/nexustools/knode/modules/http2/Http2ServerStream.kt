package com.nexustools.knode.modules.http2

import com.nexustools.knode.api.KNodeHttp2ServerStream
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise

/**
 * Server-side [KNodeHttp2ServerStream] supporting response headers and `PUSH_PROMISE` streams.
 */
open class Http2ServerStream internal constructor(
    streamId: Int,
    session: Http2Session
) : Http2Stream(streamId, session, initialOutboundEnded = false), KNodeHttp2ServerStream {
    private var responseStarted = false

    override fun respond(headers: Map<String, String>, endStream: Boolean) {
        if (responseStarted) return
        responseStarted = true
        val list = ArrayList<Http2HeaderEntry>(headers.size + 1)
        var hasStatus = false
        for ((k, v) in headers) {
            val lower = k.lowercase()
            if (lower == ":status") hasStatus = true
            list.add(Http2HeaderEntry(lower, v))
        }
        if (!hasStatus) {
            list.add(0, Http2HeaderEntry(":status", "200"))
        } else {
            list.sortBy { if (it.name.startsWith(":")) 0 else 1 }
        }
        if (endStream) {
            markOutboundEnded()
        }
        session.sendHeadersFrame(streamId, list, endStream = endStream)
    }

    override fun pushStream(headers: Map<String, String>): KNodePromise<KNodeHttp2ServerStream> {
        val promised = session.createPushStream(streamId, headers)
        return KNodePromise.resolve(promised, KNodeEventLoop.current())
    }
}
