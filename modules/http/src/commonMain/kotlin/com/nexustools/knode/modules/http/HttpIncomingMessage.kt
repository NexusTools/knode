package com.nexustools.knode.modules.http

import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.stream.Readable
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Node.js-compatible [KNodeHttpIncomingMessage] stream representing either an HTTP server
 * request or a client response.
 */
open class HttpIncomingMessage internal constructor(
    override val httpVersion: String,
    headerPairs: List<Pair<String, String>>,
    override val method: String?,
    override val url: String?,
    override val statusCode: Int?,
    override val statusMessage: String?
) : Readable(KNodeStreamOptions(autoDestroy = false)), KNodeHttpIncomingMessage {
    private val stateLock = KNodePlatformLock()
    private val mutableRawHeaders = ArrayList<String>(headerPairs.size * 2)
    private val mutableHeaders = LinkedHashMap<String, String>()
    private var completeFlag = false

    override val headers: Map<String, String>
        get() = stateLock.withLock { mutableHeaders.toMap() }

    override val rawHeaders: List<String>
        get() = stateLock.withLock { mutableRawHeaders.toList() }

    override val complete: Boolean
        get() = stateLock.withLock { completeFlag }

    init {
        appendHeaderPairs(headerPairs)
    }

    internal fun pushBodyChunk(data: ByteArray) {
        if (data.isNotEmpty()) {
            push(KNodeBuffer.from(data))
        }
    }

    internal fun appendHeaderPairs(pairs: List<Pair<String, String>>) {
        stateLock.withLock {
            for ((name, value) in pairs) {
                mutableRawHeaders.add(name)
                mutableRawHeaders.add(value)
                val key = name.lowercase()
                val existing = mutableHeaders[key]
                mutableHeaders[key] = if (existing == null) {
                    value
                } else if (key == "set-cookie") {
                    "$existing\n$value"
                } else {
                    "$existing, $value"
                }
            }
        }
    }

    internal fun markComplete() {
        stateLock.withLock { completeFlag = true }
        push(null)
    }

    internal fun failFromTransport(error: Throwable) {
        failQuietlyIfUnhandled(error)
    }
}
