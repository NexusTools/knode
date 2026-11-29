package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.promise.KNodePromise

/**
 * TCP/IPC socket stream returned by `net.connect` and accepted by [KNodeNetServer].
 */
interface KNodeNetSocket : KNodeDuplex {
    val localAddress: String?
    val localPort: Int?
    val remoteAddress: String?
    val remotePort: Int?
    val remoteFamily: String?
    val connecting: Boolean
    val destroyed: Boolean

    fun connect(options: KNodeNetConnectOptions, connectionListener: (() -> Unit)? = null): KNodeNetSocket
    fun address(): KNodeSocketAddress?
    fun setTimeout(timeoutMs: Long, callback: (() -> Unit)? = null): KNodeNetSocket
    fun setNoDelay(noDelay: Boolean = true): KNodeNetSocket
    fun setKeepAlive(enable: Boolean = false, initialDelayMs: Long = 0L): KNodeNetSocket
    fun ref(): KNodeNetSocket
    fun unref(): KNodeNetSocket
    fun destroy(error: Throwable? = null): KNodeNetSocket

    fun onConnect(listener: () -> Unit): KNodeDisposable
    fun onTimeout(listener: () -> Unit): KNodeDisposable
    fun onLookup(listener: (err: Throwable?, address: String?, family: Int?, host: String?) -> Unit): KNodeDisposable
    fun closeSocket(): KNodePromise<Unit>
}
