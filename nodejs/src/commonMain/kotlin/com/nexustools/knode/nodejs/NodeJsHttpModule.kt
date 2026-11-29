@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeHttpClientRequest
import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.api.KNodeHttpModule
import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.api.KNodeHttpServerResponse
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.model.KNodeHttpServerOptions
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:http`.
 */
class NodeJsHttpModule : KNodeHttpModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:http")
    }

    override val methods: List<String>
        get() = NodeJsHelpers.toKotlinStringList(NodeJsModuleBridge.getProp(rawModule, "METHODS"))

    override val statusCodes: Map<Int, String>
        get() {
            val raw = NodeJsModuleBridge.getProp(rawModule, "STATUS_CODES") ?: return emptyMap()
            val out = linkedMapOf<Int, String>()
            for (k in NodeJsModuleBridge.objectKeys(raw)) {
                val code = k.toIntOrNull() ?: continue
                val msg = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, k)) ?: continue
                out[code] = msg
            }
            return out
        }

    override fun createServer(
        options: KNodeHttpServerOptions,
        requestListener: ((KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit)?
    ): KNodeHttpServer {
        val opts = NodeJsHttpServerAdapter.buildHttpServerOptions(options)
        val rawServer = if (requestListener != null) {
            NodeJsModuleBridge.call2(
                rawModule,
                "createServer",
                opts,
                NodeJsModuleBridge.fn2 { req, res ->
                    requestListener(
                        NodeJsHttpIncomingMessageAdapter(req!!),
                        NodeJsHttpServerResponseAdapter(res!!)
                    )
                }
            )!!
        } else {
            NodeJsModuleBridge.call1(rawModule, "createServer", opts)!!
        }
        return NodeJsHttpServerAdapter(rawServer)
    }

    override fun request(
        url: String,
        options: KNodeHttpRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest {
        val opts = NodeJsHttpServerAdapter.buildHttpRequestOptions(options)
        val rawReq = if (callback != null) {
            NodeJsModuleBridge.call3(
                rawModule,
                "request",
                NodeJsModuleBridge.fromString(url),
                opts,
                NodeJsModuleBridge.fn1 { res -> callback(NodeJsHttpIncomingMessageAdapter(res!!)) }
            )!!
        } else {
            NodeJsModuleBridge.call2(rawModule, "request", NodeJsModuleBridge.fromString(url), opts)!!
        }
        return NodeJsHttpClientRequestAdapter(rawReq)
    }

    override fun get(
        url: String,
        options: KNodeHttpRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest {
        val opts = NodeJsHttpServerAdapter.buildHttpRequestOptions(options)
        val rawReq = if (callback != null) {
            NodeJsModuleBridge.call3(
                rawModule,
                "get",
                NodeJsModuleBridge.fromString(url),
                opts,
                NodeJsModuleBridge.fn1 { res -> callback(NodeJsHttpIncomingMessageAdapter(res!!)) }
            )!!
        } else {
            NodeJsModuleBridge.call2(rawModule, "get", NodeJsModuleBridge.fromString(url), opts)!!
        }
        return NodeJsHttpClientRequestAdapter(rawReq)
    }
}
