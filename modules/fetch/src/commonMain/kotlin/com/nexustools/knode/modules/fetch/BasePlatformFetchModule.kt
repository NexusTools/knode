package com.nexustools.knode.modules.fetch

import com.nexustools.knode.api.KNodeFetchHeaders
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.api.KNodeFetchResponse
import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.model.KNodeHttpsRequestOptions
import com.nexustools.knode.modules.http.KNodeHttp
import com.nexustools.knode.modules.https.KNodeHttps
import com.nexustools.knode.modules.zlib.KNodeZlib
import com.nexustools.knode.promise.KNodePromise

internal class BasePlatformFetchModule : KNodeFetchModule {
    override fun createHeaders(init: Map<String, String>): KNodeFetchHeaders = FetchHeaders(init)

    override fun fetch(url: String, init: KNodeFetchRequestInit): KNodePromise<KNodeFetchResponse> {
        val loop = KNodeEventLoop.current()
        KNodeFetchRequestInit.invalidCacheModeException(init.cache)?.let { err ->
            return KNodePromise.reject(err, loop)
        }
        if (init.cache == KNodeFetchRequestInit.CACHE_ONLY_IF_CACHED) {
            return KNodePromise.reject(
                KNodeException(
                    message = "Fetch request with cache='only-if-cached' cannot hit network without an HTTP cache",
                    code = "ERR_FETCH_ONLY_IF_CACHED"
                ),
                loop
            )
        }
        return executeFetch(
            currentUrl = url,
            method = init.method.uppercase(),
            headers = init.headers,
            body = init.body,
            redirectMode = init.redirect.lowercase(),
            redirected = false,
            redirectsRemaining = 20,
            initSignal = init.signal
        )
    }

    private fun executeFetch(
        currentUrl: String,
        method: String,
        headers: Map<String, String>,
        body: KNodeBuffer?,
        redirectMode: String,
        redirected: Boolean,
        redirectsRemaining: Int,
        initSignal: com.nexustools.knode.events.KNodeAbortSignal?
    ): KNodePromise<KNodeFetchResponse> {
        val loop = KNodeEventLoop.current()
        if (initSignal?.aborted == true) {
            val reason = initSignal.reason ?: KNodeException("The operation was aborted", code = "ABORT_ERR")
            return KNodePromise.reject(reason, loop)
        }
        val parsed = try {
            FetchUrlResolver.parse(currentUrl)
        } catch (err: Throwable) {
            return KNodePromise.reject(err, loop)
        }
        val reqHeaders = LinkedHashMap<String, String>()
        for ((k, v) in headers) reqHeaders[k] = v
        val lowerKeys = reqHeaders.keys.map { it.lowercase() }.toSet()
        if ("accept-encoding" !in lowerKeys) {
            reqHeaders["Accept-Encoding"] = "gzip, deflate"
        }
        if ("accept" !in lowerKeys) {
            reqHeaders["Accept"] = "*/*"
        }
        if ("user-agent" !in lowerKeys) {
            reqHeaders["User-Agent"] = "knode-fetch/1.0"
        }
        if (body != null && "content-length" !in lowerKeys && "transfer-encoding" !in lowerKeys) {
            reqHeaders["Content-Length"] = body.length.toString()
        }

        val resolvers = KNodePromise.withResolvers<KNodeFetchResponse>(loop)
        var settled = false
        val httpOpts = KNodeHttpRequestOptions(
            method = method,
            headers = reqHeaders,
            signal = initSignal
        )
        val req = if (parsed.scheme == "https") {
            KNodeHttps.request(currentUrl, KNodeHttpsRequestOptions(http = httpOpts))
        } else {
            KNodeHttp.request(currentUrl, httpOpts)
        }

        req.onResponse { incoming ->
            if (settled) return@onResponse
            val code = incoming.statusCode ?: 200
            val location = incoming.headers["location"]
            val isRedirect = code in setOf(301, 302, 303, 307, 308) && location != null
            if (isRedirect) {
                if (redirectMode == "error") {
                    settled = true
                    req.abort()
                    resolvers.reject(KNodeException("Fetch redirect rejected for status $code", code = "ERR_FETCH_REDIRECT"))
                    return@onResponse
                }
                if (redirectMode == "follow") {
                    if (redirectsRemaining <= 0) {
                        settled = true
                        req.abort()
                        resolvers.reject(KNodeException("Maximum redirect depth exceeded", code = "ERR_FETCH_TOO_MANY_REDIRECTS"))
                        return@onResponse
                    }
                    settled = true
                    incoming.resume()
                    val nextUrl = FetchUrlResolver.resolveRedirect(currentUrl, location)
                    val nextMethod = if ((code == 301 || code == 302 || code == 303) && method == "POST") "GET" else method
                    val nextBody = if (nextMethod == "GET" || nextMethod == "HEAD") null else body
                    executeFetch(
                        currentUrl = nextUrl,
                        method = nextMethod,
                        headers = headers,
                        body = nextBody,
                        redirectMode = redirectMode,
                        redirected = true,
                        redirectsRemaining = redirectsRemaining - 1,
                        initSignal = initSignal
                    ).then(
                        onFulfilled = { r -> resolvers.resolve(r) },
                        onRejected = { err -> resolvers.reject(err) }
                    )
                    return@onResponse
                }
            }

            settled = true
            val respHeaders = FetchHeaders(incoming.headers)
            val decodedBody = wrapContentEncoding(incoming, incoming.headers["content-encoding"], method)
            resolvers.resolve(
                FetchResponse(
                    status = code,
                    statusText = incoming.statusMessage ?: "",
                    url = currentUrl,
                    redirected = redirected,
                    headers = respHeaders,
                    initialBody = decodedBody
                )
            )
        }
        req.onError { err ->
            if (!settled) {
                settled = true
                resolvers.reject(err)
            }
        }

        val endPromise = if (body != null && body.length > 0 && method != "GET" && method != "HEAD") {
            req.end(body)
        } else {
            req.end()
        }
        endPromise.then(onFulfilled = {}, onRejected = {})
        return resolvers.promise
    }

    private fun wrapContentEncoding(
        incoming: KNodeHttpIncomingMessage,
        contentEncoding: String?,
        method: String
    ): KNodeReadable? {
        if (method == "HEAD") return null
        val enc = contentEncoding?.trim()?.lowercase()
        val transform = when (enc) {
            "gzip", "x-gzip" -> KNodeZlib.createGunzip()
            "deflate" -> KNodeZlib.createInflate()
            else -> null
        } ?: return incoming
        incoming.pipe(transform, endDestination = true).catchError { err ->
            transform.dispose()
            0L
        }
        return transform
    }
}
