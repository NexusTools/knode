@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.modules.tls

import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

@JsFun("(id) => (globalThis.process && typeof globalThis.process.getBuiltinModule === 'function') ? globalThis.process.getBuiltinModule(id) : (() => { try { return require(id); } catch (_) { return null; } })()")
private external fun wasmTlsReqBuiltinOrNull(id: String): JsAny?

@JsFun("() => ({})")
private external fun wasmTlsNewObject(): JsAny

@JsFun("() => []")
private external fun wasmTlsNewArray(): JsAny

@JsFun("(arr, v) => { arr.push(v); }")
private external fun wasmTlsArrayPush(arr: JsAny, v: JsAny?)

@JsFun("(obj, k, v) => { obj[k] = v; }")
private external fun wasmTlsSetProp(obj: JsAny, k: String, v: JsAny?)

@JsFun("(v) => v")
private external fun wasmTlsFromString(v: String): JsAny

@JsFun("(v) => v")
private external fun wasmTlsFromBoolean(v: Boolean): JsAny

@JsFun("(n) => new Uint8Array(n)")
private external fun wasmTlsNewUint8Array(n: Int): JsAny

@JsFun("(u8, i, b) => { u8[i] = b; }")
private external fun wasmTlsSetByte(u8: JsAny, i: Int, b: Int)

@JsFun("(u8) => u8.length | 0")
private external fun wasmTlsUint8Length(u8: JsAny): Int

@JsFun("(u8, i) => u8[i] | 0")
private external fun wasmTlsGetByte(u8: JsAny, i: Int): Int

@JsFun("(e) => e ? (e.message ? String(e.message) : String(e)) : 'Unknown JS error'")
private external fun wasmTlsErrorMessage(e: JsAny?): String

@JsFun("(e) => (e && typeof e.code === 'string') ? e.code : null")
private external fun wasmTlsErrorCode(e: JsAny?): String?

@JsFun("(cb, msg) => { if (msg !== null && msg !== undefined) cb(new Error(msg)); else cb(); }")
private external fun wasmTlsInvokeCb(cb: JsAny, msg: String?)

@JsFun("(onWrite, onFinal, onDestroy) => { const mod = (globalThis.process && typeof globalThis.process.getBuiltinModule === 'function') ? globalThis.process.getBuiltinModule('node:stream') : require('node:stream'); return new mod.Duplex({ read() {}, write(chunk, _enc, cb) { onWrite(chunk, cb); }, final(cb) { onFinal(cb); }, destroy(err, cb) { onDestroy(err || null, cb); } }); }")
private external fun wasmTlsCreateDuplex(
    onWrite: (JsAny, JsAny) -> Unit,
    onFinal: (JsAny) -> Unit,
    onDestroy: (JsAny?, JsAny) -> Unit
): JsAny

@JsFun("(duplex, chunk) => { duplex.push(chunk); }")
private external fun wasmTlsPushDuplex(duplex: JsAny, chunk: JsAny?)

@JsFun("(duplex, msg) => { if (msg !== null && msg !== undefined) duplex.destroy(new Error(msg)); else duplex.destroy(); }")
private external fun wasmTlsDestroyDuplex(duplex: JsAny, msg: String?)

@JsFun("(opts, onSecure, onError) => { const tls = (globalThis.process && typeof globalThis.process.getBuiltinModule === 'function') ? globalThis.process.getBuiltinModule('node:tls') : require('node:tls'); const s = tls.connect(opts); const onErr = (e) => { s.removeListener('secureConnect', onOk); onError(e); }; const onOk = () => { s.removeListener('error', onErr); onSecure(s); }; s.once('secureConnect', onOk); s.once('error', onErr); return s; }")
private external fun wasmTlsConnectOverDuplex(
    opts: JsAny,
    onSecure: (JsAny) -> Unit,
    onError: (JsAny?) -> Unit
): JsAny

@JsFun("(duplex, opts, onSecure, onError) => { const tls = (globalThis.process && typeof globalThis.process.getBuiltinModule === 'function') ? globalThis.process.getBuiltinModule('node:tls') : require('node:tls'); const s = new tls.TLSSocket(duplex, opts); const onErr = (e) => { s.removeListener('secure', onOk); onError(e); }; const onOk = () => { s.removeListener('error', onErr); onSecure(s); }; s.once('secure', onOk); s.once('error', onErr); return s; }")
private external fun wasmTlsCreateServerSocket(
    duplex: JsAny,
    opts: JsAny,
    onSecure: (JsAny) -> Unit,
    onError: (JsAny?) -> Unit
): JsAny

@JsFun("(sock, onData, onEnd, onError, onClose) => { sock.on('data', (c) => onData(c)); sock.on('end', () => onEnd()); sock.on('error', (e) => onError(e)); sock.on('close', () => onClose()); }")
private external fun wasmTlsAttachEvents(
    sock: JsAny,
    onData: (JsAny) -> Unit,
    onEnd: () -> Unit,
    onError: (JsAny?) -> Unit,
    onClose: () -> Unit
)

@JsFun("(sock, data, cb) => { sock.write(data, (e) => cb(e || null)); }")
private external fun wasmTlsWrite(sock: JsAny, data: JsAny, cb: (JsAny?) -> Unit)

@JsFun("(sock, cb) => { sock.end(() => cb(null)); }")
private external fun wasmTlsEnd(sock: JsAny, cb: (JsAny?) -> Unit)

@JsFun("(sock, msg) => { if (msg !== null && msg !== undefined) sock.destroy(new Error(msg)); else sock.destroy(); }")
private external fun wasmTlsDestroySocket(sock: JsAny, msg: String?)

internal actual object JsTlsUpgradeBridge {
    actual fun isNodeTlsSupported(): Boolean =
        wasmTlsReqBuiltinOrNull("node:tls") != null && wasmTlsReqBuiltinOrNull("node:stream") != null

    actual fun newObject(): JsAny = wasmTlsNewObject()
    actual fun newArray(): JsAny = wasmTlsNewArray()
    actual fun arrayPush(array: JsAny, value: JsAny?) = wasmTlsArrayPush(array, value)
    actual fun setProp(target: JsAny, name: String, value: JsAny?) = wasmTlsSetProp(target, name, value)
    actual fun fromString(value: String): JsAny = wasmTlsFromString(value)
    actual fun fromBoolean(value: Boolean): JsAny = wasmTlsFromBoolean(value)

    actual fun toUint8Array(bytes: ByteArray): JsAny {
        val u8 = wasmTlsNewUint8Array(bytes.size)
        for (i in bytes.indices) {
            wasmTlsSetByte(u8, i, bytes[i].toInt() and 0xFF)
        }
        return u8
    }

    actual fun fromUint8Array(raw: JsAny): ByteArray {
        val len = wasmTlsUint8Length(raw)
        if (len == 0) return ByteArray(0)
        return ByteArray(len) { idx -> wasmTlsGetByte(raw, idx).toByte() }
    }

    actual fun errorMessage(err: JsAny?): String = wasmTlsErrorMessage(err)
    actual fun errorCode(err: JsAny?): String? = wasmTlsErrorCode(err)
    actual fun invokeNodeCallback(cb: JsAny, errorMessage: String?) = wasmTlsInvokeCb(cb, errorMessage)

    actual fun createNodeDuplex(
        onWrite: (JsAny, JsAny) -> Unit,
        onFinal: (JsAny) -> Unit,
        onDestroy: (JsAny?, JsAny) -> Unit
    ): JsAny = wasmTlsCreateDuplex(onWrite, onFinal, onDestroy)

    actual fun pushNodeDuplex(duplex: JsAny, chunk: JsAny?) = wasmTlsPushDuplex(duplex, chunk)
    actual fun destroyNodeDuplex(duplex: JsAny, errorMessage: String?) = wasmTlsDestroyDuplex(duplex, errorMessage)

    actual fun connectNodeTls(opts: JsAny, onSecure: (JsAny) -> Unit, onError: (JsAny?) -> Unit): JsAny =
        wasmTlsConnectOverDuplex(opts, onSecure, onError)

    actual fun createServerTlsSocket(
        duplex: JsAny,
        opts: JsAny,
        onSecure: (JsAny) -> Unit,
        onError: (JsAny?) -> Unit
    ): JsAny = wasmTlsCreateServerSocket(duplex, opts, onSecure, onError)

    actual fun attachTlsSocketEvents(
        tlsSocket: JsAny,
        onData: (JsAny) -> Unit,
        onEnd: () -> Unit,
        onError: (JsAny?) -> Unit,
        onClose: () -> Unit
    ) = wasmTlsAttachEvents(tlsSocket, onData, onEnd, onError, onClose)

    actual fun writeTlsSocket(tlsSocket: JsAny, data: JsAny, cb: (JsAny?) -> Unit) =
        wasmTlsWrite(tlsSocket, data, cb)

    actual fun endTlsSocket(tlsSocket: JsAny, cb: (JsAny?) -> Unit) =
        wasmTlsEnd(tlsSocket, cb)

    actual fun destroyTlsSocket(tlsSocket: JsAny, errorMessage: String?) =
        wasmTlsDestroySocket(tlsSocket, errorMessage)
}
