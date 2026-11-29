package com.nexustools.knode.ftp.server

import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.promise.KNodePromise

/**
 * Internal platform bridge for upgrading an accepted TCP [KNodeDuplex] control socket to TLS (`AUTH TLS`).
 */
internal expect object FtpTlsServerUpgrader {
    fun upgradeServer(
        socket: KNodeDuplex,
        initialBufferedBytes: ByteArray,
        tlsOptions: KNodeTlsOptions,
        eventLoop: KNodeEventLoop
    ): KNodePromise<KNodeDuplex>
}
