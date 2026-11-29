package com.nexustools.knode.websockets.common

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.modules.crypto.KNodeCrypto

internal actual object WsCryptoHelper {
    actual fun sha1(input: ByteArray): KNodeBuffer {
        val hash = KNodeCrypto.createHash("sha1")
        hash.update(KNodeBuffer.wrap(input))
        return hash.digest()
    }

    actual fun randomBytes(size: Int): KNodeBuffer {
        return KNodeCrypto.randomBytes(size)
    }
}
