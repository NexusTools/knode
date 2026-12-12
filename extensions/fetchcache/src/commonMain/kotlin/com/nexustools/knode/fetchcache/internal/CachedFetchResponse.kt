package com.nexustools.knode.fetchcache.internal

import com.nexustools.knode.api.KNodeFetchHeaders
import com.nexustools.knode.api.KNodeFetchResponse
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.fetchcache.FetchCacheResponseInfo
import com.nexustools.knode.fetchcache.FetchCacheStatus
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.modules.fetch.FetchHeaders
import com.nexustools.knode.modules.stream.Readable
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock

internal class CachedFetchResponse private constructor(
    override val status: Int,
    override val statusText: String,
    override val url: String,
    override val redirected: Boolean,
    override val headers: KNodeFetchHeaders,
    private val delegate: KNodeFetchResponse?,
    initialBody: KNodeReadable?,
    override val cacheStatus: FetchCacheStatus,
    override val storedAtMs: Long?,
    override val ageSeconds: Long
) : KNodeFetchResponse, FetchCacheResponseInfo {
    private val lock = KNodePlatformLock()
    private var currentBody: KNodeReadable? = initialBody
    private var usedFlag = false

    constructor(
        status: Int,
        statusText: String,
        url: String,
        redirected: Boolean,
        headers: KNodeFetchHeaders,
        body: KNodeReadable?,
        cacheStatus: FetchCacheStatus,
        storedAtMs: Long?,
        ageSeconds: Long
    ) : this(
        status = status,
        statusText = statusText,
        url = url,
        redirected = redirected,
        headers = headers,
        delegate = null,
        initialBody = body,
        cacheStatus = cacheStatus,
        storedAtMs = storedAtMs,
        ageSeconds = ageSeconds
    )

    override val ok: Boolean
        get() = delegate?.ok ?: (status in 200..299)

    override val body: KNodeReadable?
        get() = delegate?.body ?: lock.withLock { currentBody }

    override val bodyUsed: Boolean
        get() = delegate?.bodyUsed ?: lock.withLock { usedFlag }

    override fun arrayBuffer(): KNodePromise<KNodeBuffer> =
        delegate?.arrayBuffer() ?: bytes()

    override fun bytes(): KNodePromise<KNodeBuffer> {
        if (delegate != null) return delegate.bytes()
        val (alreadyUsed, streamToRead) = lock.withLock {
            if (usedFlag) {
                true to null
            } else {
                usedFlag = true
                false to currentBody
            }
        }
        val loop = KNodeEventLoop.currentOrNull() ?: KNodeEventLoop.default
        if (alreadyUsed) {
            return KNodePromise.reject(KNodeException("Response body has already been used", code = "ERR_BODY_USED"), loop)
        }
        val bodyStream = streamToRead ?: return KNodePromise.resolve(KNodeBuffer.EMPTY, loop)
        return bodyStream.readAll()
    }

    override fun text(): KNodePromise<String> =
        delegate?.text() ?: bytes().then { buf -> buf.toString() }

    override fun clone(): KNodeFetchResponse {
        if (delegate != null) {
            return wrap(delegate.clone(), cacheStatus, storedAtMs, ageSeconds)
        }
        val (origBody, alreadyUsed) = lock.withLock { currentBody to usedFlag }
        if (alreadyUsed) {
            throw KNodeException("Cannot clone a Response whose body has already been used", code = "ERR_BODY_USED")
        }
        val clonedHeaders = FetchHeaders().apply {
            for ((k, v) in headers.entries()) set(k, v)
        }
        if (origBody == null) {
            return CachedFetchResponse(
                status = status,
                statusText = statusText,
                url = url,
                redirected = redirected,
                headers = clonedHeaders,
                body = null,
                cacheStatus = cacheStatus,
                storedAtMs = storedAtMs,
                ageSeconds = ageSeconds
            )
        }
        val branchA = Readable()
        val branchB = Readable()
        var endedBranches = false
        fun finishBranches() {
            if (!endedBranches) {
                endedBranches = true
                branchA.push(null)
                branchB.push(null)
            }
        }
        if (origBody.isEnded) {
            finishBranches()
        } else {
            origBody.onError { err ->
                endedBranches = true
                branchA.destroy(err)
                branchB.destroy(err)
            }
            origBody.onEnd {
                finishBranches()
            }
            origBody.onData { chunk ->
                branchA.push(chunk)
                branchB.push(chunk)
            }
            if (origBody.isEnded) {
                finishBranches()
            } else {
                origBody.resume()
            }
        }
        lock.withLock { currentBody = branchA }
        return CachedFetchResponse(
            status = status,
            statusText = statusText,
            url = url,
            redirected = redirected,
            headers = clonedHeaders,
            body = branchB,
            cacheStatus = cacheStatus,
            storedAtMs = storedAtMs,
            ageSeconds = ageSeconds
        )
    }

    companion object {
        fun wrap(
            response: KNodeFetchResponse,
            cacheStatus: FetchCacheStatus,
            storedAtMs: Long? = null,
            ageSeconds: Long = 0L
        ): CachedFetchResponse = CachedFetchResponse(
            status = response.status,
            statusText = response.statusText,
            url = response.url,
            redirected = response.redirected,
            headers = response.headers,
            delegate = response,
            initialBody = null,
            cacheStatus = cacheStatus,
            storedAtMs = storedAtMs,
            ageSeconds = ageSeconds
        )
    }
}
