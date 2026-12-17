package com.nexustools.knode.mysql

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException

internal actual fun mysqlPlatformCryptoRandomBytes(size: Int): ByteArray {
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

internal actual fun mysqlPlatformNodeDigest(algorithm: String, data: ByteArray): ByteArray {
    val nodeCrypto: dynamic = js(
        "(globalThis.process && typeof globalThis.process.getBuiltinModule === 'function') ? globalThis.process.getBuiltinModule('crypto') : ((typeof require === 'function') ? (() => { try { return require('crypto'); } catch (_) { return null; } })() : null)"
    )
    if (nodeCrypto == null || nodeCrypto === undefined) {
        throw KNodeUnsupportedCapabilityException(
            capability = "crypto.createHash($algorithm)",
            message = "Node.js crypto module is unavailable and KNodeCrypto is not registered"
        )
    }
    val inputLen = data.size
    val inputView: dynamic = js("new Uint8Array(inputLen)")
    for (i in 0 until inputLen) {
        inputView[i] = data[i].toInt() and 0xFF
    }
    val digestView: dynamic = nodeCrypto.createHash(algorithm).update(inputView).digest()
    val len = (digestView.length as Number).toInt()
    val out = ByteArray(len)
    for (i in 0 until len) {
        out[i] = (digestView[i] as Int).toByte()
    }
    return out
}
