@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeHttpClientRequest
import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.api.KNodeHttpServerResponse
import com.nexustools.knode.api.KNodeHttpsModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.model.KNodeHttpsRequestOptions
import com.nexustools.knode.model.KNodeHttpsServerOptions
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:https`.
 */
class NodeJsHttpsModule : KNodeHttpsModule {
    private var cached: NodeHttpExternal? = null

    private inline fun raw(): NodeHttpExternal =
        cached ?: loadNodeBuiltin<NodeHttpExternal>("node:https").also { cached = it }

    override fun createServer(
        options: KNodeHttpsServerOptions,
        requestListener: ((KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit)?
    ): KNodeHttpServer {
        val opts = NodeJsHttpServerAdapter.buildHttpServerOptions(options.http)
        options.tls.key?.let { opts.key = kBufferToJsView(it) }
        options.tls.cert?.let { opts.cert = kBufferToJsView(it) }
        if (options.tls.ca.isNotEmpty()) opts.ca = toJsBufferArray(options.tls.ca)
        options.tls.pfx?.let { opts.pfx = kBufferToJsView(it) }
        options.tls.passphrase?.let { opts.passphrase = it }
        opts.requestCert = options.tls.requestCert
        opts.rejectUnauthorized = options.tls.rejectUnauthorized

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
        options: KNodeHttpsRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest {
        val opts = buildHttpsRequestOptions(options)
        val rawReq = mapNodeError {
            if (callback != null) {
                raw().request(url, opts, jsFn1 { res -> callback(NodeJsHttpIncomingMessageAdapter(castJsAny(res!!))) })
            } else {
                raw().request(url, opts)
            }
        }
        return NodeJsHttpClientRequestAdapter(rawReq)
    }

    override fun get(
        url: String,
        options: KNodeHttpsRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest {
        val opts = buildHttpsRequestOptions(options)
        val rawReq = mapNodeError {
            if (callback != null) {
                raw().get(url, opts, jsFn1 { res -> callback(NodeJsHttpIncomingMessageAdapter(castJsAny(res!!))) })
            } else {
                raw().get(url, opts)
            }
        }
        return NodeJsHttpClientRequestAdapter(rawReq)
    }

    private fun buildHttpsRequestOptions(options: KNodeHttpsRequestOptions): NodeHttpRequestOptionsExternal {
        val opts = NodeJsHttpServerAdapter.buildHttpRequestOptions(options.http)
        options.tls.servername?.let { opts.servername = it }
        options.tls.key?.let { opts.key = kBufferToJsView(it) }
        options.tls.cert?.let { opts.cert = kBufferToJsView(it) }
        if (options.tls.ca.isNotEmpty()) opts.ca = toJsBufferArray(options.tls.ca)
        opts.rejectUnauthorized = options.tls.rejectUnauthorized
        return opts
    }

    private fun toJsBufferArray(list: List<KNodeBuffer>): JsAny {
        val arr = newJsArray()
        for (c in list) jsArrayPush(arr, kBufferToJsView(c))
        return arr
    }
}
