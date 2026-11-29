package com.nexustools.knode.modules.crypto

import com.nexustools.knode.api.KNodeCryptoCipher
import com.nexustools.knode.api.KNodeCryptoDecipher
import com.nexustools.knode.api.KNodeCryptoHash
import com.nexustools.knode.api.KNodeCryptoHmac
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.promise.KNodePromise

internal interface CryptoBackend {
    fun getHashes(): List<String>
    fun getCiphers(): List<String>
    fun createHash(algorithm: String): KNodeCryptoHash
    fun createHmac(algorithm: String, key: KNodeBuffer): KNodeCryptoHmac
    fun createCipheriv(algorithm: String, key: KNodeBuffer, iv: KNodeBuffer, authTagLength: Int?): KNodeCryptoCipher
    fun createDecipheriv(algorithm: String, key: KNodeBuffer, iv: KNodeBuffer, authTagLength: Int?): KNodeCryptoDecipher
    fun randomBytes(size: Int): KNodeBuffer
    fun pbkdf2Sync(password: KNodeBuffer, salt: KNodeBuffer, iterations: Int, keylen: Int, digest: String): KNodeBuffer
    fun sign(algorithm: String?, data: KNodeBuffer, privateKeyPem: String): KNodeBuffer
    fun verify(algorithm: String?, data: KNodeBuffer, publicKeyPem: String, signature: KNodeBuffer): Boolean
    fun generateKeyPairSync(type: String, options: KNodeKeyPairOptions): KNodeCryptoKeyPair
    fun <T> submitAsync(work: () -> T): KNodePromise<T>
}
