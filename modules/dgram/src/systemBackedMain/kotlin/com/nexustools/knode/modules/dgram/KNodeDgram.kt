package com.nexustools.knode.modules.dgram

import com.nexustools.knode.api.KNodeDgramModule
import com.nexustools.knode.api.KNodeDgramSocket
import com.nexustools.knode.model.KNodeDgramOptions
import com.nexustools.knode.model.KNodeDgramSocketType

/**
 * Built-in `node:dgram` module supporting UDP4/UDP6 datagram sockets, broadcast, and multicast.
 */
actual object KNodeDgram : KNodeDgramModule {
    override fun createSocket(type: KNodeDgramSocketType, options: KNodeDgramOptions): KNodeDgramSocket =
        DgramSocket(type, options)
}
