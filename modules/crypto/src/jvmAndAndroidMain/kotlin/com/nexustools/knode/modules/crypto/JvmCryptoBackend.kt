package com.nexustools.knode.modules.crypto

import com.nexustools.knode.api.KNodeCryptoCipher
import com.nexustools.knode.api.KNodeCryptoDecipher
import com.nexustools.knode.api.KNodeCryptoHash
import com.nexustools.knode.api.KNodeCryptoHmac
import com.nexustools.knode.api.KNodeCryptoModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.system.io.KNodeIoDispatcher
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPrivateCrtKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal actual fun createPlatformCryptoModule(): KNodeCryptoModule =
    BasePlatformCryptoModule(JvmCryptoBackend())

internal class JvmCryptoBackend : CryptoBackend {
    private val secureRandom = SecureRandom()

    override fun getHashes(): List<String> =
        listOf("md5", "sha1", "sha256", "sha384", "sha512")

    override fun getCiphers(): List<String> = listOf(
        "aes-128-cbc", "aes-192-cbc", "aes-256-cbc",
        "aes-128-ctr", "aes-192-ctr", "aes-256-ctr",
        "aes-128-gcm", "aes-192-gcm", "aes-256-gcm",
        "aes-128-ecb", "aes-192-ecb", "aes-256-ecb",
        "chacha20-poly1305"
    )

    override fun createHash(algorithm: String): KNodeCryptoHash {
        val jca = toJcaDigest(algorithm)
        return JvmHash(jca, MessageDigest.getInstance(jca))
    }

    override fun createHmac(algorithm: String, key: KNodeBuffer): KNodeCryptoHmac {
        val jca = toJcaHmac(algorithm)
        val mac = Mac.getInstance(jca)
        val keyBytes = key.toByteArray()
        mac.init(SecretKeySpec(if (keyBytes.isEmpty()) ByteArray(1) else keyBytes, jca))
        return JvmHmac(mac)
    }

    override fun createCipheriv(
        algorithm: String,
        key: KNodeBuffer,
        iv: KNodeBuffer,
        authTagLength: Int?
    ): KNodeCryptoCipher = JvmCipher(
        JvmCipherEngine(
            spec = CryptoAlgorithmParser.parseCipher(algorithm),
            encryptMode = true,
            keyBytes = key.toByteArray(),
            ivBytes = iv.toByteArray(),
            authTagLength = authTagLength ?: 16
        )
    )

    override fun createDecipheriv(
        algorithm: String,
        key: KNodeBuffer,
        iv: KNodeBuffer,
        authTagLength: Int?
    ): KNodeCryptoDecipher = JvmDecipher(
        JvmCipherEngine(
            spec = CryptoAlgorithmParser.parseCipher(algorithm),
            encryptMode = false,
            keyBytes = key.toByteArray(),
            ivBytes = iv.toByteArray(),
            authTagLength = authTagLength ?: 16
        )
    )

    override fun randomBytes(size: Int): KNodeBuffer {
        val out = ByteArray(size)
        secureRandom.nextBytes(out)
        return KNodeBuffer.from(out)
    }

    override fun pbkdf2Sync(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        iterations: Int,
        keylen: Int,
        digest: String
    ): KNodeBuffer {
        val jcaAlgo = when (CryptoAlgorithmParser.normalizeDigest(digest)) {
            "sha1" -> "PBKDF2WithHmacSHA1"
            "sha256" -> "PBKDF2WithHmacSHA256"
            "sha384" -> "PBKDF2WithHmacSHA384"
            "sha512" -> "PBKDF2WithHmacSHA512"
            else -> throw KNodeException("Unsupported PBKDF2 digest '$digest'", code = "ERR_CRYPTO_INVALID_DIGEST")
        }
        val chars = CharArray(password.length) { i -> (password[i].toInt() and 0xFF).toChar() }
        val rawPass = password.toByteArray()
        val rawSalt = salt.toByteArray()
        val hasNonAscii = rawPass.any { (it.toInt() and 0x80) != 0 }
        if (!hasNonAscii && rawSalt.isNotEmpty()) {
            val spec = PBEKeySpec(chars, rawSalt, iterations, keylen * 8)
            val factory = SecretKeyFactory.getInstance(jcaAlgo)
            return KNodeBuffer.from(factory.generateSecret(spec).encoded)
        }
        return pbkdf2WithHmacBytes(rawPass, rawSalt, iterations, keylen, digest)
    }

    override fun sign(algorithm: String?, data: KNodeBuffer, privateKeyPem: String): KNodeBuffer {
        val privateKey = loadPrivateKey(privateKeyPem)
        val sigAlgo = resolveSignatureAlgorithm(algorithm, privateKey.algorithm)
        val sig = Signature.getInstance(sigAlgo)
        sig.initSign(privateKey, secureRandom)
        sig.update(data.toByteArray())
        return KNodeBuffer.from(sig.sign())
    }

    override fun verify(
        algorithm: String?,
        data: KNodeBuffer,
        publicKeyPem: String,
        signature: KNodeBuffer
    ): Boolean {
        val publicKey = loadPublicKey(publicKeyPem)
        val sigAlgo = resolveSignatureAlgorithm(algorithm, publicKey.algorithm)
        val sig = Signature.getInstance(sigAlgo)
        sig.initVerify(publicKey)
        sig.update(data.toByteArray())
        return try {
            sig.verify(signature.toByteArray())
        } catch (_: GeneralSecurityException) {
            false
        }
    }

    override fun generateKeyPairSync(type: String, options: KNodeKeyPairOptions): KNodeCryptoKeyPair {
        return when (type.trim().lowercase()) {
            "rsa" -> {
                val gen = KeyPairGenerator.getInstance("RSA")
                gen.initialize(options.modulusLength, secureRandom)
                val pair = gen.generateKeyPair()
                KNodeCryptoKeyPair(
                    publicKeyPem = PemDerCodec.formatPem("PUBLIC KEY", pair.public.encoded),
                    privateKeyPem = PemDerCodec.formatPem("PRIVATE KEY", pair.private.encoded)
                )
            }
            "ec" -> {
                val curve = PemDerCodec.normalizeCurveName(options.namedCurve ?: "prime256v1")
                val gen = KeyPairGenerator.getInstance("EC")
                gen.initialize(ECGenParameterSpec(curve), secureRandom)
                val pair = gen.generateKeyPair()
                KNodeCryptoKeyPair(
                    publicKeyPem = PemDerCodec.formatPem("PUBLIC KEY", pair.public.encoded),
                    privateKeyPem = PemDerCodec.formatPem("PRIVATE KEY", pair.private.encoded)
                )
            }
            "ed25519" -> {
                val gen = KeyPairGenerator.getInstance("Ed25519")
                val pair = gen.generateKeyPair()
                KNodeCryptoKeyPair(
                    publicKeyPem = PemDerCodec.formatPem("PUBLIC KEY", pair.public.encoded),
                    privateKeyPem = PemDerCodec.formatPem("PRIVATE KEY", pair.private.encoded)
                )
            }
            else -> throw KNodeException("Unsupported key pair type '$type'", code = "ERR_CRYPTO_INVALID_KEYTYPE")
        }
    }

    override fun <T> submitAsync(work: () -> T): KNodePromise<T> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current(), work)

    private fun pbkdf2WithHmacBytes(
        password: ByteArray,
        salt: ByteArray,
        iterations: Int,
        keylen: Int,
        digest: String
    ): KNodeBuffer {
        val jca = toJcaHmac(digest)
        val mac = Mac.getInstance(jca)
        mac.init(SecretKeySpec(if (password.isEmpty()) ByteArray(1) else password, jca))
        val hLen = mac.macLength
        val blocks = (keylen + hLen - 1) / hLen
        val out = ByteArray(keylen)
        val blockIdxBuf = ByteArray(4)
        var offset = 0
        for (block in 1..blocks) {
            blockIdxBuf[0] = (block ushr 24).toByte()
            blockIdxBuf[1] = (block ushr 16).toByte()
            blockIdxBuf[2] = (block ushr 8).toByte()
            blockIdxBuf[3] = block.toByte()
            mac.reset()
            mac.update(salt)
            mac.update(blockIdxBuf)
            var u = mac.doFinal()
            val t = u.copyOf()
            for (iter in 2..iterations) {
                mac.reset()
                u = mac.doFinal(u)
                for (i in t.indices) {
                    t[i] = (t[i].toInt() xor u[i].toInt()).toByte()
                }
            }
            val copyCount = minOf(hLen, keylen - offset)
            t.copyInto(out, offset, 0, copyCount)
            offset += copyCount
        }
        return KNodeBuffer.from(out)
    }

    private fun loadPrivateKey(pem: String): PrivateKey {
        val block = PemDerCodec.parsePem(pem)
        return when (block.label) {
            "PRIVATE KEY" -> {
                val alg = detectKeyAlgorithmFromPkcs8OrSpki(pem)
                KeyFactory.getInstance(alg).generatePrivate(PKCS8EncodedKeySpec(block.der))
            }
            "RSA PRIVATE KEY" -> {
                val wrapped = PemDerCodec.wrapPkcs1PrivateToPkcs8(block.der)
                KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(wrapped))
            }
            else -> throw KNodeException("Unsupported private key PEM format '${block.label}'", code = "ERR_CRYPTO_INVALID_KEY")
        }
    }

    private fun loadPublicKey(pem: String): PublicKey {
        val block = PemDerCodec.parsePem(pem)
        return when (block.label) {
            "PUBLIC KEY" -> {
                val alg = detectKeyAlgorithmFromPkcs8OrSpki(pem)
                KeyFactory.getInstance(alg).generatePublic(X509EncodedKeySpec(block.der))
            }
            "RSA PUBLIC KEY" -> {
                val comps = PemDerCodec.extractRsaPublicComponents(pem)
                val spki = PemDerCodec.buildRsaSpkiDer(comps.modulusBe, comps.exponentBe)
                KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(spki))
            }
            else -> throw KNodeException("Unsupported public key PEM format '${block.label}'", code = "ERR_CRYPTO_INVALID_KEY")
        }
    }

    private fun detectKeyAlgorithmFromPkcs8OrSpki(pem: String): String {
        val der = PemDerCodec.parsePem(pem).der
        val textHex = der.take(64).joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        return when {
            textHex.contains("2a864886f70d010101") -> "RSA"
            textHex.contains("2a8648ce3d0201") -> "EC"
            textHex.contains("2b6570") -> "Ed25519"
            else -> "RSA"
        }
    }

    private fun resolveSignatureAlgorithm(algorithm: String?, keyAlgorithm: String): String {
        if (keyAlgorithm.equals("Ed25519", ignoreCase = true) || algorithm == null) {
            if (keyAlgorithm.equals("Ed25519", ignoreCase = true)) return "Ed25519"
            val norm = CryptoAlgorithmParser.normalizeDigest(algorithm ?: "sha256")
            return when (keyAlgorithm.uppercase()) {
                "RSA" -> "${norm.uppercase()}withRSA"
                "EC" -> "${norm.uppercase()}withECDSA"
                else -> "${norm.uppercase()}with$keyAlgorithm"
            }
        }
        val norm = CryptoAlgorithmParser.normalizeDigest(algorithm)
        return when (keyAlgorithm.uppercase()) {
            "RSA" -> "${norm.uppercase()}withRSA"
            "EC" -> "${norm.uppercase()}withECDSA"
            else -> "${norm.uppercase()}with$keyAlgorithm"
        }
    }

    private fun toJcaDigest(algorithm: String): String = when (CryptoAlgorithmParser.normalizeDigest(algorithm)) {
        "md5" -> "MD5"
        "sha1" -> "SHA-1"
        "sha256" -> "SHA-256"
        "sha384" -> "SHA-384"
        "sha512" -> "SHA-512"
        else -> throw KNodeException("Unsupported digest '$algorithm'", code = "ERR_CRYPTO_HASH_UNKNOWN")
    }

    private fun toJcaHmac(algorithm: String): String = when (CryptoAlgorithmParser.normalizeDigest(algorithm)) {
        "md5" -> "HmacMD5"
        "sha1" -> "HmacSHA1"
        "sha256" -> "HmacSHA256"
        "sha384" -> "HmacSHA384"
        "sha512" -> "HmacSHA512"
        else -> throw KNodeException("Unsupported HMAC digest '$algorithm'", code = "ERR_CRYPTO_HASH_UNKNOWN")
    }

    private class JvmHash(
        private val jcaAlg: String,
        private val md: MessageDigest,
        private val replayLog: ByteArrayOutputStream = ByteArrayOutputStream()
    ) : KNodeCryptoHash {
        private var finalized = false

        override fun update(data: KNodeBuffer): KNodeCryptoHash {
            if (finalized) throw KNodeException("Digest already called", code = "ERR_CRYPTO_HASH_FINALIZED")
            val bytes = data.toByteArray()
            md.update(bytes)
            replayLog.write(bytes)
            return this
        }

        override fun update(data: String, encoding: KNodeBufferEncoding): KNodeCryptoHash =
            update(KNodeBuffer.from(data, encoding))

        override fun digest(): KNodeBuffer {
            if (finalized) throw KNodeException("Digest already called", code = "ERR_CRYPTO_HASH_FINALIZED")
            finalized = true
            return KNodeBuffer.from(md.digest())
        }

        override fun digest(encoding: KNodeBufferEncoding): String = digest().toString(encoding)

        override fun copy(): KNodeCryptoHash {
            if (finalized) throw KNodeException("Digest already called", code = "ERR_CRYPTO_HASH_FINALIZED")
            val cloned = try {
                md.clone() as MessageDigest
            } catch (_: CloneNotSupportedException) {
                MessageDigest.getInstance(jcaAlg).apply { update(replayLog.toByteArray()) }
            }
            val copyLog = ByteArrayOutputStream().apply { write(replayLog.toByteArray()) }
            return JvmHash(jcaAlg, cloned, copyLog)
        }
    }

    private class JvmHmac(private val mac: Mac) : KNodeCryptoHmac {
        private var finalized = false

        override fun update(data: KNodeBuffer): KNodeCryptoHmac {
            if (finalized) throw KNodeException("Digest already called", code = "ERR_CRYPTO_HASH_FINALIZED")
            mac.update(data.toByteArray())
            return this
        }

        override fun update(data: String, encoding: KNodeBufferEncoding): KNodeCryptoHmac =
            update(KNodeBuffer.from(data, encoding))

        override fun digest(): KNodeBuffer {
            if (finalized) throw KNodeException("Digest already called", code = "ERR_CRYPTO_HASH_FINALIZED")
            finalized = true
            return KNodeBuffer.from(mac.doFinal())
        }

        override fun digest(encoding: KNodeBufferEncoding): String = digest().toString(encoding)
    }

    private class JvmCipher(private val engine: JvmCipherEngine) : KNodeCryptoCipher {
        override fun setAAD(buffer: KNodeBuffer): KNodeCryptoCipher {
            engine.setAAD(buffer)
            return this
        }

        override fun setAutoPadding(autoPadding: Boolean): KNodeCryptoCipher {
            engine.setAutoPadding(autoPadding)
            return this
        }

        override fun update(data: KNodeBuffer): KNodeBuffer = engine.update(data)
        override fun final(): KNodeBuffer = engine.final()
        override fun getAuthTag(): KNodeBuffer = engine.getAuthTag()
    }

    private class JvmDecipher(private val engine: JvmCipherEngine) : KNodeCryptoDecipher {
        override fun setAAD(buffer: KNodeBuffer): KNodeCryptoDecipher {
            engine.setAAD(buffer)
            return this
        }

        override fun setAuthTag(tag: KNodeBuffer): KNodeCryptoDecipher {
            engine.setAuthTag(tag)
            return this
        }

        override fun setAutoPadding(autoPadding: Boolean): KNodeCryptoDecipher {
            engine.setAutoPadding(autoPadding)
            return this
        }

        override fun update(data: KNodeBuffer): KNodeBuffer = engine.update(data)
        override fun final(): KNodeBuffer = engine.final()
    }

    private class JvmCipherEngine(
        private val spec: CryptoAlgorithmParser.CipherSpec,
        private val encryptMode: Boolean,
        private val keyBytes: ByteArray,
        private val ivBytes: ByteArray,
        private val authTagLength: Int
    ) {
        private var autoPadding = true
        private var aad: ByteArray? = null
        private var expectedAuthTag: ByteArray? = null
        private var generatedAuthTag: ByteArray? = null
        private var cipherInstance: Cipher? = null
        private var finalized = false
        private val aeadStreamBuffer = ByteArrayOutputStream()

        init {
            if (keyBytes.size != spec.keyBytes) {
                throw KNodeException("Invalid key length ${keyBytes.size}, expected ${spec.keyBytes}", code = "ERR_CRYPTO_INVALID_KEYLEN")
            }
        }

        private val isAead: Boolean
            get() = spec.mode == "gcm" || spec.mode == "poly1305"

        private fun ensureInitialized(): Cipher {
            cipherInstance?.let { return it }
            val jcaTransformation = when {
                spec.family == "chacha20" -> "ChaCha20-Poly1305"
                spec.mode == "cbc" -> if (autoPadding) "AES/CBC/PKCS5Padding" else "AES/CBC/NoPadding"
                spec.mode == "ctr" -> "AES/CTR/NoPadding"
                spec.mode == "gcm" -> "AES/GCM/NoPadding"
                spec.mode == "ecb" -> if (autoPadding) "AES/ECB/PKCS5Padding" else "AES/ECB/NoPadding"
                else -> throw KNodeException("Unsupported cipher mode ${spec.mode}", code = "ERR_CRYPTO_UNKNOWN_CIPHER")
            }
            val keySpec = SecretKeySpec(keyBytes, if (spec.family == "chacha20") "ChaCha20" else "AES")
            val params = when (spec.mode) {
                "ecb" -> null
                "gcm" -> GCMParameterSpec(authTagLength * 8, ivBytes)
                else -> IvParameterSpec(ivBytes)
            }
            val c = Cipher.getInstance(jcaTransformation)
            c.init(if (encryptMode) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE, keySpec, params)
            aad?.let { c.updateAAD(it) }
            cipherInstance = c
            return c
        }

        fun setAAD(buffer: KNodeBuffer) {
            if (cipherInstance != null || finalized) {
                throw KNodeException("Cannot set AAD after update/final", code = "ERR_CRYPTO_INVALID_STATE")
            }
            aad = buffer.toByteArray()
        }

        fun setAuthTag(tag: KNodeBuffer) {
            if (encryptMode) {
                throw KNodeException("setAuthTag is only valid on decipher", code = "ERR_CRYPTO_INVALID_STATE")
            }
            expectedAuthTag = tag.toByteArray()
        }

        fun setAutoPadding(autoPadding: Boolean) {
            this.autoPadding = autoPadding
        }

        fun update(data: KNodeBuffer): KNodeBuffer {
            if (finalized) throw KNodeException("Cipher already finalized", code = "ERR_CRYPTO_INVALID_STATE")
            val raw = data.toByteArray()
            if (raw.isEmpty()) return KNodeBuffer.EMPTY
            if (isAead) {
                aeadStreamBuffer.write(raw)
                return KNodeBuffer.EMPTY
            }
            val c = ensureInitialized()
            val out = c.update(raw) ?: ByteArray(0)
            return KNodeBuffer.from(out)
        }

        fun final(): KNodeBuffer {
            if (finalized) throw KNodeException("Cipher already finalized", code = "ERR_CRYPTO_INVALID_STATE")
            finalized = true
            val c = ensureInitialized()
            if (isAead) {
                val input = aeadStreamBuffer.toByteArray()
                if (encryptMode) {
                    val full = c.doFinal(input)
                    val tagOffset = full.size - authTagLength
                    val ciphertext = full.copyOfRange(0, tagOffset)
                    generatedAuthTag = full.copyOfRange(tagOffset, full.size)
                    return KNodeBuffer.from(ciphertext)
                } else {
                    val tag = expectedAuthTag
                        ?: throw KNodeException("Unsupported state or unable to authenticate data", code = "ERR_CRYPTO_INVALID_STATE")
                    val combined = ByteArray(input.size + tag.size)
                    input.copyInto(combined, 0)
                    tag.copyInto(combined, input.size)
                    return try {
                        KNodeBuffer.from(c.doFinal(combined))
                    } catch (err: GeneralSecurityException) {
                        throw KNodeException(
                            "Unsupported state or unable to authenticate data: ${err.message}",
                            code = "ERR_OSSL_BAD_DECRYPT",
                            cause = err
                        )
                    }
                }
            }
            return try {
                KNodeBuffer.from(c.doFinal())
            } catch (err: GeneralSecurityException) {
                throw KNodeException(
                    "Cipher finalize failed: ${err.message}",
                    code = "ERR_OSSL_BAD_DECRYPT",
                    cause = err
                )
            }
        }

        fun getAuthTag(): KNodeBuffer {
            if (!encryptMode || !finalized) {
                throw KNodeException("Invalid state for getAuthTag()", code = "ERR_CRYPTO_INVALID_STATE")
            }
            return KNodeBuffer.from(
                generatedAuthTag ?: throw KNodeException("No auth tag for non-AEAD cipher", code = "ERR_CRYPTO_INVALID_STATE")
            )
        }
    }
}
