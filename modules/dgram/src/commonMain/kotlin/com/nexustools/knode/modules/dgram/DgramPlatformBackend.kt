package com.nexustools.knode.modules.dgram

import com.nexustools.knode.model.KNodeDgramOptions
import com.nexustools.knode.model.KNodeDgramRemoteInfo
import com.nexustools.knode.model.KNodeDgramSocketType
import com.nexustools.knode.model.KNodeSocketAddress

internal interface DgramSocketHandle {
    val boundAddress: KNodeSocketAddress
    fun bind(port: Int, address: String?)
    fun send(data: ByteArray, port: Int, address: String): Int
    fun recvLoop(onPacket: (ByteArray, KNodeDgramRemoteInfo) -> Unit, onError: (Throwable) -> Unit)
    fun setBroadcast(flag: Boolean)
    fun setTTL(ttl: Int)
    fun setMulticastTTL(ttl: Int)
    fun setMulticastLoopback(flag: Boolean)
    fun addMembership(multicastAddress: String, multicastInterface: String?)
    fun dropMembership(multicastAddress: String, multicastInterface: String?)
    fun close()
}

internal interface DgramPlatformBackend {
    fun openSocket(type: KNodeDgramSocketType, options: KNodeDgramOptions): DgramSocketHandle
}
