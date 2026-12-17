@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeCryptoCipher
import com.nexustools.knode.api.KNodeCryptoDecipher
import com.nexustools.knode.api.KNodeCryptoHash
import com.nexustools.knode.api.KNodeCryptoHmac
import com.nexustools.knode.api.KNodeCryptoModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeScryptOptions
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop

internal var cachedNodeCrypto: NodeCryptoExternal? = null

internal inline fun nodeCryptoRaw(): NodeCryptoExternal =
    cachedNodeCrypto ?: loadNodeBuiltin<NodeCryptoExternal>("node:crypto").also { cachedNodeCrypto = it }

internal class NodeJsNativeHash(private val raw: NodeCryptoHashExternal) : KNodeCryptoHash {
    override fun update(data: KNodeBuffer): KNodeCryptoHash {
        mapNodeError { raw.update(kBufferToJsView(data)) }
        return this
    }

    override fun update(data: String, encoding: KNodeBufferEncoding): KNodeCryptoHash {
        if (encoding == KNodeBufferEncoding.UTF8) {
            mapNodeError { raw.update(data, "utf8") }
            return this
        }
        return update(KNodeBuffer.from(data, encoding))
    }

    override fun digest(): KNodeBuffer =
        mapNodeError { jsViewToKBuffer(raw.digest()) }

    override fun digest(encoding: KNodeBufferEncoding): String =
        if (encoding == KNodeBufferEncoding.HEX ||
            encoding == KNodeBufferEncoding.BASE64 ||
            encoding == KNodeBufferEncoding.BASE64URL
        ) {
            mapNodeError { raw.digest(encoding.canonicalName) }
        } else {
            digest().toString(encoding)
        }

    override fun copy(): KNodeCryptoHash =
        NodeJsNativeHash(mapNodeError { raw.copy() })
}

internal class NodeJsNativeHmac(private val raw: NodeCryptoHmacExternal) : KNodeCryptoHmac {
    override fun update(data: KNodeBuffer): KNodeCryptoHmac {
        mapNodeError { raw.update(kBufferToJsView(data)) }
        return this
    }

    override fun update(data: String, encoding: KNodeBufferEncoding): KNodeCryptoHmac {
        if (encoding == KNodeBufferEncoding.UTF8) {
            mapNodeError { raw.update(data, "utf8") }
            return this
        }
        return update(KNodeBuffer.from(data, encoding))
    }

    override fun digest(): KNodeBuffer =
        mapNodeError { jsViewToKBuffer(raw.digest()) }

    override fun digest(encoding: KNodeBufferEncoding): String =
        if (encoding == KNodeBufferEncoding.HEX ||
            encoding == KNodeBufferEncoding.BASE64 ||
            encoding == KNodeBufferEncoding.BASE64URL
        ) {
            mapNodeError { raw.digest(encoding.canonicalName) }
        } else {
            digest().toString(encoding)
        }
}

/**
 * 1:1 lazy wrapper over Node.js `node:crypto`.
 */
class NodeJsCryptoModule : KNodeCryptoModule {
    override fun getHashes(): List<String> =
        NodeJsHelpers.toKotlinStringList(nodeCryptoRaw().getHashes())

    override fun getCiphers(): List<String> =
        NodeJsHelpers.toKotlinStringList(nodeCryptoRaw().getCiphers())

    override fun createHash(algorithm: String): KNodeCryptoHash =
        NodeJsNativeHash(mapNodeError { nodeCryptoRaw().createHash(algorithm) })

    override fun createHmac(algorithm: String, key: KNodeBuffer): KNodeCryptoHmac =
        NodeJsNativeHmac(mapNodeError { nodeCryptoRaw().createHmac(algorithm, kBufferToJsView(key)) })

    override fun createCipheriv(
        algorithm: String,
        key: KNodeBuffer,
        iv: KNodeBuffer,
        authTagLength: Int?
    ): KNodeCryptoCipher {
        val opts = buildCipherOptions(authTagLength)
        return NativeCipher(
            mapNodeError {
                nodeCryptoRaw().createCipheriv(algorithm, kBufferToJsView(key), kBufferToJsView(iv), opts)
            }
        )
    }

    override fun createDecipheriv(
        algorithm: String,
        key: KNodeBuffer,
        iv: KNodeBuffer,
        authTagLength: Int?
    ): KNodeCryptoDecipher {
        val opts = buildCipherOptions(authTagLength)
        return NativeDecipher(
            mapNodeError {
                nodeCryptoRaw().createDecipheriv(algorithm, kBufferToJsView(key), kBufferToJsView(iv), opts)
            }
        )
    }

    override fun randomBytes(size: Int): KNodeBuffer =
        mapNodeError { jsViewToKBuffer(nodeCryptoRaw().randomBytes(size)) }

    override fun randomBytesAsync(size: Int): KNodePromise<KNodeBuffer> =
        jsCallbackPromise(
            invoke = { cb -> nodeCryptoRaw().randomBytes(size, cb) },
            mapper = { jsViewToKBuffer(it!!) }
        )

    override fun randomInt(min: Int, max: Int): Int =
        mapNodeError { nodeCryptoRaw().randomInt(min, max) }

    override fun randomUUID(): String =
        nodeCryptoRaw().randomUUID()

    override fun pbkdf2(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        iterations: Int,
        keylen: Int,
        digest: String
    ): KNodePromise<KNodeBuffer> {
        val pJs = kBufferToJsView(password)
        val sJs = kBufferToJsView(salt)
        return jsCallbackPromise(
            invoke = { cb -> nodeCryptoRaw().pbkdf2(pJs, sJs, iterations, keylen, digest, cb) },
            mapper = { jsViewToKBuffer(it!!) }
        )
    }

    override fun pbkdf2Sync(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        iterations: Int,
        keylen: Int,
        digest: String
    ): KNodeBuffer = mapNodeError {
        jsViewToKBuffer(
            nodeCryptoRaw().pbkdf2Sync(kBufferToJsView(password), kBufferToJsView(salt), iterations, keylen, digest)
        )
    }

    override fun scrypt(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        keylen: Int,
        options: KNodeScryptOptions
    ): KNodePromise<KNodeBuffer> {
        val opts = buildScryptOptions(options)
        val pJs = kBufferToJsView(password)
        val sJs = kBufferToJsView(salt)
        return jsCallbackPromise(
            invoke = { cb -> nodeCryptoRaw().scrypt(pJs, sJs, keylen, opts, cb) },
            mapper = { jsViewToKBuffer(it!!) }
        )
    }

    override fun scryptSync(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        keylen: Int,
        options: KNodeScryptOptions
    ): KNodeBuffer = mapNodeError {
        jsViewToKBuffer(
            nodeCryptoRaw().scryptSync(kBufferToJsView(password), kBufferToJsView(salt), keylen, buildScryptOptions(options))
        )
    }

    override fun hkdf(
        digest: String,
        ikm: KNodeBuffer,
        salt: KNodeBuffer,
        info: KNodeBuffer,
        keylen: Int
    ): KNodePromise<KNodeBuffer> {
        val ikmJs = kBufferToJsView(ikm)
        val saltJs = kBufferToJsView(salt)
        val infoJs = kBufferToJsView(info)
        return jsCallbackPromise(
            invoke = { cb -> nodeCryptoRaw().hkdf(digest, ikmJs, saltJs, infoJs, keylen, cb) },
            mapper = { jsViewToKBuffer(it!!) }
        )
    }

    override fun hkdfSync(
        digest: String,
        ikm: KNodeBuffer,
        salt: KNodeBuffer,
        info: KNodeBuffer,
        keylen: Int
    ): KNodeBuffer = mapNodeError {
        jsViewToKBuffer(
            nodeCryptoRaw().hkdfSync(
                digest,
                kBufferToJsView(ikm),
                kBufferToJsView(salt),
                kBufferToJsView(info),
                keylen
            )
        )
    }

    override fun timingSafeEqual(a: KNodeBuffer, b: KNodeBuffer): Boolean =
        mapNodeError { nodeCryptoRaw().timingSafeEqual(kBufferToJsView(a), kBufferToJsView(b)) }

    override fun sign(algorithm: String?, data: KNodeBuffer, privateKeyPem: String): KNodeBuffer =
        mapNodeError { jsViewToKBuffer(nodeCryptoRaw().sign(algorithm, kBufferToJsView(data), privateKeyPem)) }

    override fun verify(
        algorithm: String?,
        data: KNodeBuffer,
        publicKeyPem: String,
        signature: KNodeBuffer
    ): Boolean = mapNodeError {
        nodeCryptoRaw().verify(algorithm, kBufferToJsView(data), publicKeyPem, kBufferToJsView(signature))
    }

    override fun generateKeyPair(type: String, options: KNodeKeyPairOptions): KNodePromise<KNodeCryptoKeyPair> {
        val opts = newJsObjectAs<NodeKeyPairOptionsExternal>()
        if (type.equals("rsa", ignoreCase = true) || type.equals("rsa-pss", ignoreCase = true)) {
            opts.modulusLength = options.modulusLength
            opts.publicExponent = options.publicExponent
        }
        options.namedCurve?.let { opts.namedCurve = it }
        opts.publicKeyEncoding = newJsObjectAs<NodeKeyEncodingExternal>().apply {
            this.type = "spki"
            this.format = "pem"
        }
        opts.privateKeyEncoding = newJsObjectAs<NodeKeyEncodingExternal>().apply {
            this.type = "pkcs8"
            this.format = "pem"
        }

        val resolvers = KNodePromise.withResolvers<KNodeCryptoKeyPair>(NodeJsHelpers.activeEventLoop())
        val cb = jsFn3 { err, pubKey, privKey ->
            if (!jsIsNullOrUndefined(err)) {
                resolvers.reject(mapJsFailure(err))
            } else {
                resolvers.resolve(
                    KNodeCryptoKeyPair(
                        publicKeyPem = jsAsString(pubKey) ?: "",
                        privateKeyPem = jsAsString(privKey) ?: ""
                    )
                )
            }
        }
        mapNodeError { nodeCryptoRaw().generateKeyPair(type, opts, cb) }
        return resolvers.promise
    }

    private fun buildCipherOptions(authTagLength: Int?): NodeCryptoCipherOptionsExternal {
        val opts = newJsObjectAs<NodeCryptoCipherOptionsExternal>()
        authTagLength?.let { opts.authTagLength = it }
        return opts
    }

    private fun buildScryptOptions(options: KNodeScryptOptions): NodeScryptOptionsExternal =
        newJsObjectAs<NodeScryptOptionsExternal>().apply {
            N = options.cost
            r = options.blockSize
            p = options.parallelization
            maxmem = options.maxmem.toDouble()
        }

    private class NativeCipher(private val raw: NodeCryptoCipherExternal) : KNodeCryptoCipher {
        override fun setAAD(buffer: KNodeBuffer): KNodeCryptoCipher {
            mapNodeError { raw.setAAD(kBufferToJsView(buffer)) }
            return this
        }

        override fun setAutoPadding(autoPadding: Boolean): KNodeCryptoCipher {
            raw.setAutoPadding(autoPadding)
            return this
        }

        override fun update(data: KNodeBuffer): KNodeBuffer =
            mapNodeError { jsViewToKBuffer(raw.update(kBufferToJsView(data))) }

        override fun final(): KNodeBuffer =
            mapNodeError { jsViewToKBuffer(raw.final()) }

        override fun getAuthTag(): KNodeBuffer =
            mapNodeError { jsViewToKBuffer(raw.getAuthTag()) }
    }

    private class NativeDecipher(private val raw: NodeCryptoDecipherExternal) : KNodeCryptoDecipher {
        override fun setAAD(buffer: KNodeBuffer): KNodeCryptoDecipher {
            mapNodeError { raw.setAAD(kBufferToJsView(buffer)) }
            return this
        }

        override fun setAuthTag(tag: KNodeBuffer): KNodeCryptoDecipher {
            mapNodeError { raw.setAuthTag(kBufferToJsView(tag)) }
            return this
        }

        override fun setAutoPadding(autoPadding: Boolean): KNodeCryptoDecipher {
            raw.setAutoPadding(autoPadding)
            return this
        }

        override fun update(data: KNodeBuffer): KNodeBuffer =
            mapNodeError { jsViewToKBuffer(raw.update(kBufferToJsView(data))) }

        override fun final(): KNodeBuffer =
            mapNodeError { jsViewToKBuffer(raw.final()) }
    }
}
