package com.nexustools.knode.ftp.client

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.promise.KNodePromise

internal actual object FtpTlsClientUpgrader {
    actual fun upgradeClient(
        socket: KNodeDuplex,
        initialBufferedBytes: ByteArray,
        tlsOptions: KNodeTlsConnectOptions,
        eventLoop: KNodeEventLoop
    ): KNodePromise<KNodeDuplex> = KNodePromise.reject(
        KNodeUnsupportedCapabilityException(
            capability = "ftp.starttls",
            message = "In-place FTP AUTH TLS upgrade is available on JVM/Android or via IMPLICIT_TLS"
        ),
        eventLoop
    )
}
