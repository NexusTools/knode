package com.nexustools.knode.mail.smtp

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.promise.KNodePromise

internal actual object SmtpTlsUpgrader {
    actual fun upgradeClient(
        socket: KNodeDuplex,
        initialBufferedBytes: ByteArray,
        tlsOptions: KNodeTlsConnectOptions,
        eventLoop: KNodeEventLoop
    ): KNodePromise<KNodeDuplex> = KNodePromise.reject(
        KNodeUnsupportedCapabilityException("smtp.starttls", "SMTP STARTTLS upgrade requires JVM/Android or IMPLICIT_TLS"),
        eventLoop
    )

    actual fun upgradeServer(
        socket: KNodeDuplex,
        initialBufferedBytes: ByteArray,
        tlsOptions: KNodeTlsOptions,
        eventLoop: KNodeEventLoop
    ): KNodePromise<KNodeDuplex> = KNodePromise.reject(
        KNodeUnsupportedCapabilityException("smtp.starttls", "SMTP STARTTLS server upgrade requires JVM/Android or IMPLICIT_TLS"),
        eventLoop
    )
}
