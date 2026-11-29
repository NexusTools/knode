package com.nexustools.knode.ftp.client

import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.promise.KNodePromise

/**
 * Internal platform bridge for upgrading an active TCP [KNodeDuplex] control socket to TLS (`AUTH TLS`).
 */
internal expect object FtpTlsClientUpgrader {
    fun upgradeClient(
        socket: KNodeDuplex,
        initialBufferedBytes: ByteArray,
        tlsOptions: KNodeTlsConnectOptions,
        eventLoop: KNodeEventLoop
    ): KNodePromise<KNodeDuplex>
}
