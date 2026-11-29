package com.nexustools.knode.modules.net

import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions

internal class JvmNetBackend : NetPlatformBackend {
    override fun connectTcp(host: String, port: Int, options: KNodeNetConnectOptions): NetTransportConnection =
        JvmCommonNetSupport.connectTcp(host, port, options)

    override fun connectIpc(path: String): NetTransportConnection =
        JvmCommonNetSupport.connectUnix(path)

    override fun listenTcp(options: KNodeNetListenOptions): NetTransportListener =
        JvmCommonNetSupport.listenTcp(options)

    override fun listenIpc(path: String, backlog: Int): NetTransportListener =
        JvmCommonNetSupport.listenUnix(path, backlog)

    override fun formatIpFromBytes(raw: ByteArray, ipv6: Boolean): String =
        JvmCommonNetSupport.formatIpFromBytes(raw)
}
