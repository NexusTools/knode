package com.nexustools.knode.modules.crypto

import com.nexustools.knode.api.KNodeCryptoCipher
import com.nexustools.knode.api.KNodeCryptoDecipher
import com.nexustools.knode.api.KNodeCryptoHash
import com.nexustools.knode.api.KNodeCryptoHmac
import com.nexustools.knode.api.KNodeCryptoModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeScryptOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * Built-in `node:crypto` module delegating to the registered JS/Wasm platform implementation.
 */
actual object KNodeCrypto : KNodeCryptoModule {
    actual val webcrypto: WebCrypto by lazy { WebCrypto(this) }

    private inline fun target(): KNodeCryptoModule {
        val resolved = KNodeModuleRegistry.getFastOrLoad(KNodeModuleId.CRYPTO) as KNodeCryptoModule
        if (resolved === this) throw KNodeUnsupportedCapabilityException("crypto")
        return resolved
    }

    override fun getHashes(): List<String> = target().getHashes()

    override fun getCiphers(): List<String> = target().getCiphers()

    override fun createHash(algorithm: String): KNodeCryptoHash = target().createHash(algorithm)

    override fun createHmac(algorithm: String, key: KNodeBuffer): KNodeCryptoHmac =
        target().createHmac(algorithm, key)

    override fun createCipheriv(
        algorithm: String,
        key: KNodeBuffer,
        iv: KNodeBuffer,
        authTagLength: Int?
    ): KNodeCryptoCipher = target().createCipheriv(algorithm, key, iv, authTagLength)

    override fun createDecipheriv(
        algorithm: String,
        key: KNodeBuffer,
        iv: KNodeBuffer,
        authTagLength: Int?
    ): KNodeCryptoDecipher = target().createDecipheriv(algorithm, key, iv, authTagLength)

    override fun randomBytes(size: Int): KNodeBuffer = target().randomBytes(size)

    override fun randomBytesAsync(size: Int): KNodePromise<KNodeBuffer> = target().randomBytesAsync(size)

    override fun randomInt(min: Int, max: Int): Int = target().randomInt(min, max)

    override fun randomUUID(): String = target().randomUUID()

    override fun pbkdf2(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        iterations: Int,
        keylen: Int,
        digest: String
    ): KNodePromise<KNodeBuffer> = target().pbkdf2(password, salt, iterations, keylen, digest)

    override fun pbkdf2Sync(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        iterations: Int,
        keylen: Int,
        digest: String
    ): KNodeBuffer = target().pbkdf2Sync(password, salt, iterations, keylen, digest)

    override fun scrypt(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        keylen: Int,
        options: KNodeScryptOptions
    ): KNodePromise<KNodeBuffer> = target().scrypt(password, salt, keylen, options)

    override fun scryptSync(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        keylen: Int,
        options: KNodeScryptOptions
    ): KNodeBuffer = target().scryptSync(password, salt, keylen, options)

    override fun hkdf(
        digest: String,
        ikm: KNodeBuffer,
        salt: KNodeBuffer,
        info: KNodeBuffer,
        keylen: Int
    ): KNodePromise<KNodeBuffer> = target().hkdf(digest, ikm, salt, info, keylen)

    override fun hkdfSync(
        digest: String,
        ikm: KNodeBuffer,
        salt: KNodeBuffer,
        info: KNodeBuffer,
        keylen: Int
    ): KNodeBuffer = target().hkdfSync(digest, ikm, salt, info, keylen)

    override fun timingSafeEqual(a: KNodeBuffer, b: KNodeBuffer): Boolean = target().timingSafeEqual(a, b)

    override fun sign(algorithm: String?, data: KNodeBuffer, privateKeyPem: String): KNodeBuffer =
        target().sign(algorithm, data, privateKeyPem)

    override fun verify(
        algorithm: String?,
        data: KNodeBuffer,
        publicKeyPem: String,
        signature: KNodeBuffer
    ): Boolean = target().verify(algorithm, data, publicKeyPem, signature)

    override fun generateKeyPair(type: String, options: KNodeKeyPairOptions): KNodePromise<KNodeCryptoKeyPair> =
        target().generateKeyPair(type, options)
}
