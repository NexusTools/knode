package com.nexustools.knode.modules.crypto

import com.nexustools.knode.api.KNodeCryptoModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.system.io.KNodeIoDispatcher

internal actual fun dispatchCryptoDigest(
    cryptoModule: KNodeCryptoModule,
    algorithm: String,
    data: KNodeBuffer
): KNodePromise<KNodeBuffer> = KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) {
    cryptoModule.createHash(algorithm).update(data).digest()
}
