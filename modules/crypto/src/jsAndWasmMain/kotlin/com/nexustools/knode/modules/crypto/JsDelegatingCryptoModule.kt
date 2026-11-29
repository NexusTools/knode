package com.nexustools.knode.modules.crypto

import com.nexustools.knode.api.KNodeCryptoCipher
import com.nexustools.knode.api.KNodeCryptoDecipher
import com.nexustools.knode.api.KNodeCryptoHash
import com.nexustools.knode.api.KNodeCryptoHmac
import com.nexustools.knode.api.KNodeCryptoModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeScryptOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

internal class JsDelegatingCryptoModule : KNodeCryptoModule {
    private fun delegate(): KNodeCryptoModule {
        val loaded = KNodeModuleRegistry.getOrLoad(KNodeModuleId.CRYPTO)
        if (loaded === KNodeCrypto || loaded === this) {
            throw KNodeModuleNotEnabledException(KNodeModuleId.CRYPTO)
        }
        return loaded as KNodeCryptoModule
    }

    override fun getHashes(): List<String> = delegate().getHashes()
    override fun getCiphers(): List<String> = delegate().getCiphers()
    override fun createHash(algorithm: String): KNodeCryptoHash = delegate().createHash(algorithm)
    override fun createHmac(algorithm: String, key: KNodeBuffer): KNodeCryptoHmac = delegate().createHmac(algorithm, key)
    override fun createCipheriv(algorithm: String, key: KNodeBuffer, iv: KNodeBuffer, authTagLength: Int?): KNodeCryptoCipher =
        delegate().createCipheriv(algorithm, key, iv, authTagLength)
    override fun createDecipheriv(algorithm: String, key: KNodeBuffer, iv: KNodeBuffer, authTagLength: Int?): KNodeCryptoDecipher =
        delegate().createDecipheriv(algorithm, key, iv, authTagLength)
    override fun randomBytes(size: Int): KNodeBuffer = delegate().randomBytes(size)
    override fun randomBytesAsync(size: Int): KNodePromise<KNodeBuffer> = delegate().randomBytesAsync(size)
    override fun randomInt(min: Int, max: Int): Int = delegate().randomInt(min, max)
    override fun randomUUID(): String = delegate().randomUUID()
    override fun pbkdf2(password: KNodeBuffer, salt: KNodeBuffer, iterations: Int, keylen: Int, digest: String): KNodePromise<KNodeBuffer> =
        delegate().pbkdf2(password, salt, iterations, keylen, digest)
    override fun pbkdf2Sync(password: KNodeBuffer, salt: KNodeBuffer, iterations: Int, keylen: Int, digest: String): KNodeBuffer =
        delegate().pbkdf2Sync(password, salt, iterations, keylen, digest)
    override fun scrypt(password: KNodeBuffer, salt: KNodeBuffer, keylen: Int, options: KNodeScryptOptions): KNodePromise<KNodeBuffer> =
        delegate().scrypt(password, salt, keylen, options)
    override fun scryptSync(password: KNodeBuffer, salt: KNodeBuffer, keylen: Int, options: KNodeScryptOptions): KNodeBuffer =
        delegate().scryptSync(password, salt, keylen, options)
    override fun hkdf(digest: String, ikm: KNodeBuffer, salt: KNodeBuffer, info: KNodeBuffer, keylen: Int): KNodePromise<KNodeBuffer> =
        delegate().hkdf(digest, ikm, salt, info, keylen)
    override fun hkdfSync(digest: String, ikm: KNodeBuffer, salt: KNodeBuffer, info: KNodeBuffer, keylen: Int): KNodeBuffer =
        delegate().hkdfSync(digest, ikm, salt, info, keylen)
    override fun timingSafeEqual(a: KNodeBuffer, b: KNodeBuffer): Boolean = delegate().timingSafeEqual(a, b)
    override fun sign(algorithm: String?, data: KNodeBuffer, privateKeyPem: String): KNodeBuffer =
        delegate().sign(algorithm, data, privateKeyPem)
    override fun verify(algorithm: String?, data: KNodeBuffer, publicKeyPem: String, signature: KNodeBuffer): Boolean =
        delegate().verify(algorithm, data, publicKeyPem, signature)
    override fun generateKeyPair(type: String, options: KNodeKeyPairOptions): KNodePromise<KNodeCryptoKeyPair> =
        delegate().generateKeyPair(type, options)
}
