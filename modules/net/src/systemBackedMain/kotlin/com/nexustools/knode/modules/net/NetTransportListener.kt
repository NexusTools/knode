package com.nexustools.knode.modules.net

import com.nexustools.knode.model.KNodeSocketAddress

internal interface NetTransportListener {
    val boundAddress: KNodeSocketAddress
    fun acceptNext(): NetTransportConnection?
    fun close()
}
