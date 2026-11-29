@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeInspectorModule
import com.nexustools.knode.api.KNodeInspectorSession
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:inspector`.
 */
class NodeJsInspectorModule : KNodeInspectorModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:inspector")
    }

    override fun open(port: Int, host: String, wait: Boolean) {
        NodeJsModuleBridge.call3(
            rawModule,
            "open",
            NodeJsModuleBridge.fromInt(port),
            NodeJsModuleBridge.fromString(host),
            NodeJsModuleBridge.fromBoolean(wait)
        )
    }

    override fun close() {
        NodeJsModuleBridge.call0(rawModule, "close")
    }

    override fun url(): String? =
        NodeJsModuleBridge.asString(NodeJsModuleBridge.call0(rawModule, "url"))

    override fun waitForDebugger() {
        NodeJsModuleBridge.call0(rawModule, "waitForDebugger")
    }

    override fun createSession(): KNodeInspectorSession {
        val raw = NodeJsModuleBridge.construct0(rawModule, "Session")
        return NativeInspectorSession(raw)
    }

    private class NativeInspectorSession(private val raw: JsAny) : KNodeInspectorSession {
        override var isDisposed: Boolean = false

        override fun connect() {
            NodeJsModuleBridge.call0(raw, "connect")
        }

        override fun disconnect() {
            if (!isDisposed) {
                isDisposed = true
                NodeJsModuleBridge.call0(raw, "disconnect")
            }
        }

        override fun post(method: String, paramsJson: String?): KNodePromise<String?> {
            val g = NodeJsModuleBridge.globalThisObject()
            val jsonObj = NodeJsModuleBridge.getProp(g, "JSON")!!
            val paramsJs = if (paramsJson != null) {
                NodeJsModuleBridge.call1(jsonObj, "parse", NodeJsModuleBridge.fromString(paramsJson))
            } else {
                null
            }
            return NodeJsModuleBridge.callbackPromise(
                invoke = { cb ->
                    if (paramsJs != null) {
                        NodeJsModuleBridge.call3(raw, "post", NodeJsModuleBridge.fromString(method), paramsJs, cb)
                    } else {
                        NodeJsModuleBridge.call2(raw, "post", NodeJsModuleBridge.fromString(method), cb)
                    }
                },
                mapper = { result ->
                    if (result == null || NodeJsModuleBridge.isNullOrUndefined(result)) {
                        null
                    } else {
                        NodeJsModuleBridge.asString(NodeJsModuleBridge.call1(jsonObj, "stringify", result))
                    }
                }
            )
        }

        override fun onNotification(listener: (method: String, paramsJson: String?) -> Unit): KNodeDisposable {
            val g = NodeJsModuleBridge.globalThisObject()
            val jsonObj = NodeJsModuleBridge.getProp(g, "JSON")!!
            val fn = NodeJsModuleBridge.fn1 { msg ->
                val m = msg ?: return@fn1
                val method = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(m, "method")) ?: ""
                val params = NodeJsModuleBridge.getProp(m, "params")
                val paramsJson = if (params == null || NodeJsModuleBridge.isNullOrUndefined(params)) {
                    null
                } else {
                    NodeJsModuleBridge.asString(NodeJsModuleBridge.call1(jsonObj, "stringify", params))
                }
                listener(method, paramsJson)
            }
            return NodeJsHelpers.emitterListenerDisposable(raw, "inspectorNotification", fn)
        }

        override fun dispose() {
            disconnect()
        }
    }
}
