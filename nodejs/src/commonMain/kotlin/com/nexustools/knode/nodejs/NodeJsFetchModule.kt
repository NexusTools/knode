@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeFetchHeaders
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.api.KNodeFetchResponse
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop

/**
 * 1:1 lazy wrapper over Node.js built-in `fetch` / `Headers` / `Request` / `Response`.
 */
class NodeJsFetchModule : KNodeFetchModule {
    private var cached: NodeFetchModuleExternal? = null

    private inline fun raw(): NodeFetchModuleExternal =
        cached ?: (loadNodeBuiltinOrNullRaw("node:fetch")?.let { castJsAny<NodeFetchModuleExternal>(it) }
            ?: jsGlobalFetchNamespace()).also { cached = it }

    override fun fetch(url: String, init: KNodeFetchRequestInit): KNodePromise<KNodeFetchResponse> {
        KNodeFetchRequestInit.invalidCacheModeException(init.cache)?.let { err ->
            return KNodePromise.reject(err, NodeJsHelpers.activeEventLoop())
        }
        val opts = newJsObjectAs<NodeFetchRequestInitExternal>().apply {
            method = init.method
            if (init.headers.isNotEmpty()) headers = NodeJsHelpers.toJsStringMap(init.headers)
            init.body?.let { body = kBufferToJsView(it) }
            redirect = init.redirect
            cache = init.cache
        }
        val (jsSig, disp) = NodeJsHelpers.attachAbortSignal(init.signal) {}
        if (jsSig != null) opts.signal = jsSig
        val promise = raw().fetch(url, opts)
        return jsPromiseToKNodeFinally(
            rawPromise = promise,
            onFinally = { disp?.dispose() }
        ) { resp ->
            NativeFetchResponse(castJsAny(resp!!))
        }
    }

    override fun createHeaders(init: Map<String, String>): KNodeFetchHeaders {
        val ctor = raw().Headers
        val jsHeaders = if (init.isEmpty()) jsConstruct0(ctor) else jsConstruct1(ctor, NodeJsHelpers.toJsStringMap(init))
        return NativeFetchHeaders(castJsAny(jsHeaders))
    }

    private class NativeFetchHeaders(private val raw: NodeFetchHeadersExternal) : KNodeFetchHeaders {
        override fun append(name: String, value: String) {
            mapNodeError { raw.append(name, value) }
        }

        override fun delete(name: String) {
            mapNodeError { raw.delete(name) }
        }

        override fun get(name: String): String? =
            mapNodeError { raw.get(name) }

        override fun has(name: String): Boolean =
            mapNodeError { raw.has(name) }

        override fun set(name: String, value: String) {
            mapNodeError { raw.set(name, value) }
        }

        override fun entries(): List<Pair<String, String>> {
            val arr = jsArrayFromIterable(raw.entries()) ?: return emptyList()
            val len = jsArrayLength(arr)
            return List(len) { i ->
                val pair = jsArrayGet(arr, i)!!
                val k = jsAsString(jsArrayGet(pair, 0)) ?: ""
                val v = jsAsString(jsArrayGet(pair, 1)) ?: ""
                k to v
            }
        }

        override fun keys(): List<String> =
            NodeJsHelpers.toKotlinStringList(jsArrayFromIterable(raw.keys()))

        override fun values(): List<String> =
            NodeJsHelpers.toKotlinStringList(jsArrayFromIterable(raw.values()))
    }

    private class NativeFetchResponse(private val raw: NodeFetchResponseExternal) : KNodeFetchResponse {
        private var cachedHeaders: KNodeFetchHeaders? = null
        private var cachedBody: KNodeReadable? = null
        private var bodyResolved = false

        override val status: Int
            get() = jsAsInt(raw.status) ?: 0

        override val statusText: String
            get() = raw.statusText ?: ""

        override val ok: Boolean
            get() = raw.ok

        override val url: String
            get() = raw.url ?: ""

        override val redirected: Boolean
            get() = raw.redirected

        override val headers: KNodeFetchHeaders
            get() = cachedHeaders ?: NativeFetchHeaders(raw.headers).also { cachedHeaders = it }

        override val body: KNodeReadable?
            get() {
                if (!bodyResolved) {
                    bodyResolved = true
                    val rawBody = raw.body
                    if (rawBody != null && !jsIsNullOrUndefined(rawBody)) {
                        val streamMod = loadNodeBuiltin<NodeStreamModuleExternal>("node:stream")
                        cachedBody = NodeJsReadableAdapter(streamMod.Readable.fromWeb(rawBody))
                    }
                }
                return cachedBody
            }

        override val bodyUsed: Boolean
            get() = raw.bodyUsed

        override fun arrayBuffer(): KNodePromise<KNodeBuffer> =
            jsPromiseToKNode(raw.arrayBuffer()) { ab ->
                jsViewToKBuffer(jsNewUint8ArrayView(ab!!))
            }

        override fun bytes(): KNodePromise<KNodeBuffer> =
            if (jsHasFunction(raw, "bytes")) {
                jsPromiseToKNode(raw.bytes()) { NodeJsHelpers.toKNodeBufferAny(it) }
            } else {
                arrayBuffer()
            }

        override fun text(): KNodePromise<String> =
            jsPromiseToKNode(raw.text()) { jsAsString(it) ?: "" }

        override fun clone(): KNodeFetchResponse =
            NativeFetchResponse(mapNodeError { raw.clone() })
    }
}
