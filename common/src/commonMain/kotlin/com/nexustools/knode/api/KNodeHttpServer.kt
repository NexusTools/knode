package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.promise.KNodePromise

/**
 * HTTP/1.x server created by `http.createServer` or `https.createServer`.
 */
interface KNodeHttpServer : KNodeDisposable {
    val listening: Boolean

    fun listen(options: KNodeNetListenOptions = KNodeNetListenOptions(), listeningListener: (() -> Unit)? = null): KNodeHttpServer
    fun listen(port: Int, host: String = "0.0.0.0", listeningListener: (() -> Unit)? = null): KNodeHttpServer
    fun close(): KNodePromise<Unit>
    fun address(): KNodeSocketAddress?
    fun onRequest(listener: (KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit): KNodeDisposable
    fun onListening(listener: () -> Unit): KNodeDisposable
    fun onError(listener: (Throwable) -> Unit): KNodeDisposable
    fun onClose(listener: () -> Unit): KNodeDisposable
}
