package com.nexustools.knode.api

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeScryptOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:crypto` module contract providing hashes, HMAC, ciphers, KDFs, RNG, and signatures.
 */
interface KNodeCryptoModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.CRYPTO

    fun getHashes(): List<String>
    fun getCiphers(): List<String>

    fun createHash(algorithm: String): KNodeCryptoHash
    fun createHmac(algorithm: String, key: KNodeBuffer): KNodeCryptoHmac
    fun createCipheriv(algorithm: String, key: KNodeBuffer, iv: KNodeBuffer, authTagLength: Int? = null): KNodeCryptoCipher
    fun createDecipheriv(algorithm: String, key: KNodeBuffer, iv: KNodeBuffer, authTagLength: Int? = null): KNodeCryptoDecipher

    fun randomBytes(size: Int): KNodeBuffer
    fun randomBytesAsync(size: Int): KNodePromise<KNodeBuffer>
    fun randomInt(min: Int, max: Int): Int
    fun randomUUID(): String

    fun pbkdf2(password: KNodeBuffer, salt: KNodeBuffer, iterations: Int, keylen: Int, digest: String): KNodePromise<KNodeBuffer>
    fun pbkdf2Sync(password: KNodeBuffer, salt: KNodeBuffer, iterations: Int, keylen: Int, digest: String): KNodeBuffer

    fun scrypt(password: KNodeBuffer, salt: KNodeBuffer, keylen: Int, options: KNodeScryptOptions = KNodeScryptOptions()): KNodePromise<KNodeBuffer>
    fun scryptSync(password: KNodeBuffer, salt: KNodeBuffer, keylen: Int, options: KNodeScryptOptions = KNodeScryptOptions()): KNodeBuffer

    fun hkdf(digest: String, ikm: KNodeBuffer, salt: KNodeBuffer, info: KNodeBuffer, keylen: Int): KNodePromise<KNodeBuffer>
    fun hkdfSync(digest: String, ikm: KNodeBuffer, salt: KNodeBuffer, info: KNodeBuffer, keylen: Int): KNodeBuffer

    fun timingSafeEqual(a: KNodeBuffer, b: KNodeBuffer): Boolean
    fun sign(algorithm: String?, data: KNodeBuffer, privateKeyPem: String): KNodeBuffer
    fun verify(algorithm: String?, data: KNodeBuffer, publicKeyPem: String, signature: KNodeBuffer): Boolean
    fun generateKeyPair(type: String, options: KNodeKeyPairOptions = KNodeKeyPairOptions()): KNodePromise<KNodeCryptoKeyPair>
}
