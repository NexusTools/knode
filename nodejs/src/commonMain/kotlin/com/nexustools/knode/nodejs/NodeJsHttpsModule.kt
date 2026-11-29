@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeHttpClientRequest
import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.api.KNodeHttpServerResponse
import com.nexustools.knode.api.KNodeHttpsModule
import com.nexustools.knode.model.KNodeHttpsRequestOptions
import com.nexustools.knode.model.KNodeHttpsServerOptions
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:https`.
 */
class NodeJsHttpsModule : KNodeHttpsModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:https")
    }

    override fun createServer(
        options: KNodeHttpsServerOptions,
        requestListener: ((KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit)?
    ): KNodeHttpServer {
        val opts = NodeJsHttpServerAdapter.buildHttpServerOptions(options.http)
        options.tls.key?.let { NodeJsModuleBridge.setProp(opts, "key", NodeJsModuleBridge.toUint8Array(it)) }
        options.tls.cert?.let { NodeJsModuleBridge.setProp(opts, "cert", NodeJsModuleBridge.toUint8Array(it)) }
        if (options.tls.ca.isNotEmpty()) {
            val arr = NodeJsModuleBridge.newArray()
            for (c in options.tls.ca) NodeJsModuleBridge.arrayPush(arr, NodeJsModuleBridge.toUint8Array(c))
            NodeJsModuleBridge.setProp(opts, "ca", arr)
        }
        options.tls.pfx?.let { NodeJsModuleBridge.setProp(opts, "pfx", NodeJsModuleBridge.toUint8Array(it)) }
        options.tls.passphrase?.let { NodeJsModuleBridge.setProp(opts, "passphrase", NodeJsModuleBridge.fromString(it)) }
        NodeJsModuleBridge.setProp(opts, "requestCert", NodeJsModuleBridge.fromBoolean(options.tls.requestCert))
        NodeJsModuleBridge.setProp(opts, "rejectUnauthorized", NodeJsModuleBridge.fromBoolean(options.tls.rejectUnauthorized))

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
        options: KNodeHttpsRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest {
        val opts = buildHttpsRequestOptions(options)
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
        options: KNodeHttpsRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest {
        val opts = buildHttpsRequestOptions(options)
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

    private fun buildHttpsRequestOptions(options: KNodeHttpsRequestOptions): JsAny {
        val opts = NodeJsHttpServerAdapter.buildHttpRequestOptions(options.http)
        options.tls.servername?.let { NodeJsModuleBridge.setProp(opts, "servername", NodeJsModuleBridge.fromString(it)) }
        options.tls.key?.let { NodeJsModuleBridge.setProp(opts, "key", NodeJsModuleBridge.toUint8Array(it)) }
        options.tls.cert?.let { NodeJsModuleBridge.setProp(opts, "cert", NodeJsModuleBridge.toUint8Array(it)) }
        if (options.tls.ca.isNotEmpty()) {
            val arr = NodeJsModuleBridge.newArray()
            for (c in options.tls.ca) NodeJsModuleBridge.arrayPush(arr, NodeJsModuleBridge.toUint8Array(c))
            NodeJsModuleBridge.setProp(opts, "ca", arr)
        }
        NodeJsModuleBridge.setProp(opts, "rejectUnauthorized", NodeJsModuleBridge.fromBoolean(options.tls.rejectUnauthorized))
        return opts
    }
}
