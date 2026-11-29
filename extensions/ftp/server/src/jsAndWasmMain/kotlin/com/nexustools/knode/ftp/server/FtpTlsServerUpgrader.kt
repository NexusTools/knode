package com.nexustools.knode.ftp.server

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.promise.KNodePromise

internal actual object FtpTlsServerUpgrader {
    actual fun upgradeServer(
        socket: KNodeDuplex,
        initialBufferedBytes: ByteArray,
        tlsOptions: KNodeTlsOptions,
        eventLoop: KNodeEventLoop
    ): KNodePromise<KNodeDuplex> = KNodePromise.reject(
        KNodeUnsupportedCapabilityException(
            capability = "ftp.starttls",
            message = "In-place FTP AUTH TLS server upgrade is available on JVM/Android or via IMPLICIT_TLS"
        ),
        eventLoop
    )
}
