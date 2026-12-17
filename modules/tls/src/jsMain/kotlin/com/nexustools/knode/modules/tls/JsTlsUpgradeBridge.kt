@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.modules.tls

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import org.khronos.webgl.Uint8Array

@Suppress("UNCHECKED_CAST_TO_EXTERNAL_INTERFACE", "UnsafeCastFromDynamic")
internal actual object JsTlsUpgradeBridge {
    private fun reqBuiltinOrNull(id: String): dynamic {
        return js(
            "(function(id){if(typeof globalThis.process==='object'&&globalThis.process!==null&&typeof globalThis.process.getBuiltinModule==='function'){return globalThis.process.getBuiltinModule(id);}try{return require(id);}catch(e){return null;}})"
        )(id)
    }

    actual fun isNodeTlsSupported(): Boolean =
        reqBuiltinOrNull("node:tls") != null && reqBuiltinOrNull("node:stream") != null

    actual fun newObject(): JsAny = js("({})").unsafeCast<JsAny>()

    actual fun newArray(): JsAny = js("([])").unsafeCast<JsAny>()

    actual fun arrayPush(array: JsAny, value: JsAny?) {
        val d = array.asDynamic()
        d.push(value)
    }

    actual fun setProp(target: JsAny, name: String, value: JsAny?) {
        target.asDynamic()[name] = value
    }

    actual fun fromString(value: String): JsAny = value.asDynamic().unsafeCast<JsAny>()

    actual fun fromBoolean(value: Boolean): JsAny = value.asDynamic().unsafeCast<JsAny>()

    actual fun toUint8Array(bytes: ByteArray): JsAny {
        val u8 = Uint8Array(bytes.size)
        val d = u8.asDynamic()
        for (i in bytes.indices) {
            d[i] = bytes[i].toInt() and 0xFF
        }
        return u8.unsafeCast<JsAny>()
    }

    actual fun fromUint8Array(raw: JsAny): ByteArray {
        val d = raw.asDynamic()
        val len = (d.length as? Int) ?: 0
        if (len == 0) return ByteArray(0)
        return ByteArray(len) { idx -> ((d[idx] as Int) and 0xFF).toByte() }
    }

    actual fun errorMessage(err: JsAny?): String {
        if (err == null) return "Unknown JS error"
        val d = err.asDynamic()
        return (d.message as? String) ?: d.toString() as String
    }

    actual fun errorCode(err: JsAny?): String? {
        if (err == null) return null
        return err.asDynamic().code as? String
    }

    actual fun invokeNodeCallback(cb: JsAny, errorMessage: String?) {
        val fn = cb.asDynamic()
        if (errorMessage != null) {
            fn(js("new Error")(errorMessage))
        } else {
            fn()
        }
    }

    actual fun createNodeDuplex(
        onWrite: (JsAny, JsAny) -> Unit,
        onFinal: (JsAny) -> Unit,
        onDestroy: (JsAny?, JsAny) -> Unit
    ): JsAny {
        val streamMod = reqBuiltinOrNull("node:stream")
        val ctor = streamMod.Duplex
        val opts = js("({})")
        opts.read = js("(function(){})")
        opts.write = { chunk: JsAny, _: dynamic, cb: JsAny -> onWrite(chunk, cb) }
        opts.final = { cb: JsAny -> onFinal(cb) }
        opts.destroy = { err: JsAny?, cb: JsAny -> onDestroy(err, cb) }
        return js("new ctor(opts)").unsafeCast<JsAny>()
    }

    actual fun pushNodeDuplex(duplex: JsAny, chunk: JsAny?) {
        duplex.asDynamic().push(chunk)
    }

    actual fun destroyNodeDuplex(duplex: JsAny, errorMessage: String?) {
        val d = duplex.asDynamic()
        if (errorMessage != null) {
            d.destroy(js("new Error")(errorMessage))
        } else {
            d.destroy()
        }
    }

    actual fun connectNodeTls(
        opts: JsAny,
        onSecure: (JsAny) -> Unit,
        onError: (JsAny?) -> Unit
    ): JsAny {
        val tlsMod = reqBuiltinOrNull("node:tls")
        val sock = tlsMod.connect(opts)
        var errListener: ((JsAny?) -> Unit)? = null
        var okListener: (() -> Unit)? = null
        errListener = { err: JsAny? ->
            okListener?.let { sock.removeListener("secureConnect", it) }
            onError(err)
        }
        okListener = {
            errListener?.let { sock.removeListener("error", it) }
            onSecure(sock.unsafeCast<JsAny>())
        }
        sock.once("secureConnect", okListener)
        sock.once("error", errListener)
        return sock.unsafeCast<JsAny>()
    }

    actual fun createServerTlsSocket(
        duplex: JsAny,
        opts: JsAny,
        onSecure: (JsAny) -> Unit,
        onError: (JsAny?) -> Unit
    ): JsAny {
        val tlsMod = reqBuiltinOrNull("node:tls")
        val tlsCtor = tlsMod.TLSSocket
        val sock = js("new tlsCtor(duplex, opts)")
        var errListener: ((JsAny?) -> Unit)? = null
        var okListener: (() -> Unit)? = null
        errListener = { err: JsAny? ->
            okListener?.let { sock.removeListener("secure", it) }
            onError(err)
        }
        okListener = {
            errListener?.let { sock.removeListener("error", it) }
            onSecure(sock.unsafeCast<JsAny>())
        }
        sock.once("secure", okListener)
        sock.once("error", errListener)
        return sock.unsafeCast<JsAny>()
    }

    actual fun attachTlsSocketEvents(
        tlsSocket: JsAny,
        onData: (JsAny) -> Unit,
        onEnd: () -> Unit,
        onError: (JsAny?) -> Unit,
        onClose: () -> Unit
    ) {
        val d = tlsSocket.asDynamic()
        d.on("data", { chunk: JsAny -> onData(chunk) })
        d.on("end", { onEnd() })
        d.on("error", { err: JsAny? -> onError(err) })
        d.on("close", { onClose() })
    }

    actual fun writeTlsSocket(tlsSocket: JsAny, data: JsAny, cb: (JsAny?) -> Unit) {
        tlsSocket.asDynamic().write(data, { err: JsAny? -> cb(err ?: null) })
    }

    actual fun endTlsSocket(tlsSocket: JsAny, cb: (JsAny?) -> Unit) {
        tlsSocket.asDynamic().end({ cb(null) })
    }

    actual fun destroyTlsSocket(tlsSocket: JsAny, errorMessage: String?) {
        val d = tlsSocket.asDynamic()
        if (errorMessage != null) {
            d.destroy(js("new Error")(errorMessage))
        } else {
            d.destroy()
        }
    }
}
