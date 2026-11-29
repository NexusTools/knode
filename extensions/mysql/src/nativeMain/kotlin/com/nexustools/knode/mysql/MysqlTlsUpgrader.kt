package com.nexustools.knode.mysql

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.promise.KNodePromise

internal actual object MysqlTlsUpgrader {
    actual fun upgradeClient(
        socket: KNodeDuplex,
        initialBufferedBytes: ByteArray,
        tlsOptions: KNodeTlsConnectOptions,
        eventLoop: KNodeEventLoop
    ): KNodePromise<KNodeDuplex> = KNodePromise.reject(
        KNodeUnsupportedCapabilityException("mysql.ssl", "MySQL TLS SSLRequest upgrade requires JVM/Android"),
        eventLoop
    )
}
