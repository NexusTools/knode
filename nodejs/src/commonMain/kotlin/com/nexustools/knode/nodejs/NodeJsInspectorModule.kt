@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeInspectorModule
import com.nexustools.knode.api.KNodeInspectorSession
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop

/**
 * 1:1 lazy wrapper over Node.js `node:inspector`.
 */
class NodeJsInspectorModule : KNodeInspectorModule {
    private var cached: NodeInspectorExternal? = null

    private inline fun raw(): NodeInspectorExternal =
        cached ?: loadNodeBuiltin<NodeInspectorExternal>("node:inspector").also { cached = it }

    override fun open(port: Int, host: String, wait: Boolean) {
        mapNodeError { raw().open(port, host, wait) }
    }

    override fun close() {
        raw().close()
    }

    override fun url(): String? = raw().url()

    override fun waitForDebugger() {
        raw().waitForDebugger()
    }

    override fun createSession(): KNodeInspectorSession =
        NativeInspectorSession(castJsAny(jsConstruct0(raw().Session)))

    private class NativeInspectorSession(private val raw: NodeInspectorSessionExternal) : KNodeInspectorSession {
        override var isDisposed: Boolean = false

        override fun connect() {
            mapNodeError { raw.connect() }
        }

        override fun disconnect() {
            if (!isDisposed) {
                isDisposed = true
                raw.disconnect()
            }
        }

        override fun post(method: String, paramsJson: String?): KNodePromise<String?> {
            val paramsJs = if (paramsJson != null) jsJsonParse(paramsJson) else null
            return jsCallbackPromise(
                invoke = { cb ->
                    if (paramsJs != null) raw.post(method, paramsJs, cb) else raw.post(method, cb)
                },
                mapper = { result ->
                    if (result == null || jsIsNullOrUndefined(result)) null else jsJsonStringify(result)
                }
            )
        }

        override fun onNotification(listener: (method: String, paramsJson: String?) -> Unit): KNodeDisposable {
            val fn = jsFn1 { msg ->
                val m = msg ?: return@jsFn1
                val notif = castJsAny<NodeInspectorNotificationExternal>(m)
                val params = notif.params
                val paramsJson = if (params == null || jsIsNullOrUndefined(params)) null else jsJsonStringify(params)
                listener(notif.method ?: "", paramsJson)
            }
            return NodeJsHelpers.emitterListenerDisposable(raw, "inspectorNotification", fn)
        }

        override fun dispose() {
            disconnect()
        }
    }
}
