package com.nexustools.knode.modules.crypto

import com.nexustools.knode.api.KNodeCryptoModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.promise.KNodePromise

internal expect fun dispatchCryptoDigest(
    cryptoModule: KNodeCryptoModule,
    algorithm: String,
    data: KNodeBuffer
): KNodePromise<KNodeBuffer>
