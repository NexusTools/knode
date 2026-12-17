package com.nexustools.knode.modules.net

import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions

internal expect object PlatformNet {
    fun connectTcp(host: String, port: Int, options: KNodeNetConnectOptions): NetTransportConnection
    fun connectIpc(path: String): NetTransportConnection
    fun listenTcp(options: KNodeNetListenOptions): NetTransportListener
    fun listenIpc(path: String, backlog: Int): NetTransportListener
}
