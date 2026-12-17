package com.nexustools.knode.modules.tls

import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.promise.KNodePromise

/**
 * Mid-stream TLS socket/stream upgrader (STARTTLS) for existing [KNodeDuplex] connections.
 */
object KNodeTlsUpgrade {
    fun upgradeClient(
        socket: KNodeDuplex,
        initialBufferedBytes: ByteArray = ByteArray(0),
        tlsOptions: KNodeTlsConnectOptions,
        eventLoop: KNodeEventLoop = KNodeEventLoop.current()
    ): KNodePromise<KNodeDuplex> =
        PlatformTlsUpgrade.upgradeClient(socket, initialBufferedBytes, tlsOptions, eventLoop)

    fun upgradeServer(
        socket: KNodeDuplex,
        initialBufferedBytes: ByteArray = ByteArray(0),
        tlsOptions: KNodeTlsOptions,
        eventLoop: KNodeEventLoop = KNodeEventLoop.current()
    ): KNodePromise<KNodeDuplex> =
        PlatformTlsUpgrade.upgradeServer(socket, initialBufferedBytes, tlsOptions, eventLoop)
}
