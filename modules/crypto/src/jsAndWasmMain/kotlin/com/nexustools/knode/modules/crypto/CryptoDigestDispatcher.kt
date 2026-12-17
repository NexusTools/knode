package com.nexustools.knode.modules.crypto

import com.nexustools.knode.api.KNodeCryptoModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise

internal actual fun dispatchCryptoDigest(
    cryptoModule: KNodeCryptoModule,
    algorithm: String,
    data: KNodeBuffer
): KNodePromise<KNodeBuffer> {
    val eventLoop = KNodeEventLoop.current()
    return KNodePromise(eventLoop) { resolve, reject ->
        eventLoop.enqueuePendingCallback {
            try {
                resolve(cryptoModule.createHash(algorithm).update(data).digest())
            } catch (t: Throwable) {
                reject(t)
            }
        }
    }
}
