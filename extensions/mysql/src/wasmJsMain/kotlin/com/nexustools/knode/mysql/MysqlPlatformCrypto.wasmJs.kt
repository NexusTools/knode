@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.nexustools.knode.mysql

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

@JsFun("() => (typeof globalThis !== 'undefined' && globalThis.crypto != null && typeof globalThis.crypto.getRandomValues === 'function') ? globalThis.crypto : null")
private external fun mysqlWasmCryptoObject(): JsAny?

@JsFun("() => (globalThis.process && typeof globalThis.process.getBuiltinModule === 'function') ? globalThis.process.getBuiltinModule('crypto') : ((typeof require === 'function') ? (() => { try { return require('crypto'); } catch (_) { return null; } })() : null)")
private external fun mysqlWasmNodeCrypto(): JsAny?

@JsFun("(len) => new Uint8Array(len)")
private external fun mysqlWasmNewUint8Array(len: Int): JsAny

@JsFun("(u8, i, b) => { u8[i] = b; }")
private external fun mysqlWasmSetByte(u8: JsAny, i: Int, b: Int)

@JsFun("(u8) => u8.length | 0")
private external fun mysqlWasmUint8Length(u8: JsAny): Int

@JsFun("(u8, i) => u8[i] | 0")
private external fun mysqlWasmGetByte(u8: JsAny, i: Int): Int

@JsFun("(crypto, view) => { crypto.getRandomValues(view); }")
private external fun mysqlWasmGetRandomValues(crypto: JsAny, view: JsAny)

@JsFun("(nodeCrypto, algo, input) => nodeCrypto.createHash(algo).update(input).digest()")
private external fun mysqlWasmNodeHash(nodeCrypto: JsAny, algo: String, input: JsAny): JsAny

internal actual fun mysqlPlatformCryptoRandomBytes(size: Int): ByteArray {
    val cryptoObj = mysqlWasmCryptoObject()
        ?: throw KNodeUnsupportedCapabilityException(
            capability = "crypto.getRandomValues",
            message = "crypto.getRandomValues is unavailable in this environment"
        )
    val out = ByteArray(size)
    var offset = 0
    while (offset < size) {
        val chunk = minOf(65536, size - offset)
        val view = mysqlWasmNewUint8Array(chunk)
        mysqlWasmGetRandomValues(cryptoObj, view)
        for (i in 0 until chunk) {
            out[offset + i] = mysqlWasmGetByte(view, i).toByte()
        }
        offset += chunk
    }
    return out
}

internal actual fun mysqlPlatformNodeDigest(algorithm: String, data: ByteArray): ByteArray {
    val nodeCrypto = mysqlWasmNodeCrypto()
        ?: throw KNodeUnsupportedCapabilityException(
            capability = "crypto.createHash($algorithm)",
            message = "Node.js crypto module is unavailable and KNodeCrypto is not registered"
        )
    val inputView = mysqlWasmNewUint8Array(data.size)
    for (i in data.indices) {
        mysqlWasmSetByte(inputView, i, data[i].toInt() and 0xFF)
    }
    val digest = mysqlWasmNodeHash(nodeCrypto, algorithm, inputView)
    val len = mysqlWasmUint8Length(digest)
    val out = ByteArray(len)
    for (i in 0 until len) {
        out[i] = mysqlWasmGetByte(digest, i).toByte()
    }
    return out
}
