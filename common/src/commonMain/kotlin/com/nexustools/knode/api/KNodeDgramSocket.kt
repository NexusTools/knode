package com.nexustools.knode.api

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeDgramRemoteInfo
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.promise.KNodePromise

/**
 * UDP datagram socket created by `dgram.createSocket`.
 */
interface KNodeDgramSocket : KNodeDisposable {
    fun bind(port: Int = 0, address: String? = null): KNodePromise<KNodeSocketAddress>
    fun send(
        message: KNodeBuffer,
        offset: Int = 0,
        length: Int = message.length - offset,
        port: Int,
        address: String = "127.0.0.1"
    ): KNodePromise<Int>

    fun close(): KNodePromise<Unit>
    fun address(): KNodeSocketAddress
    fun setBroadcast(flag: Boolean)
    fun setTTL(ttl: Int)
    fun setMulticastTTL(ttl: Int)
    fun setMulticastLoopback(flag: Boolean)
    fun addMembership(multicastAddress: String, multicastInterface: String? = null)
    fun dropMembership(multicastAddress: String, multicastInterface: String? = null)
    fun ref(): KNodeDgramSocket
    fun unref(): KNodeDgramSocket

    fun onMessage(listener: (msg: KNodeBuffer, rinfo: KNodeDgramRemoteInfo) -> Unit): KNodeDisposable
    fun onListening(listener: () -> Unit): KNodeDisposable
    fun onError(listener: (Throwable) -> Unit): KNodeDisposable
    fun onClose(listener: () -> Unit): KNodeDisposable
}
