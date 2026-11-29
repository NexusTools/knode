@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.websockets.client

import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.websockets.common.WsException
import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

@JsFun("() => typeof globalThis !== 'undefined' && typeof globalThis.WebSocket === 'function'")
private external fun wsHasGlobal(): Boolean

@JsFun("(url) => new globalThis.WebSocket(url)")
private external fun wsConstruct0(url: String): JsAny

@JsFun("(url, protos) => new globalThis.WebSocket(url, protos)")
private external fun wsConstructWithProtos(url: String, protos: JsAny): JsAny

@JsFun("() => []")
private external fun wsNewArray(): JsAny

@JsFun("(arr, s) => { arr.push(s); }")
private external fun wsPushString(arr: JsAny, s: String)

@JsFun("(ws) => { ws.binaryType = 'arraybuffer'; }")
private external fun wsSetBinaryTypeArrayBuffer(ws: JsAny)

@JsFun("(ws) => ws.protocol ? String(ws.protocol) : ''")
private external fun wsGetProtocol(ws: JsAny): String

@JsFun("(ws) => ws.extensions ? String(ws.extensions) : ''")
private external fun wsGetExtensions(ws: JsAny): String

@JsFun("(ws) => Number(ws.bufferedAmount || 0)")
private external fun wsGetBufferedAmount(ws: JsAny): Double

@JsFun("(ws, text) => { ws.send(text); }")
private external fun wsSendText(ws: JsAny, text: String)

@JsFun("(ws, u8) => { ws.send(u8.buffer); }")
private external fun wsSendUint8Array(ws: JsAny, u8: JsAny)

@JsFun("(ws, code, reason) => { ws.close(code, reason); }")
private external fun wsCloseWithCode(ws: JsAny, code: Int, reason: String)

@JsFun("(ws) => { ws.close(); }")
private external fun wsTerminate(ws: JsAny)

@JsFun("(len) => new Uint8Array(len)")
private external fun wsNewUint8Array(len: Int): JsAny

@JsFun("(u8, i, b) => { u8[i] = b; }")
private external fun wsSetUint8Byte(u8: JsAny, i: Int, b: Int)

@JsFun("(u8) => u8.length | 0")
private external fun wsUint8Length(u8: JsAny): Int

@JsFun("(u8, i) => u8[i] | 0")
private external fun wsGetUint8Byte(u8: JsAny, i: Int): Int

@JsFun("(ab) => new Uint8Array(ab)")
private external fun wsWrapArrayBuffer(ab: JsAny): JsAny

@JsFun(
    "(ws, onOpen, onText, onBin, onClose, onErr) => {" +
        "ws.onopen = () => onOpen();" +
        "ws.onmessage = (ev) => {" +
            "const d = ev.data;" +
            "if (typeof d === 'string') { onText(d); }" +
            "else if (d instanceof ArrayBuffer) { onBin(new Uint8Array(d)); }" +
            "else { onErr(); }" +
        "};" +
        "ws.onerror = () => onErr();" +
        "ws.onclose = (ev) => onClose(ev.code | 0, String(ev.reason || ''), Boolean(ev.wasClean));" +
    "}"
)
private external fun wsAttachHandlers(
    ws: JsAny,
    onOpen: () -> Unit,
    onText: (String) -> Unit,
    onBin: (JsAny) -> Unit,
    onClose: (Int, String, Boolean) -> Unit,
    onErr: () -> Unit
)

internal actual object WebSocketBrowserBridge {
    actual fun shouldUseBrowserWebSocket(): Boolean {
        if (KNodeModuleRegistry.isRegistered(KNodeModuleId.NET)) {
            return false
        }
        return wsHasGlobal()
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
        if (!wsHasGlobal()) {
            throw WsException(
                message = "No global WebSocket API found and node:net is not registered (install KNodeNodeJsRuntime or run in a browser)",
                code = "ERR_WS_UNAVAILABLE"
            )
        }

        val ws = if (protocols.isEmpty()) {
            wsConstruct0(url)
        } else {
            val arr = wsNewArray()
            for (p in protocols) {
                wsPushString(arr, p)
            }
            wsConstructWithProtos(url, arr)
        }
        wsSetBinaryTypeArrayBuffer(ws)

        wsAttachHandlers(
            ws = ws,
            onOpen = {
                val proto = wsGetProtocol(ws).ifEmpty { null }
                val ext = wsGetExtensions(ws).ifEmpty { null }
                onOpen(proto, ext)
            },
            onText = onText,
            onBin = { u8 ->
                val len = wsUint8Length(u8)
                val out = ByteArray(len)
                for (i in 0 until len) {
                    out[i] = wsGetUint8Byte(u8, i).toByte()
                }
                onBinary(out)
            },
            onClose = onClose,
            onErr = {
                onError(WsException("Browser WebSocket error occurred", code = "ERR_WS_BROWSER_ERROR"))
            }
        )

        return object : WsBrowserSocketHandle {
            override val protocol: String?
                get() = wsGetProtocol(ws).ifEmpty { null }

            override val extensions: String?
                get() = wsGetExtensions(ws).ifEmpty { null }

            override val bufferedAmount: Long
                get() = wsGetBufferedAmount(ws).toLong()

            override fun sendText(text: String) {
                wsSendText(ws, text)
            }

            override fun sendBinary(bytes: ByteArray) {
                val u8 = wsNewUint8Array(bytes.size)
                for (i in bytes.indices) {
                    wsSetUint8Byte(u8, i, bytes[i].toInt() and 0xFF)
                }
                wsSendUint8Array(ws, u8)
            }

            override fun close(code: Int, reason: String) {
                wsCloseWithCode(ws, code, reason)
            }

            override fun terminate() {
                wsTerminate(ws)
            }
        }
    }
}
