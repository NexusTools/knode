package com.nexustools.knode.websockets.client

import com.nexustools.knode.promise.KNodePromise

internal interface WebSocketTransport {
    val protocol: String?
    val extensions: String?
    val bufferedAmount: Long
    val responseHeaders: Map<String, String>
    val statusCode: Int

    fun connect()
    fun sendText(text: String): KNodePromise<Unit>
    fun sendBinary(data: ByteArray): KNodePromise<Unit>
    fun ping(data: ByteArray): KNodePromise<Unit>
    fun pong(data: ByteArray): KNodePromise<Unit>
    fun close(code: Int, reason: String): KNodePromise<Unit>
    fun terminate()
}
