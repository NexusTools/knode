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

/**
 * 1:1 lazy wrapper over Node.js `node:http`.
 */
class NodeJsHttpModule : KNodeHttpModule {
    private var cached: NodeHttpExternal? = null

    private inline fun raw(): NodeHttpExternal =
        cached ?: loadNodeBuiltin<NodeHttpExternal>("node:http").also { cached = it }

    override val methods: List<String>
        get() = NodeJsHelpers.toKotlinStringList(raw().METHODS)

    override val statusCodes: Map<Int, String>
        get() {
            val codesObj = raw().STATUS_CODES ?: return emptyMap()
            val out = linkedMapOf<Int, String>()
            for (k in jsObjectKeys(codesObj)) {
                val code = k.toIntOrNull() ?: continue
                val msg = jsAsString(jsGetProp(codesObj, k)) ?: continue
                out[code] = msg
            }
            return out
        }

    override fun createServer(
        options: KNodeHttpServerOptions,
        requestListener: ((KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit)?
    ): KNodeHttpServer {
        val opts = NodeJsHttpServerAdapter.buildHttpServerOptions(options)
        val rawServer = mapNodeError {
            if (requestListener != null) {
                raw().createServer(
                    opts,
                    jsFn2 { req, res ->
                        requestListener(
                            NodeJsHttpIncomingMessageAdapter(castJsAny(req!!)),
                            NodeJsHttpServerResponseAdapter(castJsAny(res!!))
                        )
                    }
                )
            } else {
                raw().createServer(opts)
            }
        }
        return NodeJsHttpServerAdapter(rawServer)
    }

    override fun request(
        url: String,
        options: KNodeHttpRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest = NodeJsHttpClientRequestAdapter(
        httpRequestFast(
            raw(),
            isGet = false,
            url = url,
            options = options,
            callback = callback?.let { cb -> jsFn1 { res -> cb(NodeJsHttpIncomingMessageAdapter(castJsAny(res!!))) } }
        )
    )

    override fun get(
        url: String,
        options: KNodeHttpRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest = NodeJsHttpClientRequestAdapter(
        httpRequestFast(
            raw(),
            isGet = true,
            url = url,
            options = options,
            callback = callback?.let { cb -> jsFn1 { res -> cb(NodeJsHttpIncomingMessageAdapter(castJsAny(res!!))) } }
        )
    )
}
