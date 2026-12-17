@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.nexustools.knode.websockets.common

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

@JsFun("() => (typeof globalThis !== 'undefined' && globalThis.crypto != null && typeof globalThis.crypto.getRandomValues === 'function') ? globalThis.crypto : null")
private external fun wsWasmCryptoObject(): JsAny?

@JsFun("(len) => new Uint8Array(len)")
private external fun wsWasmNewUint8Array(len: Int): JsAny

@JsFun("(crypto, view) => { crypto.getRandomValues(view); }")
private external fun wsWasmGetRandomValues(crypto: JsAny, view: JsAny)

@JsFun("(u8, i) => u8[i] | 0")
private external fun wsWasmGetByte(u8: JsAny, i: Int): Int

internal actual fun wsPlatformCryptoRandomBytes(size: Int): ByteArray {
    val cryptoObj = wsWasmCryptoObject()
        ?: throw KNodeUnsupportedCapabilityException(
            capability = "crypto.getRandomValues",
            message = "crypto.getRandomValues is unavailable in this environment"
        )
    val out = ByteArray(size)
    var offset = 0
    while (offset < size) {
        val chunk = minOf(65536, size - offset)
        val view = wsWasmNewUint8Array(chunk)
        wsWasmGetRandomValues(cryptoObj, view)
        for (i in 0 until chunk) {
            out[offset + i] = wsWasmGetByte(view, i).toByte()
        }
        offset += chunk
    }
    return out
}
