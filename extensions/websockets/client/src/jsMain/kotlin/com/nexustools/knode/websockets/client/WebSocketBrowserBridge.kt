package com.nexustools.knode.websockets.client

import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.websockets.common.WsException
import org.khronos.webgl.ArrayBuffer
import org.khronos.webgl.Uint8Array

internal actual object WebSocketBrowserBridge {
    actual fun shouldUseBrowserWebSocket(): Boolean {
        if (KNodeModuleRegistry.isRegistered(KNodeModuleId.NET)) {
            return false
        }
        return js("typeof globalThis !== 'undefined' && typeof globalThis.WebSocket === 'function'") as Boolean
    }

    actual fun openBrowserWebSocket(
        url: String,
        protocols: List<String>,
        onOpen: (protocol: String?, extensions: String?) -> Unit,
        onText: (String) -> Unit,
        onBinary: (ByteArray) -> Unit,
        onClose: (code: Int, reason: String, wasClean: Boolean) -> Unit,
        onError: (Throwable) -> Unit
    ): WsBrowserSocketHandle {
        val hasWs = js("typeof globalThis !== 'undefined' && typeof globalThis.WebSocket === 'function'") as Boolean
        if (!hasWs) {
            throw WsException(
                message = "No global WebSocket API found and node:net is not registered (install KNodeNodeJsRuntime or run in a browser)",
                code = "ERR_WS_UNAVAILABLE"
            )
        }

        val ctor: dynamic = js("globalThis.WebSocket")
        val ws: dynamic = if (protocols.isEmpty()) {
            js("new ctor(url)")
        } else {
            val arr = protocols.toTypedArray()
            js("new ctor(url, arr)")
        }
        ws.binaryType = "arraybuffer"

        ws.onopen = { _: dynamic ->
            val proto = (ws.protocol as? String)?.ifEmpty { null }
            val ext = (ws.extensions as? String)?.ifEmpty { null }
            onOpen(proto, ext)
        }

        ws.onmessage = { event: dynamic ->
            val data: dynamic = event.data
            if (js("typeof data === 'string'") as Boolean) {
                onText(data as String)
            } else if (data is ArrayBuffer) {
                val ab: ArrayBuffer = data
                val u8 = Uint8Array(ab)
                val out = ByteArray(u8.length)
                for (i in 0 until u8.length) {
                    out[i] = (u8.asDynamic()[i] as Number).toByte()
                }
                onBinary(out)
            } else {
                onError(WsException("Unsupported WebSocket binary message payload in browser environment", code = "ERR_WS_UNSUPPORTED_PAYLOAD"))
            }
        }

        ws.onerror = { _: dynamic ->
            onError(WsException("Browser WebSocket error occurred", code = "ERR_WS_BROWSER_ERROR"))
        }

        ws.onclose = { event: dynamic ->
            val code = (event.code as? Int) ?: 1006
            val reason = (event.reason as? String) ?: ""
            val wasClean = (event.wasClean as? Boolean) ?: false
            onClose(code, reason, wasClean)
        }

        return object : WsBrowserSocketHandle {
            override val protocol: String?
                get() = (ws.protocol as? String)?.ifEmpty { null }

            override val extensions: String?
                get() = (ws.extensions as? String)?.ifEmpty { null }

            override val bufferedAmount: Long
                get() = ((ws.bufferedAmount as? Number)?.toLong()) ?: 0L

            override fun sendText(text: String) {
                ws.send(text)
            }

            override fun sendBinary(bytes: ByteArray) {
                val u8 = Uint8Array(bytes.size)
                val dyn: dynamic = u8
                for (i in bytes.indices) {
                    dyn[i] = bytes[i].toInt() and 0xFF
                }
                ws.send(u8.buffer)
            }

            override fun close(code: Int, reason: String) {
                ws.close(code, reason)
            }

            override fun terminate() {
                ws.close()
            }
        }
    }
}
