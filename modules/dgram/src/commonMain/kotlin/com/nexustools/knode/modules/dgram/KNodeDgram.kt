package com.nexustools.knode.modules.dgram

import com.nexustools.knode.api.KNodeDgramModule

/**
 * Built-in `node:dgram` module supporting UDP4/UDP6 datagram sockets, broadcast, and multicast.
 */
expect object KNodeDgram : KNodeDgramModule
