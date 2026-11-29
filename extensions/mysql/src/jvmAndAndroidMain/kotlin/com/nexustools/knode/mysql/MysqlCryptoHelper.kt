package com.nexustools.knode.mysql

import com.nexustools.knode.api.KNodeCryptoModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

internal actual object MysqlCryptoHelper {
    private fun crypto(): KNodeCryptoModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.CRYPTO) as? KNodeCryptoModule) ?: KNodeCrypto

    actual fun sha1(data: ByteArray): ByteArray =
        crypto().createHash("sha1").update(KNodeBuffer.wrap(data)).digest().toByteArray()

    actual fun sha256(data: ByteArray): ByteArray =
        crypto().createHash("sha256").update(KNodeBuffer.wrap(data)).digest().toByteArray()

    actual fun randomBytes(size: Int): ByteArray =
        crypto().randomBytes(size).toByteArray()
}
