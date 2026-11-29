package com.nexustools.knode.modules.fetch

import com.nexustools.knode.api.KNodeFetchHeaders
import com.nexustools.knode.api.KNodeFetchResponse
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.modules.stream.PassThrough
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * WHATWG [KNodeFetchResponse] providing streaming body reads, `text`, `bytes`,
 * `arrayBuffer`, and stream teeing via `clone`.
 */
open class FetchResponse internal constructor(
    override val status: Int,
    override val statusText: String,
    override val url: String,
    override val redirected: Boolean,
    override val headers: KNodeFetchHeaders,
    initialBody: KNodeReadable?
) : KNodeFetchResponse {
    private val lock = KNodePlatformLock()
    private var currentBody: KNodeReadable? = initialBody
    private var usedFlag = false

    override val ok: Boolean
        get() = status in 200..299

    override val body: KNodeReadable?
        get() = lock.withLock { currentBody }

    override val bodyUsed: Boolean
        get() = lock.withLock { usedFlag }

    override fun arrayBuffer(): KNodePromise<KNodeBuffer> = bytes()

    override fun bytes(): KNodePromise<KNodeBuffer> {
        val (alreadyUsed, streamToRead) = lock.withLock {
            if (usedFlag) {
                true to null
            } else {
                usedFlag = true
                false to currentBody
            }
        }
        if (alreadyUsed) {
            return KNodePromise.reject(KNodeException("Response body has already been used", code = "ERR_BODY_USED"), KNodeEventLoop.current())
        }
        val bodyStream = streamToRead ?: return KNodePromise.resolve(KNodeBuffer.EMPTY, KNodeEventLoop.current())
        return bodyStream.readAll()
    }

    override fun text(): KNodePromise<String> =
        bytes().then { buf -> buf.toString() }

    override fun clone(): KNodeFetchResponse {
        val (origBody, alreadyUsed) = lock.withLock { currentBody to usedFlag }
        if (alreadyUsed) {
            throw KNodeException("Cannot clone a Response whose body has already been used", code = "ERR_BODY_USED")
        }
        val clonedHeaders = FetchHeaders().apply {
            for ((k, v) in headers.entries()) set(k, v)
        }
        if (origBody == null) {
            return FetchResponse(status, statusText, url, redirected, clonedHeaders, null)
        }
        val branchA = PassThrough()
        val branchB = PassThrough()
        var endedBranches = false
        fun finishBranches() {
            if (!endedBranches) {
                endedBranches = true
                branchA.end()
                branchB.end()
            }
        }
        if (origBody.isEnded) {
            finishBranches()
        } else {
            origBody.onError { err ->
                endedBranches = true
                branchA.destroyStream(err)
                branchB.destroyStream(err)
            }
            origBody.onEnd {
                finishBranches()
            }
            origBody.onData { chunk ->
                branchA.write(chunk)
                branchB.write(chunk)
            }
            if (origBody.isEnded) {
                finishBranches()
            } else {
                origBody.resume()
            }
        }
        lock.withLock { currentBody = branchA }
        return FetchResponse(status, statusText, url, redirected, clonedHeaders, branchB)
    }
}
