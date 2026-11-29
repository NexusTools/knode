package com.nexustools.knode.mysql

import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.promise.KNodePromise

internal expect object MysqlTlsUpgrader {
    fun upgradeClient(
        socket: KNodeDuplex,
        initialBufferedBytes: ByteArray,
        tlsOptions: KNodeTlsConnectOptions,
        eventLoop: KNodeEventLoop
    ): KNodePromise<KNodeDuplex>
}
