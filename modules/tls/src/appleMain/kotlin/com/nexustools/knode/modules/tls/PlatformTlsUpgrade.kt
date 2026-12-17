package com.nexustools.knode.modules.tls

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.promise.KNodePromise

internal actual object PlatformTlsUpgrade {
    actual fun upgradeClient(
        socket: KNodeDuplex,
        initialBufferedBytes: ByteArray,
        tlsOptions: KNodeTlsConnectOptions,
        eventLoop: KNodeEventLoop
    ): KNodePromise<KNodeDuplex> = KNodePromise.reject(
        KNodeUnsupportedCapabilityException(
            capability = "tls.upgrade",
            message = "Mid-stream TLS upgrade over KNodeDuplex is not supported on Apple Network.framework"
        ),
        eventLoop
    )

    actual fun upgradeServer(
        socket: KNodeDuplex,
        initialBufferedBytes: ByteArray,
        tlsOptions: KNodeTlsOptions,
        eventLoop: KNodeEventLoop
    ): KNodePromise<KNodeDuplex> = KNodePromise.reject(
        KNodeUnsupportedCapabilityException(
            capability = "tls.upgrade",
            message = "Mid-stream TLS upgrade over KNodeDuplex is not supported on Apple Network.framework"
        ),
        eventLoop
    )
}
