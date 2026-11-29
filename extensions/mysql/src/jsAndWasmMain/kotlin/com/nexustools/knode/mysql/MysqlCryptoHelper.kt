package com.nexustools.knode.mysql

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.random.Random

internal actual object MysqlCryptoHelper {
    actual fun sha1(data: ByteArray): ByteArray {
        if (KNodeModuleRegistry.isRegistered(KNodeModuleId.CRYPTO)) {
            return KNodeCrypto.createHash("sha1").update(KNodeBuffer.wrap(data)).digest().toByteArray()
        }
        return MysqlPureShaDigest.sha1(data)
    }

    actual fun sha256(data: ByteArray): ByteArray {
        if (KNodeModuleRegistry.isRegistered(KNodeModuleId.CRYPTO)) {
            return KNodeCrypto.createHash("sha256").update(KNodeBuffer.wrap(data)).digest().toByteArray()
        }
        return MysqlPureShaDigest.sha256(data)
    }

    actual fun randomBytes(size: Int): ByteArray {
        if (KNodeModuleRegistry.isRegistered(KNodeModuleId.CRYPTO)) {
            return KNodeCrypto.randomBytes(size).toByteArray()
        }
        return Random.nextBytes(size)
    }
}
