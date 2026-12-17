package com.nexustools.knode.modules.https

import com.nexustools.knode.api.KNodeHttpsModule

/**
 * Built-in `node:https` module providing HTTP/1.1 servers and clients over `node:tls`.
 */
expect object KNodeHttps : KNodeHttpsModule {
    internal fun isNativeBackend(): Boolean
}
