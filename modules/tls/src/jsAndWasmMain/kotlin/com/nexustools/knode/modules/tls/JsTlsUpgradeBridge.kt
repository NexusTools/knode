@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.modules.tls

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

internal expect object JsTlsUpgradeBridge {
    fun isNodeTlsSupported(): Boolean
    fun newObject(): JsAny
    fun newArray(): JsAny
    fun arrayPush(array: JsAny, value: JsAny?)
    fun setProp(target: JsAny, name: String, value: JsAny?)
    fun fromString(value: String): JsAny
    fun fromBoolean(value: Boolean): JsAny
    fun toUint8Array(bytes: ByteArray): JsAny
    fun fromUint8Array(raw: JsAny): ByteArray
    fun errorMessage(err: JsAny?): String
    fun errorCode(err: JsAny?): String?
    fun invokeNodeCallback(cb: JsAny, errorMessage: String?)

    fun createNodeDuplex(
        onWrite: (JsAny, JsAny) -> Unit,
        onFinal: (JsAny) -> Unit,
        onDestroy: (JsAny?, JsAny) -> Unit
    ): JsAny

    fun pushNodeDuplex(duplex: JsAny, chunk: JsAny?)
    fun destroyNodeDuplex(duplex: JsAny, errorMessage: String?)

    fun connectNodeTls(
        opts: JsAny,
        onSecure: (JsAny) -> Unit,
        onError: (JsAny?) -> Unit
    ): JsAny

    fun createServerTlsSocket(
        duplex: JsAny,
        opts: JsAny,
        onSecure: (JsAny) -> Unit,
        onError: (JsAny?) -> Unit
    ): JsAny

    fun attachTlsSocketEvents(
        tlsSocket: JsAny,
        onData: (JsAny) -> Unit,
        onEnd: () -> Unit,
        onError: (JsAny?) -> Unit,
        onClose: () -> Unit
    )

    fun writeTlsSocket(tlsSocket: JsAny, data: JsAny, cb: (JsAny?) -> Unit)
    fun endTlsSocket(tlsSocket: JsAny, cb: (JsAny?) -> Unit)
    fun destroyTlsSocket(tlsSocket: JsAny, errorMessage: String?)
}
