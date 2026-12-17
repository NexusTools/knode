package com.nexustools.knode.modules.tls

import com.nexustools.knode.model.KNodeSocketAddress

internal interface TlsTransportListener {
    val boundAddress: KNodeSocketAddress
    fun acceptNext(): TlsTransportConnection?
    fun acceptPending(): (() -> TlsTransportConnection)? = acceptNext()?.let { conn -> { conn } }
    fun close()
}
