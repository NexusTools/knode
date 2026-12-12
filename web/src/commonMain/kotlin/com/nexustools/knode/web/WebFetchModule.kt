@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.api.KNodeFetchHeaders
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.api.KNodeFetchResponse
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 Web `globalThis.fetch` / `Request` / `Response` / `Headers` implementation for `node:fetch`.
 */
class WebFetchModule : KNodeFetchModule {
    override fun fetch(url: String, init: KNodeFetchRequestInit): KNodePromise<KNodeFetchResponse> {
        KNodeFetchRequestInit.invalidCacheModeException(init.cache)?.let { err ->
            return KNodePromise.reject(err, WebHelpers.activeEventLoop())
        }
        return WebPlatformBridge.webFetch(
            url = url,
            method = init.method,
            headers = init.headers,
            body = init.body,
            redirect = init.redirect,
            signal = init.signal,
            cache = init.cache
        ).then { rawResp -> BrowserFetchResponse(rawResp) }
    }

    override fun createHeaders(init: Map<String, String>): KNodeFetchHeaders =
        BrowserFetchHeaders(WebPlatformBridge.createHeaders(init))

    internal class BrowserFetchHeaders(private val raw: JsAny) : KNodeFetchHeaders {
        override fun append(name: String, value: String) {
            WebPlatformBridge.call2(raw, "append", WebPlatformBridge.fromString(name), WebPlatformBridge.fromString(value))
        }

        override fun delete(name: String) {
            WebPlatformBridge.call1(raw, "delete", WebPlatformBridge.fromString(name))
        }

        override fun get(name: String): String? =
            WebPlatformBridge.asString(WebPlatformBridge.call1(raw, "get", WebPlatformBridge.fromString(name)))

        override fun has(name: String): Boolean =
            WebPlatformBridge.asBoolean(WebPlatformBridge.call1(raw, "has", WebPlatformBridge.fromString(name))) ?: false

        override fun set(name: String, value: String) {
            WebPlatformBridge.call2(raw, "set", WebPlatformBridge.fromString(name), WebPlatformBridge.fromString(value))
        }

        override fun entries(): List<Pair<String, String>> {
            val g = WebPlatformBridge.globalThisObject()
            val arrayCtor = WebPlatformBridge.getProp(g, "Array")!!
            val arr = WebPlatformBridge.call1(arrayCtor, "from", WebPlatformBridge.call0(raw, "entries"))
                ?: return emptyList()
            val len = WebPlatformBridge.arrayLength(arr)
            return List(len) { i ->
                val pair = WebPlatformBridge.arrayGet(arr, i)!!
                val k = WebPlatformBridge.asString(WebPlatformBridge.arrayGet(pair, 0)) ?: ""
                val v = WebPlatformBridge.asString(WebPlatformBridge.arrayGet(pair, 1)) ?: ""
                k to v
            }
        }

        override fun keys(): List<String> {
            val g = WebPlatformBridge.globalThisObject()
            val arrayCtor = WebPlatformBridge.getProp(g, "Array")!!
            return WebHelpers.toKotlinStringList(
                WebPlatformBridge.call1(arrayCtor, "from", WebPlatformBridge.call0(raw, "keys"))
            )
        }

        override fun values(): List<String> {
            val g = WebPlatformBridge.globalThisObject()
            val arrayCtor = WebPlatformBridge.getProp(g, "Array")!!
            return WebHelpers.toKotlinStringList(
                WebPlatformBridge.call1(arrayCtor, "from", WebPlatformBridge.call0(raw, "values"))
            )
        }
    }

    internal class BrowserFetchResponse(private val raw: JsAny) : KNodeFetchResponse {
        override val status: Int
            get() = WebPlatformBridge.asInt(WebPlatformBridge.getProp(raw, "status")) ?: 0

        override val statusText: String
            get() = WebPlatformBridge.asString(WebPlatformBridge.getProp(raw, "statusText")) ?: ""

        override val ok: Boolean
            get() = WebPlatformBridge.asBoolean(WebPlatformBridge.getProp(raw, "ok")) ?: false

        override val url: String
            get() = WebPlatformBridge.asString(WebPlatformBridge.getProp(raw, "url")) ?: ""

        override val redirected: Boolean
            get() = WebPlatformBridge.asBoolean(WebPlatformBridge.getProp(raw, "redirected")) ?: false

        override val headers: KNodeFetchHeaders by lazy {
            BrowserFetchHeaders(WebPlatformBridge.getProp(raw, "headers")!!)
        }

        override val body: KNodeReadable? by lazy {
            val rawBody = WebPlatformBridge.getProp(raw, "body") ?: return@lazy null
            WebReadableStreamAdapter(rawBody)
        }

        override val bodyUsed: Boolean
            get() = WebPlatformBridge.asBoolean(WebPlatformBridge.getProp(raw, "bodyUsed")) ?: false

        override fun arrayBuffer(): KNodePromise<KNodeBuffer> {
            val p = WebPlatformBridge.call0(raw, "arrayBuffer")!!
            return WebPlatformBridge.promiseToKNode(p, syscall = "arrayBuffer") { ab ->
                WebPlatformBridge.arrayBufferToKNodeBuffer(ab!!)
            }
        }

        override fun bytes(): KNodePromise<KNodeBuffer> {
            if (WebPlatformBridge.typeOf(WebPlatformBridge.getProp(raw, "bytes")) == "function") {
                val p = WebPlatformBridge.call0(raw, "bytes")!!
                return WebPlatformBridge.promiseToKNode(p, syscall = "bytes") { u8 ->
                    WebPlatformBridge.fromUint8Array(u8!!)
                }
            }
            return arrayBuffer()
        }

        override fun text(): KNodePromise<String> {
            val p = WebPlatformBridge.call0(raw, "text")!!
            return WebPlatformBridge.promiseToKNode(p, syscall = "text") { WebPlatformBridge.asString(it) ?: "" }
        }

        override fun clone(): KNodeFetchResponse =
            BrowserFetchResponse(WebPlatformBridge.call0(raw, "clone")!!)
    }
}
