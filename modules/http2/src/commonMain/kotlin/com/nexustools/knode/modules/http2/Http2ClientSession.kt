package com.nexustools.knode.modules.http2

import com.nexustools.knode.api.KNodeHttp2ClientSession
import com.nexustools.knode.api.KNodeHttp2Stream
import com.nexustools.knode.model.KNodeHttp2Settings

/**
 * Client-side [KNodeHttp2ClientSession] returned by `http2.connect`.
 */
open class Http2ClientSession internal constructor(
    wireCodec: Http2WireCodecHandle,
    initialSettings: KNodeHttp2Settings,
    private val defaultScheme: String,
    private val defaultAuthority: String
) : Http2Session(wireCodec, isServer = false, initialSettings = initialSettings, onServerStream = null), KNodeHttp2ClientSession {
    override fun request(headers: Map<String, String>, endStream: Boolean): KNodeHttp2Stream {
        val streamId = allocateNextStreamId()
        val entries = ArrayList<Http2HeaderEntry>(headers.size + 4)
        var hasMethod = false
        var hasPath = false
        var hasScheme = false
        var hasAuth = false
        for ((k, v) in headers) {
            val lower = k.lowercase()
            when (lower) {
                ":method" -> hasMethod = true
                ":path" -> hasPath = true
                ":scheme" -> hasScheme = true
                ":authority" -> hasAuth = true
            }
            entries.add(Http2HeaderEntry(lower, v))
        }
        if (!hasMethod) entries.add(Http2HeaderEntry(":method", "GET"))
        if (!hasPath) entries.add(Http2HeaderEntry(":path", "/"))
        if (!hasScheme) entries.add(Http2HeaderEntry(":scheme", defaultScheme))
        if (!hasAuth) entries.add(Http2HeaderEntry(":authority", defaultAuthority))
        entries.sortBy { if (it.name.startsWith(":")) 0 else 1 }

        val stream = Http2Stream(streamId, this, initialOutboundEnded = endStream)
        registerStream(stream)
        sendHeadersFrame(streamId, entries, endStream = endStream)
        return stream
    }
}
