package com.nexustools.knode.fetchcache

import com.nexustools.knode.api.KNodeFetchHeaders
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.api.KNodeFetchResponse
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.fetchcache.internal.FetchCachePlatform
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.modules.fetch.FetchHeaders
import com.nexustools.knode.modules.fetch.KNodeFetch
import com.nexustools.knode.modules.http.KNodeHttp
import com.nexustools.knode.nodejs.KNodeNodeJsRuntime
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.web.KNodeWebRuntime

internal actual object FetchCacheTestBootstrap {
    actual fun ensureRuntimeInstalled() {
        if (FetchCachePlatform.isBrowserHttpCacheManaged) {
            KNodeWebRuntime.install()
        } else {
            KNodeNodeJsRuntime.install()
        }
    }

    actual fun hasWorkingFileSystem(): Boolean = !FetchCachePlatform.isBrowserHttpCacheManaged

    actual fun upstreamFetch(): KNodeFetchModule {
        if (FetchCachePlatform.isBrowserHttpCacheManaged) return KNodeFetch
        // Node.js 22.0.0 lacks process.getBuiltinModule, so NodeJsFetchModule's require("node:fetch") throws.
        // Route loopback HTTP integration calls directly through KNodeHttp.
        return object : KNodeFetchModule {
            override fun createHeaders(init: Map<String, String>): KNodeFetchHeaders = FetchHeaders(init)

            override fun fetch(url: String, init: KNodeFetchRequestInit): KNodePromise<KNodeFetchResponse> {
                val loop = KNodeEventLoop.currentOrNull() ?: KNodeEventLoop.default
                val resolvers = KNodePromise.withResolvers<KNodeFetchResponse>(loop)
                val req = KNodeHttp.request(
                    url,
                    KNodeHttpRequestOptions(method = init.method, headers = init.headers)
                )
                req.onResponse { incoming ->
                    val hdrs = FetchHeaders(incoming.headers)
                    resolvers.resolve(
                        object : KNodeFetchResponse {
                            override val status: Int get() = incoming.statusCode ?: 200
                            override val statusText: String get() = incoming.statusMessage.orEmpty()
                            override val ok: Boolean get() = status in 200..299
                            override val url: String get() = url
                            override val redirected: Boolean get() = false
                            override val headers: KNodeFetchHeaders get() = hdrs
                            override val body: KNodeReadable get() = incoming
                            override var bodyUsed: Boolean = false
                            override fun arrayBuffer(): KNodePromise<KNodeBuffer> = bytes()
                            override fun bytes(): KNodePromise<KNodeBuffer> {
                                bodyUsed = true
                                return incoming.readAll()
                            }
                            override fun text(): KNodePromise<String> = bytes().then { it.toString() }
                            override fun clone(): KNodeFetchResponse =
                                throw KNodeUnsupportedCapabilityException("clone")
                        }
                    )
                }
                req.onError { err -> resolvers.reject(err) }
                req.end()
                return resolvers.promise
            }
        }
    }
}
