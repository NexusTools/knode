package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.promise.KNodePromise

/**
 * TCP/IPC listening server created by `net.createServer`.
 */
interface KNodeNetServer : KNodeDisposable {
    val listening: Boolean
    var maxConnections: Int?

    fun listen(options: KNodeNetListenOptions = KNodeNetListenOptions(), listeningListener: (() -> Unit)? = null): KNodeNetServer
    fun listen(port: Int, host: String = "0.0.0.0", listeningListener: (() -> Unit)? = null): KNodeNetServer
    fun close(): KNodePromise<Unit>
    fun address(): KNodeSocketAddress?
    fun getConnections(): KNodePromise<Int>
    fun ref(): KNodeNetServer
    fun unref(): KNodeNetServer

    fun onConnection(listener: (KNodeNetSocket) -> Unit): KNodeDisposable
    fun onListening(listener: () -> Unit): KNodeDisposable
    fun onError(listener: (Throwable) -> Unit): KNodeDisposable
    fun onClose(listener: () -> Unit): KNodeDisposable
}
