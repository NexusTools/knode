package com.nexustools.knode.modules.fetch

import com.nexustools.knode.api.KNodeFetchHeaders
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.api.KNodeFetchResponse
import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.model.KNodeHttpsRequestOptions
import com.nexustools.knode.modules.http.KNodeHttp
import com.nexustools.knode.modules.https.KNodeHttps
import com.nexustools.knode.modules.zlib.KNodeZlib
import com.nexustools.knode.promise.KNodePromise

/**
 * Built-in `node:fetch` module backed by [KNodeHttp], [KNodeHttps], and [KNodeZlib].
 */
actual object KNodeFetch : KNodeFetchModule {
    private val brotliSupported: Boolean by lazy {
        try {
            KNodeZlib.createBrotliDecompress().dispose()
            true
        } catch (_: KNodeUnsupportedCapabilityException) {
            false
        }
    }

    internal actual fun isNativeBackend(): Boolean = true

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
        initSignal: KNodeAbortSignal?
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
            reqHeaders["Accept-Encoding"] = if (brotliSupported) "gzip, deflate, br, zstd" else "gzip, deflate, zstd"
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
                    val nextMethod = when (code) {
                        303 -> if (method == "GET" || method == "HEAD") method else "GET"
                        301, 302 -> if (method == "POST") "GET" else method
                        else -> method
                    }
                    val nextBody = if (nextMethod == "GET" || nextMethod == "HEAD") null else body
                    val sameOrigin = isSameOrigin(currentUrl, nextUrl)
                    val methodChanged = nextMethod != method
                    val nextHeaders = LinkedHashMap<String, String>()
                    for ((k, v) in headers) {
                        val lower = k.lowercase()
                        if (!sameOrigin && (lower == "authorization" || lower == "cookie" || lower == "proxy-authorization")) {
                            continue
                        }
                        if (methodChanged && (lower == "content-length" || lower == "content-type" ||
                                lower == "content-encoding" || lower == "content-language" || lower == "content-location")
                        ) {
                            continue
                        }
                        nextHeaders[k] = v
                    }
                    executeFetch(
                        currentUrl = nextUrl,
                        method = nextMethod,
                        headers = nextHeaders,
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
            val decodedBody = try {
                wrapContentEncoding(incoming, incoming.headers["content-encoding"], method)
            } catch (err: Throwable) {
                incoming.resume()
                resolvers.reject(err)
                return@onResponse
            }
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
            "br" -> KNodeZlib.createBrotliDecompress()
            "zstd" -> KNodeZlib.createZstdDecompress()
            else -> null
        } ?: return incoming
        incoming.pipe(transform, endDestination = true).catchError { err ->
            transform.fail(err)
            0L
        }
        return transform
    }

    private fun isSameOrigin(urlA: String, urlB: String): Boolean {
        val a = FetchUrlResolver.parse(urlA)
        val b = FetchUrlResolver.parse(urlB)
        if (a.scheme != b.scheme) return false
        val (hostA, portA) = splitHostAndPort(a.authority, a.scheme)
        val (hostB, portB) = splitHostAndPort(b.authority, b.scheme)
        return hostA == hostB && portA == portB
    }

    private fun splitHostAndPort(authority: String, scheme: String): Pair<String, Int> {
        val defaultPort = if (scheme == "https") 443 else 80
        val withoutUserInfo = authority.substringAfterLast('@')
        if (withoutUserInfo.startsWith("[")) {
            val closeIdx = withoutUserInfo.indexOf(']')
            if (closeIdx > 0) {
                val host = withoutUserInfo.substring(0, closeIdx + 1).lowercase()
                val rest = withoutUserInfo.substring(closeIdx + 1)
                val port = if (rest.startsWith(":")) rest.substring(1).toIntOrNull() ?: defaultPort else defaultPort
                return host to port
            }
        }
        val colonIdx = withoutUserInfo.lastIndexOf(':')
        return if (colonIdx > 0) {
            val host = withoutUserInfo.substring(0, colonIdx).lowercase()
            val port = withoutUserInfo.substring(colonIdx + 1).toIntOrNull() ?: defaultPort
            host to port
        } else {
            withoutUserInfo.lowercase() to defaultPort
        }
    }
}
