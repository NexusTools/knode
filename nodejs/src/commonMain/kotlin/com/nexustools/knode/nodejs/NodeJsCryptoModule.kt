@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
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

/**
 * 1:1 lazy wrapper over Node.js `node:crypto`.
 */
class NodeJsCryptoModule : KNodeCryptoModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:crypto")
    }

    override fun getHashes(): List<String> =
        NodeJsHelpers.toKotlinStringList(NodeJsModuleBridge.call0(rawModule, "getHashes"))

    override fun getCiphers(): List<String> =
        NodeJsHelpers.toKotlinStringList(NodeJsModuleBridge.call0(rawModule, "getCiphers"))

    override fun createHash(algorithm: String): KNodeCryptoHash {
        val raw = NodeJsModuleBridge.call1(rawModule, "createHash", NodeJsModuleBridge.fromString(algorithm))!!
        return NativeHash(raw)
    }

    override fun createHmac(algorithm: String, key: KNodeBuffer): KNodeCryptoHmac {
        val raw = NodeJsModuleBridge.call2(
            rawModule,
            "createHmac",
            NodeJsModuleBridge.fromString(algorithm),
            NodeJsModuleBridge.toUint8Array(key)
        )!!
        return NativeHmac(raw)
    }

    override fun createCipheriv(
        algorithm: String,
        key: KNodeBuffer,
        iv: KNodeBuffer,
        authTagLength: Int?
    ): KNodeCryptoCipher {
        val opts = NodeJsModuleBridge.newObject()
        authTagLength?.let { NodeJsModuleBridge.setProp(opts, "authTagLength", NodeJsModuleBridge.fromInt(it)) }
        val raw = NodeJsModuleBridge.call4(
            rawModule,
            "createCipheriv",
            NodeJsModuleBridge.fromString(algorithm),
            NodeJsModuleBridge.toUint8Array(key),
            NodeJsModuleBridge.toUint8Array(iv),
            opts
        )!!
        return NativeCipher(raw)
    }

    override fun createDecipheriv(
        algorithm: String,
        key: KNodeBuffer,
        iv: KNodeBuffer,
        authTagLength: Int?
    ): KNodeCryptoDecipher {
        val opts = NodeJsModuleBridge.newObject()
        authTagLength?.let { NodeJsModuleBridge.setProp(opts, "authTagLength", NodeJsModuleBridge.fromInt(it)) }
        val raw = NodeJsModuleBridge.call4(
            rawModule,
            "createDecipheriv",
            NodeJsModuleBridge.fromString(algorithm),
            NodeJsModuleBridge.toUint8Array(key),
            NodeJsModuleBridge.toUint8Array(iv),
            opts
        )!!
        return NativeDecipher(raw)
    }

    override fun randomBytes(size: Int): KNodeBuffer {
        val raw = NodeJsModuleBridge.call1(rawModule, "randomBytes", NodeJsModuleBridge.fromInt(size))
        return NodeJsHelpers.toKNodeBufferAny(raw)
    }

    override fun randomBytesAsync(size: Int): KNodePromise<KNodeBuffer> =
        NodeJsModuleBridge.callbackPromise(
            invoke = { cb ->
                NodeJsModuleBridge.call2(rawModule, "randomBytes", NodeJsModuleBridge.fromInt(size), cb)
            },
            mapper = { NodeJsHelpers.toKNodeBufferAny(it) }
        )

    override fun randomInt(min: Int, max: Int): Int =
        NodeJsModuleBridge.asInt(
            NodeJsModuleBridge.call2(
                rawModule,
                "randomInt",
                NodeJsModuleBridge.fromInt(min),
                NodeJsModuleBridge.fromInt(max)
            )
        ) ?: min

    override fun randomUUID(): String =
        NodeJsModuleBridge.asString(NodeJsModuleBridge.call0(rawModule, "randomUUID")) ?: ""

    override fun pbkdf2(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        iterations: Int,
        keylen: Int,
        digest: String
    ): KNodePromise<KNodeBuffer> {
        val args = NodeJsModuleBridge.newArray()
        NodeJsModuleBridge.arrayPush(args, NodeJsModuleBridge.toUint8Array(password))
        NodeJsModuleBridge.arrayPush(args, NodeJsModuleBridge.toUint8Array(salt))
        NodeJsModuleBridge.arrayPush(args, NodeJsModuleBridge.fromInt(iterations))
        NodeJsModuleBridge.arrayPush(args, NodeJsModuleBridge.fromInt(keylen))
        NodeJsModuleBridge.arrayPush(args, NodeJsModuleBridge.fromString(digest))
        return NodeJsModuleBridge.callbackPromise(
            invoke = { cb ->
                NodeJsModuleBridge.arrayPush(args, cb)
                NodeJsModuleBridge.callApply(rawModule, "pbkdf2", args)
            },
            mapper = { NodeJsHelpers.toKNodeBufferAny(it) }
        )
    }

    override fun pbkdf2Sync(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        iterations: Int,
        keylen: Int,
        digest: String
    ): KNodeBuffer {
        val raw = NodeJsModuleBridge.call5(
            rawModule,
            "pbkdf2Sync",
            NodeJsModuleBridge.toUint8Array(password),
            NodeJsModuleBridge.toUint8Array(salt),
            NodeJsModuleBridge.fromInt(iterations),
            NodeJsModuleBridge.fromInt(keylen),
            NodeJsModuleBridge.fromString(digest)
        )
        return NodeJsHelpers.toKNodeBufferAny(raw)
    }

    override fun scrypt(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        keylen: Int,
        options: KNodeScryptOptions
    ): KNodePromise<KNodeBuffer> {
        val opts = buildScryptOptions(options)
        return NodeJsModuleBridge.callbackPromise(
            invoke = { cb ->
                NodeJsModuleBridge.call5(
                    rawModule,
                    "scrypt",
                    NodeJsModuleBridge.toUint8Array(password),
                    NodeJsModuleBridge.toUint8Array(salt),
                    NodeJsModuleBridge.fromInt(keylen),
                    opts,
                    cb
                )
            },
            mapper = { NodeJsHelpers.toKNodeBufferAny(it) }
        )
    }

    override fun scryptSync(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        keylen: Int,
        options: KNodeScryptOptions
    ): KNodeBuffer {
        val opts = buildScryptOptions(options)
        val raw = NodeJsModuleBridge.call4(
            rawModule,
            "scryptSync",
            NodeJsModuleBridge.toUint8Array(password),
            NodeJsModuleBridge.toUint8Array(salt),
            NodeJsModuleBridge.fromInt(keylen),
            opts
        )
        return NodeJsHelpers.toKNodeBufferAny(raw)
    }

    override fun hkdf(
        digest: String,
        ikm: KNodeBuffer,
        salt: KNodeBuffer,
        info: KNodeBuffer,
        keylen: Int
    ): KNodePromise<KNodeBuffer> {
        val args = NodeJsModuleBridge.newArray()
        NodeJsModuleBridge.arrayPush(args, NodeJsModuleBridge.fromString(digest))
        NodeJsModuleBridge.arrayPush(args, NodeJsModuleBridge.toUint8Array(ikm))
        NodeJsModuleBridge.arrayPush(args, NodeJsModuleBridge.toUint8Array(salt))
        NodeJsModuleBridge.arrayPush(args, NodeJsModuleBridge.toUint8Array(info))
        NodeJsModuleBridge.arrayPush(args, NodeJsModuleBridge.fromInt(keylen))
        return NodeJsModuleBridge.callbackPromise(
            invoke = { cb ->
                NodeJsModuleBridge.arrayPush(args, cb)
                NodeJsModuleBridge.callApply(rawModule, "hkdf", args)
            },
            mapper = { NodeJsHelpers.toKNodeBufferAny(it) }
        )
    }

    override fun hkdfSync(
        digest: String,
        ikm: KNodeBuffer,
        salt: KNodeBuffer,
        info: KNodeBuffer,
        keylen: Int
    ): KNodeBuffer {
        val raw = NodeJsModuleBridge.call5(
            rawModule,
            "hkdfSync",
            NodeJsModuleBridge.fromString(digest),
            NodeJsModuleBridge.toUint8Array(ikm),
            NodeJsModuleBridge.toUint8Array(salt),
            NodeJsModuleBridge.toUint8Array(info),
            NodeJsModuleBridge.fromInt(keylen)
        )
        return NodeJsHelpers.toKNodeBufferAny(raw)
    }

    override fun timingSafeEqual(a: KNodeBuffer, b: KNodeBuffer): Boolean =
        NodeJsModuleBridge.asBoolean(
            NodeJsModuleBridge.call2(
                rawModule,
                "timingSafeEqual",
                NodeJsModuleBridge.toUint8Array(a),
                NodeJsModuleBridge.toUint8Array(b)
            )
        ) ?: false

    override fun sign(algorithm: String?, data: KNodeBuffer, privateKeyPem: String): KNodeBuffer {
        val raw = NodeJsModuleBridge.call3(
            rawModule,
            "sign",
            algorithm?.let { NodeJsModuleBridge.fromString(it) },
            NodeJsModuleBridge.toUint8Array(data),
            NodeJsModuleBridge.fromString(privateKeyPem)
        )
        return NodeJsHelpers.toKNodeBufferAny(raw)
    }

    override fun verify(
        algorithm: String?,
        data: KNodeBuffer,
        publicKeyPem: String,
        signature: KNodeBuffer
    ): Boolean = NodeJsModuleBridge.asBoolean(
        NodeJsModuleBridge.call4(
            rawModule,
            "verify",
            algorithm?.let { NodeJsModuleBridge.fromString(it) },
            NodeJsModuleBridge.toUint8Array(data),
            NodeJsModuleBridge.fromString(publicKeyPem),
            NodeJsModuleBridge.toUint8Array(signature)
        )
    ) ?: false

    override fun generateKeyPair(type: String, options: KNodeKeyPairOptions): KNodePromise<KNodeCryptoKeyPair> {
        val opts = NodeJsModuleBridge.newObject()
        if (type.equals("rsa", ignoreCase = true) || type.equals("rsa-pss", ignoreCase = true)) {
            NodeJsModuleBridge.setProp(opts, "modulusLength", NodeJsModuleBridge.fromInt(options.modulusLength))
            NodeJsModuleBridge.setProp(opts, "publicExponent", NodeJsModuleBridge.fromInt(options.publicExponent))
        }
        options.namedCurve?.let {
            NodeJsModuleBridge.setProp(opts, "namedCurve", NodeJsModuleBridge.fromString(it))
        }
        val pubEnc = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(pubEnc, "type", NodeJsModuleBridge.fromString("spki"))
        NodeJsModuleBridge.setProp(pubEnc, "format", NodeJsModuleBridge.fromString("pem"))
        val privEnc = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(privEnc, "type", NodeJsModuleBridge.fromString("pkcs8"))
        NodeJsModuleBridge.setProp(privEnc, "format", NodeJsModuleBridge.fromString("pem"))
        NodeJsModuleBridge.setProp(opts, "publicKeyEncoding", pubEnc)
        NodeJsModuleBridge.setProp(opts, "privateKeyEncoding", privEnc)

        val resolvers = KNodePromise.withResolvers<KNodeCryptoKeyPair>(
            NodeJsHelpers.activeEventLoop()
        )
        val cb = NodeJsModuleBridge.fn3 { err, pubKey, privKey ->
            if (!NodeJsModuleBridge.isNullOrUndefined(err)) {
                resolvers.reject(NodeJsModuleBridge.mapJsFailure(err))
            } else {
                resolvers.resolve(
                    KNodeCryptoKeyPair(
                        publicKeyPem = NodeJsModuleBridge.asString(pubKey) ?: "",
                        privateKeyPem = NodeJsModuleBridge.asString(privKey) ?: ""
                    )
                )
            }
        }
        NodeJsModuleBridge.call3(
            rawModule,
            "generateKeyPair",
            NodeJsModuleBridge.fromString(type),
            opts,
            cb
        )
        return resolvers.promise
    }

    private fun buildScryptOptions(options: KNodeScryptOptions): JsAny {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "N", NodeJsModuleBridge.fromInt(options.cost))
        NodeJsModuleBridge.setProp(opts, "r", NodeJsModuleBridge.fromInt(options.blockSize))
        NodeJsModuleBridge.setProp(opts, "p", NodeJsModuleBridge.fromInt(options.parallelization))
        NodeJsModuleBridge.setProp(opts, "maxmem", NodeJsModuleBridge.fromDouble(options.maxmem.toDouble()))
        return opts
    }

    private class NativeHash(private val raw: JsAny) : KNodeCryptoHash {
        override fun update(data: KNodeBuffer): KNodeCryptoHash {
            NodeJsModuleBridge.call1(raw, "update", NodeJsModuleBridge.toUint8Array(data))
            return this
        }

        override fun update(data: String, encoding: KNodeBufferEncoding): KNodeCryptoHash =
            update(KNodeBuffer.from(data, encoding))

        override fun digest(): KNodeBuffer =
            NodeJsHelpers.toKNodeBufferAny(NodeJsModuleBridge.call0(raw, "digest"))

        override fun digest(encoding: KNodeBufferEncoding): String =
            digest().toString(encoding)

        override fun copy(): KNodeCryptoHash =
            NativeHash(NodeJsModuleBridge.call0(raw, "copy")!!)
    }

    private class NativeHmac(private val raw: JsAny) : KNodeCryptoHmac {
        override fun update(data: KNodeBuffer): KNodeCryptoHmac {
            NodeJsModuleBridge.call1(raw, "update", NodeJsModuleBridge.toUint8Array(data))
            return this
        }

        override fun update(data: String, encoding: KNodeBufferEncoding): KNodeCryptoHmac =
            update(KNodeBuffer.from(data, encoding))

        override fun digest(): KNodeBuffer =
            NodeJsHelpers.toKNodeBufferAny(NodeJsModuleBridge.call0(raw, "digest"))

        override fun digest(encoding: KNodeBufferEncoding): String =
            digest().toString(encoding)
    }

    private class NativeCipher(private val raw: JsAny) : KNodeCryptoCipher {
        override fun setAAD(buffer: KNodeBuffer): KNodeCryptoCipher {
            NodeJsModuleBridge.call1(raw, "setAAD", NodeJsModuleBridge.toUint8Array(buffer))
            return this
        }

        override fun setAutoPadding(autoPadding: Boolean): KNodeCryptoCipher {
            NodeJsModuleBridge.call1(raw, "setAutoPadding", NodeJsModuleBridge.fromBoolean(autoPadding))
            return this
        }

        override fun update(data: KNodeBuffer): KNodeBuffer =
            NodeJsHelpers.toKNodeBufferAny(
                NodeJsModuleBridge.call1(raw, "update", NodeJsModuleBridge.toUint8Array(data))
            )

        override fun final(): KNodeBuffer =
            NodeJsHelpers.toKNodeBufferAny(NodeJsModuleBridge.call0(raw, "final"))

        override fun getAuthTag(): KNodeBuffer =
            NodeJsHelpers.toKNodeBufferAny(NodeJsModuleBridge.call0(raw, "getAuthTag"))
    }

    private class NativeDecipher(private val raw: JsAny) : KNodeCryptoDecipher {
        override fun setAAD(buffer: KNodeBuffer): KNodeCryptoDecipher {
            NodeJsModuleBridge.call1(raw, "setAAD", NodeJsModuleBridge.toUint8Array(buffer))
            return this
        }

        override fun setAuthTag(tag: KNodeBuffer): KNodeCryptoDecipher {
            NodeJsModuleBridge.call1(raw, "setAuthTag", NodeJsModuleBridge.toUint8Array(tag))
            return this
        }

        override fun setAutoPadding(autoPadding: Boolean): KNodeCryptoDecipher {
            NodeJsModuleBridge.call1(raw, "setAutoPadding", NodeJsModuleBridge.fromBoolean(autoPadding))
            return this
        }

        override fun update(data: KNodeBuffer): KNodeBuffer =
            NodeJsHelpers.toKNodeBufferAny(
                NodeJsModuleBridge.call1(raw, "update", NodeJsModuleBridge.toUint8Array(data))
            )

        override fun final(): KNodeBuffer =
            NodeJsHelpers.toKNodeBufferAny(NodeJsModuleBridge.call0(raw, "final"))
    }
}
