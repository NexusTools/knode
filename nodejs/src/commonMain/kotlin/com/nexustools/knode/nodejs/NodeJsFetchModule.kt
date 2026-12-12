@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeFetchHeaders
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.api.KNodeFetchResponse
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js built-in `fetch` / `Headers` / `Request` / `Response`.
 */
class NodeJsFetchModule : KNodeFetchModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltinOrNull("node:fetch")
            ?: NodeJsModuleBridge.globalFetchNamespace()
    }

    override fun fetch(url: String, init: KNodeFetchRequestInit): KNodePromise<KNodeFetchResponse> {
        KNodeFetchRequestInit.invalidCacheModeException(init.cache)?.let { err ->
            return KNodePromise.reject(err, NodeJsHelpers.activeEventLoop())
        }
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "method", NodeJsModuleBridge.fromString(init.method))
        if (init.headers.isNotEmpty()) {
            NodeJsModuleBridge.setProp(opts, "headers", NodeJsHelpers.toJsStringMap(init.headers))
        }
        init.body?.let {
            NodeJsModuleBridge.setProp(opts, "body", NodeJsModuleBridge.toUint8Array(it))
        }
        NodeJsModuleBridge.setProp(opts, "redirect", NodeJsModuleBridge.fromString(init.redirect))
        NodeJsModuleBridge.setProp(opts, "cache", NodeJsModuleBridge.fromString(init.cache))
        val (jsSig, disp) = NodeJsHelpers.attachAbortSignal(init.signal) {}
        if (jsSig != null) {
            NodeJsModuleBridge.setProp(opts, "signal", jsSig)
        }
        val promise = NodeJsModuleBridge.call2(rawModule, "fetch", NodeJsModuleBridge.fromString(url), opts)!!
        return NodeJsModuleBridge.promiseToKNodeFinally(
            rawPromise = promise,
            onFinally = { disp?.dispose() }
        ) { resp ->
            NativeFetchResponse(resp!!)
        }
    }

    override fun createHeaders(init: Map<String, String>): KNodeFetchHeaders {
        val jsHeaders = NodeJsModuleBridge.construct1(
            rawModule,
            "Headers",
            if (init.isEmpty()) null else NodeJsHelpers.toJsStringMap(init)
        )
        return NativeFetchHeaders(jsHeaders)
    }

    private class NativeFetchHeaders(private val raw: JsAny) : KNodeFetchHeaders {
        override fun append(name: String, value: String) {
            NodeJsModuleBridge.call2(raw, "append", NodeJsModuleBridge.fromString(name), NodeJsModuleBridge.fromString(value))
        }

        override fun delete(name: String) {
            NodeJsModuleBridge.call1(raw, "delete", NodeJsModuleBridge.fromString(name))
        }

        override fun get(name: String): String? =
            NodeJsModuleBridge.asString(NodeJsModuleBridge.call1(raw, "get", NodeJsModuleBridge.fromString(name)))

        override fun has(name: String): Boolean =
            NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.call1(raw, "has", NodeJsModuleBridge.fromString(name))) ?: false

        override fun set(name: String, value: String) {
            NodeJsModuleBridge.call2(raw, "set", NodeJsModuleBridge.fromString(name), NodeJsModuleBridge.fromString(value))
        }

        override fun entries(): List<Pair<String, String>> {
            val g = NodeJsModuleBridge.globalThisObject()
            val arrayCtor = NodeJsModuleBridge.getProp(g, "Array")!!
            val arr = NodeJsModuleBridge.call1(arrayCtor, "from", NodeJsModuleBridge.call0(raw, "entries"))
                ?: return emptyList()
            val len = NodeJsModuleBridge.arrayLength(arr)
            return List(len) { i ->
                val pair = NodeJsModuleBridge.arrayGet(arr, i)!!
                val k = NodeJsModuleBridge.asString(NodeJsModuleBridge.arrayGet(pair, 0)) ?: ""
                val v = NodeJsModuleBridge.asString(NodeJsModuleBridge.arrayGet(pair, 1)) ?: ""
                k to v
            }
        }

        override fun keys(): List<String> {
            val g = NodeJsModuleBridge.globalThisObject()
            val arrayCtor = NodeJsModuleBridge.getProp(g, "Array")!!
            return NodeJsHelpers.toKotlinStringList(
                NodeJsModuleBridge.call1(arrayCtor, "from", NodeJsModuleBridge.call0(raw, "keys"))
            )
        }

        override fun values(): List<String> {
            val g = NodeJsModuleBridge.globalThisObject()
            val arrayCtor = NodeJsModuleBridge.getProp(g, "Array")!!
            return NodeJsHelpers.toKotlinStringList(
                NodeJsModuleBridge.call1(arrayCtor, "from", NodeJsModuleBridge.call0(raw, "values"))
            )
        }
    }

    private class NativeFetchResponse(private val raw: JsAny) : KNodeFetchResponse {
        override val status: Int
            get() = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(raw, "status")) ?: 0

        override val statusText: String
            get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "statusText")) ?: ""

        override val ok: Boolean
            get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(raw, "ok")) ?: false

        override val url: String
            get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "url")) ?: ""

        override val redirected: Boolean
            get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(raw, "redirected")) ?: false

        override val headers: KNodeFetchHeaders by lazy {
            NativeFetchHeaders(NodeJsModuleBridge.getProp(raw, "headers")!!)
        }

        override val body: KNodeReadable? by lazy {
            val rawBody = NodeJsModuleBridge.getProp(raw, "body") ?: return@lazy null
            val streamMod = NodeJsModuleBridge.requireBuiltin("node:stream")
            val readableCls = NodeJsModuleBridge.getProp(streamMod, "Readable")!!
            val nodeStream = NodeJsModuleBridge.call1(readableCls, "fromWeb", rawBody)!!
            NodeJsReadableAdapter(nodeStream)
        }

        override val bodyUsed: Boolean
            get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(raw, "bodyUsed")) ?: false

        override fun arrayBuffer(): KNodePromise<KNodeBuffer> {
            val p = NodeJsModuleBridge.call0(raw, "arrayBuffer")!!
            return NodeJsModuleBridge.promiseToKNode(p) { ab ->
                val g = NodeJsModuleBridge.globalThisObject()
                val u8 = NodeJsModuleBridge.construct1(g, "Uint8Array", ab)
                NodeJsModuleBridge.fromUint8Array(u8)
            }
        }

        override fun bytes(): KNodePromise<KNodeBuffer> {
            if (NodeJsModuleBridge.hasProp(raw, "bytes") || NodeJsModuleBridge.typeOf(NodeJsModuleBridge.getProp(raw, "bytes")) == "function") {
                val p = NodeJsModuleBridge.call0(raw, "bytes")!!
                return NodeJsModuleBridge.promiseToKNode(p) { NodeJsHelpers.toKNodeBufferAny(it) }
            }
            return arrayBuffer()
        }

        override fun text(): KNodePromise<String> {
            val p = NodeJsModuleBridge.call0(raw, "text")!!
            return NodeJsModuleBridge.promiseToKNode(p) { NodeJsModuleBridge.asString(it) ?: "" }
        }

        override fun clone(): KNodeFetchResponse =
            NativeFetchResponse(NodeJsModuleBridge.call0(raw, "clone")!!)
    }
}
