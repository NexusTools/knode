package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.promise.KNodePromise

/**
 * HTTP/2 server created by `http2.createServer` or `http2.createSecureServer`.
 */
interface KNodeHttp2Server : KNodeDisposable {
    val listening: Boolean

    fun listen(options: KNodeNetListenOptions = KNodeNetListenOptions(), listeningListener: (() -> Unit)? = null): KNodeHttp2Server
    fun listen(port: Int, host: String = "0.0.0.0", listeningListener: (() -> Unit)? = null): KNodeHttp2Server
    fun close(): KNodePromise<Unit>
    fun address(): KNodeSocketAddress?
    fun onStream(listener: (KNodeHttp2ServerStream, Map<String, String>) -> Unit): KNodeDisposable
    fun onError(listener: (Throwable) -> Unit): KNodeDisposable
    fun onClose(listener: () -> Unit): KNodeDisposable
}
