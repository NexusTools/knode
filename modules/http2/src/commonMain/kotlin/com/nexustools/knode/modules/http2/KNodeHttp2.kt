package com.nexustools.knode.modules.http2

import com.nexustools.knode.api.KNodeHttp2Module

/**
 * Built-in `node:http2` module providing RFC 9113 client sessions, cleartext (`h2c`) and
 * ALPN-secured TLS servers, multiplexed streams, HPACK headers, flow control, and push promises.
 */
expect object KNodeHttp2 : KNodeHttp2Module {
    internal fun isNativeBackend(): Boolean
}
