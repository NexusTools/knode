package com.nexustools.knode.websockets.common

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException

internal actual fun wsPlatformCryptoRandomBytes(size: Int): ByteArray {
    val hasCrypto = js(
        "typeof globalThis !== 'undefined' && globalThis.crypto != null && typeof globalThis.crypto.getRandomValues === 'function'"
    ) as Boolean
    if (!hasCrypto) {
        throw KNodeUnsupportedCapabilityException(
            capability = "crypto.getRandomValues",
            message = "crypto.getRandomValues is unavailable in this environment"
        )
    }
    val out = ByteArray(size)
    val cryptoObj: dynamic = js("globalThis.crypto")
    var offset = 0
    while (offset < size) {
        val chunk = minOf(65536, size - offset)
        val view: dynamic = js("new Uint8Array(chunk)")
        cryptoObj.getRandomValues(view)
        for (i in 0 until chunk) {
            out[offset + i] = (view[i] as Int).toByte()
        }
        offset += chunk
    }
    return out
}
