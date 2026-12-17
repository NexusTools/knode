package com.nexustools.knode.modules.net

import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions

internal actual object PlatformNet {
    actual fun connectTcp(host: String, port: Int, options: KNodeNetConnectOptions): NetTransportConnection =
        JvmCommonNetSupport.connectTcp(host, port, options)

    actual fun connectIpc(path: String): NetTransportConnection =
        JvmCommonNetSupport.connectUnix(path)

    actual fun listenTcp(options: KNodeNetListenOptions): NetTransportListener =
        JvmCommonNetSupport.listenTcp(options)

    actual fun listenIpc(path: String, backlog: Int): NetTransportListener =
        JvmCommonNetSupport.listenUnix(path, backlog)
}
