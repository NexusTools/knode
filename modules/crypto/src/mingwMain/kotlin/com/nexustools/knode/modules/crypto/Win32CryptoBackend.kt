@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.crypto

import com.nexustools.knode.api.KNodeCryptoCipher
import com.nexustools.knode.api.KNodeCryptoDecipher
import com.nexustools.knode.api.KNodeCryptoHash
import com.nexustools.knode.api.KNodeCryptoHmac
import com.nexustools.knode.api.KNodeCryptoModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.desktop.windows.Win32DynamicLibraryLoader
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.system.io.KNodeIoDispatcher
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.cstr
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.cinterop.wcstr

internal actual fun createPlatformCryptoModule(): KNodeCryptoModule =
    BasePlatformCryptoModule(Win32CryptoBackend())

internal class Win32CryptoBackend : CryptoBackend {
    override fun getHashes(): List<String> =
        listOf("md5", "sha1", "sha256", "sha384", "sha512")

    override fun getCiphers(): List<String> = listOf(
        "aes-128-cbc", "aes-192-cbc", "aes-256-cbc",
        "aes-128-ctr", "aes-192-ctr", "aes-256-ctr",
        "aes-128-gcm", "aes-192-gcm", "aes-256-gcm",
        "aes-128-ecb", "aes-192-ecb", "aes-256-ecb"
    )

    override fun createHash(algorithm: String): KNodeCryptoHash {
        val cngAlg = toCngDigestName(algorithm)
        val algHandle = openAlgProvider(cngAlg, hmac = false)
        val sharedAlg = SharedAlgHandle(algHandle)
        return Win32Hash(sharedAlg, createHashHandle(algHandle, secretKey = null))
    }

    override fun createHmac(algorithm: String, key: KNodeBuffer): KNodeCryptoHmac {
        val cngAlg = toCngDigestName(algorithm)
        val algHandle = openAlgProvider(cngAlg, hmac = true)
        return Win32Hmac(algHandle, key.toByteArray())
    }

    override fun createCipheriv(
        algorithm: String,
        key: KNodeBuffer,
        iv: KNodeBuffer,
        authTagLength: Int?
    ): KNodeCryptoCipher = Win32Cipher(
        Win32CipherEngine(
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
    ): KNodeCryptoDecipher = Win32Decipher(
        Win32CipherEngine(
            spec = CryptoAlgorithmParser.parseCipher(algorithm),
            encryptMode = false,
            keyBytes = key.toByteArray(),
            ivBytes = iv.toByteArray(),
            authTagLength = authTagLength ?: 16
        )
    )

    override fun randomBytes(size: Int): KNodeBuffer {
        if (size == 0) return KNodeBuffer.EMPTY
        val out = ByteArray(size)
        val status = out.usePinned { pinned ->
            fnBCryptGenRandom(null, pinned.addressOf(0), size.toUInt(), BCRYPT_USE_SYSTEM_PREFERRED_RNG)
        }
        checkNtStatus("BCryptGenRandom", status)
        return KNodeBuffer.from(out)
    }

    override fun pbkdf2Sync(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        iterations: Int,
        keylen: Int,
        digest: String
    ): KNodeBuffer {
        val cngAlg = toCngDigestName(digest)
        val alg = openAlgProvider(cngAlg, hmac = true)
        try {
            val pwdBytes = password.toByteArray()
            val saltBytes = salt.toByteArray()
            val derived = ByteArray(keylen)
            val status = pwdBytes.usePinned { pPin ->
                saltBytes.usePinned { sPin ->
                    derived.usePinned { dPin ->
                        fnBCryptDeriveKeyPBKDF2(
                            alg,
                            if (pwdBytes.isEmpty()) null else pPin.addressOf(0),
                            pwdBytes.size.toUInt(),
                            if (saltBytes.isEmpty()) null else sPin.addressOf(0),
                            saltBytes.size.toUInt(),
                            iterations.toULong(),
                            dPin.addressOf(0),
                            keylen.toUInt(),
                            0u
                        )
                    }
                }
            }
            checkNtStatus("BCryptDeriveKeyPBKDF2", status)
            return KNodeBuffer.from(derived)
        } finally {
            fnBCryptCloseAlgorithmProvider(alg, 0u)
        }
    }

    override fun sign(algorithm: String?, data: KNodeBuffer, privateKeyPem: String): KNodeBuffer {
        if (Ed25519Codec.isEd25519Pem(privateKeyPem)) {
            return KNodeBuffer.from(
                Ed25519Codec.signPem(data.toByteArray(), privateKeyPem) { msg ->
                    createHash("sha512").update(KNodeBuffer.from(msg)).digest().toByteArray()
                }
            )
        }
        val cngDigest = toCngDigestName(algorithm ?: "sha256")
        val digestBytes = createHash(algorithm ?: "sha256").update(data).digest().toByteArray()
        return if (PemDerCodec.isRsaPem(privateKeyPem)) {
            signRsa(cngDigest, digestBytes, privateKeyPem)
        } else {
            signEc(digestBytes, privateKeyPem)
        }
    }

    override fun verify(
        algorithm: String?,
        data: KNodeBuffer,
        publicKeyPem: String,
        signature: KNodeBuffer
    ): Boolean {
        if (Ed25519Codec.isEd25519Pem(publicKeyPem)) {
            return Ed25519Codec.verifyPem(data.toByteArray(), publicKeyPem, signature.toByteArray()) { msg ->
                createHash("sha512").update(KNodeBuffer.from(msg)).digest().toByteArray()
            }
        }
        val cngDigest = toCngDigestName(algorithm ?: "sha256")
        val digestBytes = createHash(algorithm ?: "sha256").update(data).digest().toByteArray()
        return if (PemDerCodec.isRsaPem(publicKeyPem)) {
            verifyRsa(cngDigest, digestBytes, publicKeyPem, signature.toByteArray())
        } else {
            verifyEc(digestBytes, publicKeyPem, signature.toByteArray())
        }
    }

    override fun generateKeyPairSync(type: String, options: KNodeKeyPairOptions): KNodeCryptoKeyPair {
        return when (type.trim().lowercase()) {
            "rsa" -> generateRsaKeyPair(options.modulusLength)
            "ec" -> generateEcKeyPair(options.namedCurve ?: "prime256v1")
            "ed25519" -> {
                val (pubPem, privPem) = Ed25519Codec.generateKeyPairPem(randomBytes(32).toByteArray()) { msg ->
                    createHash("sha512").update(KNodeBuffer.from(msg)).digest().toByteArray()
                }
                KNodeCryptoKeyPair(publicKeyPem = pubPem, privateKeyPem = privPem)
            }
            else -> throw KNodeException("Unsupported key pair type '$type' on Win32 CNG", code = "ERR_CRYPTO_INVALID_KEYTYPE")
        }
    }

    override fun <T> submitAsync(work: () -> T): KNodePromise<T> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current(), work)

    private fun generateRsaKeyPair(bits: Int): KNodeCryptoKeyPair {
        val alg = openAlgProvider("RSA", hmac = false)
        var keyHandle: COpaquePointer? = null
        try {
            keyHandle = memScoped {
                val hVar = alloc<COpaquePointerVar>()
                checkNtStatus("BCryptGenerateKeyPair", fnBCryptGenerateKeyPair(alg, hVar.ptr, bits.toUInt(), 0u))
                hVar.value!!
            }
            checkNtStatus("BCryptFinalizeKeyPair", fnBCryptFinalizeKeyPair(keyHandle, 0u))
            val privBlob = exportKeyBlob(keyHandle, "RSAFULLPRIVATEBLOB")
            // BCRYPT_RSAKEY_BLOB header (24 bytes):
            // 0: Magic (4), 4: BitLength (4), 8: cbPublicExp (4), 12: cbModulus (4), 16: cbPrime1 (4), 20: cbPrime2 (4)
            val cbPubExp = readInt32LE(privBlob, 8)
            val cbMod = readInt32LE(privBlob, 12)
            val cbP = readInt32LE(privBlob, 16)
            val cbQ = readInt32LE(privBlob, 20)
            var off = 24
            val eBe = privBlob.copyOfRange(off, off + cbPubExp); off += cbPubExp
            val nBe = privBlob.copyOfRange(off, off + cbMod); off += cbMod
            val pBe = privBlob.copyOfRange(off, off + cbP); off += cbP
            val qBe = privBlob.copyOfRange(off, off + cbQ); off += cbQ
            val dpBe = privBlob.copyOfRange(off, off + cbP); off += cbP
            val dqBe = privBlob.copyOfRange(off, off + cbQ); off += cbQ
            val qInvBe = privBlob.copyOfRange(off, off + cbP); off += cbP
            val dBe = privBlob.copyOfRange(off, off + cbMod)

            val spkiDer = PemDerCodec.buildRsaSpkiDer(nBe, eBe)
            val pkcs8Der = PemDerCodec.buildRsaPkcs8Der(nBe, eBe, pBe, qBe, dBe, dpBe, dqBe, qInvBe)
            return KNodeCryptoKeyPair(
                publicKeyPem = PemDerCodec.formatPem("PUBLIC KEY", spkiDer),
                privateKeyPem = PemDerCodec.formatPem("PRIVATE KEY", pkcs8Der)
            )
        } finally {
            if (keyHandle != null) fnBCryptDestroyKey(keyHandle)
            fnBCryptCloseAlgorithmProvider(alg, 0u)
        }
    }

    private fun generateEcKeyPair(curveRaw: String): KNodeCryptoKeyPair {
        val curve = PemDerCodec.normalizeCurveName(curveRaw)
        val cngAlg = when (curve) {
            "secp256r1" -> "ECDSA_P256"
            "secp384r1" -> "ECDSA_P384"
            "secp521r1" -> "ECDSA_P521"
            else -> throw KNodeException("Unsupported EC curve '$curveRaw'", code = "ERR_CRYPTO_INVALID_CURVE")
        }
        val bits = when (curve) {
            "secp256r1" -> 256
            "secp384r1" -> 384
            "secp521r1" -> 521
            else -> 256
        }
        val alg = openAlgProvider(cngAlg, hmac = false)
        var keyHandle: COpaquePointer? = null
        try {
            keyHandle = memScoped {
                val hVar = alloc<COpaquePointerVar>()
                checkNtStatus("BCryptGenerateKeyPair", fnBCryptGenerateKeyPair(alg, hVar.ptr, bits.toUInt(), 0u))
                hVar.value!!
            }
            checkNtStatus("BCryptFinalizeKeyPair", fnBCryptFinalizeKeyPair(keyHandle, 0u))
            val privBlob = exportKeyBlob(keyHandle, "ECCPRIVATEBLOB")
            // BCRYPT_ECCKEY_BLOB (8 bytes): Magic(4), cbKey(4), followed by X(cbKey), Y(cbKey), d(cbKey)
            val cbKey = readInt32LE(privBlob, 4)
            val xBe = privBlob.copyOfRange(8, 8 + cbKey)
            val yBe = privBlob.copyOfRange(8 + cbKey, 8 + cbKey * 2)
            val dBe = privBlob.copyOfRange(8 + cbKey * 2, 8 + cbKey * 3)
            val spkiDer = PemDerCodec.buildEcSpkiDer(curve, xBe, yBe)
            val pkcs8Der = PemDerCodec.buildEcPkcs8Der(curve, xBe, yBe, dBe)
            return KNodeCryptoKeyPair(
                publicKeyPem = PemDerCodec.formatPem("PUBLIC KEY", spkiDer),
                privateKeyPem = PemDerCodec.formatPem("PRIVATE KEY", pkcs8Der)
            )
        } finally {
            if (keyHandle != null) fnBCryptDestroyKey(keyHandle)
            fnBCryptCloseAlgorithmProvider(alg, 0u)
        }
    }

    private fun signRsa(cngDigest: String, hash: ByteArray, pem: String): KNodeBuffer {
        val comps = PemDerCodec.extractRsaPrivateComponents(pem)
        val pBe = comps.pBe ?: throw KNodeException("Private RSA key required", code = "ERR_CRYPTO_INVALID_KEY")
        val qBe = comps.qBe ?: throw KNodeException("Private RSA key required", code = "ERR_CRYPTO_INVALID_KEY")
        // Build BCRYPT_RSAPRIVATE_BLOB (Magic=0x32415352 "RSA2")
        val nBe = comps.modulusBe
        val eBe = comps.exponentBe
        val blob = ByteArray(24 + eBe.size + nBe.size + pBe.size + qBe.size)
        writeInt32LE(blob, 0, 0x32415352)
        writeInt32LE(blob, 4, nBe.size * 8)
        writeInt32LE(blob, 8, eBe.size)
        writeInt32LE(blob, 12, nBe.size)
        writeInt32LE(blob, 16, pBe.size)
        writeInt32LE(blob, 20, qBe.size)
        var off = 24
        eBe.copyInto(blob, off); off += eBe.size
        nBe.copyInto(blob, off); off += nBe.size
        pBe.copyInto(blob, off); off += pBe.size
        qBe.copyInto(blob, off)

        val alg = openAlgProvider("RSA", hmac = false)
        var keyHandle: COpaquePointer? = null
        try {
            keyHandle = importKeyPair(alg, "RSAPRIVATEBLOB", blob)
            return KNodeBuffer.from(signHashRsaPkcs1(keyHandle, cngDigest, hash))
        } finally {
            if (keyHandle != null) fnBCryptDestroyKey(keyHandle)
            fnBCryptCloseAlgorithmProvider(alg, 0u)
        }
    }

    private fun verifyRsa(cngDigest: String, hash: ByteArray, pem: String, sig: ByteArray): Boolean {
        val comps = PemDerCodec.extractRsaPublicComponents(pem)
        val nBe = comps.modulusBe
        val eBe = comps.exponentBe
        val blob = ByteArray(24 + eBe.size + nBe.size)
        writeInt32LE(blob, 0, 0x31415352) // "RSA1"
        writeInt32LE(blob, 4, nBe.size * 8)
        writeInt32LE(blob, 8, eBe.size)
        writeInt32LE(blob, 12, nBe.size)
        eBe.copyInto(blob, 24)
        nBe.copyInto(blob, 24 + eBe.size)

        val alg = openAlgProvider("RSA", hmac = false)
        var keyHandle: COpaquePointer? = null
        try {
            keyHandle = importKeyPair(alg, "RSAPUBLICBLOB", blob)
            return verifyHashRsaPkcs1(keyHandle, cngDigest, hash, sig)
        } finally {
            if (keyHandle != null) fnBCryptDestroyKey(keyHandle)
            fnBCryptCloseAlgorithmProvider(alg, 0u)
        }
    }

    private fun signEc(hash: ByteArray, pem: String): KNodeBuffer {
        val comps = PemDerCodec.extractEcComponents(pem)
        val dBe = comps.dBe ?: throw KNodeException("EC private key required", code = "ERR_CRYPTO_INVALID_KEY")
        val (algName, privMagic) = ecCngInfo(comps.curveName)
        val cLen = comps.coordSize
        val blob = ByteArray(8 + cLen * 3)
        writeInt32LE(blob, 0, privMagic)
        writeInt32LE(blob, 4, cLen)
        PemDerCodec.padLeft(comps.xBe, cLen).copyInto(blob, 8)
        PemDerCodec.padLeft(comps.yBe, cLen).copyInto(blob, 8 + cLen)
        PemDerCodec.padLeft(dBe, cLen).copyInto(blob, 8 + cLen * 2)

        val alg = openAlgProvider(algName, hmac = false)
        var keyHandle: COpaquePointer? = null
        try {
            keyHandle = importKeyPair(alg, "ECCPRIVATEBLOB", blob)
            val rawP1363 = signHashEc(keyHandle, hash)
            return KNodeBuffer.from(PemDerCodec.ecdsaP1363ToDer(rawP1363))
        } finally {
            if (keyHandle != null) fnBCryptDestroyKey(keyHandle)
            fnBCryptCloseAlgorithmProvider(alg, 0u)
        }
    }

    private fun verifyEc(hash: ByteArray, pem: String, sigDer: ByteArray): Boolean {
        val comps = PemDerCodec.extractEcComponents(pem)
        val (algName, _, pubMagic) = ecCngTriple(comps.curveName)
        val cLen = comps.coordSize
        val blob = ByteArray(8 + cLen * 2)
        writeInt32LE(blob, 0, pubMagic)
        writeInt32LE(blob, 4, cLen)
        PemDerCodec.padLeft(comps.xBe, cLen).copyInto(blob, 8)
        PemDerCodec.padLeft(comps.yBe, cLen).copyInto(blob, 8 + cLen)

        val p1363 = try {
            PemDerCodec.ecdsaDerToP1363(sigDer, cLen)
        } catch (_: KNodeException) {
            return false
        }
        val alg = openAlgProvider(algName, hmac = false)
        var keyHandle: COpaquePointer? = null
        try {
            keyHandle = importKeyPair(alg, "ECCPUBLICBLOB", blob)
            val status = hash.usePinned { hPin ->
                p1363.usePinned { sPin ->
                    fnBCryptVerifySignature(
                        keyHandle,
                        null,
                        hPin.addressOf(0),
                        hash.size.toUInt(),
                        sPin.addressOf(0),
                        p1363.size.toUInt(),
                        0u
                    )
                }
            }
            return status == 0
        } finally {
            if (keyHandle != null) fnBCryptDestroyKey(keyHandle)
            fnBCryptCloseAlgorithmProvider(alg, 0u)
        }
    }

    private fun ecCngInfo(curve: String): Pair<String, Int> = when (curve) {
        "secp256r1" -> "ECDSA_P256" to 0x32534345 // ECS2
        "secp384r1" -> "ECDSA_P384" to 0x34534345 // ECS4
        "secp521r1" -> "ECDSA_P521" to 0x36534345 // ECS6
        else -> throw KNodeException("Unsupported EC curve '$curve'", code = "ERR_CRYPTO_INVALID_CURVE")
    }

    private fun ecCngTriple(curve: String): Triple<String, Int, Int> = when (curve) {
        "secp256r1" -> Triple("ECDSA_P256", 0x32534345, 0x31534345) // ECS2, ECS1
        "secp384r1" -> Triple("ECDSA_P384", 0x34534345, 0x33534345) // ECS4, ECS3
        "secp521r1" -> Triple("ECDSA_P521", 0x36534345, 0x35534345) // ECS6, ECS5
        else -> throw KNodeException("Unsupported EC curve '$curve'", code = "ERR_CRYPTO_INVALID_CURVE")
    }

    private fun signHashRsaPkcs1(keyHandle: COpaquePointer, cngAlg: String, hash: ByteArray): ByteArray = memScoped {
        val algW = cngAlg.wcstr.ptr
        val padInfo = alloc<COpaquePointerVar>()
        padInfo.value = algW
        val outLenVar = alloc<UIntVar>()
        hash.usePinned { hPin ->
            checkNtStatus(
                "BCryptSignHash",
                fnBCryptSignHash(
                    keyHandle,
                    padInfo.ptr,
                    hPin.addressOf(0),
                    hash.size.toUInt(),
                    null,
                    0u,
                    outLenVar.ptr,
                    BCRYPT_PAD_PKCS1
                )
            )
            val sig = ByteArray(outLenVar.value.toInt())
            sig.usePinned { sPin ->
                checkNtStatus(
                    "BCryptSignHash",
                    fnBCryptSignHash(
                        keyHandle,
                        padInfo.ptr,
                        hPin.addressOf(0),
                        hash.size.toUInt(),
                        sPin.addressOf(0),
                        sig.size.toUInt(),
                        outLenVar.ptr,
                        BCRYPT_PAD_PKCS1
                    )
                )
            }
            sig.copyOf(outLenVar.value.toInt())
        }
    }

    private fun verifyHashRsaPkcs1(keyHandle: COpaquePointer, cngAlg: String, hash: ByteArray, sig: ByteArray): Boolean = memScoped {
        val algW = cngAlg.wcstr.ptr
        val padInfo = alloc<COpaquePointerVar>()
        padInfo.value = algW
        val status = hash.usePinned { hPin ->
            sig.usePinned { sPin ->
                fnBCryptVerifySignature(
                    keyHandle,
                    padInfo.ptr,
                    hPin.addressOf(0),
                    hash.size.toUInt(),
                    sPin.addressOf(0),
                    sig.size.toUInt(),
                    BCRYPT_PAD_PKCS1
                )
            }
        }
        status == 0
    }

    private fun signHashEc(keyHandle: COpaquePointer, hash: ByteArray): ByteArray = memScoped {
        val outLenVar = alloc<UIntVar>()
        hash.usePinned { hPin ->
            checkNtStatus(
                "BCryptSignHash",
                fnBCryptSignHash(keyHandle, null, hPin.addressOf(0), hash.size.toUInt(), null, 0u, outLenVar.ptr, 0u)
            )
            val sig = ByteArray(outLenVar.value.toInt())
            sig.usePinned { sPin ->
                checkNtStatus(
                    "BCryptSignHash",
                    fnBCryptSignHash(
                        keyHandle,
                        null,
                        hPin.addressOf(0),
                        hash.size.toUInt(),
                        sPin.addressOf(0),
                        sig.size.toUInt(),
                        outLenVar.ptr,
                        0u
                    )
                )
            }
            sig.copyOf(outLenVar.value.toInt())
        }
    }

    private fun exportKeyBlob(keyHandle: COpaquePointer, blobType: String): ByteArray = memScoped {
        val typeW = blobType.wcstr.ptr
        val lenVar = alloc<UIntVar>()
        checkNtStatus("BCryptExportKey", fnBCryptExportKey(keyHandle, null, typeW, null, 0u, lenVar.ptr, 0u))
        val buf = ByteArray(lenVar.value.toInt())
        buf.usePinned { pinned ->
            checkNtStatus(
                "BCryptExportKey",
                fnBCryptExportKey(keyHandle, null, typeW, pinned.addressOf(0), buf.size.toUInt(), lenVar.ptr, 0u)
            )
        }
        buf.copyOf(lenVar.value.toInt())
    }

    private fun importKeyPair(algHandle: COpaquePointer, blobType: String, blob: ByteArray): COpaquePointer = memScoped {
        val keyVar = alloc<COpaquePointerVar>()
        blob.usePinned { pinned ->
            checkNtStatus(
                "BCryptImportKeyPair",
                fnBCryptImportKeyPair(algHandle, null, blobType.wcstr.ptr, keyVar.ptr, pinned.addressOf(0), blob.size.toUInt(), 0u)
            )
        }
        keyVar.value!!
    }

    private class SharedAlgHandle(val handle: COpaquePointer) {
        private var refs = 1

        fun retain() {
            refs++
        }

        fun release() {
            refs--
            if (refs <= 0) {
                fnBCryptCloseAlgorithmProvider(handle, 0u)
            }
        }
    }

    private class Win32Hash(
        private val sharedAlg: SharedAlgHandle,
        private var hashHandle: COpaquePointer?
    ) : KNodeCryptoHash {
        private var finalized = false

        override fun update(data: KNodeBuffer): KNodeCryptoHash {
            if (finalized) throw KNodeException("Digest already called", code = "ERR_CRYPTO_HASH_FINALIZED")
            val bytes = data.toByteArray()
            if (bytes.isNotEmpty()) {
                val status = bytes.usePinned { pinned ->
                    fnBCryptHashData(hashHandle!!, pinned.addressOf(0), bytes.size.toUInt(), 0u)
                }
                checkNtStatus("BCryptHashData", status)
            }
            return this
        }

        override fun update(data: String, encoding: KNodeBufferEncoding): KNodeCryptoHash =
            update(KNodeBuffer.from(data, encoding))

        override fun digest(): KNodeBuffer {
            if (finalized) throw KNodeException("Digest already called", code = "ERR_CRYPTO_HASH_FINALIZED")
            finalized = true
            try {
                val hashLen = queryDwordProperty(sharedAlg.handle, "HashDigestLength")
                val out = ByteArray(hashLen)
                val status = out.usePinned { pinned ->
                    fnBCryptFinishHash(hashHandle!!, pinned.addressOf(0), hashLen.toUInt(), 0u)
                }
                checkNtStatus("BCryptFinishHash", status)
                return KNodeBuffer.from(out)
            } finally {
                hashHandle?.let { fnBCryptDestroyHash(it) }
                hashHandle = null
                sharedAlg.release()
            }
        }

        override fun digest(encoding: KNodeBufferEncoding): String = digest().toString(encoding)

        override fun copy(): KNodeCryptoHash {
            if (finalized) throw KNodeException("Digest already called", code = "ERR_CRYPTO_HASH_FINALIZED")
            val dupHandle = memScoped {
                val hVar = alloc<COpaquePointerVar>()
                val status = fnBCryptDuplicateHash(hashHandle!!, hVar.ptr, null, 0u, 0u)
                checkNtStatus("BCryptDuplicateHash", status)
                hVar.value!!
            }
            sharedAlg.retain()
            return Win32Hash(sharedAlg, dupHandle)
        }
    }

    private class Win32Hmac(
        private val algHandle: COpaquePointer,
        key: ByteArray
    ) : KNodeCryptoHmac {
        private var hashHandle: COpaquePointer? = createHashHandle(algHandle, key)
        private var finalized = false

        override fun update(data: KNodeBuffer): KNodeCryptoHmac {
            if (finalized) throw KNodeException("Digest already called", code = "ERR_CRYPTO_HASH_FINALIZED")
            val bytes = data.toByteArray()
            if (bytes.isNotEmpty()) {
                val status = bytes.usePinned { pinned ->
                    fnBCryptHashData(hashHandle!!, pinned.addressOf(0), bytes.size.toUInt(), 0u)
                }
                checkNtStatus("BCryptHashData", status)
            }
            return this
        }

        override fun update(data: String, encoding: KNodeBufferEncoding): KNodeCryptoHmac =
            update(KNodeBuffer.from(data, encoding))

        override fun digest(): KNodeBuffer {
            if (finalized) throw KNodeException("Digest already called", code = "ERR_CRYPTO_HASH_FINALIZED")
            finalized = true
            try {
                val hashLen = queryDwordProperty(algHandle, "HashDigestLength")
                val out = ByteArray(hashLen)
                val status = out.usePinned { pinned ->
                    fnBCryptFinishHash(hashHandle!!, pinned.addressOf(0), hashLen.toUInt(), 0u)
                }
                checkNtStatus("BCryptFinishHash", status)
                return KNodeBuffer.from(out)
            } finally {
                hashHandle?.let { fnBCryptDestroyHash(it) }
                hashHandle = null
                fnBCryptCloseAlgorithmProvider(algHandle, 0u)
            }
        }

        override fun digest(encoding: KNodeBufferEncoding): String = digest().toString(encoding)
    }

    private class Win32Cipher(private val engine: Win32CipherEngine) : KNodeCryptoCipher {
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

    private class Win32Decipher(private val engine: Win32CipherEngine) : KNodeCryptoDecipher {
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

    private class Win32CipherEngine(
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
        private var finalized = false
        private val buffer = mutableListOf<ByteArray>()

        init {
            if (spec.family != "aes") {
                throw KNodeException("Cipher '${spec.canonicalName}' is not supported on Win32 CNG", code = "ERR_CRYPTO_UNKNOWN_CIPHER")
            }
            if (keyBytes.size != spec.keyBytes) {
                throw KNodeException("Invalid key length ${keyBytes.size}", code = "ERR_CRYPTO_INVALID_KEYLEN")
            }
        }

        fun setAAD(buffer: KNodeBuffer) {
            aad = buffer.toByteArray()
        }

        fun setAuthTag(tag: KNodeBuffer) {
            if (encryptMode) throw KNodeException("setAuthTag only valid on decipher", code = "ERR_CRYPTO_INVALID_STATE")
            expectedAuthTag = tag.toByteArray()
        }

        fun setAutoPadding(autoPadding: Boolean) {
            this.autoPadding = autoPadding
        }

        fun update(data: KNodeBuffer): KNodeBuffer {
            if (finalized) throw KNodeException("Cipher already finalized", code = "ERR_CRYPTO_INVALID_STATE")
            if (data.length > 0) {
                buffer.add(data.toByteArray())
            }
            return KNodeBuffer.EMPTY
        }

        fun final(): KNodeBuffer {
            if (finalized) throw KNodeException("Cipher already finalized", code = "ERR_CRYPTO_INVALID_STATE")
            finalized = true
            val input = mergeChunks(buffer)
            buffer.clear()

            if (spec.mode == "ctr") {
                return KNodeBuffer.from(runAesCtr(input))
            }
            if (spec.mode == "gcm") {
                return KNodeBuffer.from(runAesGcm(input))
            }

            val chainMode = if (spec.mode == "cbc") "ChainingModeCBC" else "ChainingModeECB"
            val alg = openAlgProvider("AES", hmac = false)
            var keyHandle: COpaquePointer? = null
            try {
                setAlgStringProperty(alg, "ChainingMode", chainMode)
                keyHandle = generateSymmetricKey(alg, keyBytes)
                val ivCopy = if (spec.mode == "cbc") ivBytes.copyOf(16) else null
                val flags = if (autoPadding) BCRYPT_BLOCK_PADDING else 0u
                return memScoped {
                    val outLenVar = alloc<UIntVar>()
                    val out = if (encryptMode) {
                        val paddedCapacity = input.size + 16
                        val dst = ByteArray(paddedCapacity)
                        val st = input.usePinned { inPin ->
                            dst.usePinned { dstPin ->
                                ivCopy?.usePinned { ivPin ->
                                    fnBCryptEncrypt(
                                        keyHandle,
                                        if (input.isEmpty()) null else inPin.addressOf(0),
                                        input.size.toUInt(),
                                        null,
                                        ivPin.addressOf(0),
                                        ivCopy.size.toUInt(),
                                        dstPin.addressOf(0),
                                        dst.size.toUInt(),
                                        outLenVar.ptr,
                                        flags
                                    )
                                } ?: fnBCryptEncrypt(
                                    keyHandle,
                                    if (input.isEmpty()) null else inPin.addressOf(0),
                                    input.size.toUInt(),
                                    null,
                                    null,
                                    0u,
                                    dstPin.addressOf(0),
                                    dst.size.toUInt(),
                                    outLenVar.ptr,
                                    flags
                                )
                            }
                        }
                        checkNtStatus("BCryptEncrypt", st)
                        dst.copyOf(outLenVar.value.toInt())
                    } else {
                        val dst = ByteArray(maxOf(16, input.size))
                        val st = input.usePinned { inPin ->
                            dst.usePinned { dstPin ->
                                ivCopy?.usePinned { ivPin ->
                                    fnBCryptDecrypt(
                                        keyHandle,
                                        if (input.isEmpty()) null else inPin.addressOf(0),
                                        input.size.toUInt(),
                                        null,
                                        ivPin.addressOf(0),
                                        ivCopy.size.toUInt(),
                                        dstPin.addressOf(0),
                                        dst.size.toUInt(),
                                        outLenVar.ptr,
                                        flags
                                    )
                                } ?: fnBCryptDecrypt(
                                    keyHandle,
                                    if (input.isEmpty()) null else inPin.addressOf(0),
                                    input.size.toUInt(),
                                    null,
                                    null,
                                    0u,
                                    dstPin.addressOf(0),
                                    dst.size.toUInt(),
                                    outLenVar.ptr,
                                    flags
                                )
                            }
                        }
                        checkNtStatus("BCryptDecrypt", st)
                        dst.copyOf(outLenVar.value.toInt())
                    }
                    KNodeBuffer.from(out)
                }
            } finally {
                if (keyHandle != null) fnBCryptDestroyKey(keyHandle)
                fnBCryptCloseAlgorithmProvider(alg, 0u)
            }
        }

        private fun runAesCtr(input: ByteArray): ByteArray {
            val alg = openAlgProvider("AES", hmac = false)
            var keyHandle: COpaquePointer? = null
            try {
                setAlgStringProperty(alg, "ChainingMode", "ChainingModeECB")
                keyHandle = generateSymmetricKey(alg, keyBytes)
                val out = ByteArray(input.size)
                val counter = ivBytes.copyOf(16)
                val keystream = ByteArray(16)
                var offset = 0
                memScoped {
                    val outLenVar = alloc<UIntVar>()
                    while (offset < input.size) {
                        val st = counter.usePinned { cPin ->
                            keystream.usePinned { kPin ->
                                fnBCryptEncrypt(
                                    keyHandle,
                                    cPin.addressOf(0),
                                    16u,
                                    null,
                                    null,
                                    0u,
                                    kPin.addressOf(0),
                                    16u,
                                    outLenVar.ptr,
                                    0u
                                )
                            }
                        }
                        checkNtStatus("BCryptEncrypt", st)
                        val take = minOf(16, input.size - offset)
                        for (i in 0 until take) {
                            out[offset + i] = (input[offset + i].toInt() xor keystream[i].toInt()).toByte()
                        }
                        offset += take
                        CryptoAlgorithmParser.incrementCounterBe(counter)
                    }
                }
                return out
            } finally {
                if (keyHandle != null) fnBCryptDestroyKey(keyHandle)
                fnBCryptCloseAlgorithmProvider(alg, 0u)
            }
        }

        private fun runAesGcm(input: ByteArray): ByteArray {
            val alg = openAlgProvider("AES", hmac = false)
            var keyHandle: COpaquePointer? = null
            try {
                setAlgStringProperty(alg, "ChainingMode", "ChainingModeGCM")
                keyHandle = generateSymmetricKey(alg, keyBytes)
                val tagBuf = if (encryptMode) {
                    ByteArray(authTagLength)
                } else {
                    expectedAuthTag?.copyOf()
                        ?: throw KNodeException("Auth tag required for AES-GCM decryption", code = "ERR_CRYPTO_INVALID_STATE")
                }
                val aadBytes = aad ?: ByteArray(0)
                val dst = ByteArray(input.size)
                // BCRYPT_AUTHENTICATED_CIPHER_MODE_INFO (88 bytes on 64-bit Windows)
                val authInfo = ByteArray(88)
                writeInt32LE(authInfo, 0, 88)
                writeInt32LE(authInfo, 4, 1) // BCRYPT_AUTHENTICATED_CIPHER_MODE_INFO_VERSION
                return memScoped {
                    val outLenVar = alloc<UIntVar>()
                    ivBytes.usePinned { ivPin ->
                        aadBytes.usePinned { aadPin ->
                            tagBuf.usePinned { tagPin ->
                                authInfo.usePinned { infoPin ->
                                    input.usePinned { inPin ->
                                        dst.usePinned { dstPin ->
                                            writeInt64LE(authInfo, 8, ivPin.addressOf(0).rawValue.toLong())
                                            writeInt32LE(authInfo, 16, ivBytes.size)
                                            if (aadBytes.isNotEmpty()) {
                                                writeInt64LE(authInfo, 24, aadPin.addressOf(0).rawValue.toLong())
                                                writeInt32LE(authInfo, 32, aadBytes.size)
                                            }
                                            writeInt64LE(authInfo, 40, tagPin.addressOf(0).rawValue.toLong())
                                            writeInt32LE(authInfo, 48, tagBuf.size)

                                            val status = if (encryptMode) {
                                                fnBCryptEncrypt(
                                                    keyHandle,
                                                    if (input.isEmpty()) null else inPin.addressOf(0),
                                                    input.size.toUInt(),
                                                    infoPin.addressOf(0),
                                                    null,
                                                    0u,
                                                    if (dst.isEmpty()) null else dstPin.addressOf(0),
                                                    dst.size.toUInt(),
                                                    outLenVar.ptr,
                                                    0u
                                                )
                                            } else {
                                                fnBCryptDecrypt(
                                                    keyHandle,
                                                    if (input.isEmpty()) null else inPin.addressOf(0),
                                                    input.size.toUInt(),
                                                    infoPin.addressOf(0),
                                                    null,
                                                    0u,
                                                    if (dst.isEmpty()) null else dstPin.addressOf(0),
                                                    dst.size.toUInt(),
                                                    outLenVar.ptr,
                                                    0u
                                                )
                                            }
                                            checkNtStatus(if (encryptMode) "BCryptEncrypt" else "BCryptDecrypt", status)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (encryptMode) {
                        generatedAuthTag = tagBuf
                    }
                    dst.copyOf(outLenVar.value.toInt())
                }
            } finally {
                if (keyHandle != null) fnBCryptDestroyKey(keyHandle)
                fnBCryptCloseAlgorithmProvider(alg, 0u)
            }
        }

        fun getAuthTag(): KNodeBuffer {
            if (!encryptMode || !finalized) {
                throw KNodeException("Invalid state for getAuthTag()", code = "ERR_CRYPTO_INVALID_STATE")
            }
            return KNodeBuffer.from(
                generatedAuthTag ?: throw KNodeException("No auth tag available", code = "ERR_CRYPTO_INVALID_STATE")
            )
        }

        private fun mergeChunks(chunks: List<ByteArray>): ByteArray {
            val total = chunks.sumOf { it.size }
            val out = ByteArray(total)
            var off = 0
            for (c in chunks) {
                c.copyInto(out, off)
                off += c.size
            }
            return out
        }
    }

    private companion object {
        const val BCRYPT_ALG_HANDLE_HMAC_FLAG = 0x00000008u
        const val BCRYPT_USE_SYSTEM_PREFERRED_RNG = 0x00000002u
        const val BCRYPT_BLOCK_PADDING = 0x00000001u
        const val BCRYPT_PAD_PKCS1 = 0x00000002u

        private val bcryptLib by lazy {
            Win32DynamicLibraryLoader.openLibrary("bcrypt")
        }

        private fun proc(name: String): COpaquePointer =
            Win32DynamicLibraryLoader.getProcAddress(bcryptLib, name)
                ?: throw KNodeSystemException(code = "ENOSYS", errno = -40, syscall = name, message = "Missing bcrypt symbol $name")

        private val fnBCryptOpenAlgorithmProvider: CPointer<
            CFunction<(CPointer<COpaquePointerVar>, COpaquePointer, COpaquePointer?, UInt) -> Int>
        > by lazy { proc("BCryptOpenAlgorithmProvider").reinterpret() }

        private val fnBCryptCloseAlgorithmProvider: CPointer<
            CFunction<(COpaquePointer, UInt) -> Int>
        > by lazy { proc("BCryptCloseAlgorithmProvider").reinterpret() }

        private val fnBCryptGetProperty: CPointer<
            CFunction<(COpaquePointer, COpaquePointer, COpaquePointer, UInt, CPointer<UIntVar>, UInt) -> Int>
        > by lazy { proc("BCryptGetProperty").reinterpret() }

        private val fnBCryptSetProperty: CPointer<
            CFunction<(COpaquePointer, COpaquePointer, COpaquePointer, UInt, UInt) -> Int>
        > by lazy { proc("BCryptSetProperty").reinterpret() }

        private val fnBCryptCreateHash: CPointer<
            CFunction<(COpaquePointer, CPointer<COpaquePointerVar>, COpaquePointer?, UInt, COpaquePointer?, UInt, UInt) -> Int>
        > by lazy { proc("BCryptCreateHash").reinterpret() }

        private val fnBCryptHashData: CPointer<
            CFunction<(COpaquePointer, COpaquePointer, UInt, UInt) -> Int>
        > by lazy { proc("BCryptHashData").reinterpret() }

        private val fnBCryptFinishHash: CPointer<
            CFunction<(COpaquePointer, COpaquePointer, UInt, UInt) -> Int>
        > by lazy { proc("BCryptFinishHash").reinterpret() }

        private val fnBCryptDuplicateHash: CPointer<
            CFunction<(COpaquePointer, CPointer<COpaquePointerVar>, COpaquePointer?, UInt, UInt) -> Int>
        > by lazy { proc("BCryptDuplicateHash").reinterpret() }

        private val fnBCryptDestroyHash: CPointer<
            CFunction<(COpaquePointer) -> Int>
        > by lazy { proc("BCryptDestroyHash").reinterpret() }

        private val fnBCryptGenRandom: CPointer<
            CFunction<(COpaquePointer?, COpaquePointer, UInt, UInt) -> Int>
        > by lazy { proc("BCryptGenRandom").reinterpret() }

        private val fnBCryptDeriveKeyPBKDF2: CPointer<
            CFunction<(COpaquePointer, COpaquePointer?, UInt, COpaquePointer?, UInt, ULong, COpaquePointer, UInt, UInt) -> Int>
        > by lazy { proc("BCryptDeriveKeyPBKDF2").reinterpret() }

        private val fnBCryptGenerateSymmetricKey: CPointer<
            CFunction<(COpaquePointer, CPointer<COpaquePointerVar>, COpaquePointer?, UInt, COpaquePointer, UInt, UInt) -> Int>
        > by lazy { proc("BCryptGenerateSymmetricKey").reinterpret() }

        private val fnBCryptEncrypt: CPointer<
            CFunction<(COpaquePointer, COpaquePointer?, UInt, COpaquePointer?, COpaquePointer?, UInt, COpaquePointer?, UInt, CPointer<UIntVar>, UInt) -> Int>
        > by lazy { proc("BCryptEncrypt").reinterpret() }

        private val fnBCryptDecrypt: CPointer<
            CFunction<(COpaquePointer, COpaquePointer?, UInt, COpaquePointer?, COpaquePointer?, UInt, COpaquePointer?, UInt, CPointer<UIntVar>, UInt) -> Int>
        > by lazy { proc("BCryptDecrypt").reinterpret() }

        private val fnBCryptDestroyKey: CPointer<
            CFunction<(COpaquePointer) -> Int>
        > by lazy { proc("BCryptDestroyKey").reinterpret() }

        private val fnBCryptGenerateKeyPair: CPointer<
            CFunction<(COpaquePointer, CPointer<COpaquePointerVar>, UInt, UInt) -> Int>
        > by lazy { proc("BCryptGenerateKeyPair").reinterpret() }

        private val fnBCryptFinalizeKeyPair: CPointer<
            CFunction<(COpaquePointer, UInt) -> Int>
        > by lazy { proc("BCryptFinalizeKeyPair").reinterpret() }

        private val fnBCryptExportKey: CPointer<
            CFunction<(COpaquePointer, COpaquePointer?, COpaquePointer, COpaquePointer?, UInt, CPointer<UIntVar>, UInt) -> Int>
        > by lazy { proc("BCryptExportKey").reinterpret() }

        private val fnBCryptImportKeyPair: CPointer<
            CFunction<(COpaquePointer, COpaquePointer?, COpaquePointer, CPointer<COpaquePointerVar>, COpaquePointer, UInt, UInt) -> Int>
        > by lazy { proc("BCryptImportKeyPair").reinterpret() }

        private val fnBCryptSignHash: CPointer<
            CFunction<(COpaquePointer, COpaquePointer?, COpaquePointer, UInt, COpaquePointer?, UInt, CPointer<UIntVar>, UInt) -> Int>
        > by lazy { proc("BCryptSignHash").reinterpret() }

        private val fnBCryptVerifySignature: CPointer<
            CFunction<(COpaquePointer, COpaquePointer?, COpaquePointer, UInt, COpaquePointer, UInt, UInt) -> Int>
        > by lazy { proc("BCryptVerifySignature").reinterpret() }

        private fun toCngDigestName(algorithm: String): String = when (CryptoAlgorithmParser.normalizeDigest(algorithm)) {
            "md5" -> "MD5"
            "sha1" -> "SHA1"
            "sha256" -> "SHA256"
            "sha384" -> "SHA384"
            "sha512" -> "SHA512"
            else -> throw KNodeException("Unsupported digest '$algorithm'", code = "ERR_CRYPTO_HASH_UNKNOWN")
        }

        private fun openAlgProvider(algName: String, hmac: Boolean): COpaquePointer = memScoped {
            val hVar = alloc<COpaquePointerVar>()
            val flags = if (hmac) BCRYPT_ALG_HANDLE_HMAC_FLAG else 0u
            val st = fnBCryptOpenAlgorithmProvider(hVar.ptr, algName.wcstr.ptr, null, flags)
            checkNtStatus("BCryptOpenAlgorithmProvider($algName)", st)
            hVar.value!!
        }

        private fun createHashHandle(algHandle: COpaquePointer, secretKey: ByteArray?): COpaquePointer = memScoped {
            val hVar = alloc<COpaquePointerVar>()
            val status = if (secretKey != null && secretKey.isNotEmpty()) {
                secretKey.usePinned { pinned ->
                    fnBCryptCreateHash(algHandle, hVar.ptr, null, 0u, pinned.addressOf(0), secretKey.size.toUInt(), 0u)
                }
            } else {
                fnBCryptCreateHash(algHandle, hVar.ptr, null, 0u, null, 0u, 0u)
            }
            checkNtStatus("BCryptCreateHash", status)
            hVar.value!!
        }

        private fun generateSymmetricKey(algHandle: COpaquePointer, secretKey: ByteArray): COpaquePointer = memScoped {
            val kVar = alloc<COpaquePointerVar>()
            val st = secretKey.usePinned { pinned ->
                fnBCryptGenerateSymmetricKey(algHandle, kVar.ptr, null, 0u, pinned.addressOf(0), secretKey.size.toUInt(), 0u)
            }
            checkNtStatus("BCryptGenerateSymmetricKey", st)
            kVar.value!!
        }

        private fun setAlgStringProperty(algHandle: COpaquePointer, propName: String, value: String) = memScoped {
            val valW = value.wcstr.getPointer(this)
            val byteLen = ((value.length + 1) * 2).toUInt()
            val st = fnBCryptSetProperty(algHandle, propName.wcstr.ptr, valW.reinterpret(), byteLen, 0u)
            checkNtStatus("BCryptSetProperty($propName)", st)
        }

        private fun queryDwordProperty(algHandle: COpaquePointer, propName: String): Int = memScoped {
            val outVar = alloc<UIntVar>()
            val resLenVar = alloc<UIntVar>()
            val st = fnBCryptGetProperty(algHandle, propName.wcstr.ptr, outVar.ptr, 4u, resLenVar.ptr, 0u)
            checkNtStatus("BCryptGetProperty($propName)", st)
            outVar.value.toInt()
        }

        private fun checkNtStatus(syscall: String, status: Int) {
            if (status < 0) {
                throw KNodeSystemException(
                    code = "ERR_CRYPTO_CNG",
                    errno = status,
                    syscall = syscall,
                    message = "$syscall failed with NTSTATUS=0x${status.toUInt().toString(16)}"
                )
            }
        }

        private fun readInt32LE(buf: ByteArray, offset: Int): Int =
            (buf[offset].toInt() and 0xFF) or
                ((buf[offset + 1].toInt() and 0xFF) shl 8) or
                ((buf[offset + 2].toInt() and 0xFF) shl 16) or
                ((buf[offset + 3].toInt() and 0xFF) shl 24)

        private fun writeInt32LE(buf: ByteArray, offset: Int, value: Int) {
            buf[offset] = (value and 0xFF).toByte()
            buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
            buf[offset + 2] = ((value ushr 16) and 0xFF).toByte()
            buf[offset + 3] = ((value ushr 24) and 0xFF).toByte()
        }

        private fun writeInt64LE(buf: ByteArray, offset: Int, value: Long) {
            for (i in 0 until 8) {
                buf[offset + i] = ((value ushr (i * 8)) and 0xFFL).toByte()
            }
        }
    }
}
